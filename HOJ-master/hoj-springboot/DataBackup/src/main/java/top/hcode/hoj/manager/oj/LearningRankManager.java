package top.hcode.hoj.manager.oj;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Site-wide per-topic-group leaderboard for the data screen: the top solvers of
 * each algorithm group get a playful title such as 理工第一图论手.
 * Counts distinct public programming problems solved per user and group —
 * standalone practice only, no contests, no papers, not own problems.
 */
@Component
public class LearningRankManager {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private AlgorithmCatalog catalog;

    /** Fun champion title per group; absent groups fall back to 理工第一{组名}手. */
    private static final Map<String, String> CHAMPION_TITLES = new HashMap<>();
    static {
        CHAMPION_TITLES.put("dp", "理工第一DP手");
        CHAMPION_TITLES.put("graph", "理工第一图论手");
        CHAMPION_TITLES.put("data-structure", "理工第一数据结构手");
        CHAMPION_TITLES.put("string", "理工第一字符串手");
    }
    private static final Map<Integer, String> RANK_SUFFIX = new HashMap<>();
    static {
        RANK_SUFFIX.put(1, "王者");
        RANK_SUFFIX.put(2, "大师");
        RANK_SUFFIX.put(3, "宗师");
    }

    private long number(Object value) { return value == null ? 0 : ((Number) value).longValue(); }

    /** Per-group member list cap: enough rows to browse a direction, small enough for the screen. */
    private static final int GROUP_MEMBER_LIMIT = 30;

    /**
     * @return one row per group that has any solved problem:
     * groupCode, groupName, top3 [{rank, uid, username, nickname, solved, title}],
     * and members [{uid, username, nickname, avatar, solved, rank}] ordered by solved desc.
     */
    public List<Map<String, Object>> groupLeaderboards() {
        return groupLeaderboards(null);
    }

    public List<Map<String, Object>> groupLeaderboards(Integer grade) {
        StringBuilder sql = new StringBuilder(
                "SELECT DISTINCT j.uid, u.username, u.nickname, u.avatar, j.pid, t.name AS tag_name " +
                "FROM judge j " +
                "JOIN problem p ON p.id = j.pid AND p.auth = 1 AND (p.is_group = 0 OR p.is_group IS NULL) " +
                "JOIN user_info u ON u.uuid = j.uid AND (p.author IS NULL OR p.author <> u.username) " +
                "JOIN problem_tag pt ON pt.pid = j.pid " +
                "JOIN tag t ON t.id = pt.tid AND t.gid IS NULL " +
                "WHERE j.status = 0 AND j.cid = 0 AND j.gid IS NULL AND j.paper_run_id IS NULL");
        List<Map<String, Object>> rows;
        if (grade != null) {
            sql.append(" AND u.grade = ?");
            rows = jdbc.queryForList(sql.toString(), grade);
        } else {
            rows = jdbc.queryForList(sql.toString());
        }

        // groupCode -> uid -> identity, plus the distinct solved pids of that group
        Map<String, Map<String, Map<String, Object>>> byGroup = new HashMap<>();
        Map<String, Map<String, Set<Long>>> solvedPids = new HashMap<>();
        for (Map<String, Object> row : rows) {
            AlgorithmCatalog.Topic topic = catalog.topicForTag((String) row.get("tag_name"));
            if (topic == null) continue;
            String groupCode = topic.getGroupCode();
            String uid = (String) row.get("uid");
            Map<String, Map<String, Object>> users = byGroup.computeIfAbsent(groupCode, key -> new HashMap<>());
            users.computeIfAbsent(uid, key -> {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("uid", key);
                item.put("username", row.get("username"));
                item.put("nickname", row.get("nickname"));
                item.put("avatar", row.get("avatar"));
                return item;
            });
            // a problem may carry several tags of the same group; count each problem once
            solvedPids.computeIfAbsent(groupCode, key -> new HashMap<>())
                    .computeIfAbsent(uid, key -> new HashSet<>()).add(number(row.get("pid")));
        }
        byGroup.forEach((groupCode, users) -> users.forEach((uid, entry) ->
                entry.put("solved", (long) solvedPids.get(groupCode).get(uid).size())));

        List<Map<String, Object>> result = new ArrayList<>();
        Map<String, String> groups = catalog.groups();
        // stable output order: follow the catalog group order
        for (Map.Entry<String, String> group : groups.entrySet()) {
            Map<String, Map<String, Object>> users = byGroup.get(group.getKey());
            if (users == null || users.isEmpty()) continue;
            List<Map<String, Object>> top = users.values().stream()
                    .sorted(Comparator.comparingLong((Map<String, Object> item) -> number(item.get("solved"))).reversed())
                    .limit(3)
                    .collect(Collectors.toList());
            List<Map<String, Object>> topRows = new ArrayList<>();
            int index = 1;
            for (Map<String, Object> item : top) {
                long solved = number(item.get("solved"));
                Map<String, Object> row = new LinkedHashMap<>(item);
                row.put("rank", index);
                row.put("title", title(group.getKey(), group.getValue(), index, solved));
                topRows.add(row);
                index++;
            }
            // full member list for the direction browser (click-through to user home)
            List<Map<String, Object>> members = users.values().stream()
                    .sorted(Comparator.comparingLong((Map<String, Object> item) -> number(item.get("solved"))).reversed())
                    .limit(GROUP_MEMBER_LIMIT)
                    .collect(Collectors.toList());
            int memberRank = 1;
            for (Map<String, Object> member : members) {
                member.put("rank", memberRank++);
            }
            long totalSolved = users.values().stream()
                    .mapToLong(item -> number(item.get("solved")))
                    .sum();
            Map<String, Object> groupRow = new LinkedHashMap<>();
            groupRow.put("groupCode", group.getKey());
            groupRow.put("groupName", group.getValue());
            groupRow.put("totalSolved", totalSolved);
            groupRow.put("top", topRows);
            groupRow.put("members", members);
            result.add(groupRow);
        }
        return result;
    }

    private String title(String groupCode, String groupName, int rank, long solved) {
        if (solved == 0) return null;
        if (rank == 1) return CHAMPION_TITLES.getOrDefault(groupCode, "理工第一" + groupName + "手");
        String suffix = RANK_SUFFIX.get(rank);
        return suffix == null ? null : groupName + suffix;
    }
}
