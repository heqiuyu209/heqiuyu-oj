package top.hcode.hoj.manager.admin.datascreen;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.manager.oj.AlgorithmCatalog;
import top.hcode.hoj.manager.oj.LearningRankManager;
import top.hcode.hoj.mapper.JudgeMapper;
import top.hcode.hoj.utils.UserGradeUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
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
    private AlgorithmCatalog catalog;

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

        return result;
    }

    Map<String, Object> loadCohortSummary(Integer grade, int days) {
        boolean isSiteAvg = grade == null;
        Integer totalUsersRaw = isSiteAvg
                ? jdbcTemplate.queryForObject("SELECT COUNT(*) FROM user_info WHERE status = 0", Integer.class)
                : jdbcTemplate.queryForObject("SELECT COUNT(*) FROM user_info WHERE status = 0 AND grade = ?", Integer.class, grade);
        int totalUsers = totalUsersRaw == null ? 0 : totalUsersRaw;

        String gradeJoin = isSiteAvg
                ? "JOIN user_info u ON u.uuid = j.uid AND u.status = 0 "
                : "JOIN user_info u ON u.uuid = j.uid AND u.status = 0 AND u.grade = ? ";

        Map<String, Object> stats = isSiteAvg
                ? jdbcTemplate.queryForMap(
                        "SELECT COUNT(*) AS totalSubmit, "
                                + "COUNT(IF(j.status = 0, 1, NULL)) AS totalAc, "
                                + "COUNT(DISTINCT j.uid) AS activeUsers, "
                                + "COUNT(DISTINCT IF(j.status = 0, CONCAT(j.uid, ':', j.pid), NULL)) AS distinctAcPairs "
                                + "FROM judge j " + gradeJoin
                                + "WHERE j.cid = 0 AND j.paper_run_id IS NULL AND j.gid IS NULL AND j.status != -4 "
                                + "AND j.submit_time >= DATE_SUB(CURDATE(), INTERVAL ? DAY)",
                        days)
                : jdbcTemplate.queryForMap(
                        "SELECT COUNT(*) AS totalSubmit, "
                                + "COUNT(IF(j.status = 0, 1, NULL)) AS totalAc, "
                                + "COUNT(DISTINCT j.uid) AS activeUsers, "
                                + "COUNT(DISTINCT IF(j.status = 0, CONCAT(j.uid, ':', j.pid), NULL)) AS distinctAcPairs "
                                + "FROM judge j " + gradeJoin
                                + "WHERE j.cid = 0 AND j.paper_run_id IS NULL AND j.gid IS NULL AND j.status != -4 "
                                + "AND j.submit_time >= DATE_SUB(CURDATE(), INTERVAL ? DAY)",
                        grade, days);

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
        if (!isSiteAvg) {
            summary.put("risingStars", loadRisingStars(grade));
            summary.put("atRiskUsers", loadAtRiskUsers(grade));
        }
        return summary;
    }

    private List<Integer> loadPerUserDistinctAc(Integer grade, int days, int totalUsers) {
        String sql = grade == null
                ? "SELECT COUNT(DISTINCT j.pid) AS ac_cnt FROM judge j "
                        + "JOIN user_info u ON u.uuid = j.uid AND u.status = 0 "
                        + "WHERE j.status = 0 AND j.cid = 0 AND j.paper_run_id IS NULL AND j.gid IS NULL "
                        + "AND j.submit_time >= DATE_SUB(CURDATE(), INTERVAL ? DAY) GROUP BY j.uid"
                : "SELECT COUNT(DISTINCT j.pid) AS ac_cnt FROM judge j "
                        + "JOIN user_info u ON u.uuid = j.uid AND u.status = 0 AND u.grade = ? "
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
        String sql = grade == null
                ? "SELECT DATE_FORMAT(day, '%m-%d') AS date, COUNT(*) AS total, "
                        + "COUNT(IF(status = 0, 1, NULL)) AS ac, COUNT(DISTINCT uid) AS activeUsers "
                        + "FROM (SELECT DATE(j.submit_time) AS day, j.status, j.uid FROM judge j "
                        + "JOIN user_info u ON u.uuid = j.uid AND u.status = 0 "
                        + "WHERE j.cid = 0 AND j.paper_run_id IS NULL AND j.gid IS NULL AND j.status != -4 "
                        + "AND j.submit_time >= DATE_SUB(CURDATE(), INTERVAL ? DAY)) t "
                        + "GROUP BY day ORDER BY day"
                : "SELECT DATE_FORMAT(day, '%m-%d') AS date, COUNT(*) AS total, "
                        + "COUNT(IF(status = 0, 1, NULL)) AS ac, COUNT(DISTINCT uid) AS activeUsers "
                        + "FROM (SELECT DATE(j.submit_time) AS day, j.status, j.uid FROM judge j "
                        + "JOIN user_info u ON u.uuid = j.uid AND u.status = 0 AND u.grade = ? "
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
