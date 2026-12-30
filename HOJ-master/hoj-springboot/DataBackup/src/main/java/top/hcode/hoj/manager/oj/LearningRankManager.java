package top.hcode.hoj.manager.oj;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class LearningRankManager {

    private static final int GROUP_MEMBER_LIMIT = 30;
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private static final Map<String, String> CHAMPION_NOUN = new HashMap<>();
    static {
        CHAMPION_NOUN.put("dp", "DP手");
        CHAMPION_NOUN.put("graph", "图论手");
        CHAMPION_NOUN.put("data-structure", "数据结构手");
        CHAMPION_NOUN.put("string", "字符串手");
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private AlgorithmCatalog catalog;
    @Autowired private HonorConfigManager honorConfig;

    private long number(Object value) {
        return value == null ? 0L : ((Number) value).longValue();
    }

    private long timestampOf(Object value) {
        if (value == null) {
            return Long.MAX_VALUE;
        }
        if (value instanceof Timestamp) {
            return ((Timestamp) value).getTime();
        }
        if (value instanceof Date) {
            return ((Date) value).getTime();
        }
        if (value instanceof LocalDateTime) {
            return ((LocalDateTime) value).atZone(SHANGHAI).toInstant().toEpochMilli();
        }
        return Long.MAX_VALUE;
    }

    public List<Map<String, Object>> groupLeaderboards() {
        return groupLeaderboards(null);
    }

    public List<Map<String, Object>> groupLeaderboards(Integer grade) {
        Map<String, Object> config = honorConfig.getConfig();
        String championColor = String.valueOf(config.get("championColor"));
        Map<String, Integer> ratings = loadRatings();
        Map<String, Integer> totalSolvedMap = loadTotalSolved(grade);

        StringBuilder sql = new StringBuilder(
                "SELECT j.uid, u.username, u.nickname, u.avatar, u.school, j.pid, t.name AS tag_name, MIN(j.submit_time) AS first_ac_time " +
                "FROM judge j " +
                "JOIN problem p ON p.id = j.pid AND p.auth = 1 AND (p.is_group = 0 OR p.is_group IS NULL) " +
                "JOIN user_info u ON u.uuid = j.uid AND u.status = 0 AND (p.author IS NULL OR p.author <> u.username) " +
                "JOIN problem_tag pt ON pt.pid = j.pid " +
                "JOIN tag t ON t.id = pt.tid AND t.gid IS NULL " +
                "WHERE j.status = 0 AND j.cid = 0 AND j.gid IS NULL AND j.paper_run_id IS NULL");
        List<Map<String, Object>> rows;
        if (grade != null) {
            sql.append(" AND u.grade = ?");
            sql.append(" GROUP BY j.uid, u.username, u.nickname, u.avatar, u.school, j.pid, t.name");
            rows = jdbc.queryForList(sql.toString(), grade);
        } else {
            sql.append(" GROUP BY j.uid, u.username, u.nickname, u.avatar, u.school, j.pid, t.name");
            rows = jdbc.queryForList(sql.toString());
        }

        Map<String, Map<String, Map<String, Object>>> byGroup = new HashMap<>();
        Map<String, Map<String, Map<Long, Long>>> solvedPidTimes = new HashMap<>();
        Map<String, Set<String>> activeGroupsByUser = new HashMap<>();

        for (Map<String, Object> row : rows) {
            AlgorithmCatalog.Topic topic = catalog.topicForTag((String) row.get("tag_name"));
            if (topic == null) {
                continue;
            }
            String groupCode = topic.getGroupCode();
            String uid = (String) row.get("uid");
            Map<String, Map<String, Object>> users = byGroup.computeIfAbsent(groupCode, key -> new HashMap<>());
            users.computeIfAbsent(uid, key -> {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("uid", key);
                item.put("username", row.get("username"));
                item.put("nickname", row.get("nickname"));
                item.put("avatar", row.get("avatar"));
                item.put("schoolAlias", honorConfig.resolveSchoolAlias((String) row.get("school"), config));
                return item;
            });
            long pid = number(row.get("pid"));
            long firstAc = timestampOf(row.get("first_ac_time"));
            solvedPidTimes.computeIfAbsent(groupCode, key -> new HashMap<>())
                    .computeIfAbsent(uid, key -> new HashMap<>())
                    .merge(pid, firstAc, Math::min);
            activeGroupsByUser.computeIfAbsent(uid, key -> new HashSet<>()).add(groupCode);
        }

        Map<String, Map<String, Object>> tierByUser = new HashMap<>();
        byGroup.forEach((groupCode, users) -> users.forEach((uid, entry) -> {
            Map<Long, Long> pidTimes = solvedPidTimes.get(groupCode).get(uid);
            long solved = pidTimes.size();
            long achievedAt = pidTimes.values().stream().mapToLong(Long::longValue).max().orElse(Long.MAX_VALUE);
            int rating = ratings.getOrDefault(uid, 0);
            entry.put("solved", solved);
            entry.put("achievedAt", achievedAt);
            entry.put("rating", rating);

            if (!tierByUser.containsKey(uid)) {
                int totalSolved = totalSolvedMap.getOrDefault(uid, (int) solved);
                int activeGroups = activeGroupsByUser.getOrDefault(uid, Collections.emptySet()).size();
                int score = honorConfig.computeScore(totalSolved, rating, activeGroups, config);
                tierByUser.put(uid, honorConfig.resolveTier(score, config));
            }
        }));

        Comparator<Map<String, Object>> rankOrder = Comparator
                .comparingLong((Map<String, Object> item) -> number(item.get("solved"))).reversed()
                .thenComparingLong(item -> number(item.get("achievedAt")))
                .thenComparing(Comparator.comparingLong((Map<String, Object> item) -> number(item.get("rating"))).reversed())
                .thenComparing(item -> String.valueOf(item.get("uid")));

        List<Map<String, Object>> result = new ArrayList<>();
        Map<String, String> groups = catalog.groups();
        for (Map.Entry<String, String> group : groups.entrySet()) {
            Map<String, Map<String, Object>> users = byGroup.get(group.getKey());
            if (users == null || users.isEmpty()) {
                continue;
            }
            List<Map<String, Object>> sorted = users.values().stream()
                    .sorted(rankOrder)
                    .collect(Collectors.toList());

            List<Map<String, Object>> topRows = new ArrayList<>();
            int index = 1;
            for (Map<String, Object> item : sorted.stream().limit(3).collect(Collectors.toList())) {
                String uid = String.valueOf(item.get("uid"));
                String alias = String.valueOf(item.get("schoolAlias"));
                Map<String, Object> tier = tierByUser.get(uid);
                Map<String, Object> row = cleanPublicRow(item, index);
                if (index == 1) {
                    row.put("title", championTitle(alias, group.getKey(), group.getValue()));
                    row.put("badgeType", UserTitleRankManager.TYPE_CHAMPION);
                    row.put("badgeColor", championColor);
                } else {
                    row.put("title", tier.get("name"));
                    row.put("badgeType", UserTitleRankManager.TYPE_TIER);
                    row.put("badgeColor", tier.get("color"));
                }
                row.put("tierName", tier.get("name"));
                row.put("tierColor", tier.get("color"));
                topRows.add(row);
                index++;
            }

            List<Map<String, Object>> members = new ArrayList<>();
            int memberRank = 1;
            for (Map<String, Object> item : sorted.stream().limit(GROUP_MEMBER_LIMIT).collect(Collectors.toList())) {
                String uid = String.valueOf(item.get("uid"));
                String alias = String.valueOf(item.get("schoolAlias"));
                Map<String, Object> tier = tierByUser.get(uid);
                Map<String, Object> member = cleanPublicRow(item, memberRank);
                if (memberRank == 1) {
                    member.put("title", championTitle(alias, group.getKey(), group.getValue()));
                    member.put("badgeType", UserTitleRankManager.TYPE_CHAMPION);
                    member.put("badgeColor", championColor);
                } else {
                    member.put("title", tier.get("name"));
                    member.put("badgeType", UserTitleRankManager.TYPE_TIER);
                    member.put("badgeColor", tier.get("color"));
                }
                member.put("tierName", tier.get("name"));
                member.put("tierColor", tier.get("color"));
                members.add(member);
                memberRank++;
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

    private Map<String, Object> cleanPublicRow(Map<String, Object> item, int rank) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("rank", rank);
        row.put("uid", item.get("uid"));
        row.put("username", item.get("username"));
        row.put("nickname", item.get("nickname"));
        row.put("avatar", item.get("avatar"));
        row.put("schoolAlias", item.get("schoolAlias"));
        row.put("solved", item.get("solved"));
        row.put("rating", item.get("rating"));
        return row;
    }

    private String championTitle(String alias, String groupCode, String groupName) {
        return alias + "第一" + CHAMPION_NOUN.getOrDefault(groupCode, groupName + "手");
    }

    private Map<String, Integer> loadRatings() {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT uid, rating FROM site_rating_profile WHERE type = 'contest'");
        Map<String, Integer> map = new HashMap<>();
        for (Map<String, Object> r : rows) {
            map.put((String) r.get("uid"), (int) number(r.get("rating")));
        }
        return map;
    }

    private Map<String, Integer> loadTotalSolved(Integer grade) {
        StringBuilder sql = new StringBuilder(
                "SELECT j.uid, COUNT(DISTINCT j.pid) AS total_solved " +
                "FROM judge j " +
                "JOIN problem p ON p.id = j.pid AND p.auth = 1 AND (p.is_group = 0 OR p.is_group IS NULL) " +
                "JOIN user_info u ON u.uuid = j.uid AND u.status = 0 AND (p.author IS NULL OR p.author <> u.username) " +
                "WHERE j.status = 0 AND j.cid = 0 AND j.gid IS NULL AND j.paper_run_id IS NULL");
        List<Map<String, Object>> rows;
        if (grade != null) {
            sql.append(" AND u.grade = ? GROUP BY j.uid");
            rows = jdbc.queryForList(sql.toString(), grade);
        } else {
            sql.append(" GROUP BY j.uid");
            rows = jdbc.queryForList(sql.toString());
        }
        Map<String, Integer> map = new HashMap<>();
        for (Map<String, Object> r : rows) {
            map.put((String) r.get("uid"), (int) number(r.get("total_solved")));
        }
        return map;
    }

    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> schoolComparison() {
        Map<String, Object> config = honorConfig.getConfig();
        List<Map<String, Object>> schools = config.get("schools") instanceof List
                ? (List<Map<String, Object>>) config.get("schools")
                : Collections.emptyList();
        List<Map<String, Object>> tiers = config.get("tiers") instanceof List
                ? (List<Map<String, Object>>) config.get("tiers")
                : Collections.emptyList();

        Map<String, Map<String, Object>> statsByAlias = new LinkedHashMap<>();
        for (Map<String, Object> s : schools) {
            String alias = String.valueOf(s.get("alias"));
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("schoolName", s.get("name"));
            entry.put("alias", alias);
            entry.put("totalUsers", 0);
            entry.put("weeklyActiveUsers", 0);
            entry.put("weeklyAcCount", 0);
            entry.put("championCount", 0);
            Map<String, Integer> tierCounts = new LinkedHashMap<>();
            for (Map<String, Object> t : tiers) {
                tierCounts.put(String.valueOf(t.get("name")), 0);
            }
            entry.put("tierCounts", tierCounts);
            statsByAlias.put(alias, entry);
        }

        List<Map<String, Object>> users = jdbc.queryForList(
                "SELECT uuid, school FROM user_info WHERE status = 0");
        Map<String, String> uidToAlias = new HashMap<>();
        for (Map<String, Object> u : users) {
            String uid = String.valueOf(u.get("uuid"));
            String alias = honorConfig.resolveSchoolAlias((String) u.get("school"), config);
            uidToAlias.put(uid, alias);
            Map<String, Object> entry = statsByAlias.get(alias);
            if (entry != null) {
                entry.put("totalUsers", (int) entry.get("totalUsers") + 1);
            }
        }

        Timestamp weekStart = Timestamp.valueOf(LocalDateTime.now(SHANGHAI).minusDays(7));
        List<Map<String, Object>> weeklyRows = jdbc.queryForList(
                "SELECT j.uid, COUNT(DISTINCT j.pid) AS ac_cnt " +
                "FROM judge j " +
                "JOIN problem p ON p.id = j.pid AND p.auth = 1 AND (p.is_group = 0 OR p.is_group IS NULL) " +
                "WHERE j.status = 0 AND j.cid = 0 AND j.gid IS NULL AND j.paper_run_id IS NULL " +
                "AND j.submit_time >= ? " +
                "GROUP BY j.uid", weekStart);
        for (Map<String, Object> r : weeklyRows) {
            String uid = String.valueOf(r.get("uid"));
            String alias = uidToAlias.get(uid);
            Map<String, Object> entry = statsByAlias.get(alias);
            if (entry != null) {
                entry.put("weeklyActiveUsers", (int) entry.get("weeklyActiveUsers") + 1);
                entry.put("weeklyAcCount", (int) entry.get("weeklyAcCount") + (int) number(r.get("ac_cnt")));
            }
        }

        List<Map<String, Object>> titleRows = jdbc.queryForList(
                "SELECT uid, group_code, title, school FROM user_algorithm_title " +
                "WHERE group_code IN ('TIER', 'CHAMPION')");
        for (Map<String, Object> r : titleRows) {
            String uid = String.valueOf(r.get("uid"));
            String alias = uidToAlias.getOrDefault(uid, String.valueOf(r.get("school")));
            Map<String, Object> entry = statsByAlias.get(alias);
            if (entry == null) {
                continue;
            }
            String groupCode = String.valueOf(r.get("group_code"));
            if (UserTitleRankManager.TIER.equals(groupCode)) {
                Map<String, Integer> tierCounts = (Map<String, Integer>) entry.get("tierCounts");
                String tierName = String.valueOf(r.get("title"));
                if (tierCounts.containsKey(tierName)) {
                    tierCounts.put(tierName, tierCounts.get(tierName) + 1);
                }
            } else if (UserTitleRankManager.CHAMPION.equals(groupCode)) {
                entry.put("championCount", (int) entry.get("championCount") + 1);
            }
        }

        return new ArrayList<>(statsByAlias.values());
    }
}
