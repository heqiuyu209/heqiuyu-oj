package top.hcode.hoj.manager.oj;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Rebuilds per-user algorithm-direction titles such as "{school}第一图论手".
 *
 * Data flow: one SQL aggregates distinct solved problems per user per tag, tags are
 * mapped to groups via AlgorithmCatalog, per-group ranks are computed in memory, then
 * each user's titles are converged into ONE display title (PRIMARY row) plus per-group
 * detail rows. The school prefix always comes from user_info.school at build time —
 * never hard-coded. Users with zero AC get no rows at all, so the front end can treat
 * "no row" as "not eligible to show".
 */
@Component
public class UserTitleRankManager {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private AlgorithmCatalog catalog;

    static final String PRIMARY = "PRIMARY";

    /** Friendly name per champion title; absent groups fall back to 第一{组名}手. */
    private static final Map<String, String> CHAMPION_NOUN = new HashMap<>();
    static {
        CHAMPION_NOUN.put("dp", "DP手");
        CHAMPION_NOUN.put("graph", "图论手");
        CHAMPION_NOUN.put("data-structure", "数据结构手");
        CHAMPION_NOUN.put("string", "字符串手");
    }
    private static final Map<Integer, String> RANK_SUFFIX = new HashMap<>();
    static {
        RANK_SUFFIX.put(2, "大师");
        RANK_SUFFIX.put(3, "宗师");
        RANK_SUFFIX.put(4, "十强");
        RANK_SUFFIX.put(5, "十强");
        RANK_SUFFIX.put(6, "十强");
        RANK_SUFFIX.put(7, "十强");
        RANK_SUFFIX.put(8, "十强");
        RANK_SUFFIX.put(9, "十强");
        RANK_SUFFIX.put(10, "十强");
    }

    private long number(Object value) { return value == null ? 0 : ((Number) value).longValue(); }

    /** "成都大学" -> "成都"; "信息工程学院" -> "信息工程"; blank -> "本站". */
    private String schoolPrefix(String school) {
        if (school == null) return "本站";
        String name = school.trim();
        for (String suffix : new String[]{"大学", "学院", "学校", "职业技术学院"}) {
            if (name.endsWith(suffix) && name.length() > suffix.length()) {
                name = name.substring(0, name.length() - suffix.length());
                break;
            }
        }
        return name.isEmpty() ? "本站" : name;
    }

    /**
     * Full rebuild: scans every user's solved problems, recomputes ranks and titles.
     * Called by the weekly cron job and after a user's first AC in a group.
     */
    @Transactional
    public void rebuild() {
        // distinct solved problems per (uid, tag); public standalone practice only,
        // excluding contests, group problems, papers and own problems
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT j.uid, u.school, t.name AS tag_name, COUNT(DISTINCT j.pid) AS solved " +
                "FROM judge j " +
                "JOIN problem p ON p.id = j.pid AND p.auth = 1 AND (p.is_group = 0 OR p.is_group IS NULL) " +
                "JOIN user_info u ON u.uuid = j.uid AND u.status = 0 AND (p.author IS NULL OR p.author <> u.username) " +
                "JOIN problem_tag pt ON pt.pid = j.pid " +
                "JOIN tag t ON t.id = pt.tid AND t.gid IS NULL " +
                "WHERE j.status = 0 AND j.cid = 0 AND j.gid IS NULL AND j.paper_run_id IS NULL " +
                "GROUP BY j.uid, u.school, t.name");

        // groupCode -> uid -> {solved, school}
        Map<String, Map<String, long[]>> byGroup = new HashMap<>();
        Map<String, String> userSchool = new HashMap<>();
        for (Map<String, Object> row : rows) {
            AlgorithmCatalog.Topic topic = catalog.topicForTag((String) row.get("tag_name"));
            if (topic == null) continue;
            String uid = (String) row.get("uid");
            userSchool.put(uid, (String) row.get("school"));
            // a problem may carry several tags of the same group; count distinct problems
            byGroup.computeIfAbsent(topic.getGroupCode(), key -> new HashMap<>())
                    .merge(uid, new long[]{number(row.get("solved"))},
                            (a, b) -> new long[]{Math.max(a[0], b[0])});
        }

