package top.hcode.hoj.manager.oj.external;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.dao.training.TrainingProblemEntityService;
import top.hcode.hoj.manager.admin.training.AdminTrainingManager;
import top.hcode.hoj.pojo.dto.TrainingDTO;
import top.hcode.hoj.pojo.entity.training.Training;
import top.hcode.hoj.pojo.entity.training.TrainingCategory;
import top.hcode.hoj.pojo.entity.training.TrainingProblem;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.utils.ShiroUtils;
import top.hcode.hoj.utils.TrainingPlatform;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class RemoteContestImportManager {
    private static final String XCPCIO_TREE_URL = "https://api.github.com/repos/XCPCIO/Board-Data/git/trees/main?recursive=1";
    private static final Pattern XCPCIO_CONFIG = Pattern.compile("^data/([a-z0-9-]+/[a-z0-9-]+/[a-z0-9-]+(?:/[a-z0-9-]+)?)/config\\.json$");
    private static final long TREE_TTL_MS = 30 * 60_000L;
    private static final long DEFAULT_DURATION_SECONDS = 5 * 3600L;
    private static final Map<String, String> ALIASES = new LinkedHashMap<>();

    static {
        ALIASES.put("西安", "xian");
        ALIASES.put("成都", "chengdu");
        ALIASES.put("南京", "nanjing");
        ALIASES.put("上海", "shanghai");
        ALIASES.put("沈阳", "shenyang");
        ALIASES.put("武汉", "wuhan");
        ALIASES.put("哈尔滨", "harbin");
        ALIASES.put("昆明", "kunming");
        ALIASES.put("杭州", "hangzhou");
        ALIASES.put("重庆", "chongqing");
        ALIASES.put("南昌", "nanchang");
        ALIASES.put("济南", "jinan");
        ALIASES.put("桂林", "guilin");
        ALIASES.put("合肥", "hefei");
        ALIASES.put("深圳", "shenzhen");
        ALIASES.put("香港", "hongkong");
        ALIASES.put("澳门", "macau");
        ALIASES.put("江西", "jiangxi");
        ALIASES.put("郑州", "zhengzhou");
        ALIASES.put("威海", "weihai");
        ALIASES.put("青岛", "qingdao");
        ALIASES.put("EC", "ec-final");
        ALIASES.put("2026", "51st");
        ALIASES.put("2025", "50th");
        ALIASES.put("2024", "49th");
        ALIASES.put("2023", "48th");
        ALIASES.put("2022", "47th");
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final ContestGhostBoardManager ghostBoards;
    private final RemoteStatementManager statements;
    @Autowired(required = false)
    private CodeforcesTrainingImportManager cfRounds;
    @Autowired(required = false)
    private AdminTrainingManager trainings;
    @Autowired(required = false)
    private TrainingProblemEntityService trainingProblems;

    private volatile List<String> cachedXcpcioPaths = Collections.emptyList();
    private volatile long xcpcioExpiresAt;

    public RemoteContestImportManager(JdbcTemplate jdbc, PlatformTransactionManager transactionManager,
                                      ObjectMapper json, ContestGhostBoardManager ghostBoards,
                                      RemoteStatementManager statements) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
        this.json = json;
        this.ghostBoards = ghostBoards;
        this.statements = statements;
    }

    public Map<String, Object> search(String sourceRaw, String keyword) {
        String source = normalizeSource(sourceRaw);
        String kw = keyword == null ? "" : keyword.trim();
        List<Map<String, Object>> items;
        if ("XCPCIO".equals(source)) {
            items = searchXcpcio(kw);
        } else if ("ATCODER".equals(source)) {
            items = searchAtCoder(kw);
        } else if ("CODEFORCES".equals(source)) {
            items = searchCodeforces(kw);
        } else {
            items = searchQoj(kw);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("source", source);
        result.put("keyword", kw);
        result.put("items", items);
        result.put("total", items.size());
        return result;
    }

    private List<Map<String, Object>> searchXcpcio(String keyword) {
        List<String> all = loadXcpcioPaths();
        List<String> tokens = expandTokens(keyword);
        List<Map<String, Object>> matches = new ArrayList<>();
        for (String path : all) {
            String lower = path.toLowerCase(Locale.ROOT);
            boolean hit = tokens.isEmpty();
            if (!hit) {
                hit = true;
                for (String token : tokens) {
                    if (!lower.contains(token)) {
                        hit = false;
                        break;
                    }
                }
            }
            if (!hit) continue;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("source", "XCPCIO");
            item.put("contestKey", path);
            item.put("title", formatXcpcioTitle(path));
            item.put("hasGhostBoard", true);
            item.put("directFetchSupported", false);
            item.put("durationSeconds", DEFAULT_DURATION_SECONDS);
            matches.add(item);
            if (matches.size() >= 40) break;
        }
        return matches;
    }

    private List<String> expandTokens(String keyword) {
        if (keyword == null || keyword.trim().isEmpty()) return Collections.emptyList();
        String expanded = keyword;
        for (Map.Entry<String, String> entry : ALIASES.entrySet()) {
            expanded = expanded.replace(entry.getKey(), " " + entry.getValue() + " ");
        }
        String[] parts = expanded.toLowerCase(Locale.ROOT).split("[\\s,/]+");
        List<String> tokens = new ArrayList<>();
        for (String part : parts) {
            if (part.isEmpty()) continue;
            if (part.equals("区域赛") || part.equals("正式赛") || part.equals("站") || part.equals("年")) continue;
            if (part.equals("icpc") || part.equals("ccpc") || part.equals("provincial") || part.matches("[a-z0-9-]+")) {
                tokens.add(part);
            }
        }
        return tokens;
    }

    private synchronized List<String> loadXcpcioPaths() {
        long now = System.currentTimeMillis();
        if (!cachedXcpcioPaths.isEmpty() && now < xcpcioExpiresAt) {
            return cachedXcpcioPaths;
        }
        RequestConfig cfg = RequestConfig.custom()
                .setConnectTimeout(10_000)
                .setSocketTimeout(20_000)
                .build();
        try (CloseableHttpClient client = HttpClients.custom()
                .setDefaultRequestConfig(cfg)
                .setUserAgent("CDUTETC-OJ/1.0")
                .build();
             CloseableHttpResponse response = client.execute(new HttpGet(XCPCIO_TREE_URL))) {
            int code = response.getStatusLine().getStatusCode();
            if (code != 200 || response.getEntity() == null) {
                if (!cachedXcpcioPaths.isEmpty()) return cachedXcpcioPaths;
                throw new ObjectiveException(502, "暂时无法读取 XCPCIO 比赛索引（HTTP " + code + "）");
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = response.getEntity().getContent()) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (out.size() + n > 16 * 1024 * 1024) break;
                    out.write(buf, 0, n);
                }
            }
            JsonNode tree = json.readTree(new String(out.toByteArray(), StandardCharsets.UTF_8)).path("tree");
            List<String> paths = new ArrayList<>();
            if (tree.isArray()) {
                for (JsonNode entry : tree) {
                    Matcher m = XCPCIO_CONFIG.matcher(entry.path("path").asText(""));
                    if (m.matches()) {
                        paths.add(m.group(1));
                    }
                }
            }
            paths.sort(Comparator.reverseOrder());
            cachedXcpcioPaths = paths;
            xcpcioExpiresAt = now + TREE_TTL_MS;
            return paths;
        } catch (ObjectiveException e) {
            throw e;
        } catch (Exception e) {
            if (!cachedXcpcioPaths.isEmpty()) return cachedXcpcioPaths;
            throw new ObjectiveException(502, "读取 XCPCIO 索引失败：" + e.getMessage());
        }
    }

    private List<Map<String, Object>> searchAtCoder(String keyword) {
        String like = "%" + keyword.toLowerCase(Locale.ROOT) + "%";
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT contest_id, COUNT(*) AS cnt FROM external_atcoder_problem "
                        + "WHERE available=1 AND LOWER(contest_id) LIKE ? "
                        + "GROUP BY contest_id ORDER BY contest_id DESC LIMIT 30",
                like);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            String cid = (String) row.get("contest_id");
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("source", "ATCODER");
            item.put("contestKey", cid);
            item.put("title", "AtCoder " + cid.toUpperCase(Locale.ROOT));
            item.put("problemCount", ((Number) row.get("cnt")).intValue());
            item.put("hasGhostBoard", false);
            item.put("directFetchSupported", true);
            item.put("durationSeconds", 100 * 60L);
            items.add(item);
        }
        return items;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> searchCodeforces(String keyword) {
        if (cfRounds == null) return Collections.emptyList();
        Map<String, Object> data = cfRounds.contests();
        List<CodeforcesTrainingImportManager.Round> rounds =
                (List<CodeforcesTrainingImportManager.Round>) data.get("contests");
        String lower = keyword.toLowerCase(Locale.ROOT);
        List<Map<String, Object>> items = new ArrayList<>();
        for (CodeforcesTrainingImportManager.Round round : rounds) {
            String idStr = String.valueOf(round.getId());
            if (!lower.isEmpty() && !idStr.contains(lower) && !round.getName().toLowerCase(Locale.ROOT).contains(lower)) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("source", "CODEFORCES");
            item.put("contestKey", idStr);
            item.put("title", round.getName());
            item.put("hasGhostBoard", false);
            item.put("directFetchSupported", false);
            item.put("durationSeconds", round.getDurationSeconds());
            items.add(item);
            if (items.size() >= 30) break;
        }
        return items;
    }

    private List<Map<String, Object>> searchQoj(String keyword) {
        String like = "%" + keyword + "%";
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT contest_id, COUNT(*) AS cnt FROM remote_qoj_problem "
                        + "WHERE available=1 AND contest_id IS NOT NULL AND CAST(contest_id AS CHAR) LIKE ? "
                        + "GROUP BY contest_id ORDER BY contest_id DESC LIMIT 30",
                like);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            int count = ((Number) row.get("cnt")).intValue();
            String key = String.valueOf(row.get("contest_id"));
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("source", "QOJ");
            item.put("contestKey", key);
            item.put("title", "QOJ Contest #" + key);
            item.put("problemCount", count);
            item.put("hasGhostBoard", false);
            item.put("directFetchSupported", false);
            item.put("durationSeconds", DEFAULT_DURATION_SECONDS);
            items.add(item);
        }
        return items;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> preview(Map<String, Object> req) {
        String source = normalizeSource(str(req, "source"));
        String contestKey = str(req, "contestKey");
        if (contestKey.isEmpty()) throw new ObjectiveException(400, "请输入或选择比赛标识");
        List<String> qojProblems = req.get("qojProblems") instanceof List
                ? (List<String>) req.get("qojProblems") : Collections.emptyList();

        String title;
        long durationSeconds = DEFAULT_DURATION_SECONDS;
        boolean hasGhost = false;
        boolean directFetch = false;
        List<Map<String, Object>> problems = new ArrayList<>();

        if ("XCPCIO".equals(source)) {
            String path = ContestGhostBoardManager.normalizeXcpcioPath(contestKey);
            contestKey = path;
            JsonNode cfg = ghostBoards.fetchXcpcioConfig(path);
            title = ContestGhostBoardManager.parseLocalizedText(cfg.path("contest_name"));
            if (title.isEmpty()) title = formatXcpcioTitle(path);
            durationSeconds = ContestGhostBoardManager.extractDurationSeconds(cfg);
            hasGhost = true;
            Map<String, String> labels = ContestGhostBoardManager.extractProblemLabels(cfg);
            int idx = 0;
            for (String label : new LinkedHashSet<>(labels.values())) {
                Map<String, Object> p = new LinkedHashMap<>();
                p.put("displayId", label);
                p.put("problemId", buildXcpcioProblemId(path, label));
                p.put("title", label + " (待挂载/补全题面)");
                p.put("localExists", localProblemId(buildXcpcioProblemId(path, label)) != null);
                problems.add(p);
                idx++;
            }
            if (idx == 0) {
                throw new ObjectiveException(502, "XCPCIO 配置中未解析到题目列表");
            }
        } else if ("ATCODER".equals(source)) {
            directFetch = true;
            title = "AtCoder " + contestKey.toUpperCase(Locale.ROOT);
            durationSeconds = 100 * 60L;
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT problem_key, task_id, problem_index, title FROM external_atcoder_problem "
                            + "WHERE contest_id=? AND available=1 ORDER BY problem_index, task_id",
                    contestKey);
            if (rows.isEmpty()) throw new ObjectiveException(404, "未在 AtCoder 目录中找到比赛：" + contestKey);
            for (int i = 0; i < rows.size(); i++) {
                Map<String, Object> row = rows.get(i);
                String taskId = (String) row.get("task_id");
                String display = row.get("problem_index") != null && !String.valueOf(row.get("problem_index")).trim().isEmpty()
                        ? String.valueOf(row.get("problem_index")).trim()
                        : ContestGhostBoardManager.defaultLabel(i);
                String pidStr = "AC-" + taskId;
                Map<String, Object> p = new LinkedHashMap<>();
                p.put("displayId", display);
                p.put("problemId", pidStr);
                p.put("problemKey", row.get("problem_key"));
                p.put("title", row.get("title"));
                p.put("localExists", localProblemId(pidStr) != null);
                problems.add(p);
            }
        } else if ("CODEFORCES".equals(source)) {
            if (!contestKey.matches("[1-9][0-9]{0,8}")) throw new ObjectiveException(400, "CF 比赛 ID 无效");
            title = "Codeforces Round " + contestKey;
            durationSeconds = cfRounds != null ? cfRounds.virtualDurationSeconds(Integer.parseInt(contestKey)) : 7200L;
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT problem_key, problem_index, title FROM remote_catalog_problem "
                            + "WHERE contest_id=? AND available=1 ORDER BY problem_index",
                    Integer.parseInt(contestKey));
            for (Map<String, Object> row : rows) {
                String index = (String) row.get("problem_index");
                String pidStr = "CF-" + contestKey + index;
                Map<String, Object> p = new LinkedHashMap<>();
                p.put("displayId", index);
                p.put("problemId", pidStr);
                p.put("problemKey", row.get("problem_key"));
                p.put("title", row.get("title"));
                p.put("localExists", localProblemId(pidStr) != null);
                problems.add(p);
            }
            if (problems.isEmpty()) throw new ObjectiveException(404, "本地 CF 目录中暂无该场题目，请先更新目录");
        } else {
            title = "QOJ Contest #" + contestKey;
            if (!qojProblems.isEmpty()) {
                for (int i = 0; i < qojProblems.size(); i++) {
                    QojStatementClient.ParsedRef ref = QojStatementClient.parseKeyFromInput(qojProblems.get(i));
                    Map<String, Object> p = new LinkedHashMap<>();
                    p.put("displayId", ContestGhostBoardManager.defaultLabel(i));
                    p.put("problemId", ref.displayId);
                    p.put("problemKey", ref.problemKey);
                    p.put("title", ref.displayId);
                    p.put("sourceUrl", ref.sourceUrl);
                    p.put("localExists", localProblemId(ref.displayId) != null);
                    problems.add(p);
                }
            } else {
                long qcid = Long.parseLong(contestKey);
                List<Map<String, Object>> rows = jdbc.queryForList(
                        "SELECT problem_key, qoj_problem_id, title, source_url FROM remote_qoj_problem "
                                + "WHERE contest_id=? AND available=1 ORDER BY qoj_problem_id",
                        qcid);
                for (int i = 0; i < rows.size(); i++) {
                    Map<String, Object> row = rows.get(i);
                    String pidStr = "QOJ-" + qcid + "-" + row.get("qoj_problem_id");
                    Map<String, Object> p = new LinkedHashMap<>();
                    p.put("displayId", ContestGhostBoardManager.defaultLabel(i));
                    p.put("problemId", pidStr);
                    p.put("problemKey", row.get("problem_key"));
                    p.put("title", row.get("title"));
                    p.put("sourceUrl", row.get("source_url"));
                    p.put("localExists", localProblemId(pidStr) != null);
                    problems.add(p);
                }
            }
            if (problems.isEmpty()) throw new ObjectiveException(400, "请先提供至少一道 QOJ 题目编号或链接");
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("source", source);
        out.put("contestKey", contestKey);
        out.put("title", title);
        out.put("durationSeconds", durationSeconds);
        out.put("hasGhostBoard", hasGhost);
        out.put("directFetchSupported", directFetch);
        out.put("problemCount", problems.size());
        out.put("problems", problems);
        return out;
    }

    public Map<String, Object> importContestOrTraining(Map<String, Object> req) {
        AccountProfile profile = ShiroUtils.getProfile();
        String uid = profile == null ? "root" : profile.getUid();
        String author = profile == null ? "root" : profile.getUsername();
        return importContestOrTraining(req, uid, author);
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> importContestOrTraining(Map<String, Object> req, String operatorUid, String operatorUsername) {
        String targetType = str(req, "targetType").toUpperCase(Locale.ROOT);
        if (!"CONTEST".equals(targetType) && !"TRAINING".equals(targetType)) {
            targetType = "CONTEST";
        }
        String source = normalizeSource(str(req, "source"));
        String contestKey = str(req, "contestKey");
        boolean includeGhost = req.get("includeGhostBoard") == null
                || Boolean.TRUE.equals(req.get("includeGhostBoard"));

        Map<String, Object> preview = preview(req);
        String resolvedKey = (String) preview.get("contestKey");
        String title = str(req, "title");
        if (title.isEmpty()) title = (String) preview.get("title");
        long defaultDuration = ((Number) preview.get("durationSeconds")).longValue();
        List<Map<String, Object>> plannedProblems = (List<Map<String, Object>>) preview.get("problems");

        String uid = (operatorUid == null || operatorUid.trim().isEmpty()) ? "root" : operatorUid;
        String author = (operatorUsername == null || operatorUsername.trim().isEmpty()) ? "root" : operatorUsername;

        JsonNode[] xcpcioBundle = null;
        if ("XCPCIO".equals(source) && "CONTEST".equals(targetType) && includeGhost) {
            xcpcioBundle = ghostBoards.fetchXcpcio(resolvedKey);
        }

        Timestamp now = new Timestamp(System.currentTimeMillis());
        List<Long> localPids = new ArrayList<>();
        List<String> problemIds = new ArrayList<>();
        List<String> displayIds = new ArrayList<>();
        List<String> titles = new ArrayList<>();
        List<String> queueFetchKeys = new ArrayList<>();

        transactions.execute(status -> {
            for (Map<String, Object> p : plannedProblems) {
                String problemIdStr = (String) p.get("problemId");
                String displayId = (String) p.get("displayId");
                String pTitle = (String) p.get("title");
                String pKey = (String) p.get("problemKey");
                String sourceUrl = p.get("sourceUrl") instanceof String ? (String) p.get("sourceUrl") : defaultSourceUrl(source, resolvedKey, problemIdStr);
                Long pid = ensureProblem(source, problemIdStr, pTitle, author, sourceUrl, now);
                localPids.add(pid);
                problemIds.add(problemIdStr);
                displayIds.add(displayId);
                titles.add(pTitle);
                if ("ATCODER".equals(source) && pKey != null && !Boolean.TRUE.equals(p.get("localExists"))) {
                    queueFetchKeys.add(pKey);
                }
            }
            return null;
        });

        for (String key : queueFetchKeys) {
            try {
                statements.request(key);
            } catch (RuntimeException ignored) {
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("source", source);
        result.put("contestKey", resolvedKey);
        result.put("targetType", targetType);
        result.put("title", title);
        result.put("problemCount", localPids.size());

        if ("CONTEST".equals(targetType)) {
            Timestamp start = parseTimestamp(str(req, "startTime"));
            Timestamp end = parseTimestamp(str(req, "endTime"));
            if (start == null) {
                start = new Timestamp(System.currentTimeMillis() + 10 * 60_000L);
            }
            if (end == null || !end.after(start)) {
                end = new Timestamp(start.getTime() + defaultDuration * 1000L);
            }
            long durationSec = (end.getTime() - start.getTime()) / 1000L;
            int contestStatus = now.before(start) ? -1 : (now.after(end) ? 1 : 0);
            int auth = parseInt(req.get("auth"), 0);
            String pwd = str(req, "pwd");
            String desc = "导入来源：" + source + " (" + resolvedKey + ")。题面可通过 CDUTETC Kit 或远程题目页补全。";
            String finalTitle = title;
            Timestamp finalStart = start;
            Timestamp finalEnd = end;
            Long cid = transactions.execute(status -> {
                GeneratedKeyHolder holder = new GeneratedKeyHolder();
                jdbc.update(conn -> {
                    PreparedStatement ps = conn.prepareStatement(
                            "INSERT INTO contest(uid,author,title,type,description,source,auth,pwd,start_time,end_time,"
                                    + "duration,seal_rank,auto_real_rank,status,visible,open_print,open_account_limit,"
                                    + "rank_show_name,open_rank,is_group,award_type,allow_end_submit,upsolve_days,gmt_create,gmt_modified) "
                                    + "VALUES(?,?,?,0,?,0,?,?,?,?,?,0,1,?,1,0,0,'realname',1,0,0,1,7,?,?)",
                            Statement.RETURN_GENERATED_KEYS);
                    ps.setString(1, uid);
                    ps.setString(2, author);
                    ps.setString(3, finalTitle);
                    ps.setString(4, desc);
                    ps.setInt(5, auth);
                    ps.setString(6, pwd.isEmpty() ? null : pwd);
                    ps.setTimestamp(7, finalStart);
                    ps.setTimestamp(8, finalEnd);
                    ps.setLong(9, durationSec);
                    ps.setInt(10, contestStatus);
                    ps.setTimestamp(11, now);
                    ps.setTimestamp(12, now);
                    return ps;
                }, holder);
                long newCid = holder.getKey().longValue();
                for (int i = 0; i < localPids.size(); i++) {
                    jdbc.update(
                            "INSERT INTO contest_problem(display_id,cid,pid,display_title,gmt_create,gmt_modified) VALUES(?,?,?,?,?,?)",
                            displayIds.get(i), newCid, localPids.get(i), titles.get(i), now, now);
                }
                return newCid;
            });
            result.put("contestId", cid);
            result.put("startTime", start.getTime());
            result.put("endTime", end.getTime());
            result.put("durationSeconds", durationSec);
            if (xcpcioBundle != null) {
                Map<String, Object> ghost = ghostBoards.importXcpcioBoard(cid, xcpcioBundle[0], xcpcioBundle[1], xcpcioBundle[2]);
                result.put("ghostTeamCount", ghost.get("teamCount"));
                result.put("ghostSubmissionCount", ghost.get("submissionCount"));
            }
        } else {
            if (trainings == null || trainingProblems == null) {
                throw new ObjectiveException(500, "训练服务未就绪");
            }
            String platformName = "ATCODER".equals(source) ? TrainingPlatform.ATCODER.name()
                    : "CODEFORCES".equals(source) ? TrainingPlatform.CODEFORCES.name()
                    : TrainingPlatform.QOJ.name();
            String catName = "ATCODER".equals(source) ? "AtCoder 比赛"
                    : "CODEFORCES".equals(source) ? "Codeforces 比赛"
                    : "QOJ 比赛";
            TrainingCategory category = new TrainingCategory().setName(catName);
            List<Map<String, Object>> catRows = jdbc.queryForList(
                    "SELECT id FROM training_category WHERE name=? AND gid IS NULL LIMIT 1", catName);
            if (!catRows.isEmpty()) {
                category.setId(ExternalAccountManager.number(catRows.get(0).get("id")));
            }
            Training training = new Training()
                    .setTitle(title)
                    .setDescription("导入来源：" + source + " (" + resolvedKey + ")")
                    .setAuthor(author)
                    .setAuth("Public")
                    .setStatus(true)
                    .setSourcePlatform(platformName)
                    .setRank(0);
            try {
                trainings.addTraining(new TrainingDTO().setTraining(training).setTrainingCategory(category));
            } catch (StatusFailException e) {
                throw new ObjectiveException(400, e.getMessage());
            }
            Long tid = jdbc.queryForObject(
                    "SELECT id FROM training WHERE title=? ORDER BY id DESC LIMIT 1", Long.class, title);
            List<TrainingProblem> links = new ArrayList<>();
            for (int i = 0; i < localPids.size(); i++) {
                links.add(new TrainingProblem().setTid(tid).setPid(localPids.get(i)).setDisplayId(problemIds.get(i)));
            }
            if (!links.isEmpty()) {
                trainingProblems.saveBatch(links);
            }
            result.put("trainingId", tid);
            result.put("queuedFetchCount", queueFetchKeys.size());
        }
        return result;
    }

    private Long ensureProblem(String source, String problemIdStr, String title, String author, String sourceUrl, Timestamp now) {
        Long existing = localProblemId(problemIdStr);
        if (existing != null) return existing;
        String safeTitle = (title == null || title.trim().isEmpty()) ? problemIdStr : title.trim();
        if (safeTitle.length() > 255) safeTitle = safeTitle.substring(0, 255);
        String desc = "<p>本题来自 " + source + "：<a href=\"" + sourceUrl + "\" target=\"_blank\" rel=\"noopener noreferrer\">"
                + sourceUrl + "</a>。可通过后台「远程题目」直连抓取、CDUTETC Kit 采集或粘贴 HTML 补全题面与译文。</p>";
        String sourceHtml = "<a href=\"" + sourceUrl + "\" target=\"_blank\" rel=\"noopener noreferrer\">" + source + "</a>";
        GeneratedKeyHolder holder = new GeneratedKeyHolder();
        String finalTitle = safeTitle;
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO problem(problem_id,title,author,type,judge_mode,judge_case_mode,auth,is_remote,is_group,"
                            + "open_case_result,is_remove_end_blank,difficulty,time_limit,memory_limit,description,source,gmt_create,gmt_modified) "
                            + "VALUES(?,?,?,0,'default','default',1,1,0,1,0,1,1000,256,?,?,?,?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, problemIdStr);
            ps.setString(2, finalTitle);
            ps.setString(3, author);
            ps.setString(4, desc);
            ps.setString(5, sourceHtml);
            ps.setTimestamp(6, now);
            ps.setTimestamp(7, now);
            return ps;
        }, holder);
        return holder.getKey().longValue();
    }

    private Long localProblemId(String problemId) {
        List<Long> ids = jdbc.queryForList("SELECT id FROM problem WHERE problem_id=? LIMIT 1", Long.class, problemId);
        return ids.isEmpty() ? null : ids.get(0);
    }

    static String buildXcpcioProblemId(String path, String label) {
        String slug = path.replaceAll("[^a-zA-Z0-9]+", "-").toUpperCase(Locale.ROOT);
        if (slug.length() > 40) slug = slug.substring(slug.length() - 40);
        return "XCPC-" + slug + "-" + label.toUpperCase(Locale.ROOT);
    }

    static String formatXcpcioTitle(String path) {
        String[] parts = path.split("/");
        return String.join(" ", parts).toUpperCase(Locale.ROOT);
    }

    private static String defaultSourceUrl(String source, String contestKey, String problemIdStr) {
        if ("ATCODER".equals(source)) {
            return "https://atcoder.jp/contests/" + contestKey + "/tasks/" + problemIdStr.substring(3);
        }
        if ("CODEFORCES".equals(source)) {
            return "https://codeforces.com/contest/" + contestKey;
        }
        if ("QOJ".equals(source)) {
            return "https://qoj.ac/contest/" + contestKey;
        }
        return "https://board.xcpcio.com/" + contestKey;
    }

    private static String normalizeSource(String source) {
        String upper = source == null ? "" : source.trim().toUpperCase(Locale.ROOT);
        if (!Arrays.asList("XCPCIO", "ATCODER", "CODEFORCES", "QOJ").contains(upper)) {
            throw new ObjectiveException(400, "请选择支持的来源：XCPCIO / ATCODER / CODEFORCES / QOJ");
        }
        return upper;
    }

    private static String str(Map<String, Object> map, String key) {
        Object v = map == null ? null : map.get(key);
        return v == null ? "" : String.valueOf(v).trim();
    }

    private static int parseInt(Object v, int fallback) {
        if (v instanceof Number) return ((Number) v).intValue();
        try { return v == null ? fallback : Integer.parseInt(String.valueOf(v).trim()); }
        catch (NumberFormatException e) { return fallback; }
    }

    private static Timestamp parseTimestamp(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        String text = raw.trim();
        try {
            if (text.matches("\\d{10,13}")) {
                long v = Long.parseLong(text);
                return new Timestamp(v < 10_000_000_000L ? v * 1000L : v);
            }
            if (text.endsWith("Z") || text.contains("+")) {
                return Timestamp.from(Instant.parse(text));
            }
            LocalDateTime ldt = LocalDateTime.parse(text.replace(' ', 'T'), DateTimeFormatter.ISO_LOCAL_DATE_TIME);
            return Timestamp.from(ldt.atZone(ZoneId.of("Asia/Shanghai")).toInstant());
        } catch (Exception e) {
            throw new ObjectiveException(400, "时间格式无效，请使用 ISO 时间或时间戳：" + text);
        }
    }
}
