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
import top.hcode.hoj.pojo.vo.ACMContestRankVO;
import top.hcode.hoj.utils.Constants;
import top.hcode.hoj.utils.RedisUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.*;
import java.util.regex.Pattern;

@Component
public class ContestGhostBoardManager {
    private static final String XCPCIO_RAW_BASE = "https://raw.githubusercontent.com/XCPCIO/Board-Data/main/data/";
    private static final Pattern SAFE_PATH = Pattern.compile("[a-z0-9-]+/[a-z0-9-]+/[a-z0-9-]+(?:/[a-z0-9-]+)?");
    private static final int MAX_JSON_BYTES = 32 * 1024 * 1024;
    private static final long DEFAULT_DURATION_SECONDS = 5 * 3600L;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    @Autowired(required = false)
    private RedisUtils redis;

    public ContestGhostBoardManager(JdbcTemplate jdbc, PlatformTransactionManager transactionManager, ObjectMapper json) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
        this.json = json;
    }

    public static String normalizeXcpcioPath(String path) {
        String clean = path == null ? "" : path.trim().replaceAll("^/+|/+$", "");
        if (clean.startsWith("data/")) {
            clean = clean.substring(5);
        }
        if (!SAFE_PATH.matcher(clean).matches()) {
            throw new ObjectiveException(400, "XCPCIO 比赛路径格式无效，例如 icpc/50th/xian");
        }
        return clean;
    }

    public static String parseLocalizedText(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) return "";
        if (node.isTextual()) return node.asText("").trim();
        if (node.isObject()) {
            JsonNode texts = node.path("texts");
            if (texts.isObject()) {
                String zh = texts.path("zh-CN").asText("").trim();
                if (!zh.isEmpty()) return zh;
                String en = texts.path("en").asText("").trim();
                if (!en.isEmpty()) return en;
                Iterator<JsonNode> values = texts.elements();
                while (values.hasNext()) {
                    String candidate = values.next().asText("").trim();
                    if (!candidate.isEmpty()) return candidate;
                }
            }
            String zh = node.path("zh-CN").asText("").trim();
            if (!zh.isEmpty()) return zh;
            String en = node.path("en").asText("").trim();
            if (!en.isEmpty()) return en;
        }
        return "";
    }

    public JsonNode[] fetchXcpcio(String contestPath) {
        String clean = normalizeXcpcioPath(contestPath);
        RequestConfig config = RequestConfig.custom()
                .setConnectTimeout(10_000)
                .setSocketTimeout(60_000)
                .setConnectionRequestTimeout(10_000)
                .build();
        try (CloseableHttpClient client = HttpClients.custom()
                .setDefaultRequestConfig(config)
                .setUserAgent("CDUTETC-OJ/1.0")
                .build()) {
            JsonNode cfg = fetchJson(client, XCPCIO_RAW_BASE + clean + "/config.json");
            JsonNode teams = fetchJson(client, XCPCIO_RAW_BASE + clean + "/team.json");
            JsonNode runs = fetchJson(client, XCPCIO_RAW_BASE + clean + "/run.json");
            return new JsonNode[]{cfg, teams, runs};
        } catch (ObjectiveException e) {
            throw e;
        } catch (Exception e) {
            throw new ObjectiveException(502, "拉取 XCPCIO 榜单数据失败：" + e.getMessage());
        }
    }

    public JsonNode fetchXcpcioConfig(String contestPath) {
        String clean = normalizeXcpcioPath(contestPath);
        RequestConfig config = RequestConfig.custom()
                .setConnectTimeout(10_000)
                .setSocketTimeout(20_000)
                .build();
        try (CloseableHttpClient client = HttpClients.custom()
                .setDefaultRequestConfig(config)
                .setUserAgent("CDUTETC-OJ/1.0")
                .build()) {
            return fetchJson(client, XCPCIO_RAW_BASE + clean + "/config.json");
        } catch (ObjectiveException e) {
            throw e;
        } catch (Exception e) {
            throw new ObjectiveException(502, "拉取 XCPCIO 比赛配置失败：" + e.getMessage());
        }
    }

    private JsonNode fetchJson(CloseableHttpClient client, String url) throws IOException {
        HttpGet get = new HttpGet(url);
        try (CloseableHttpResponse response = client.execute(get)) {
            int code = response.getStatusLine().getStatusCode();
            if (code != 200 || response.getEntity() == null) {
                throw new ObjectiveException(502, "远程榜单文件不可用（HTTP " + code + "）：" + url);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = response.getEntity().getContent()) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (out.size() + n > MAX_JSON_BYTES) {
                        throw new ObjectiveException(502, "远程榜单文件超过 32MB 上限");
                    }
                    out.write(buf, 0, n);
                }
            }
            return json.readTree(new String(out.toByteArray(), StandardCharsets.UTF_8));
        }
    }

    public Map<String, Object> importFromXcpcioPath(long cid, String contestPath) {
        JsonNode[] bundle = fetchXcpcio(contestPath);
        return importXcpcioBoard(cid, bundle[0], bundle[1], bundle[2]);
    }

    public Map<String, Object> importXcpcioBoard(long cid, JsonNode config, JsonNode teams, JsonNode runs) {
        if (config == null || teams == null || runs == null || !runs.isArray()) {
            throw new ObjectiveException(400, "XCPCIO 榜单数据不完整（需要 config / team / run）");
        }
        Map<String, String> problemLabels = extractProblemLabels(config);
        long durationSeconds = extractDurationSeconds(config);
        Map<String, Long> teamKeyToId = new LinkedHashMap<>();

        Map<String, Object> result = transactions.execute(status -> {
            jdbc.update("DELETE FROM contest_ghost_submission WHERE cid=?", cid);
            jdbc.update("DELETE FROM contest_ghost_team WHERE cid=?", cid);
            int teamCount = 0;
            if (teams.isArray()) {
                for (JsonNode team : teams) {
                    String teamKey = team.path("id").asText("").trim();
                    if (teamKey.isEmpty()) continue;
                    long id = insertTeam(cid, teamKey, team);
                    teamKeyToId.put(teamKey, id);
                    teamCount++;
                }
            } else if (teams.isObject()) {
                Iterator<Map.Entry<String, JsonNode>> fields = teams.fields();
                while (fields.hasNext()) {
                    Map.Entry<String, JsonNode> entry = fields.next();
                    String teamKey = entry.getKey().trim();
                    if (teamKey.isEmpty()) continue;
                    long id = insertTeam(cid, teamKey, entry.getValue());
                    teamKeyToId.put(teamKey, id);
                    teamCount++;
                }
            }

            List<Object[]> subBatch = new ArrayList<>(512);
            int subCount = 0;
            for (JsonNode run : runs) {
                String teamKey = run.path("team_id").asText("").trim();
                Long teamId = teamKeyToId.get(teamKey);
                if (teamId == null) continue;
                String rawProblem = run.path("problem_id").asText("").trim();
                String label = problemLabels.getOrDefault(rawProblem, rawProblem);
                if (label.isEmpty() || label.length() > 32) continue;
                Integer normalizedStatus = normalizeRunStatus(run.path("status").asText(""));
                if (normalizedStatus == null) continue;
                long rawTime = run.path("timestamp").asLong(-1);
                if (rawTime < 0) continue;
                long seconds = rawTime > durationSeconds * 2 ? rawTime / 1000L : rawTime;
                if (seconds > durationSeconds) continue;
                subBatch.add(new Object[]{cid, teamId, label, normalizedStatus, seconds});
                subCount++;
                if (subBatch.size() >= 500) {
                    batchInsertSubmissions(subBatch);
                    subBatch.clear();
                }
            }
            if (!subBatch.isEmpty()) {
                batchInsertSubmissions(subBatch);
            }
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("cid", cid);
            summary.put("teamCount", teamCount);
            summary.put("submissionCount", subCount);
            return summary;
        });

        invalidateCache(cid);
        return result;
    }

    private long insertTeam(long cid, String teamKey, JsonNode team) {
        String name = parseLocalizedText(team.path("name"));
        if (name.isEmpty()) name = teamKey;
        if (name.length() > 255) name = name.substring(0, 255);
        String school = parseLocalizedText(team.path("organization"));
        if (school.length() > 255) school = school.substring(0, 255);
        boolean unofficial = isUnofficialTeam(team);
        String medal = team.path("medal").isTextual() ? team.path("medal").asText("").trim() : null;
        if (medal != null && medal.length() > 32) medal = medal.substring(0, 32);
        String finalName = name;
        String finalSchool = school.isEmpty() ? null : school;
        String finalMedal = (medal == null || medal.isEmpty()) ? null : medal;
        GeneratedKeyHolder holder = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO contest_ghost_team(cid,team_key,team_name,school,is_unofficial,medal) VALUES(?,?,?,?,?,?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, cid);
            ps.setString(2, teamKey.length() > 128 ? teamKey.substring(0, 128) : teamKey);
            ps.setString(3, finalName);
            ps.setString(4, finalSchool);
            ps.setInt(5, unofficial ? 1 : 0);
            ps.setString(6, finalMedal);
            return ps;
        }, holder);
        return holder.getKey().longValue();
    }

    private void batchInsertSubmissions(List<Object[]> batch) {
        jdbc.batchUpdate(
                "INSERT INTO contest_ghost_submission(cid,team_id,display_id,status,submit_seconds) VALUES(?,?,?,?,?)",
                batch);
    }

    public static Map<String, String> extractProblemLabels(JsonNode config) {
        Map<String, String> labels = new LinkedHashMap<>();
        JsonNode problems = config.path("problems");
        if (problems.isArray()) {
            for (int i = 0; i < problems.size(); i++) {
                JsonNode p = problems.get(i);
                String id = p.path("id").asText(String.valueOf(i)).trim();
                String label = p.path("label").asText("").trim();
                if (label.isEmpty()) label = defaultLabel(i);
                labels.put(id, label);
                labels.putIfAbsent(String.valueOf(i), label);
            }
        } else {
            JsonNode problemIds = config.path("problem_id");
            if (problemIds.isArray()) {
                for (int i = 0; i < problemIds.size(); i++) {
                    String label = problemIds.get(i).asText("").trim();
                    if (label.isEmpty()) label = defaultLabel(i);
                    labels.put(String.valueOf(i), label);
                }
            }
        }
        return labels;
    }

    public static long extractDurationSeconds(JsonNode config) {
        long start = config.path("start_time").asLong(0);
        long end = config.path("end_time").asLong(0);
        if (start > 0 && end > start) {
            long diff = end - start;
            return diff > 100_000L ? diff / 1000L : diff;
        }
        return DEFAULT_DURATION_SECONDS;
    }

    static boolean isUnofficialTeam(JsonNode team) {
        if (team.path("unofficial").asBoolean(false)) return true;
        JsonNode group = team.path("group");
        if (group.isArray() && group.size() > 0) {
            boolean hasOfficial = false;
            for (JsonNode g : group) {
                String value = g.asText("").trim().toLowerCase(Locale.ROOT);
                if ("official".equals(value)) {
                    hasOfficial = true;
                }
                if (value.contains("unofficial") || value.contains("star") || value.contains("observer")) {
                    return true;
                }
            }
            return !hasOfficial;
        }
        return false;
    }

    static Integer normalizeRunStatus(String raw) {
        if (raw == null) return null;
        switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "ACCEPTED":
            case "OK":
            case "CORRECT":
                return 0;
            case "WRONG_ANSWER":
            case "WA":
            case "INCORRECT":
            case "TIME_LIMIT_EXCEEDED":
            case "TLE":
            case "MEMORY_LIMIT_EXCEEDED":
            case "MLE":
            case "RUNTIME_ERROR":
            case "RE":
            case "PRESENTATION_ERROR":
            case "PE":
            case "OUTPUT_LIMIT_EXCEEDED":
            case "OLE":
            case "REJECTED":
            case "IDLENESS_LIMIT_EXCEEDED":
                return -1;
            default:
                return null;
        }
    }

    public boolean hasGhostBoard(long cid) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM contest_ghost_team WHERE cid=?", Integer.class, cid);
        return count != null && count > 0;
    }

    public Map<String, Object> ghostSummary(long cid) {
        long teams = jdbc.queryForObject(
                "SELECT COUNT(*) FROM contest_ghost_team WHERE cid=?", Long.class, cid);
        long subs = jdbc.queryForObject(
                "SELECT COUNT(*) FROM contest_ghost_submission WHERE cid=?", Long.class, cid);
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("teamCount", teams);
        map.put("submissionCount", subs);
        return map;
    }

    public void clearGhostBoard(long cid) {
        jdbc.update("DELETE FROM contest_ghost_submission WHERE cid=?", cid);
        jdbc.update("DELETE FROM contest_ghost_team WHERE cid=?", cid);
        invalidateCache(cid);
    }

    public List<ACMContestRankVO> acmRankRows(long cid, long maxElapsedSeconds, boolean removeStar) {
        if (maxElapsedSeconds < 0) return Collections.emptyList();
        List<Map<String, Object>> teams = jdbc.queryForList(
                "SELECT id,team_key,team_name,school,is_unofficial,medal FROM contest_ghost_team WHERE cid=? ORDER BY id",
                cid);
        if (teams.isEmpty()) return Collections.emptyList();

        Map<Long, ACMContestRankVO> byTeam = new LinkedHashMap<>();
        Map<Long, Boolean> unofficialMap = new HashMap<>();
        for (Map<String, Object> team : teams) {
            long id = ((Number) team.get("id")).longValue();
            boolean unofficial = ExternalAccountManager.flag(team.get("is_unofficial"));
            if (removeStar && unofficial) continue;
            unofficialMap.put(id, unofficial);
            String teamName = (String) team.get("team_name");
            String school = (String) team.get("school");
            ACMContestRankVO vo = new ACMContestRankVO()
                    .setUid("ghost:" + id)
                    .setUsername(teamName)
                    .setRealname(teamName)
                    .setNickname(teamName)
                    .setSchool(school)
                    .setIsGhost(true)
                    .setMedal((String) team.get("medal"))
                    .setAc(0)
                    .setTotalTime(0L)
                    .setTotal(0)
                    .setRank(unofficial ? -1 : null)
                    .setSubmissionInfo(new HashMap<>());
            byTeam.put(id, vo);
        }

        List<Map<String, Object>> subs = jdbc.queryForList(
                "SELECT team_id,display_id,status,submit_seconds FROM contest_ghost_submission "
                        + "WHERE cid=? AND submit_seconds<=? ORDER BY submit_seconds,id",
                cid, maxElapsedSeconds);
        for (Map<String, Object> sub : subs) {
            long teamId = ((Number) sub.get("team_id")).longValue();
            ACMContestRankVO vo = byTeam.get(teamId);
            if (vo == null) continue;
            String displayId = (String) sub.get("display_id");
            int status = ((Number) sub.get("status")).intValue();
            long seconds = ((Number) sub.get("submit_seconds")).longValue();
            HashMap<String, Object> info = vo.getSubmissionInfo().computeIfAbsent(displayId, k -> {
                HashMap<String, Object> m = new HashMap<>();
                m.put("errorNum", 0);
                return m;
            });
            vo.setTotal(vo.getTotal() + 1);
            if (Boolean.TRUE.equals(info.get("isAC"))) continue;
            if (status == 0) {
                int errors = (int) info.getOrDefault("errorNum", 0);
                info.put("isAC", true);
                info.put("isFirstAC", false);
                info.put("ACTime", seconds);
                info.put("errorNum", errors);
                vo.setAc(vo.getAc() + 1);
                vo.setTotalTime(vo.getTotalTime() + errors * 20L * 60L + seconds);
            } else {
                int errors = (int) info.getOrDefault("errorNum", 0);
                info.put("errorNum", errors + 1);
            }
        }
        return new ArrayList<>(byTeam.values());
    }

    public Map<String, int[]> problemSubmissionStats(long cid, long maxElapsedSeconds) {
        if (maxElapsedSeconds < 0) return Collections.emptyMap();
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT display_id, SUM(CASE WHEN status = 0 THEN 1 ELSE 0 END) AS ac_cnt, COUNT(*) AS total_cnt "
                        + "FROM contest_ghost_submission WHERE cid=? AND submit_seconds<=? GROUP BY display_id",
                cid, maxElapsedSeconds);
        Map<String, int[]> stats = new HashMap<>();
        for (Map<String, Object> row : rows) {
            String displayId = (String) row.get("display_id");
            if (displayId == null) continue;
            int ac = row.get("ac_cnt") == null ? 0 : ((Number) row.get("ac_cnt")).intValue();
            int total = row.get("total_cnt") == null ? 0 : ((Number) row.get("total_cnt")).intValue();
            stats.put(displayId, new int[] { ac, total });
        }
        return stats;
    }

    public List<Map<String, Object>> virtualRankRows(long cid, long maxElapsedSeconds) {
        List<ACMContestRankVO> ghosts = acmRankRows(cid, maxElapsedSeconds, true);
        List<Map<String, Object>> rows = new ArrayList<>(ghosts.size());
        for (ACMContestRankVO vo : ghosts) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("username", vo.getUsername());
            row.put("school", vo.getSchool());
            row.put("solved", vo.getAc());
            row.put("score", vo.getAc());
            row.put("seconds", vo.getTotalTime());
            row.put("ghost", true);
            row.put("mine", false);
            rows.add(row);
        }
        return rows;
    }

    static String defaultLabel(int index) {
        if (index < 26) return String.valueOf((char) ('A' + index));
        return String.valueOf((char) ('A' + (index / 26) - 1)) + (char) ('A' + (index % 26));
    }

    private void invalidateCache(long cid) {
        if (redis == null) return;
        try {
            String prefix = Constants.Contest.CONTEST_RANK_CAL_RESULT_CACHE.getName();
            redis.del(prefix + "_" + cid, prefix + "_contains_after_" + cid);
        } catch (RuntimeException ignored) {
        }
    }
}