        // groupCode -> uid -> rank (dense-ish competition rank: betterCount + 1)
        Map<String, Map<String, Integer>> ranks = new HashMap<>();
        Map<String, Map<String, Long>> solvedByGroup = new HashMap<>();
        for (Map.Entry<String, Map<String, long[]>> entry : byGroup.entrySet()) {
            Map<String, Integer> groupRanks = new HashMap<>();
            Map<String, Long> groupSolved = new HashMap<>();
            entry.getValue().forEach((uid, pair) -> {
                groupSolved.put(uid, pair[0]);
                long better = entry.getValue().values().stream().filter(p -> p[0] > pair[0]).count();
                groupRanks.put(uid, (int) (better + 1));
            });
            ranks.put(entry.getKey(), groupRanks);
            solvedByGroup.put(entry.getKey(), groupSolved);
        }

        // uid -> list of group detail
        Map<String, List<Object[]>> detailsByUser = new HashMap<>();
        for (Map.Entry<String, Map<String, Integer>> entry : ranks.entrySet()) {
            String groupCode = entry.getKey();
            for (Map.Entry<String, Integer> userRank : entry.getValue().entrySet()) {
                long solved = solvedByGroup.get(groupCode).get(userRank.getKey());
                detailsByUser.computeIfAbsent(userRank.getKey(), key -> new ArrayList<>())
                        .add(new Object[]{groupCode, userRank.getValue(), (int) solved});
            }
        }

        jdbc.update("DELETE FROM user_algorithm_title");
        String insert = "INSERT INTO user_algorithm_title (uid, group_code, rank_no, solved, title, school) VALUES (?,?,?,?,?,?)";
        List<Object[]> batch = new ArrayList<>();
        for (Map.Entry<String, List<Object[]>> entry : detailsByUser.entrySet()) {
            String uid = entry.getKey();
            String prefix = schoolPrefix(userSchool.get(uid));
            List<Object[]> details = entry.getValue();
            // per-group detail rows, ordered by rank then solved
            details.sort(Comparator.comparingInt((Object[] d) -> (int) d[1]).thenComparing(d -> -(int) d[2]));
            for (Object[] d : details) {
                String groupCode = (String) d[0];
                int rank = (int) d[1];
                int solved = (int) d[2];
                String groupName = catalog.groups().getOrDefault(groupCode, groupCode);
                batch.add(new Object[]{uid, groupCode, rank, solved, groupTitle(prefix, groupName, rank, solved), prefix});
            }
            // converged display title
            batch.add(new Object[]{uid, PRIMARY, 0, 0, displayTitle(prefix, details), prefix});
        }
        if (!batch.isEmpty()) jdbc.batchUpdate(insert, batch);
    }

    private String groupTitle(String prefix, String groupName, int rank, int solved) {
        if (rank == 1) return prefix + "第一" + CHAMPION_NOUN.getOrDefault(groupName2Key(groupName), groupName + "手");
        String suffix = RANK_SUFFIX.get(rank);
        return suffix == null ? groupName + "进阶" : prefix + groupName + suffix;
    }

    private String groupName2Key(String groupName) { return groupName; }

    /**
     * Convergence rule: many "第一" titles collapse into one higher title.
     * 1 first  -> that group's champion title
     * 2 firsts -> {prefix}双冠王
     * 3-5      -> {prefix}六边形战士
     * >=6      -> {prefix}全能选手
     * no first -> best (lowest-rank) group title; never called with zero AC.
     */
    String displayTitle(String prefix, List<Object[]> details) {
        long firsts = details.stream().filter(d -> (int) d[1] == 1).count();
        if (firsts >= 6) return prefix + "全能选手";
        if (firsts >= 3) return prefix + "六边形战士";
        if (firsts == 2) return prefix + "双冠王";
        if (firsts == 1) {
            Object[] best = details.stream().filter(d -> (int) d[1] == 1).findFirst().get();
            String groupCode = (String) best[0];
            String groupName = catalog.groups().getOrDefault(groupCode, groupCode);
            return prefix + "第一" + CHAMPION_NOUN.getOrDefault(groupName, groupName + "手");
        }
        Object[] best = details.get(0); // details sorted by rank asc
        String groupCode = (String) best[0];
        int rank = (int) best[1];
        int solved = (int) best[2];
        String groupName = catalog.groups().getOrDefault(groupCode, groupCode);
        return groupTitle(prefix, groupName, rank, solved);
    }

    /** The user's display title, or null when the user has no AC (front end hides the tag). */
    public Map<String, Object> displayTitleOf(String uid) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT title, school FROM user_algorithm_title WHERE uid=? AND group_code=?", uid, PRIMARY);
        if (rows.isEmpty()) return null;
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("title", rows.get(0).get("title"));
        result.put("school", rows.get(0).get("school"));
        return result;
    }
}
