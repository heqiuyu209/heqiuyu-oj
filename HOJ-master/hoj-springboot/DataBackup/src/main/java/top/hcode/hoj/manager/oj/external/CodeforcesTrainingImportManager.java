package top.hcode.hoj.manager.oj.external;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Getter;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.dao.training.TrainingProblemEntityService;
import top.hcode.hoj.manager.admin.training.AdminTrainingManager;
import top.hcode.hoj.pojo.dto.RemoteStatementDTO.Content;
import top.hcode.hoj.pojo.dto.TrainingDTO;
import top.hcode.hoj.pojo.entity.training.Training;
import top.hcode.hoj.pojo.entity.training.TrainingCategory;
import top.hcode.hoj.pojo.entity.training.TrainingProblem;
import top.hcode.hoj.utils.ShiroUtils;
import top.hcode.hoj.utils.TrainingPlatform;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Component
public class CodeforcesTrainingImportManager {
    private static final long CATALOGUE_TTL = 30 * 60_000L;
    private static final int MAX_HTML_BYTES = 4 * 1024 * 1024;
    private static final Pattern INDEX = Pattern.compile("^([A-Z][A-Z0-9]{0,15})\\.\\s*(.+)$");

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final CodeforcesDataClient codeforces;
    private final CodeforcesStatementClient statements;
    private final RemoteCatalogManager catalogue;
    private final RemoteCaptureManager capture;
    private final AdminTrainingManager trainings;
    private final TrainingProblemEntityService assignments;
    private Map<Integer, Round> rounds = Collections.emptyMap();
    private long nextRefreshAt;
    private boolean stale;

