package top.hcode.hoj.manager.oj;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.shiro.SecurityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.common.exception.StatusForbiddenException;
import top.hcode.hoj.dao.contest.ContestEntityService;
import top.hcode.hoj.manager.oj.ai.AiAccessGuard;
import top.hcode.hoj.pojo.entity.contest.Contest;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.utils.Constants;
import top.hcode.hoj.utils.ShiroUtils;
import top.hcode.hoj.validator.ContestValidator;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.*;

@Service
public class UpsolveReviewManager {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final Map<String, String[]> LESSON_BY_GROUP = new LinkedHashMap<>();
    static {
        LESSON_BY_GROUP.put("basics.enumeration", new String[]{"algo-enumeration", "枚举与模拟"});
        LESSON_BY_GROUP.put("basics.sorting", new String[]{"algo-sort", "排序与应用"});
        LESSON_BY_GROUP.put("basics.binary-search", new String[]{"algo-binary-search", "二分查找与二分答案"});
        LESSON_BY_GROUP.put("basics.prefix-sum", new String[]{"algo-prefix-sums", "前缀和与差分"});
        LESSON_BY_GROUP.put("basics.two-pointers", new String[]{"algo-two-pointers", "双指针与滑动窗口"});
        LESSON_BY_GROUP.put("basics.greedy", new String[]{"algo-greedy", "贪心策略"});
        LESSON_BY_GROUP.put("search", new String[]{"algo-search", "搜索（DFS / BFS）"});
        LESSON_BY_GROUP.put("dp", new String[]{"algo-dp", "动态规划"});
        LESSON_BY_GROUP.put("graph", new String[]{"algo-graphs", "图论基础与最短路"});
        LESSON_BY_GROUP.put("ds", new String[]{"algo-structures", "常用数据结构"});
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private AiAccessGuard access;
    @Autowired private ContestEntityService contestEntityService;
    @Autowired private ContestValidator contestValidator;
    @Autowired private AlgorithmCatalog catalog;
    @Autowired private ObjectMapper json;
    @Autowired(required = false) private PlatformTransactionManager transactions;

    public static class AddTodosRequest {
        public String sourceType;
        public Long sourceId;
        public List<Long> problemIds;
        public String dueDate;
    }

    protected long now() {
        return System.currentTimeMillis();
    }

    protected AccountProfile actor() {
        AccountProfile profile = ShiroUtils.getProfile();
        if (profile == null) throw new ObjectiveException(401, "请先登录");
        return profile;
    }

    protected boolean isRoot() {
        try {
            return SecurityUtils.getSubject() != null && SecurityUtils.getSubject().hasRole("root");
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    public Map<String, Object> contestReview(long cid) {
        AccountProfile user = actor();
        String uid = user.getUid();
        access.requirePlanning(uid);
        Contest contest = contestEntityService.getById(cid);
        if (contest == null || (!Boolean.TRUE.equals(contest.getVisible()) && !isRoot() && !uid.equals(contest.getUid()))) {
            throw new ObjectiveException(404, "比赛不存在");
        }
        try {
            contestValidator.validateContestAuth(contest, user, isRoot());
        } catch (StatusFailException | StatusForbiddenException e) {
            throw new ObjectiveException(403, e.getMessage());
        }
        if (contest.getEndTime() == null || contest.getEndTime().getTime() > now()) {
            throw new ObjectiveException(400, "比赛尚未结束，结束后可生成补题复盘单");
        }
        if (isMixedPaperContest(cid)) {
            throw new ObjectiveException(400, "混合试卷赛请前往答卷页复盘");
        }

        List<Map<String, Object>> problemRows = jdbc.queryForList(
                "SELECT cp.id AS cpid, cp.pid, cp.display_id, cp.display_title, p.problem_id, p.title, p.auth, p.gid, p.is_group, p.is_remote "
                        + "FROM contest_problem cp JOIN problem p ON p.id=cp.pid WHERE cp.cid=? ORDER BY cp.display_id ASC", cid);
        List<Long> pids = new ArrayList<>();
        for (Map<String, Object> row : problemRows) pids.add(num(row.get("pid")));

        Map<Long, int[]> inRunStats = new HashMap<>();
        if (contest.getStartTime() != null) {
            List<Map<String, Object>> subs = jdbc.queryForList(
                    "SELECT pid, status FROM judge WHERE cid=? AND uid=? AND submit_time>=? AND submit_time<? ORDER BY submit_time ASC, submit_id ASC",
                    cid, uid, new Timestamp(contest.getStartTime().getTime()), new Timestamp(contest.getEndTime().getTime()));
            for (Map<String, Object> sub : subs) {
                long pid = num(sub.get("pid"));
                int status = sub.get("status") == null ? -10 : ((Number) sub.get("status")).intValue();
                int[] stat = inRunStats.computeIfAbsent(pid, k -> new int[2]);
                if (stat[0] == 1) continue;
                if (status == Constants.Judge.STATUS_ACCEPTED.getStatus()) {
                    stat[0] = 1;
                } else if (isPenaltyWrongStatus(status)) {
                    stat[1]++;
                }
            }
        }

        Set<Long> upsolvedPids = findUpsolvedPids(uid, pids, new Timestamp(contest.getEndTime().getTime()), cid);
        return buildReviewResponse("CONTEST", cid, contest.getTitle(), contest.getEndTime().getTime(),
                uid, problemRows, inRunStats, upsolvedPids, null, null);
    }

    public Map<String, Object> vpReview(long runId) {
        AccountProfile user = actor();
        String uid = user.getUid();
        access.requirePlanning(uid);
        List<Map<String, Object>> runs = jdbc.queryForList(
                "SELECT id, uid, cid, tid, title, started_at, ends_at, program_kind FROM contest_virtual_run WHERE id=? AND uid=?",
                runId, uid);
        if (runs.isEmpty()) throw new ObjectiveException(404, "虚拟赛记录不存在");
        Map<String, Object> run = runs.get(0);
        Timestamp endsAt = (Timestamp) run.get("ends_at");
        if (endsAt == null || endsAt.getTime() > now()) {
            throw new ObjectiveException(400, "本轮虚拟赛尚未结束，结束后可生成补题复盘单");
        }

        List<Map<String, Object>> problemRows = jdbc.queryForList(
                "SELECT vp.slot_id, vp.pid, vp.display_id, vp.problem_id, vp.title AS display_title, p.title, p.auth, p.gid, p.is_group, p.is_remote "
                        + "FROM virtual_run_problem vp JOIN problem p ON p.id=vp.pid WHERE vp.run_id=? ORDER BY vp.sort_order ASC, vp.slot_id ASC",
                runId);
        Map<Long, Long> slotToPid = new HashMap<>();
        List<Long> pids = new ArrayList<>();
        for (Map<String, Object> row : problemRows) {
            long pid = num(row.get("pid"));
            pids.add(pid);
            slotToPid.put(num(row.get("slot_id")), pid);
        }

        Map<Long, int[]> inRunStats = new HashMap<>();
        List<Map<String, Object>> subs = jdbc.queryForList(
                "SELECT v.slot_id, COALESCE(j.status, v.cf_status) AS status "
                        + "FROM virtual_run_submission v LEFT JOIN judge j ON j.submit_id=v.submit_id "
                        + "WHERE v.run_id=? ORDER BY v.submitted_at ASC, v.id ASC", runId);
        for (Map<String, Object> sub : subs) {
            Long pid = slotToPid.get(num(sub.get("slot_id")));
            if (pid == null) continue;
            int status = sub.get("status") == null ? -10 : ((Number) sub.get("status")).intValue();
            int[] stat = inRunStats.computeIfAbsent(pid, k -> new int[2]);
            if (stat[0] == 1) continue;
            if (status == Constants.Judge.STATUS_ACCEPTED.getStatus()) {
                stat[0] = 1;
            } else if (isPenaltyWrongStatus(status)) {
                stat[1]++;
            }
        }

        Long cid = run.get("cid") == null ? null : num(run.get("cid"));
        Long tid = run.get("tid") == null ? null : num(run.get("tid"));
        Set<Long> upsolvedPids = findUpsolvedPids(uid, pids, endsAt, cid);
        return buildReviewResponse("VP", runId, String.valueOf(run.get("title")), endsAt.getTime(),
                uid, problemRows, inRunStats, upsolvedPids, cid, tid);
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> addUpsolveTodos(AddTodosRequest req) {
        AccountProfile user = actor();
        String uid = user.getUid();
        access.requirePlanning(uid);
        if (req == null || req.sourceId == null || req.sourceId <= 0 || req.problemIds == null || req.problemIds.isEmpty()) {
            throw new ObjectiveException(400, "请先选择需要加入待办的题目");
        }
        String type = req.sourceType == null ? "" : req.sourceType.trim().toUpperCase(Locale.ROOT);
        if (!"CONTEST".equals(type) && !"VP".equals(type)) {
            throw new ObjectiveException(400, "复盘来源类型无效");
        }
        if (req.problemIds.size() > 30) {
            throw new ObjectiveException(400, "单次最多加入 30 道补题待办");
        }
        LocalDate due = parseDueDate(req.dueDate);
        String dueDateStr = due.toString();

        Map<String, Object> review = "CONTEST".equals(type)
                ? contestReview(req.sourceId)
                : vpReview(req.sourceId);
        String sourceTitle = String.valueOf(review.get("title"));
        List<Map<String, Object>> reviewItems = (List<Map<String, Object>>) review.get("items");
        Map<Long, Map<String, Object>> byPid = new LinkedHashMap<>();
        for (Map<String, Object> item : reviewItems) {
            byPid.put(num(item.get("pid")), item);
        }

        Set<Long> requested = new LinkedHashSet<>();
        for (Long pid : req.problemIds) {
            if (pid == null || !byPid.containsKey(pid)) {
                throw new ObjectiveException(400, "所选题目不属于当前复盘场次");
            }
            requested.add(pid);
        }

        long nowMs = now();
        int[] counts = new int[2];
        Runnable txWork = () -> {
            for (Long pid : requested) {
                Map<String, Object> item = byPid.get(pid);
                String importKey = upsolveImportKey(type, req.sourceId, pid);
                List<Map<String, Object>> existing = jdbc.queryForList(
                        "SELECT id, deleted_ms FROM learning_account_task WHERE uid=? AND import_key=?",
                        uid, importKey);
                if (!existing.isEmpty()) {
                    Map<String, Object> row = existing.get(0);
                    if (row.get("deleted_ms") == null) {
                        counts[1]++;
                        continue;
                    }
                    String taskId = String.valueOf(row.get("id"));
                    jdbc.update("UPDATE learning_account_task SET deleted_ms=NULL, assigned_ms=?, original_due_at=?, current_due_at=?, "
                                    + "revision=revision+1, updated_ms=? WHERE id=? AND uid=?",
                            nowMs, dueDateStr, dueDateStr, nowMs, taskId, uid);
                    counts[0]++;
                    continue;
                }
                boolean publicPractice = Boolean.TRUE.equals(item.get("publicPractice"));
                String taskId = UUID.randomUUID().toString().replace("-", "");
                String kind = publicPractice ? "PROBLEM" : "TODO";
                Long taskPid = publicPractice ? pid : null;
                String title = publicPractice
                        ? truncate(String.valueOf(item.get("title")), 255)
                        : truncate("[补题] " + sourceTitle + " " + item.get("displayId") + " - " + item.get("title"), 255);
                jdbc.update("INSERT INTO learning_account_task(id,uid,kind,problem_id,title,original_due_at,current_due_at,"
                                + "minutes,assigned_ms,import_key,revision,created_ms,updated_ms) "
                                + "VALUES(?,?,?,?,?,?,?,45,?,?,1,?,?)",
                        taskId, uid, kind, taskPid, title, dueDateStr, dueDateStr, nowMs, importKey, nowMs, nowMs);
                jdbc.update("INSERT INTO learning_task_event(task_id,kind,occurred_ms,recorded_ms) VALUES(?,'ASSIGNED',?,?)",
                        taskId, nowMs, nowMs);
                counts[0]++;
            }
        };
        if (transactions != null) {
            new TransactionTemplate(transactions).execute(status -> { txWork.run(); return null; });
        } else {
            txWork.run();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("addedCount", counts[0]);
        result.put("skippedCount", counts[1]);
        result.put("dueDate", dueDateStr);
        return result;
    }

    private Map<String, Object> buildReviewResponse(String sourceType, long sourceId, String title, long endedAtMs,
                                                    String uid, List<Map<String, Object>> problemRows,
                                                    Map<Long, int[]> inRunStats, Set<Long> upsolvedPids,
                                                    Long vpCid, Long vpTid) {
        List<Long> pids = new ArrayList<>();
        Map<Long, String> problemIdsByPid = new HashMap<>();
        for (Map<String, Object> row : problemRows) {
            long pid = num(row.get("pid"));
            pids.add(pid);
            problemIdsByPid.put(pid, String.valueOf(row.get("problem_id")));
        }

        Map<Long, List<String>> tagsByPid = loadProblemTags(pids, problemIdsByPid);
        List<Map<String, Object>> publicDocs = loadPublicKnowledgeDocs();
        Set<String> existingKeys = loadExistingTodoKeys(uid, sourceType, sourceId, pids);

        List<Map<String, Object>> items = new ArrayList<>();
        int solvedInRun = 0, upsolvedAfter = 0, unsolvedAttempted = 0, unsolvedUntouched = 0, highPenaltySolved = 0;

        for (Map<String, Object> row : problemRows) {
            long pid = num(row.get("pid"));
            int[] stat = inRunStats.getOrDefault(pid, new int[2]);
            boolean inSolved = stat[0] == 1;
            int wrong = stat[1];
            boolean upsolved = !inSolved && upsolvedPids.contains(pid);

            String category;
            if (inSolved) {
                solvedInRun++;
                if (wrong >= 2) {
                    category = "HIGH_PENALTY_SOLVED";
                    highPenaltySolved++;
                } else {
                    category = "SOLVED";
                }
            } else if (upsolved) {
                category = "UPSOLVED";
                upsolvedAfter++;
            } else if (wrong > 0) {
                category = "UNSOLVED_ATTEMPTED";
                unsolvedAttempted++;
            } else {
                category = "UNSOLVED_UNTOUCHED";
                unsolvedUntouched++;
            }

            boolean publicPractice = row.get("auth") != null && ((Number) row.get("auth")).intValue() == 1
                    && row.get("gid") == null && !asBool(row.get("is_group"));
            List<String> tags = tagsByPid.getOrDefault(pid, Collections.emptyList());
            List<Map<String, Object>> lectures = matchLectures(tags, publicDocs);
            Map<String, String> lesson = matchLesson(tags);

            String displayTitle = row.get("display_title") != null && !String.valueOf(row.get("display_title")).trim().isEmpty()
                    ? String.valueOf(row.get("display_title"))
                    : String.valueOf(row.get("title"));

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("pid", pid);
            item.put("displayId", String.valueOf(row.get("display_id")));
            item.put("problemId", String.valueOf(row.get("problem_id")));
            item.put("title", displayTitle);
            item.put("publicPractice", publicPractice);
            item.put("remote", asBool(row.get("is_remote")));
            item.put("category", category);
            item.put("inRunSolved", inSolved);
            item.put("inRunWrongAttempts", wrong);
            item.put("upsolved", upsolved);
            item.put("recommended", "UNSOLVED_ATTEMPTED".equals(category) || "HIGH_PENALTY_SOLVED".equals(category));
            item.put("alreadyInTodo", existingKeys.contains(upsolveImportKey(sourceType, sourceId, pid)));
            item.put("tags", tags);
            item.put("lectures", lectures);
            item.put("lesson", lesson);
            items.add(item);
        }

        items.sort(Comparator.comparingInt(item -> categoryOrder(String.valueOf(item.get("category")))));

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("total", problemRows.size());
        summary.put("solvedInRun", solvedInRun);
        summary.put("upsolvedAfter", upsolvedAfter);
        summary.put("unsolvedAttempted", unsolvedAttempted);
        summary.put("unsolvedUntouched", unsolvedUntouched);
        summary.put("highPenaltySolved", highPenaltySolved);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sourceType", sourceType);
        result.put("sourceId", sourceId);
        result.put("title", title);
        result.put("endedAt", endedAtMs);
        if (vpCid != null) result.put("contestId", vpCid);
        if (vpTid != null) result.put("trainingId", vpTid);
        result.put("summary", summary);
        result.put("items", items);
        return result;
    }

    private Set<Long> findUpsolvedPids(String uid, List<Long> pids, Timestamp endedAt, Long cid) {
        if (pids.isEmpty()) return Collections.emptySet();
        String placeholders = String.join(",", Collections.nCopies(pids.size(), "?"));
        List<Object> params = new ArrayList<>();
        params.add(uid);
        params.add(endedAt);
        params.addAll(pids);
        String scopeClause;
        if (cid != null) {
            scopeClause = " AND (cid=? OR (cid=0 AND gid IS NULL))";
            params.add(cid);
        } else {
            scopeClause = " AND cid=0";
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT DISTINCT pid FROM judge WHERE uid=? AND status=0 AND submit_time>=? AND pid IN (" + placeholders + ")" + scopeClause,
                params.toArray());
        Set<Long> result = new HashSet<>();
        for (Map<String, Object> row : rows) result.add(num(row.get("pid")));
        return result;
    }

    private Map<Long, List<String>> loadProblemTags(List<Long> pids, Map<Long, String> problemIdsByPid) {
        Map<Long, LinkedHashSet<String>> result = new HashMap<>();
        if (pids.isEmpty()) return Collections.emptyMap();
        String placeholders = String.join(",", Collections.nCopies(pids.size(), "?"));
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT pt.pid, t.name FROM problem_tag pt JOIN tag t ON t.id=pt.tid WHERE t.gid IS NULL AND pt.pid IN (" + placeholders + ")",
                pids.toArray());
        for (Map<String, Object> row : rows) {
            long pid = num(row.get("pid"));
            String name = row.get("name") == null ? "" : String.valueOf(row.get("name")).trim();
            if (!name.isEmpty()) result.computeIfAbsent(pid, k -> new LinkedHashSet<>()).add(name);
        }
        for (Map.Entry<Long, String> entry : problemIdsByPid.entrySet()) {
            if (!result.getOrDefault(entry.getKey(), new LinkedHashSet<>()).isEmpty()) continue;
            String display = entry.getValue();
            if (display != null && display.toUpperCase(Locale.ROOT).startsWith("CF-")) {
                String rest = display.substring(3);
                int idx = 0;
                while (idx < rest.length() && Character.isDigit(rest.charAt(idx))) idx++;
                if (idx > 0 && idx < rest.length()) {
                    String key = "cf:contest:" + rest.substring(0, idx) + ":" + rest.substring(idx).toUpperCase(Locale.ROOT);
                    try {
                        List<Map<String, Object>> remote = jdbc.queryForList(
                                "SELECT tags_json FROM remote_catalog_problem WHERE problem_key=? LIMIT 1", key);
                        if (!remote.isEmpty() && remote.get(0).get("tags_json") != null) {
                            JsonNode arr = json.readTree(String.valueOf(remote.get(0).get("tags_json")));
                            if (arr.isArray()) {
                                for (JsonNode node : arr) {
                                    String tag = node.asText("").trim();
                                    if (!tag.isEmpty()) result.computeIfAbsent(entry.getKey(), k -> new LinkedHashSet<>()).add(tag);
                                }
                            }
                        }
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        Map<Long, List<String>> out = new HashMap<>();
        for (Map.Entry<Long, LinkedHashSet<String>> e : result.entrySet()) out.put(e.getKey(), new ArrayList<>(e.getValue()));
        return out;
    }

    private List<Map<String, Object>> loadPublicKnowledgeDocs() {
        try {
            return jdbc.queryForList(
                    "SELECT d.id, v.version, v.title, CASE WHEN l.document_id IS NULL THEN 0 ELSE 1 END AS reviewedLecture "
                            + "FROM knowledge_document d "
                            + "JOIN knowledge_version v ON v.document_id=d.id AND v.version=d.published_version "
                            + "LEFT JOIN knowledge_lecture_source l ON l.document_id=v.document_id AND l.version=v.version "
                            + "WHERE d.state='ACTIVE' AND v.state='INDEXED' AND d.visibility='PUBLIC' "
                            + "ORDER BY reviewedLecture DESC, d.updated_at DESC LIMIT 200");
        } catch (DataAccessException ignored) {
            return Collections.emptyList();
        }
    }

    private Set<String> loadExistingTodoKeys(String uid, String sourceType, long sourceId, List<Long> pids) {
        if (pids.isEmpty()) return Collections.emptySet();
        List<String> keys = new ArrayList<>();
        for (Long pid : pids) keys.add(upsolveImportKey(sourceType, sourceId, pid));
        String placeholders = String.join(",", Collections.nCopies(keys.size(), "?"));
        List<Object> params = new ArrayList<>();
        params.add(uid);
        params.addAll(keys);
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT import_key FROM learning_account_task WHERE uid=? AND deleted_ms IS NULL AND import_key IN (" + placeholders + ")",
                    params.toArray());
            Set<String> existing = new HashSet<>();
            for (Map<String, Object> row : rows) existing.add(String.valueOf(row.get("import_key")));
            return existing;
        } catch (DataAccessException ignored) {
            return Collections.emptySet();
        }
    }

    private List<Map<String, Object>> matchLectures(List<String> tags, List<Map<String, Object>> publicDocs) {
        if (tags.isEmpty() || publicDocs.isEmpty()) return Collections.emptyList();
        Set<String> terms = new LinkedHashSet<>();
        for (String tag : tags) {
            terms.add(tag.toLowerCase(Locale.ROOT));
            AlgorithmCatalog.Topic topic = catalog == null ? null : catalog.topicForTag(tag);
            if (topic != null) {
                if (topic.getName() != null) terms.add(topic.getName().toLowerCase(Locale.ROOT));
                if (topic.getGroupName() != null) terms.add(topic.getGroupName().toLowerCase(Locale.ROOT));
            }
        }
        List<Map<String, Object>> matched = new ArrayList<>();
        for (Map<String, Object> doc : publicDocs) {
            String docTitle = doc.get("title") == null ? "" : String.valueOf(doc.get("title")).toLowerCase(Locale.ROOT);
            boolean hit = false;
            for (String term : terms) {
                if (term.length() >= 2 && docTitle.contains(term)) {
                    hit = true;
                    break;
                }
            }
            if (hit) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("documentId", String.valueOf(doc.get("id")));
                item.put("version", ((Number) doc.get("version")).intValue());
                item.put("title", String.valueOf(doc.get("title")));
                item.put("reviewedLecture", asBool(doc.get("reviewedLecture")));
                matched.add(item);
                if (matched.size() >= 3) break;
            }
        }
        return matched;
    }

    private Map<String, String> matchLesson(List<String> tags) {
        if (catalog == null || tags.isEmpty()) return null;
        for (String tag : tags) {
            AlgorithmCatalog.Topic topic = catalog.topicForTag(tag);
            if (topic == null) continue;
            String[] lesson = LESSON_BY_GROUP.get(topic.getCode());
            if (lesson == null && topic.getGroupCode() != null) {
                lesson = LESSON_BY_GROUP.get(topic.getGroupCode());
            }
            if (lesson != null) {
                Map<String, String> out = new LinkedHashMap<>();
                out.put("lessonId", lesson[0]);
                out.put("title", lesson[1]);
                return out;
            }
        }
        return null;
    }

    private boolean isMixedPaperContest(long cid) {
        try {
            Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM contest_paper WHERE contest_id=?", Integer.class, cid);
            return count != null && count > 0;
        } catch (DataAccessException ignored) {
            return false;
        }
    }

    private LocalDate parseDueDate(String raw) {
        LocalDate today = LocalDate.now(ZONE);
        if (raw == null || raw.trim().isEmpty()) return today.plusDays(7);
        try {
            LocalDate parsed = LocalDate.parse(raw.trim());
            if (parsed.isBefore(today)) throw new ObjectiveException(400, "计划完成日期不能早于今天");
            return parsed;
        } catch (DateTimeParseException e) {
            throw new ObjectiveException(400, "计划完成日期格式无效，应为 YYYY-MM-DD");
        }
    }

    static String upsolveImportKey(String sourceType, long sourceId, long pid) {
        try {
            String raw = "upsolve:" + sourceType + ":" + sourceId + ":pid:" + pid;
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : bytes) hex.append(String.format("%02x", b & 255));
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean isPenaltyWrongStatus(int status) {
        return status == Constants.Judge.STATUS_WRONG_ANSWER.getStatus()
                || status == Constants.Judge.STATUS_TIME_LIMIT_EXCEEDED.getStatus()
                || status == Constants.Judge.STATUS_MEMORY_LIMIT_EXCEEDED.getStatus()
                || status == Constants.Judge.STATUS_RUNTIME_ERROR.getStatus()
                || status == Constants.Judge.STATUS_PRESENTATION_ERROR.getStatus()
                || status == Constants.Judge.STATUS_PARTIAL_ACCEPTED.getStatus();
    }

    private static int categoryOrder(String category) {
        switch (category) {
            case "UNSOLVED_ATTEMPTED": return 0;
            case "HIGH_PENALTY_SOLVED": return 1;
            case "UNSOLVED_UNTOUCHED": return 2;
            case "UPSOLVED": return 3;
            default: return 4;
        }
    }

    private static String truncate(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max);
    }

    private static long num(Object v) {
        return ((Number) v).longValue();
    }

    private static boolean asBool(Object v) {
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number) return ((Number) v).intValue() != 0;
        return "true".equalsIgnoreCase(String.valueOf(v)) || "1".equals(String.valueOf(v));
    }
}
