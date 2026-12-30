package top.hcode.hoj.manager.admin.datascreen;

import com.alibaba.druid.pool.DruidDataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.manager.oj.AlgorithmCatalog;
import top.hcode.hoj.manager.oj.LearningActivityManager;
import top.hcode.hoj.manager.oj.LearningRankManager;
import top.hcode.hoj.manager.oj.ai.AiTraceService;
import top.hcode.hoj.mapper.JudgeMapper;
import top.hcode.hoj.pojo.dto.AiDTO;
import top.hcode.hoj.utils.UserGradeUtils;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class DataScreenManager {

    private static final Set<Integer> ALLOWED_DAYS = new HashSet<>(Arrays.asList(7, 30, 90));
    private static final int DEFAULT_TREND_DAYS = 7;
    private static final int DEFAULT_COMPARE_DAYS = 30;
    private static final int MAX_COMPARE_GRADES = 4;
    private static final int PROBLEM_RANK_LIMIT = 20;
    private static final int USER_RANK_LIMIT = 50;
    private static final int RECENT_SUBMISSION_LIMIT = 50;
    private static final long CACHE_TTL_MILLIS = 30_000L;
    private static final int MAX_CACHE_ENTRIES = 24;

    @Autowired
    private JudgeMapper judgeMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private LearningRankManager learningRankManager;

    @Autowired
    private LearningActivityManager learningActivityManager;

    @Autowired
    private AlgorithmCatalog catalog;

    @Autowired(required = false)
    private AiTraceService aiTraceService;

    @Autowired(required = false)
    private DataSource dataSource;

    private static final int OPS_JUDGE_SAMPLE_LIMIT = 10_000;
    private static final long DAY_MS = 86_400_000L;
    private static final Set<Integer> PENDING_JUDGE_STATUSES =
            Collections.unmodifiableSet(new HashSet<>(Arrays.asList(5, 6, 7, 9)));

    private static class Snapshot {
        private final Map<String, Object> data;
        private final long createdAtMillis;

        Snapshot(Map<String, Object> data, long createdAtMillis) {
            this.data = data;
            this.createdAtMillis = createdAtMillis;
        }
    }

    private final Map<String, Snapshot> cache = Collections.synchronizedMap(
            new LinkedHashMap<String, Snapshot>(MAX_CACHE_ENTRIES, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Snapshot> eldest) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            }
    );
    private final Object[] keyLocks = initLocks(32);

    private static Object[] initLocks(int size) {
        Object[] locks = new Object[size];
        for (int i = 0; i < size; i++) {
            locks[i] = new Object();
        }
        return locks;
    }

    private Object lockFor(String key) {
        return keyLocks[Math.floorMod(key.hashCode(), keyLocks.length)];
    }

    public Map<String, Object> getDataScreenInfo() {
        return getDataScreenInfo(null, null);
    }

    public Map<String, Object> getDataScreenInfo(Integer daysParam, Integer gradeParam) {
        int days = normalizeDays(daysParam, DEFAULT_TREND_DAYS);
        Integer grade = normalizeGrade(gradeParam);
        String key = "screen:" + days + ":" + (grade == null ? "all" : grade);
        Snapshot cached = cache.get(key);
        long now = System.currentTimeMillis();
        if (cached != null && now - cached.createdAtMillis < CACHE_TTL_MILLIS) {
            return cached.data;
        }
        synchronized (lockFor(key)) {
            cached = cache.get(key);
            now = System.currentTimeMillis();
            if (cached != null && now - cached.createdAtMillis < CACHE_TTL_MILLIS) {
                return cached.data;
            }
            Map<String, Object> fresh = loadDataScreenInfo(days, grade);
            cache.put(key, new Snapshot(fresh, System.currentTimeMillis()));
            return fresh;
        }
    }

    public Map<String, Object> getOpsMetrics(Integer daysParam, boolean fresh) {
        int days = normalizeDays(daysParam, DEFAULT_TREND_DAYS);
        String key = "ops:" + days;
        if (!fresh) {
            Snapshot cached = cache.get(key);
            long now = System.currentTimeMillis();
            if (cached != null && now - cached.createdAtMillis < CACHE_TTL_MILLIS) {
                return cached.data;
            }
        }
        synchronized (lockFor(key)) {
            if (!fresh) {
                Snapshot cached = cache.get(key);
                long now = System.currentTimeMillis();
                if (cached != null && now - cached.createdAtMillis < CACHE_TTL_MILLIS) {
                    return cached.data;
                }
            }
            Map<String, Object> freshData = loadOpsMetrics(days);
            cache.put(key, new Snapshot(freshData, System.currentTimeMillis()));
            return freshData;
        }
    }

    private Map<String, Object> loadOpsMetrics(int days) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("days", days);

        Map<String, Object> traceSummary = aiTraceService != null ? aiTraceService.summary(days) : Collections.emptyMap();

        Map<String, Object> rag = new LinkedHashMap<>();
        Object rawRag = traceSummary.get("rag");
        if (rawRag instanceof Map) {
            Map<?, ?> rm = (Map<?, ?>) rawRag;
            rag.put("totalSearches", longVal(rm.get("totalSearches")));
            rag.put("taggedSearches", longVal(rm.get("taggedSearches")));
            rag.put("zeroHitSearches", longVal(rm.get("zeroHitSearches")));
            rag.put("zeroHitRate", doubleVal(rm.get("zeroHitRate")));
            rag.put("avgRagMs", longVal(rm.get("avgRagMs")));
        } else {
            rag.put("totalSearches", 0L);
            rag.put("taggedSearches", 0L);
            rag.put("zeroHitSearches", 0L);
            rag.put("zeroHitRate", 0.0);
            rag.put("avgRagMs", 0L);
        }
        result.put("rag", rag);

        Map<String, Object> cbm = new LinkedHashMap<>();
        Object rawCbm = traceSummary.get("cbmCloud");
        if (rawCbm instanceof Map) {
            Map<?, ?> cm = (Map<?, ?>) rawCbm;
            cbm.put("shown", longVal(cm.get("shown")));
            cbm.put("clicked", longVal(cm.get("clicked")));
            cbm.put("dismissed", longVal(cm.get("dismissed")));
            cbm.put("muteToday", longVal(cm.get("muteToday")));
            cbm.put("clickRate", doubleVal(cm.get("adoptionRate")));
            cbm.put("dismissRate", doubleVal(cm.get("dismissRate")));
        } else {
            cbm.put("shown", 0L);
            cbm.put("clicked", 0L);
            cbm.put("dismissed", 0L);
            cbm.put("muteToday", 0L);
            cbm.put("clickRate", 0.0);
            cbm.put("dismissRate", 0.0);
        }
        result.put("cbm", cbm);

        Map<String, Object> aiLatency = new LinkedHashMap<>();
        Object rawTotals = traceSummary.get("totals");
        if (rawTotals instanceof Map) {
            Map<?, ?> tm = (Map<?, ?>) rawTotals;
            aiLatency.put("totalCalls", longVal(tm.get("calls")));
            aiLatency.put("okCalls", longVal(tm.get("okCalls")));
            aiLatency.put("errorCalls", longVal(tm.get("errorCalls")));
            aiLatency.put("blockedCalls", longVal(tm.get("blockedCalls")));
            aiLatency.put("failureRate", doubleVal(tm.get("failureRate")));
            aiLatency.put("avgLatencyMs", longVal(tm.get("avgLatencyMs")));
            aiLatency.put("p50Ms", (int) longVal(tm.get("p50Ms")));
            aiLatency.put("p95Ms", (int) longVal(tm.get("p95Ms")));
            aiLatency.put("avgRagMs", longVal(tm.get("avgRagMs")));
        } else {
            aiLatency.put("totalCalls", 0L);
            aiLatency.put("okCalls", 0L);
            aiLatency.put("errorCalls", 0L);
            aiLatency.put("blockedCalls", 0L);
            aiLatency.put("failureRate", 0.0);
            aiLatency.put("avgLatencyMs", 0L);
            aiLatency.put("p50Ms", 0);
            aiLatency.put("p95Ms", 0);
            aiLatency.put("avgRagMs", 0L);
        }
        Object rawScenes = traceSummary.get("scenes");
        aiLatency.put("byScene", rawScenes instanceof List ? rawScenes : Collections.emptyList());
        result.put("aiLatency", aiLatency);

        Timestamp since = new Timestamp(System.currentTimeMillis() - days * DAY_MS);
        Map<String, Object> translationStability;
        if (aiTraceService != null) {
            translationStability = aiTraceService.translationStabilityStats(since);
        } else {
            translationStability = new LinkedHashMap<>();
            translationStability.put("total", 0L);
            translationStability.put("firstPassCount", 0L);
            translationStability.put("retryRecoveredCount", 0L);
            translationStability.put("failedCount", 0L);
            translationStability.put("firstPassRate", 0.0);
            translationStability.put("retryRecoveryRate", 0.0);
            translationStability.put("finalSuccessRate", 0.0);
            translationStability.put("failureReasons", Collections.emptyMap());
            translationStability.put("byModel", Collections.emptyList());
        }
        result.put("translationStability", translationStability);

        result.put("judge", loadJudgeLatencyMetrics(days));
        result.put("dbPool", loadDbPoolSnapshot());
        return result;
    }

    private Map<String, Object> loadJudgeLatencyMetrics(int days) {
        Timestamp since = new Timestamp(System.currentTimeMillis() - days * DAY_MS);
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT status, time, submit_time, gmt_modified FROM judge "
                        + "WHERE submit_time >= ? ORDER BY submit_id DESC LIMIT " + OPS_JUDGE_SAMPLE_LIMIT,
                since);
        long total = rows.size();
        long finished = 0L;
        long pendingOrError = 0L;
        List<Long> wallSamples = new ArrayList<>();
        List<Long> runSamples = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Object statusObj = row.get("status");
            Integer status = statusObj instanceof Number ? ((Number) statusObj).intValue() : null;
            boolean isFinished = status != null && !PENDING_JUDGE_STATUSES.contains(status);
            if (!isFinished) {
                pendingOrError++;
                continue;
            }
            finished++;
            Object submitObj = row.get("submit_time");
            Object modifiedObj = row.get("gmt_modified");
            if (submitObj instanceof Date && modifiedObj instanceof Date) {
                wallSamples.add(Math.max(0L, ((Date) modifiedObj).getTime() - ((Date) submitObj).getTime()));
            }
            Object runObj = row.get("time");
            if (runObj instanceof Number) {
                long runMs = ((Number) runObj).longValue();
                if (runMs >= 0L) {
                    runSamples.add(runMs);
                }
            }
        }
        Collections.sort(wallSamples);
        Collections.sort(runSamples);
        Map<String, Object> judge = new LinkedHashMap<>();
        judge.put("totalSubmissions", total);
        judge.put("finishedSubmissions", finished);
        judge.put("pendingOrErrorSubmissions", pendingOrError);
        judge.put("avgWallMs", averageLong(wallSamples));
        judge.put("p50WallMs", nearestRankPercentile(wallSamples, 0.50));
        judge.put("p95WallMs", nearestRankPercentile(wallSamples, 0.95));
        judge.put("avgRunMs", averageLong(runSamples));
        judge.put("p95RunMs", nearestRankPercentile(runSamples, 0.95));
        return judge;
    }

    private Map<String, Object> loadDbPoolSnapshot() {
        Map<String, Object> pool = new LinkedHashMap<>();
        if (dataSource instanceof DruidDataSource) {
            DruidDataSource druid = (DruidDataSource) dataSource;
            pool.put("available", true);
            pool.put("activeCount", druid.getActiveCount());
            pool.put("activePeak", druid.getActivePeak());
            pool.put("poolingCount", druid.getPoolingCount());
            pool.put("maxActive", druid.getMaxActive());
            pool.put("waitThreadCount", druid.getWaitThreadCount());
            pool.put("createCount", druid.getCreateCount());
        } else {
            pool.put("available", false);
        }
        return pool;
    }

    private static long averageLong(List<Long> values) {
        if (values == null || values.isEmpty()) {
            return 0L;
        }
        long sum = 0L;
        for (Long v : values) {
            sum += v;
        }
        return Math.round((double) sum / values.size());
    }

    static long nearestRankPercentile(List<Long> sorted, double p) {
        if (sorted == null || sorted.isEmpty()) {
            return 0L;
        }
        int rank = (int) Math.ceil(sorted.size() * p);
        int idx = Math.max(0, Math.min(sorted.size() - 1, rank - 1));
        return sorted.get(idx);
    }

    private static double doubleVal(Object value) {
        return value instanceof Number ? ((Number) value).doubleValue() : 0.0;
    }

    public Map<String, Object> compareGrades(String gradesParam, Integer gradeA, Integer gradeB,
                                             boolean includeSiteAvg, Integer daysParam) throws StatusFailException {
        List<Integer> grades = parseCompareGrades(gradesParam, gradeA, gradeB);
        int totalSeries = grades.size() + (includeSiteAvg ? 1 : 0);
        if (grades.isEmpty() || totalSeries < 2) {
            throw new StatusFailException("请至少选择两个年级，或选择一个年级并勾选全站均值");
        }
        if (grades.size() > MAX_COMPARE_GRADES) {
            throw new StatusFailException("最多同时对比 " + MAX_COMPARE_GRADES + " 个年级");
        }
        int days = normalizeDays(daysParam, DEFAULT_COMPARE_DAYS);
        String key = "compare:" + days + ":" + grades + ":" + includeSiteAvg;
        Snapshot cached = cache.get(key);
        long now = System.currentTimeMillis();
        if (cached != null && now - cached.createdAtMillis < CACHE_TTL_MILLIS) {
            return cached.data;
        }
        synchronized (lockFor(key)) {
            cached = cache.get(key);
            now = System.currentTimeMillis();
            if (cached != null && now - cached.createdAtMillis < CACHE_TTL_MILLIS) {
                return cached.data;
            }
            List<Map<String, Object>> cohorts = new ArrayList<>();
            for (Integer grade : grades) {
                cohorts.add(loadCohortSummary(grade, days));
            }
            if (includeSiteAvg) {
                cohorts.add(loadCohortSummary(null, days));
            }

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("days", days);
            result.put("includeSiteAvg", includeSiteAvg);
            result.put("cohorts", cohorts);
            if (cohorts.size() >= 2) {
                result.put("left", cohorts.get(0));
                result.put("right", cohorts.get(1));
            }
            cache.put(key, new Snapshot(result, System.currentTimeMillis()));
            return result;
        }
    }

    public List<Integer> availableGrades() {
        return jdbcTemplate.queryForList(
                "SELECT DISTINCT grade FROM user_info WHERE status = 0 AND grade IS NOT NULL ORDER BY grade DESC",
                Integer.class);
    }

    private List<Integer> parseCompareGrades(String gradesParam, Integer gradeA, Integer gradeB) throws StatusFailException {
        Set<Integer> unique = new LinkedHashSet<>();
        if (gradesParam != null && !gradesParam.trim().isEmpty()) {
            for (String part : gradesParam.split(",")) {
                String token = part.trim();
                if (token.isEmpty()) {
                    continue;
                }
                int parsed;
                try {
                    parsed = Integer.parseInt(token);
                } catch (NumberFormatException e) {
                    throw new StatusFailException("年级参数无效：" + token);
                }
                if (normalizeGrade(parsed) == null) {
                    throw new StatusFailException("年级参数无效：" + token);
                }
                unique.add(parsed);
            }
        } else {
            if (gradeA != null) {
                if (normalizeGrade(gradeA) == null) {
                    throw new StatusFailException("年级参数无效");
                }
                unique.add(gradeA);
            }
            if (gradeB != null) {
                if (normalizeGrade(gradeB) == null) {
                    throw new StatusFailException("年级参数无效");
                }
                unique.add(gradeB);
            }
        }
        return new ArrayList<>(unique);
    }

    private Map<String, Object> loadDataScreenInfo(int days, Integer grade) {
        Map<String, Object> result = new LinkedHashMap<>();

        Map<String, Object> overview = judgeMapper.getDataScreenOverview(days, grade);
        if (overview == null) {
            overview = new HashMap<>();
        }
        result.put("overview", overview);
        result.put("availableGrades", availableGrades());

        Map<String, Object> filter = new LinkedHashMap<>();
        filter.put("days", days);
        filter.put("grade", grade);
        result.put("filter", filter);

        result.put("dailyTrend", judgeMapper.getDataScreenDailyTrend(days, grade));
        result.put("hourlyTrend", judgeMapper.getDataScreenHourlyTrend(grade));
        result.put("problemRank", judgeMapper.getDataScreenProblemRank(PROBLEM_RANK_LIMIT, days, grade));
        result.put("userRank", judgeMapper.getDataScreenUserRank(USER_RANK_LIMIT, days, grade));
        result.put("recentSubmissions", judgeMapper.getDataScreenRecentSubmissions(RECENT_SUBMISSION_LIMIT, grade));
        result.put("groupRanks", learningRankManager.groupLeaderboards(grade));
        result.put("schoolComparison", learningRankManager.schoolComparison());
        result.put("learningEngagement", learningActivityManager.summary(days, grade));

        int totalUsers = countActiveUsers(grade);
        Map<String, Object> topicAnalysis = loadTopicAnalysis(grade, days, totalUsers);
        result.put("topicBreakdown", topicAnalysis.get("topicBreakdown"));
        result.put("weakTopics", topicAnalysis.get("weakTopics"));

        return result;
    }

    private int countActiveUsers(Integer grade) {
        Integer raw = grade == null
                ? jdbcTemplate.queryForObject("SELECT COUNT(*) FROM user_info WHERE status = 0", Integer.class)
                : jdbcTemplate.queryForObject("SELECT COUNT(*) FROM user_info WHERE status = 0 AND grade = ?", Integer.class, grade);
        return raw == null ? 0 : raw;
    }

    private static String activeUserJoin(Integer grade) {
        return "JOIN user_info u ON u.uuid = j.uid AND u.status = 0 "
                + (grade == null ? "" : "AND u.grade = ? ");
    }

    Map<String, Object> loadCohortSummary(Integer grade, int days) {
        boolean isSiteAvg = grade == null;
        int totalUsers = countActiveUsers(grade);

        String statsSql = "SELECT COUNT(*) AS totalSubmit, "
                + "COUNT(IF(j.status = 0, 1, NULL)) AS totalAc, "
                + "COUNT(DISTINCT j.uid) AS activeUsers, "
                + "COUNT(DISTINCT IF(j.status = 0, CONCAT(j.uid, ':', j.pid), NULL)) AS distinctAcPairs "
                + "FROM judge j " + activeUserJoin(grade)
                + "WHERE j.cid = 0 AND j.paper_run_id IS NULL AND j.gid IS NULL AND j.status != -4 "
                + "AND j.submit_time >= DATE_SUB(CURDATE(), INTERVAL ? DAY)";
        Map<String, Object> stats = isSiteAvg
                ? jdbcTemplate.queryForMap(statsSql, days)
                : jdbcTemplate.queryForMap(statsSql, grade, days);

        long totalSubmit = longVal(stats.get("totalSubmit"));
        long totalAc = longVal(stats.get("totalAc"));
        int activeUsers = (int) longVal(stats.get("activeUsers"));
        long distinctAcPairs = longVal(stats.get("distinctAcPairs"));

        double activeRate = totalUsers > 0 ? round1(activeUsers * 100.0 / totalUsers) : 0.0;
        double acRate = totalSubmit > 0 ? round1(totalAc * 100.0 / totalSubmit) : 0.0;
        double avgAcPerUser = totalUsers > 0 ? round1((double) distinctAcPairs / totalUsers) : 0.0;
        double avgAcPerActive = activeUsers > 0 ? round1((double) distinctAcPairs / activeUsers) : 0.0;

        List<Integer> userAcCounts = loadPerUserDistinctAc(grade, days, totalUsers);
        double medianAc = percentile(userAcCounts, 0.50);
        double p75Ac = percentile(userAcCounts, 0.75);
        List<Map<String, Object>> tiers = buildTiers(userAcCounts, totalUsers);

        List<Map<String, Object>> dailyTrend = loadCohortDailyTrend(grade, days, totalUsers);
        List<Map<String, Object>> groupAvgSolved = computeGroupAvgSolved(grade, totalUsers);
        Map<String, Object> topicAnalysis = loadTopicAnalysis(grade, days, totalUsers);
        List<?> allWeak = (List<?>) topicAnalysis.get("weakTopics");
        List<Object> cohortWeak = allWeak == null
                ? Collections.emptyList()
                : new ArrayList<>(allWeak.subList(0, Math.min(8, allWeak.size())));

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("grade", grade);
        summary.put("label", isSiteAvg ? "全站均值" : grade + "级");
        summary.put("isSiteAvg", isSiteAvg);
        summary.put("totalUsers", totalUsers);
        summary.put("activeUsers", activeUsers);
        summary.put("activeRate", activeRate);
        summary.put("totalSubmit", totalSubmit);
        summary.put("totalAc", totalAc);
        summary.put("distinctAc", distinctAcPairs);
        summary.put("acRate", acRate);
        summary.put("avgAcPerUser", avgAcPerUser);
        summary.put("avgAcPerActive", avgAcPerActive);
        summary.put("medianAc", medianAc);
        summary.put("p75Ac", p75Ac);
        summary.put("tiers", tiers);
        summary.put("dailyTrend", dailyTrend);
        summary.put("groupAvgSolved", groupAvgSolved);
        summary.put("topicBreakdown", topicAnalysis.get("topicBreakdown"));
        summary.put("weakTopics", cohortWeak);
        if (!isSiteAvg) {
            summary.put("risingStars", loadRisingStars(grade));
            summary.put("atRiskUsers", loadAtRiskUsers(grade));
        }
        return summary;
    }

    private List<Integer> loadPerUserDistinctAc(Integer grade, int days, int totalUsers) {
        String sql = "SELECT COUNT(DISTINCT j.pid) AS ac_cnt FROM judge j "
                + activeUserJoin(grade)
                + "WHERE j.status = 0 AND j.cid = 0 AND j.paper_run_id IS NULL AND j.gid IS NULL "
                + "AND j.submit_time >= DATE_SUB(CURDATE(), INTERVAL ? DAY) GROUP BY j.uid";
        List<Integer> nonZero = grade == null
                ? jdbcTemplate.queryForList(sql, Integer.class, days)
                : jdbcTemplate.queryForList(sql, Integer.class, grade, days);
        List<Integer> all = new ArrayList<>(Math.max(totalUsers, nonZero.size()));
        int zeroCount = Math.max(0, totalUsers - nonZero.size());
        for (int i = 0; i < zeroCount; i++) {
            all.add(0);
        }
        all.addAll(nonZero);
        Collections.sort(all);
        return all;
    }

    private List<Map<String, Object>> loadCohortDailyTrend(Integer grade, int days, int totalUsers) {
        String sql = "SELECT DATE_FORMAT(day, '%m-%d') AS date, COUNT(*) AS total, "
                + "COUNT(IF(status = 0, 1, NULL)) AS ac, COUNT(DISTINCT uid) AS activeUsers "
                + "FROM (SELECT DATE(j.submit_time) AS day, j.status, j.uid FROM judge j "
                + activeUserJoin(grade)
                + "WHERE j.cid = 0 AND j.paper_run_id IS NULL AND j.gid IS NULL AND j.status != -4 "
                + "AND j.submit_time >= DATE_SUB(CURDATE(), INTERVAL ? DAY)) t "
                + "GROUP BY day ORDER BY day";
        List<Map<String, Object>> rows = grade == null
                ? jdbcTemplate.queryForList(sql, days)
                : jdbcTemplate.queryForList(sql, grade, days);
        List<Map<String, Object>> trend = new ArrayList<>();
        double cumAvgAc = 0.0;
        for (Map<String, Object> row : rows) {
            long ac = longVal(row.get("ac"));
            long active = longVal(row.get("activeUsers"));
            double avgAc = totalUsers > 0 ? round2((double) ac / totalUsers) : 0.0;
            cumAvgAc = round2(cumAvgAc + avgAc);
            double dayActiveRate = totalUsers > 0 ? round1(active * 100.0 / totalUsers) : 0.0;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("date", row.get("date"));
            item.put("total", longVal(row.get("total")));
            item.put("ac", ac);
            item.put("avgAc", avgAc);
            item.put("cumAvgAc", cumAvgAc);
            item.put("activeRate", dayActiveRate);
            trend.add(item);
        }
        return trend;
    }

    private List<Map<String, Object>> loadRisingStars(int grade) {
        return jdbcTemplate.queryForList(
                "SELECT u.uuid AS uid, u.username, u.nickname, "
                        + "COUNT(DISTINCT CASE WHEN j.status = 0 AND j.submit_time >= DATE_SUB(CURDATE(), INTERVAL 7 DAY) THEN j.pid END) AS recent7dAc, "
                        + "COUNT(DISTINCT CASE WHEN j.status = 0 THEN j.pid END) AS totalAc "
                        + "FROM user_info u "
                        + "JOIN judge j ON j.uid = u.uuid AND j.cid = 0 AND j.paper_run_id IS NULL AND j.gid IS NULL AND j.status != -4 "
                        + "WHERE u.status = 0 AND u.grade = ? "
                        + "GROUP BY u.uuid, u.username, u.nickname "
                        + "HAVING recent7dAc > 0 "
                        + "ORDER BY recent7dAc DESC, totalAc DESC LIMIT 5",
                grade);
    }

    private List<Map<String, Object>> loadAtRiskUsers(int grade) {
        return jdbcTemplate.queryForList(
                "SELECT u.uuid AS uid, u.username, u.nickname, "
                        + "COUNT(DISTINCT CASE WHEN j.status = 0 THEN j.pid END) AS totalAc, "
                        + "DATEDIFF(CURDATE(), DATE(MAX(j.submit_time))) AS inactiveDays "
                        + "FROM user_info u "
                        + "JOIN judge j ON j.uid = u.uuid AND j.cid = 0 AND j.paper_run_id IS NULL AND j.gid IS NULL AND j.status != -4 "
                        + "WHERE u.status = 0 AND u.grade = ? "
                        + "GROUP BY u.uuid, u.username, u.nickname "
                        + "HAVING totalAc >= 10 AND MAX(j.submit_time) < DATE_SUB(NOW(), INTERVAL 14 DAY) "
                        + "ORDER BY totalAc DESC, inactiveDays DESC LIMIT 8",
                grade);
    }

    private List<Map<String, Object>> computeGroupAvgSolved(Integer grade, int totalUsers) {
        List<Map<String, Object>> boards = learningRankManager.groupLeaderboards(grade);
        Map<String, Long> totalByGroup = new HashMap<>();
        for (Map<String, Object> board : boards) {
            String code = (String) board.get("groupCode");
            long sum;
            if (board.get("totalSolved") instanceof Number) {
                sum = ((Number) board.get("totalSolved")).longValue();
            } else {
                sum = 0;
                Object membersObj = board.get("members");
                if (membersObj instanceof List) {
                    for (Object item : (List<?>) membersObj) {
                        if (item instanceof Map) {
                            sum += longVal(((Map<?, ?>) item).get("solved"));
                        }
                    }
                }
            }
            totalByGroup.put(code, sum);
        }
        List<Map<String, Object>> list = new ArrayList<>();
        for (Map.Entry<String, String> entry : catalog.groups().entrySet()) {
            long sum = totalByGroup.getOrDefault(entry.getKey(), 0L);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("groupCode", entry.getKey());
            row.put("groupName", entry.getValue());
            row.put("avgSolved", totalUsers > 0 ? round2((double) sum / totalUsers) : 0.0);
            list.add(row);
        }
        return list;
    }

    Map<String, Object> loadTopicAnalysis(Integer grade, int days, int totalUsers) {
        List<Map<String, Object>> availableRows = jdbcTemplate.queryForList(
                "SELECT DISTINCT p.id AS pid, t.name AS tag_name "
                        + "FROM problem p "
                        + "JOIN problem_tag pt ON pt.pid = p.id "
                        + "JOIN tag t ON t.id = pt.tid AND t.gid IS NULL "
                        + "WHERE p.auth = 1 AND (p.is_group = 0 OR p.is_group IS NULL)");
        Map<String, Set<Long>> availableByTopic = new HashMap<>();
        for (Map<String, Object> row : availableRows) {
            AlgorithmCatalog.Topic topic = catalog.topicForTag((String) row.get("tag_name"));
            if (topic == null) {
                continue;
            }
            availableByTopic.computeIfAbsent(topic.getCode(), k -> new HashSet<>())
                    .add(longVal(row.get("pid")));
        }

        String statsSql = "SELECT j.uid, j.pid, t.name AS tag_name, COUNT(*) AS sub_cnt, "
                + "SUM(CASE WHEN j.status = 0 THEN 1 ELSE 0 END) AS ac_cnt, "
                + "MAX(CASE WHEN j.status = 0 AND j.submit_time >= DATE_SUB(CURDATE(), INTERVAL ? DAY) THEN 1 ELSE 0 END) AS recent_ac "
                + "FROM judge j "
                + "JOIN problem p ON p.id = j.pid AND p.auth = 1 AND (p.is_group = 0 OR p.is_group IS NULL) "
                + activeUserJoin(grade)
                + "JOIN problem_tag pt ON pt.pid = j.pid "
                + "JOIN tag t ON t.id = pt.tid AND t.gid IS NULL "
                + "WHERE j.cid = 0 AND j.gid IS NULL AND j.paper_run_id IS NULL AND j.status != -4 "
                + "GROUP BY j.uid, j.pid, t.name";

        List<Map<String, Object>> statRows = grade == null
                ? jdbcTemplate.queryForList(statsSql, days)
                : jdbcTemplate.queryForList(statsSql, days, grade);

        Map<String, Set<String>> solvedUsersByTopic = new HashMap<>();
        Map<String, Set<String>> solvedPairsByTopic = new HashMap<>();
        Map<String, Set<String>> attemptedUsersByTopic = new HashMap<>();
        Map<String, Set<String>> recentUsersByTopic = new HashMap<>();
        Map<String, Long> totalSubByTopic = new HashMap<>();
        Map<String, Long> acSubByTopic = new HashMap<>();
        Map<String, Set<String>> seenTopicUserPid = new HashMap<>();

        Map<String, Set<String>> groupSolvedUsers = new HashMap<>();
        Map<String, Set<String>> groupSolvedPairs = new HashMap<>();
        Map<String, Set<Long>> groupAvailablePids = new HashMap<>();

        for (Map<String, Object> row : statRows) {
            AlgorithmCatalog.Topic topic = catalog.topicForTag((String) row.get("tag_name"));
            if (topic == null) {
                continue;
            }
            String topicCode = topic.getCode();
            String uid = (String) row.get("uid");
            long pid = longVal(row.get("pid"));
            String pairKey = uid + ":" + pid;
            if (!seenTopicUserPid.computeIfAbsent(topicCode, k -> new HashSet<>()).add(pairKey)) {
                continue;
            }
            long subCnt = longVal(row.get("sub_cnt"));
            long acCnt = longVal(row.get("ac_cnt"));
            boolean recentAc = longVal(row.get("recent_ac")) > 0;

            attemptedUsersByTopic.computeIfAbsent(topicCode, k -> new HashSet<>()).add(uid);
            totalSubByTopic.merge(topicCode, subCnt, Long::sum);
            acSubByTopic.merge(topicCode, acCnt, Long::sum);
            if (acCnt > 0) {
                solvedUsersByTopic.computeIfAbsent(topicCode, k -> new HashSet<>()).add(uid);
                solvedPairsByTopic.computeIfAbsent(topicCode, k -> new HashSet<>()).add(pairKey);
                groupSolvedUsers.computeIfAbsent(topic.getGroupCode(), k -> new HashSet<>()).add(uid);
                groupSolvedPairs.computeIfAbsent(topic.getGroupCode(), k -> new HashSet<>()).add(pairKey);
            }
            if (recentAc) {
                recentUsersByTopic.computeIfAbsent(topicCode, k -> new HashSet<>()).add(uid);
            }
        }

        for (AlgorithmCatalog.Topic topic : catalog.topics()) {
            Set<Long> pids = availableByTopic.get(topic.getCode());
            if (pids != null && !pids.isEmpty()) {
                groupAvailablePids.computeIfAbsent(topic.getGroupCode(), k -> new HashSet<>()).addAll(pids);
            }
        }

        Map<String, List<Map<String, Object>>> topicsByGroup = new LinkedHashMap<>();
        for (String groupCode : catalog.groups().keySet()) {
            topicsByGroup.put(groupCode, new ArrayList<>());
        }

        List<Map<String, Object>> weakCandidates = new ArrayList<>();
        for (AlgorithmCatalog.Topic topic : catalog.topics()) {
            String code = topic.getCode();
            int availableProblems = availableByTopic.getOrDefault(code, Collections.emptySet()).size();
            int solvedUsers = solvedUsersByTopic.getOrDefault(code, Collections.emptySet()).size();
            int solvedPairs = solvedPairsByTopic.getOrDefault(code, Collections.emptySet()).size();
            int attemptedUsers = attemptedUsersByTopic.getOrDefault(code, Collections.emptySet()).size();
            int recentActiveUsers = recentUsersByTopic.getOrDefault(code, Collections.emptySet()).size();
            long totalSub = totalSubByTopic.getOrDefault(code, 0L);
            long acSub = acSubByTopic.getOrDefault(code, 0L);

            double coveragePct = totalUsers > 0 ? round1(solvedUsers * 100.0 / totalUsers) : 0.0;
            double avgSolved = totalUsers > 0 ? round2((double) solvedPairs / totalUsers) : 0.0;
            double acRate = totalSub > 0 ? round1(acSub * 100.0 / totalSub) : 0.0;
            String status = classifyTopicStatus(availableProblems, coveragePct, avgSolved, attemptedUsers, acRate);

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("code", code);
            item.put("name", topic.getName());
            item.put("groupCode", topic.getGroupCode());
            item.put("groupName", topic.getGroupName());
            item.put("availableProblems", availableProblems);
            item.put("solvedUsers", solvedUsers);
            item.put("coveragePct", coveragePct);
            item.put("avgSolved", avgSolved);
            item.put("attemptedUsers", attemptedUsers);
            item.put("acSubmissions", acSub);
            item.put("totalSubmissions", totalSub);
            item.put("acRate", acRate);
            item.put("recentActiveUsers", recentActiveUsers);
            item.put("status", status);

            topicsByGroup.computeIfAbsent(topic.getGroupCode(), k -> new ArrayList<>()).add(item);
            if (availableProblems > 0) {
                weakCandidates.add(item);
            }
        }

        weakCandidates.sort((a, b) -> {
            int rankDiff = Integer.compare(statusPriority((String) a.get("status")), statusPriority((String) b.get("status")));
            if (rankDiff != 0) {
                return rankDiff;
            }
            int covDiff = Double.compare(((Number) a.get("coveragePct")).doubleValue(), ((Number) b.get("coveragePct")).doubleValue());
            if (covDiff != 0) {
                return covDiff;
            }
            return Double.compare(((Number) a.get("acRate")).doubleValue(), ((Number) b.get("acRate")).doubleValue());
        });

        List<Map<String, Object>> topicBreakdown = new ArrayList<>();
        for (Map.Entry<String, String> entry : catalog.groups().entrySet()) {
            String groupCode = entry.getKey();
            List<Map<String, Object>> items = topicsByGroup.getOrDefault(groupCode, Collections.emptyList());
            int weakCount = 0;
            for (Map<String, Object> item : items) {
                String st = (String) item.get("status");
                if ("STUCK".equals(st) || "UNTAPPED".equals(st) || "WEAK".equals(st)) {
                    weakCount++;
                }
            }
            int grpAvailable = groupAvailablePids.getOrDefault(groupCode, Collections.emptySet()).size();
            int grpSolvedUsers = groupSolvedUsers.getOrDefault(groupCode, Collections.emptySet()).size();
            int grpSolvedPairs = groupSolvedPairs.getOrDefault(groupCode, Collections.emptySet()).size();

            Map<String, Object> group = new LinkedHashMap<>();
            group.put("groupCode", groupCode);
            group.put("groupName", entry.getValue());
            group.put("availableProblems", grpAvailable);
            group.put("coveragePct", totalUsers > 0 ? round1(grpSolvedUsers * 100.0 / totalUsers) : 0.0);
            group.put("avgSolved", totalUsers > 0 ? round2((double) grpSolvedPairs / totalUsers) : 0.0);
            group.put("weakCount", weakCount);
            group.put("topics", items);
            topicBreakdown.add(group);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("topicBreakdown", topicBreakdown);
        result.put("weakTopics", new ArrayList<>(weakCandidates.subList(0, Math.min(12, weakCandidates.size()))));
        return result;
    }

    static String classifyTopicStatus(int availableProblems, double coveragePct, double avgSolved,
                                      int attemptedUsers, double acRate) {
        if (availableProblems <= 0) {
            return "NO_PROBLEMS";
        }
        if (attemptedUsers >= 3 && acRate < 30.0) {
            return "STUCK";
        }
        if (coveragePct < 10.0) {
            return "UNTAPPED";
        }
        if (coveragePct < 30.0 || avgSolved < 0.5) {
            return "WEAK";
        }
        return "OK";
    }

    private static int statusPriority(String status) {
        if ("STUCK".equals(status)) return 0;
        if ("UNTAPPED".equals(status)) return 1;
        if ("WEAK".equals(status)) return 2;
        if ("OK".equals(status)) return 3;
        return 4;
    }

    public Map<String, Object> buildAiMaterial(AiDTO.DataScreenAnalysis dto) throws StatusFailException {
        String viewMode = dto != null && "compare".equalsIgnoreCase(dto.getViewMode()) ? "compare" : "single";
        int days = normalizeDays(dto == null ? null : dto.getDays(), "compare".equals(viewMode) ? DEFAULT_COMPARE_DAYS : DEFAULT_TREND_DAYS);
        String focusGroupCode = dto == null || dto.getFocusGroupCode() == null ? null : dto.getFocusGroupCode().trim();

        Map<String, Object> material = new LinkedHashMap<>();
        material.put("viewMode", viewMode);
        material.put("days", days);

        if ("compare".equals(viewMode)) {
            List<Integer> rawGrades = dto == null ? null : dto.getCompareGrades();
            String gradesParam = null;
            if (rawGrades != null && !rawGrades.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (Integer g : rawGrades) {
                    if (g != null) {
                        if (sb.length() > 0) sb.append(',');
                        sb.append(g);
                    }
                }
                gradesParam = sb.toString();
            }
            Map<String, Object> compareData = compareGrades(gradesParam, null, null, dto != null && dto.isIncludeSiteAvg(), days);
            List<?> rawCohorts = (List<?>) compareData.get("cohorts");
            List<Map<String, Object>> compactCohorts = new ArrayList<>();
            if (rawCohorts != null) {
                for (Object item : rawCohorts) {
                    if (!(item instanceof Map)) continue;
                    Map<?, ?> c = (Map<?, ?>) item;
                    Map<String, Object> compact = new LinkedHashMap<>();
                    compact.put("label", c.get("label"));
                    compact.put("grade", c.get("grade"));
                    compact.put("isSiteAvg", c.get("isSiteAvg"));
                    compact.put("totalUsers", c.get("totalUsers"));
                    compact.put("activeUsers", c.get("activeUsers"));
                    compact.put("activeRate", c.get("activeRate"));
                    compact.put("avgAcPerUser", c.get("avgAcPerUser"));
                    compact.put("medianAc", c.get("medianAc"));
                    compact.put("p75Ac", c.get("p75Ac"));
                    compact.put("acRate", c.get("acRate"));
                    compact.put("tiers", c.get("tiers"));
                    compact.put("groupAvgSolved", c.get("groupAvgSolved"));
                    compact.put("weakTopics", c.get("weakTopics"));
                    if (focusGroupCode != null && !focusGroupCode.isEmpty()) {
                        Object focus = findFocusGroup((List<?>) c.get("topicBreakdown"), focusGroupCode);
                        if (focus != null) {
                            compact.put("focusGroup", focus);
                        }
                    }
                    compactCohorts.add(compact);
                }
            }
            material.put("cohorts", compactCohorts);
            return material;
        }

        Integer grade = normalizeGrade(dto == null ? null : dto.getGrade());
        Map<String, Object> info = getDataScreenInfo(days, grade);
        material.put("grade", grade);
        material.put("gradeLabel", grade == null ? "全站全部年级" : grade + "级");
        material.put("totalUsers", countActiveUsers(grade));
        material.put("overview", info.get("overview"));
        material.put("weakTopics", info.get("weakTopics"));

        List<?> breakdown = (List<?>) info.get("topicBreakdown");
        List<Map<String, Object>> groupSummary = new ArrayList<>();
        if (breakdown != null) {
            for (Object obj : breakdown) {
                if (!(obj instanceof Map)) continue;
                Map<?, ?> g = (Map<?, ?>) obj;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("groupCode", g.get("groupCode"));
                row.put("groupName", g.get("groupName"));
                row.put("availableProblems", g.get("availableProblems"));
                row.put("coveragePct", g.get("coveragePct"));
                row.put("avgSolved", g.get("avgSolved"));
                row.put("weakCount", g.get("weakCount"));
                groupSummary.add(row);
            }
        }
        material.put("groupSummary", groupSummary);
        if (focusGroupCode != null && !focusGroupCode.isEmpty()) {
            Object focus = findFocusGroup(breakdown, focusGroupCode);
            if (focus != null) {
                material.put("focusGroup", focus);
            }
        }
        return material;
    }

    private static Object findFocusGroup(List<?> breakdown, String focusGroupCode) {
        if (breakdown == null || focusGroupCode == null) {
            return null;
        }
        for (Object obj : breakdown) {
            if (obj instanceof Map && focusGroupCode.equals(((Map<?, ?>) obj).get("groupCode"))) {
                return obj;
            }
        }
        return null;
    }

    static double percentile(List<Integer> sorted, double p) {
        if (sorted == null || sorted.isEmpty()) {
            return 0.0;
        }
        double idx = p * (sorted.size() - 1);
        int lo = (int) Math.floor(idx);
        int hi = (int) Math.ceil(idx);
        if (lo == hi) {
            return sorted.get(lo);
        }
        return round1(sorted.get(lo) + (sorted.get(hi) - sorted.get(lo)) * (idx - lo));
    }

    static List<Map<String, Object>> buildTiers(List<Integer> counts, int totalUsers) {
        int[] buckets = new int[5];
        for (int c : counts) {
            if (c <= 0) buckets[0]++;
            else if (c <= 10) buckets[1]++;
            else if (c <= 30) buckets[2]++;
            else if (c <= 80) buckets[3]++;
            else buckets[4]++;
        }
        String[] labels = {"0 题", "1-10 题", "11-30 题", "31-80 题", "80+ 题"};
        List<Map<String, Object>> tiers = new ArrayList<>();
        for (int i = 0; i < labels.length; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("label", labels[i]);
            row.put("count", buckets[i]);
            row.put("pct", totalUsers > 0 ? round1(buckets[i] * 100.0 / totalUsers) : 0.0);
            tiers.add(row);
        }
        return tiers;
    }

    static int normalizeDays(Integer days, int fallback) {
        return days != null && ALLOWED_DAYS.contains(days) ? days : fallback;
    }

    static Integer normalizeGrade(Integer grade) {
        if (grade == null) {
            return null;
        }
        return (grade >= UserGradeUtils.MIN_GRADE && grade <= UserGradeUtils.MAX_GRADE) ? grade : null;
    }

    private static long longVal(Object value) {
        return value instanceof Number ? ((Number) value).longValue() : 0L;
    }

    private static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