    public CodeforcesTrainingImportManager(JdbcTemplate jdbc, PlatformTransactionManager manager,
                                          CodeforcesDataClient codeforces, CodeforcesStatementClient statements,
                                          RemoteCatalogManager catalogue, RemoteCaptureManager capture,
                                          AdminTrainingManager trainings, TrainingProblemEntityService assignments) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(manager);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.codeforces = codeforces;
        this.statements = statements;
        this.catalogue = catalogue;
        this.capture = capture;
        this.trainings = trainings;
        this.assignments = assignments;
    }

    public synchronized Map<String, Object> contests() {
        refreshRounds();
        List<Round> recent = rounds.values().stream()
                .sorted(Comparator.comparingLong(Round::getStartTimeSeconds).reversed()
                        .thenComparing(Comparator.comparingInt(Round::getId).reversed()))
                .limit(100).collect(Collectors.toList());
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("contests", recent);
        response.put("stale", stale);
        return response;
    }

    private void refreshRounds() {
        long now = System.currentTimeMillis();
        if (now < nextRefreshAt) return;
        try {
            Map<Integer, Round> fresh = new HashMap<>();
            for (JsonNode row : codeforces.contests()) {
                int id = row.path("id").asInt();
                String name = row.path("name").asText("").trim();
                if (id > 0 && !name.isEmpty() && "FINISHED".equals(row.path("phase").asText())) {
                    fresh.put(id, new Round(id, name, row.path("startTimeSeconds").asLong(),
                            row.path("durationSeconds").asLong()));
                }
            }
            if (fresh.isEmpty()) throw new ObjectiveException(502, "CF 比赛目录为空");
            rounds = fresh;
            stale = false;
        } catch (ObjectiveException unavailable) {
            stale = true;
        }
        nextRefreshAt = now + (stale ? 60_000L : CATALOGUE_TTL);
    }

    private synchronized Round requireRound(int id) {
        refreshRounds();
        if (rounds.isEmpty()) throw new ObjectiveException(502, "暂时无法读取 CF 比赛目录，请稍后重试");
        Round round = rounds.get(id);
        if (round == null) throw new ObjectiveException(404, "请选择已结束的公开 CF 常规比赛");
        return round;
    }

    public long virtualDurationSeconds(int contestId) {
        long duration = requireRound(contestId).getDurationSeconds();
        if (duration <= 0 || duration > Integer.MAX_VALUE) {
            throw new ObjectiveException(502, "CF 比赛时长暂不可用");
        }
        return duration;
    }

    public Map<String, Object> preview(Integer contestId, String html) {
        Plan plan = plan(requireId(contestId), html);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("contestId", plan.contestId);
        response.put("title", plan.title);
        response.put("sourceUrl", pageUrl(plan.contestId));
        response.put("trainingId", plan.existing);
        response.put("cataloguePending", plan.cataloguePending);
        response.put("captureEnabled", plan.captureEnabled);
        response.put("ready", plan.ready());
        response.put("problems", plan.problems.stream().map(Task::result).collect(Collectors.toList()));
        return response;
    }

    public Map<String, Object> create(Integer contestId, Long categoryId, String html) {
        int id = requireId(contestId);
        Plan plan = plan(id, html);
        if (plan.existing != null) return outcome(plan.existing, false);
        if (!plan.ready()) throw new ObjectiveException(409, "请先补齐可导入的题面");
        if (categoryId == null || categoryId <= 0 || jdbc.queryForList(
                "SELECT id FROM training_category WHERE id=?", Long.class, categoryId).isEmpty()) {
            throw new ObjectiveException(400, "请选择训练分类");
        }

        try {
            return transaction.execute(status -> createDraft(plan, categoryId));
        } catch (DuplicateKeyException duplicate) {
            Long existing = importedTraining(id);
            if (existing != null) return outcome(existing, false);
            throw duplicate;
        }
    }

    private int nextTrainingRank() {
        Integer next = jdbc.queryForObject("SELECT COALESCE(MAX(`rank`), 0) + 1 FROM training WHERE is_group=0", Integer.class);
        return next == null || next < 1 ? 1 : next;
    }

    private Map<String, Object> createDraft(Plan plan, long categoryId) {
        Training draft = new Training().setTitle(plan.title).setDescription("原赛题面 " + pageUrl(plan.contestId))
                .setAuthor(ShiroUtils.getProfile().getUsername()).setAuth("Public").setRank(nextTrainingRank())
                .setSourcePlatform(TrainingPlatform.CODEFORCES.name())
                .setStatus(false).setIsGroup(false);
        try {
            trainings.addTraining(new TrainingDTO().setTraining(draft)
                    .setTrainingCategory(new TrainingCategory().setId(categoryId)));
        } catch (StatusFailException error) {
            throw new ObjectiveException(409, error.getMessage());
        }
        // Claim the round before writing assignments. A competing draft rolls back.
        jdbc.update("INSERT INTO codeforces_training_import(contest_id,training_id) VALUES (?,?)",
                plan.contestId, draft.getId());
        List<TrainingProblem> links = new ArrayList<>();
        for (Task task : plan.problems) {
            Long pid = publicProblem(task.problemId);
            if (pid == null && task.pid == null) {
                capture.approveForTraining(task.key, task.captured);
                pid = publicProblem(task.problemId);
            }
            if (pid == null) throw new ObjectiveException(409, task.problemId + " 的题面或可见性已变化，请重新读取");
            links.add(new TrainingProblem().setTid(draft.getId()).setPid(pid).setDisplayId(task.problemId)
                    .setRank(links.size() + 1));
        }
        if (!assignments.saveBatch(links)) throw new ObjectiveException(409, "训练题单保存失败");
        return outcome(draft.getId(), true);
    }

    private Plan plan(int id, String html) {
        Plan plan = new Plan(id);
        plan.existing = importedTraining(id);
        if (plan.existing == null) {
            plan.problems = catalogueProblems(id);
            if (!plan.problems.isEmpty()) plan.existing = existingTraining(plan);
        }
        if (plan.existing != null) {
            List<String> titles = jdbc.queryForList("SELECT title FROM training WHERE id=?", String.class, plan.existing);
            if (!titles.isEmpty()) plan.title = titles.get(0);
            return plan;
        }
        plan.title = requireRound(id).name;
        if (plan.problems.isEmpty()) {
            try {
                catalogue.requestSync();
            } catch (ObjectiveException pending) {
                if (pending.getStatus() != 429) throw pending;
            }
            plan.cataloguePending = true;
            return plan;
        }
        plan.captureEnabled = capture.trainingCaptureEnabled();
        Map<String, Element> pages = splitPage(html, plan.problems);
        for (Task task : plan.problems) {
            if (task.pid != null || !plan.captureEnabled) continue;
            Element page = pages.get(task.index);
            if (page != null) {
                try {
                    task.captured = statements.preview(page.outerHtml(), task.key, CodeforcesStatementClient.sourceUrl(task.key));
                } catch (ObjectiveException error) {
                    task.message = error.getMessage();
                }
            }
            task.queued = task.captured == null && capture.queuedStatement(task.key) != null;
        }
        return plan;
    }

    private List<Task> catalogueProblems(int contestId) {
        return jdbc.query("SELECT c.problem_key,c.problem_index,c.title,p.id," +
                        "IF(p.auth=1 AND p.is_remote=1 AND p.is_group=0 AND p.gid IS NULL AND TRIM(p.description)<>'',1,0) AS usable " +
                        "FROM remote_catalog_problem c LEFT JOIN problem p ON p.problem_id=CONCAT('CF-',c.contest_id,c.problem_index) " +
                        "WHERE c.contest_id=? AND c.available=1 ORDER BY LEFT(c.problem_index,1),CHAR_LENGTH(c.problem_index),c.problem_index",
                (rs, row) -> {
                    String index = rs.getString("problem_index");
                    return new Task(rs.getString("problem_key"), index, rs.getString("title"), "CF-" + contestId + index,
                            rs.getObject("id") == null ? null : rs.getLong("id"), rs.getBoolean("usable"));
                }, contestId);
    }

    private Long importedTraining(int contestId) {
        return first(jdbc.queryForList("SELECT training_id FROM codeforces_training_import WHERE contest_id=?",
                Long.class, contestId));
    }

    private Long existingTraining(Plan plan) {
        List<String> expected = plan.problems.stream().map(task -> task.problemId).collect(Collectors.toList());
        for (Long tid : jdbc.queryForList("SELECT id FROM training WHERE is_group=0 AND description LIKE ? ORDER BY id",
                Long.class, "%" + pageUrl(plan.contestId) + "%")) {
            if (expected.equals(jdbc.queryForList("SELECT display_id FROM training_problem WHERE tid=? ORDER BY " +
                    "training_problem.rank, id", String.class, tid))) return tid;
        }
        return null;
    }

    private Long publicProblem(String problemId) {
        return first(jdbc.queryForList("SELECT id FROM problem WHERE problem_id=? AND is_group=0 AND gid IS NULL " +
                "AND is_remote=1 AND auth=1 AND TRIM(description)<>''", Long.class, problemId));
    }

    private static Long first(List<Long> rows) {
        return rows.isEmpty() ? null : rows.get(0);
    }

    private static int requireId(Integer id) {
        if (id == null || id <= 0) throw new ObjectiveException(400, "请输入有效的 CF 比赛编号");
        return id;
    }

    private static String pageUrl(int id) {
        return "https://codeforces.com/contest/" + id + "/problems";
    }

    static Map<String, Element> splitPage(String html, List<Task> tasks) {
        Map<String, Element> result = new HashMap<>();
        if (html == null || html.trim().isEmpty()) return result;
        if (html.length() > MAX_HTML_BYTES || html.getBytes(StandardCharsets.UTF_8).length > MAX_HTML_BYTES) {
            throw new ObjectiveException(400, "整场网页 HTML 最大为 4 MiB");
        }
        Map<String, String> names = tasks.stream().collect(Collectors.toMap(task -> task.index, task -> titleKey(task.title)));
        Document document = Jsoup.parse(html);
        document.outputSettings().prettyPrint(false);
        for (Element statement : document.select(".problem-statement")) {
            Element header = statement.selectFirst(".header .title");
            Matcher match = INDEX.matcher(header == null ? "" : header.text());
            if (!match.matches() || !titleKey(match.group(2)).equals(names.get(match.group(1))) ||
                    result.put(match.group(1), statement) != null) {
                throw new ObjectiveException(400, "网页题号或题名与 CF 目录不一致，请选择该场比赛的英文整场题面");
            }
        }
        if (result.isEmpty()) throw new ObjectiveException(400, "未找到整场题面，请确认 CF 页面已正常打开");
        return result;
    }

    private static String titleKey(String title) {
        return Normalizer.normalize(title, Normalizer.Form.NFKC).replaceAll("['’‘]", "")
                .trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    private static Map<String, Object> outcome(long tid, boolean created) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("trainingId", tid);
        result.put("created", created);
        return result;
    }

    @Getter
    private static class Round {
        private final int id;
        private final String name;
        private final long startTimeSeconds;
        private final long durationSeconds;

        Round(int id, String name, long startTimeSeconds, long durationSeconds) {
            this.id = id;
            this.name = name;
            this.startTimeSeconds = startTimeSeconds;
            this.durationSeconds = durationSeconds;
        }
    }

    private static class Plan {
        final int contestId;
        String title;
        Long existing;
        List<Task> problems = Collections.emptyList();
        boolean cataloguePending;
        boolean captureEnabled;

        Plan(int contestId) {
            this.contestId = contestId;
            this.title = "Codeforces " + contestId;
        }

        boolean ready() {
            return existing == null && !problems.isEmpty() &&
                    problems.stream().allMatch(task -> task.usable || task.captured != null || task.queued);
        }
    }

    static class Task {
        final String key;
        final String index;
        final String title;
        final String problemId;
        final Long pid;
        final boolean usable;
        Content captured;
        boolean queued;
        String message;

        Task(String key, String index, String title, String problemId, Long pid, boolean usable) {
            this.key = key;
            this.index = index;
            this.title = title;
            this.problemId = problemId;
            this.pid = pid;
            this.usable = usable;
        }

        Map<String, Object> result() {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("index", index);
            result.put("problemId", problemId);
            result.put("title", title);
            result.put("status", usable ? "REUSE" : pid != null ? "BLOCKED" : captured != null || queued ? "READY" : "MISSING");
            result.put("message", pid != null && !usable ? "题库已有记录，需先确认题面已公开且完整" : message);
            return result;
        }
    }
}
