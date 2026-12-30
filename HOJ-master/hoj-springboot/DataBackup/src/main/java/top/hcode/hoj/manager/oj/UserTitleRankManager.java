package top.hcode.hoj.manager.oj;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class UserTitleRankManager {

    static final String PRIMARY = "PRIMARY";
    static final String CHAMPION = "CHAMPION";
    static final String TIER = "TIER";
    static final String WEEKLY_GRINDER = "WEEKLY:GRINDER";
    static final String WEEKLY_RISER = "WEEKLY:RISER";
    static final String WEEKLY_STREAK = "WEEKLY:STREAK";

    static final String TYPE_CHAMPION = "CHAMPION";
    static final String TYPE_WEEKLY = "WEEKLY";
    static final String TYPE_TIER = "TIER";

    static final String MODE_AUTO = "AUTO";
    static final String MODE_SELECTED = "SELECTED";
    static final String MODE_HIDDEN = "HIDDEN";

    static final String COLOR_GRINDER = "#0891b2";
    static final String COLOR_RISER = "#16a34a";
    static final String COLOR_STREAK = "#ea580c";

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

    private static class GroupEntry {
        final String uid;
        int solved;
        long achievedAt;
        int rating;

        GroupEntry(String uid, int solved, long achievedAt, int rating) {
            this.uid = uid;
            this.solved = solved;
            this.achievedAt = achievedAt;
            this.rating = rating;
        }
    }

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

    private LocalDate localDateOf(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof java.sql.Date) {
            return ((java.sql.Date) value).toLocalDate();
        }
        if (value instanceof Timestamp) {
            return ((Timestamp) value).toInstant().atZone(SHANGHAI).toLocalDate();
        }
        if (value instanceof Date) {
            return ((Date) value).toInstant().atZone(SHANGHAI).toLocalDate();
        }
        if (value instanceof LocalDate) {
            return (LocalDate) value;
        }
        if (value instanceof LocalDateTime) {
            return ((LocalDateTime) value).toLocalDate();
        }
        String text = value.toString().trim();
        if (text.length() >= 10) {
            return LocalDate.parse(text.substring(0, 10));
        }
        return null;
    }

    static Comparator<GroupEntry> entryComparator() {
        return Comparator.comparingInt((GroupEntry e) -> e.solved).reversed()
                .thenComparingLong(e -> e.achievedAt)
                .thenComparing(Comparator.comparingInt((GroupEntry e) -> e.rating).reversed())
                .thenComparing(e -> e.uid);
    }

    @Transactional
    public Map<String, Object> rebuild() {
        Map<String, Object> config = honorConfig.getConfig();
        String championColor = String.valueOf(config.get("championColor"));
        Map<String, Integer> ratings = loadRatings();

        List<Map<String, Object>> totalRows = jdbc.queryForList(
                "SELECT j.uid, u.school, COUNT(DISTINCT j.pid) AS total_solved " +
                "FROM judge j " +
                "JOIN problem p ON p.id = j.pid AND p.auth = 1 AND (p.is_group = 0 OR p.is_group IS NULL) " +
                "JOIN user_info u ON u.uuid = j.uid AND u.status = 0 AND (p.author IS NULL OR p.author <> u.username) " +
                "WHERE j.status = 0 AND j.cid = 0 AND j.gid IS NULL AND j.paper_run_id IS NULL " +
                "GROUP BY j.uid, u.school");

        Map<String, Integer> totalSolvedByUser = new HashMap<>();
        Map<String, String> userSchool = new HashMap<>();
        for (Map<String, Object> row : totalRows) {
            String uid = (String) row.get("uid");
            totalSolvedByUser.put(uid, (int) number(row.get("total_solved")));
            userSchool.put(uid, (String) row.get("school"));
        }

        List<Map<String, Object>> groupRows = jdbc.queryForList(
                "SELECT j.uid, u.school, j.pid, t.name AS tag_name, MIN(j.submit_time) AS first_ac_time " +
                "FROM judge j " +
                "JOIN problem p ON p.id = j.pid AND p.auth = 1 AND (p.is_group = 0 OR p.is_group IS NULL) " +
                "JOIN user_info u ON u.uuid = j.uid AND u.status = 0 AND (p.author IS NULL OR p.author <> u.username) " +
                "JOIN problem_tag pt ON pt.pid = j.pid " +
                "JOIN tag t ON t.id = pt.tid AND t.gid IS NULL " +
                "WHERE j.status = 0 AND j.cid = 0 AND j.gid IS NULL AND j.paper_run_id IS NULL " +
                "GROUP BY j.uid, u.school, j.pid, t.name");

        Map<String, Map<String, Map<Long, Long>>> byGroup = new HashMap<>();
        for (Map<String, Object> row : groupRows) {
            AlgorithmCatalog.Topic topic = catalog.topicForTag((String) row.get("tag_name"));
            if (topic == null) {
                continue;
            }
            String uid = (String) row.get("uid");
            userSchool.putIfAbsent(uid, (String) row.get("school"));
            long pid = number(row.get("pid"));
            long firstAc = timestampOf(row.get("first_ac_time"));
            byGroup.computeIfAbsent(topic.getGroupCode(), key -> new HashMap<>())
                    .computeIfAbsent(uid, key -> new HashMap<>())
                    .merge(pid, firstAc, Math::min);
        }

        Map<String, String> catalogGroups = catalog.groups();
        Map<String, Integer> activeGroupsByUser = new HashMap<>();
        Map<String, List<Object[]>> detailsByUser = new HashMap<>();
        Map<String, List<String>> firstGroupsByUser = new HashMap<>();

        for (String groupCode : catalogGroups.keySet()) {
            Map<String, Map<Long, Long>> users = byGroup.get(groupCode);
            if (users == null || users.isEmpty()) {
                continue;
            }
            List<GroupEntry> entries = new ArrayList<>();
            for (Map.Entry<String, Map<Long, Long>> ue : users.entrySet()) {
                String uid = ue.getKey();
                Map<Long, Long> pidTimes = ue.getValue();
                int solved = pidTimes.size();
                long achievedAt = pidTimes.values().stream().mapToLong(Long::longValue).max().orElse(Long.MAX_VALUE);
                int rating = ratings.getOrDefault(uid, 0);
                entries.add(new GroupEntry(uid, solved, achievedAt, rating));
                activeGroupsByUser.merge(uid, 1, Integer::sum);
            }
            entries.sort(entryComparator());
            int rank = 1;
            for (GroupEntry entry : entries) {
                detailsByUser.computeIfAbsent(entry.uid, key -> new ArrayList<>())
                        .add(new Object[]{groupCode, rank, entry.solved});
                if (rank == 1) {
                    firstGroupsByUser.computeIfAbsent(entry.uid, key -> new ArrayList<>()).add(groupCode);
                }
                rank++;
            }
        }

        Set<String> allUsers = new LinkedHashSet<>(totalSolvedByUser.keySet());
        allUsers.addAll(detailsByUser.keySet());

        Map<String, List<String>> weeklyBadgesByUser = new HashMap<>();
        boolean weeklyEnabled = Boolean.TRUE.equals(config.get("weeklyBadgesEnabled"));
        if (weeklyEnabled && !allUsers.isEmpty()) {
            computeWeeklyBadges(allUsers, ratings, HonorConfigManager.intOf(config.get("streakDaysThreshold"), 7),
                    weeklyBadgesByUser);
        }

        jdbc.update("DELETE FROM user_algorithm_title");
        String insert = "INSERT INTO user_algorithm_title " +
                "(uid, group_code, rank_no, solved, title, school, badge_type, badge_color) " +
                "VALUES (?,?,?,?,?,?,?,?)";
        List<Object[]> batch = new ArrayList<>();

        for (String uid : allUsers) {
            int totalSolved = totalSolvedByUser.getOrDefault(uid, 0);
            if (totalSolved <= 0) {
                continue;
            }
            String alias = honorConfig.resolveSchoolAlias(userSchool.get(uid), config);
            int rating = ratings.getOrDefault(uid, 0);
            int activeGroups = activeGroupsByUser.getOrDefault(uid, 0);
            int score = honorConfig.computeScore(totalSolved, rating, activeGroups, config);
            Map<String, Object> tier = honorConfig.resolveTier(score, config);
            String tierName = String.valueOf(tier.get("name"));
            String tierColor = String.valueOf(tier.get("color"));
            int tierOrder = HonorConfigManager.intOf(tier.get("order"), 99);

            batch.add(new Object[]{uid, TIER, tierOrder, totalSolved, tierName, alias, TYPE_TIER, tierColor});

            List<Object[]> details = detailsByUser.getOrDefault(uid, Collections.emptyList());
            details.sort(Comparator.comparingInt((Object[] d) -> (int) d[1]).thenComparing(d -> -(int) d[2]));
            for (Object[] d : details) {
                String groupCode = (String) d[0];
                int rank = (int) d[1];
                int solved = (int) d[2];
                String groupName = catalogGroups.getOrDefault(groupCode, groupCode);
                if (rank == 1) {
                    String champTitle = championTitleForSingle(alias, groupCode, groupName);
                    batch.add(new Object[]{uid, groupCode, rank, solved, champTitle, alias, TYPE_CHAMPION, championColor});
                } else {
                    batch.add(new Object[]{uid, groupCode, rank, solved, tierName, alias, TYPE_TIER, tierColor});
                }
            }

            String championTitle = null;
            List<String> firstGroups = firstGroupsByUser.getOrDefault(uid, Collections.emptyList());
            if (!firstGroups.isEmpty()) {
                championTitle = convergeChampionTitle(alias, firstGroups, catalogGroups, config);
                batch.add(new Object[]{uid, CHAMPION, firstGroups.size(), totalSolved, championTitle, alias, TYPE_CHAMPION, championColor});
            }

            List<String> weekly = weeklyBadgesByUser.getOrDefault(uid, Collections.emptyList());
            String topWeeklyTitle = null;
            String topWeeklyColor = null;
            for (String weeklyCode : weekly) {
                String wTitle = weeklyTitle(weeklyCode);
                String wColor = weeklyColor(weeklyCode);
                if (topWeeklyTitle == null) {
                    topWeeklyTitle = wTitle;
                    topWeeklyColor = wColor;
                }
                batch.add(new Object[]{uid, weeklyCode, 1, totalSolved, wTitle, alias, TYPE_WEEKLY, wColor});
            }

            String primaryTitle;
            String primaryType;
            String primaryColor;
            if (championTitle != null) {
                primaryTitle = championTitle;
                primaryType = TYPE_CHAMPION;
                primaryColor = championColor;
            } else if (topWeeklyTitle != null) {
                primaryTitle = topWeeklyTitle;
                primaryType = TYPE_WEEKLY;
                primaryColor = topWeeklyColor;
            } else {
                primaryTitle = tierName;
                primaryType = TYPE_TIER;
                primaryColor = tierColor;
            }
            batch.add(new Object[]{uid, PRIMARY, score, totalSolved, primaryTitle, alias, primaryType, primaryColor});
        }

        if (!batch.isEmpty()) {
            jdbc.batchUpdate(insert, batch);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("rebuiltUsers", allUsers.size());
        summary.put("totalRows", batch.size());
        summary.put("updatedAt", LocalDateTime.now(SHANGHAI).toString());
        return summary;
    }

    private void computeWeeklyBadges(Set<String> validUsers,
                                     Map<String, Integer> ratings,
                                     int streakThreshold,
                                     Map<String, List<String>> out) {
        LocalDateTime weekStartLdt = LocalDateTime.now(SHANGHAI).minusDays(7);
        Timestamp weekStart = Timestamp.valueOf(weekStartLdt);

        List<Map<String, Object>> grinderRows = jdbc.queryForList(
                "SELECT j.uid, COUNT(DISTINCT j.pid) AS cnt, MAX(j.submit_time) AS last_ac " +
                "FROM judge j " +
                "JOIN problem p ON p.id = j.pid AND p.auth = 1 AND (p.is_group = 0 OR p.is_group IS NULL) " +
                "JOIN user_info u ON u.uuid = j.uid AND u.status = 0 AND (p.author IS NULL OR p.author <> u.username) " +
                "WHERE j.status = 0 AND j.cid = 0 AND j.gid IS NULL AND j.paper_run_id IS NULL " +
                "AND j.submit_time >= ? " +
                "GROUP BY j.uid", weekStart);
        List<GroupEntry> grinders = new ArrayList<>();
        for (Map<String, Object> r : grinderRows) {
            String uid = (String) r.get("uid");
            int cnt = (int) number(r.get("cnt"));
            if (cnt > 0 && validUsers.contains(uid)) {
                grinders.add(new GroupEntry(uid, cnt, timestampOf(r.get("last_ac")), ratings.getOrDefault(uid, 0)));
            }
        }
        if (!grinders.isEmpty()) {
            grinders.sort(entryComparator());
            out.computeIfAbsent(grinders.get(0).uid, k -> new ArrayList<>()).add(WEEKLY_GRINDER);
        }

        List<Map<String, Object>> riserRows = jdbc.queryForList(
                "SELECT uid, SUM(delta) AS gain FROM site_rating_history " +
                "WHERE type = 'contest' AND occurred_at >= ? GROUP BY uid", weekStart);
        String topRiser = null;
        int topGain = 0;
        for (Map<String, Object> r : riserRows) {
            String uid = (String) r.get("uid");
            int gain = (int) number(r.get("gain"));
            if (gain > 0 && validUsers.contains(uid)) {
                if (topRiser == null || gain > topGain || (gain == topGain && uid.compareTo(topRiser) < 0)) {
                    topRiser = uid;
                    topGain = gain;
                }
            }
        }
        if (topRiser != null) {
            out.computeIfAbsent(topRiser, k -> new ArrayList<>()).add(WEEKLY_RISER);
        }

        if (streakThreshold >= 2) {
            LocalDate today = LocalDate.now(SHANGHAI);
            LocalDate windowStart = today.minusDays(60);
            Timestamp streakWindow = Timestamp.valueOf(windowStart.atStartOfDay());
            List<Map<String, Object>> dayRows = jdbc.queryForList(
                    "SELECT j.uid, j.submit_time " +
                    "FROM judge j " +
                    "JOIN problem p ON p.id = j.pid AND p.auth = 1 AND (p.is_group = 0 OR p.is_group IS NULL) " +
                    "JOIN user_info u ON u.uuid = j.uid AND u.status = 0 AND (p.author IS NULL OR p.author <> u.username) " +
                    "WHERE j.status = 0 AND j.cid = 0 AND j.gid IS NULL AND j.paper_run_id IS NULL " +
                    "AND j.submit_time >= ?", streakWindow);
            Map<String, Set<LocalDate>> activeDays = new HashMap<>();
            for (Map<String, Object> r : dayRows) {
                String uid = (String) r.get("uid");
                if (!validUsers.contains(uid)) {
                    continue;
                }
                LocalDate d = localDateOf(r.get("submit_time"));
                if (d != null) {
                    activeDays.computeIfAbsent(uid, k -> new HashSet<>()).add(d);
                }
            }
            for (Map.Entry<String, Set<LocalDate>> e : activeDays.entrySet()) {
                if (trailingStreak(e.getValue(), today) >= streakThreshold) {
                    out.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(WEEKLY_STREAK);
                }
            }
        }
    }

    int trailingStreak(Set<LocalDate> days, LocalDate today) {
        if (days == null || days.isEmpty()) {
            return 0;
        }
        LocalDate cursor = days.contains(today) ? today : today.minusDays(1);
        if (!days.contains(cursor)) {
            return 0;
        }
        int streak = 0;
        while (days.contains(cursor)) {
            streak++;
            cursor = cursor.minusDays(1);
        }
        return streak;
    }

    String championTitleForSingle(String alias, String groupCode, String groupName) {
        return alias + "第一" + CHAMPION_NOUN.getOrDefault(groupCode, groupName + "手");
    }

    String convergeChampionTitle(String alias,
                                 List<String> firstGroupCodes,
                                 Map<String, String> catalogGroups,
                                 Map<String, Object> config) {
        int count = firstGroupCodes.size();
        if (count >= 6) {
            return alias + "全能王";
        }
        if (count >= 3) {
            return alias + "六边形战士";
        }
        if (count == 2) {
            String g1 = firstGroupCodes.get(0);
            String g2 = firstGroupCodes.get(1);
            String s1 = honorConfig.shortGroupName(g1, catalogGroups.getOrDefault(g1, g1), config);
            String s2 = honorConfig.shortGroupName(g2, catalogGroups.getOrDefault(g2, g2), config);
            return alias + s1 + s2 + "双冠王";
        }
        String g = firstGroupCodes.get(0);
        return championTitleForSingle(alias, g, catalogGroups.getOrDefault(g, g));
    }

    private String weeklyTitle(String code) {
        if (WEEKLY_GRINDER.equals(code)) {
            return "本周卷王";
        }
        if (WEEKLY_RISER.equals(code)) {
            return "本周涨分王";
        }
        if (WEEKLY_STREAK.equals(code)) {
            return "连胜达人";
        }
        return code;
    }

    private String weeklyColor(String code) {
        if (WEEKLY_GRINDER.equals(code)) {
            return COLOR_GRINDER;
        }
        if (WEEKLY_RISER.equals(code)) {
            return COLOR_RISER;
        }
        if (WEEKLY_STREAK.equals(code)) {
            return COLOR_STREAK;
        }
        return "#0891b2";
    }

    Map<String, Integer> loadRatings() {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT uid, rating FROM site_rating_profile WHERE type = 'contest'");
        Map<String, Integer> map = new HashMap<>();
        for (Map<String, Object> r : rows) {
            map.put((String) r.get("uid"), (int) number(r.get("rating")));
        }
        return map;
    }

    public Map<String, Object> displayTitleOf(String uid) {
        if (uid == null || uid.trim().isEmpty()) {
            return null;
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT group_code, rank_no, solved, title, school, badge_type, badge_color, gmt_modified " +
                "FROM user_algorithm_title WHERE uid = ?", uid);
        if (rows.isEmpty()) {
            return null;
        }

        Map<String, Map<String, Object>> byCode = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) {
            byCode.put(String.valueOf(r.get("group_code")), r);
        }
        Map<String, Object> primaryRow = byCode.get(PRIMARY);
        if (primaryRow == null) {
            return null;
        }

        Map<String, Object> config = honorConfig.getConfig();
        Map<String, String> catalogGroups = catalog.groups();

        Map<String, Object> pref = loadPreference(uid);
        String displayMode = String.valueOf(pref.get("displayMode"));
        String selectedKey = pref.get("selectedKey") == null ? null : String.valueOf(pref.get("selectedKey"));

        List<Map<String, Object>> earnedBadges = new ArrayList<>();
        List<Map<String, Object>> groups = new ArrayList<>();

        addEarnedBadge(earnedBadges, byCode.get(CHAMPION), CHAMPION, "方向榜首收敛称号");
        addEarnedBadge(earnedBadges, byCode.get(WEEKLY_GRINDER), WEEKLY_GRINDER, "近 7 天刷题榜首");
        addEarnedBadge(earnedBadges, byCode.get(WEEKLY_RISER), WEEKLY_RISER, "近 7 天 Rating 涨幅榜首");
        addEarnedBadge(earnedBadges, byCode.get(WEEKLY_STREAK), WEEKLY_STREAK, "连续 AC 打卡达标");
        addEarnedBadge(earnedBadges, byCode.get(TIER), TIER, "综合段位");

        for (Map.Entry<String, String> ge : catalogGroups.entrySet()) {
            Map<String, Object> gr = byCode.get(ge.getKey());
            if (gr == null) {
                continue;
            }
            int rank = (int) number(gr.get("rank_no"));
            int solved = (int) number(gr.get("solved"));
            Map<String, Object> gItem = new LinkedHashMap<>();
            gItem.put("groupCode", ge.getKey());
            gItem.put("groupName", ge.getValue());
            gItem.put("rank", rank);
            gItem.put("solved", solved);
            gItem.put("title", gr.get("title"));
            gItem.put("badgeType", gr.get("badge_type"));
            gItem.put("badgeColor", gr.get("badge_color"));
            groups.add(gItem);
            if (rank == 1) {
                addEarnedBadge(earnedBadges, gr, ge.getKey(), ge.getValue() + " 第 1 名（" + solved + " 题）");
            }
        }
        groups.sort(Comparator.comparingInt((Map<String, Object> g) -> (int) number(g.get("rank")))
                .thenComparing(g -> -(int) number(g.get("solved"))));

        boolean hidden = MODE_HIDDEN.equals(displayMode);
        Map<String, Object> activeRow = primaryRow;
        if (!hidden && MODE_SELECTED.equals(displayMode) && selectedKey != null && byCode.containsKey(selectedKey) && !PRIMARY.equals(selectedKey)) {
            activeRow = byCode.get(selectedKey);
        }

        int totalSolved = (int) number(primaryRow.get("solved"));
        int rating = loadUserRating(uid);
        int score = honorConfig.computeScore(totalSolved, rating, groups.size(), config);
        Map<String, Object> tier = honorConfig.resolveTier(score, config);
        Object modifiedAt = primaryRow.get("gmt_modified");
        String snapshotVersion = modifiedAt != null
                ? String.valueOf(timestampOf(modifiedAt))
                : score + ":" + totalSolved;

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("uid", uid);
        result.put("snapshotVersion", snapshotVersion);
        result.put("school", primaryRow.get("school"));
        result.put("displayMode", displayMode);
        result.put("selectedKey", selectedKey);
        result.put("hidden", hidden);
        result.put("title", hidden ? null : activeRow.get("title"));
        result.put("badgeType", hidden ? null : activeRow.get("badge_type"));
        result.put("badgeColor", hidden ? null : activeRow.get("badge_color"));
        result.put("score", score);
        result.put("totalSolved", totalSolved);
        result.put("rating", rating);
        result.put("activeGroups", groups.size());
        result.put("tier", tier);
        result.put("nextTierProgress", honorConfig.nextTierProgress(score, config));
        result.put("closestDirectionChase", closestDirectionChase(uid, groups, catalogGroups));
        result.put("earnedBadges", earnedBadges);
        result.put("groups", groups);
        return result;
    }

    private void addEarnedBadge(List<Map<String, Object>> out, Map<String, Object> row, String key, String detail) {
        if (row == null) {
            return;
        }
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("key", key);
        item.put("title", row.get("title"));
        item.put("badgeType", row.get("badge_type"));
        item.put("badgeColor", row.get("badge_color"));
        item.put("detail", detail);
        out.add(item);
    }

    private Map<String, Object> closestDirectionChase(String uid,
                                                      List<Map<String, Object>> myGroups,
                                                      Map<String, String> catalogGroups) {
        if (myGroups.isEmpty()) {
            return null;
        }
        List<Map<String, Object>> candidates = myGroups.stream()
                .filter(g -> number(g.get("rank")) > 1)
                .collect(Collectors.toList());
        if (candidates.isEmpty()) {
            return null;
        }
        List<String> codes = candidates.stream()
                .map(g -> String.valueOf(g.get("groupCode")))
                .collect(Collectors.toList());
        String placeholders = String.join(",", Collections.nCopies(codes.size(), "?"));
        List<Map<String, Object>> leaders = jdbc.queryForList(
                "SELECT t.group_code, t.uid, t.solved, u.username, u.nickname " +
                "FROM user_algorithm_title t " +
                "JOIN user_info u ON u.uuid = t.uid " +
                "WHERE t.rank_no = 1 AND t.group_code IN (" + placeholders + ")",
                codes.toArray());
        Map<String, Map<String, Object>> leaderByGroup = new HashMap<>();
        for (Map<String, Object> l : leaders) {
            leaderByGroup.put(String.valueOf(l.get("group_code")), l);
        }

        Map<String, Object> best = null;
        int bestGap = Integer.MAX_VALUE;
        for (Map<String, Object> g : candidates) {
            String code = String.valueOf(g.get("groupCode"));
            Map<String, Object> leader = leaderByGroup.get(code);
            if (leader == null || uid.equals(leader.get("uid"))) {
                continue;
            }
            int mySolved = (int) number(g.get("solved"));
            int leaderSolved = (int) number(leader.get("solved"));
            int gap = Math.max(0, leaderSolved - mySolved);
            if (gap < bestGap) {
                bestGap = gap;
                Map<String, Object> chase = new LinkedHashMap<>();
                chase.put("groupCode", code);
                chase.put("groupName", catalogGroups.getOrDefault(code, code));
                chase.put("myRank", number(g.get("rank")));
                chase.put("mySolved", mySolved);
                chase.put("leaderSolved", leaderSolved);
                chase.put("gap", gap);
                chase.put("leaderUid", leader.get("uid"));
                chase.put("leaderUsername", leader.get("username"));
                chase.put("leaderNickname", leader.get("nickname"));
                best = chase;
            }
        }
        return best;
    }

    private int loadUserRating(String uid) {
        List<Integer> rows = jdbc.queryForList(
                "SELECT rating FROM site_rating_profile WHERE uid = ? AND type = 'contest'",
                Integer.class, uid);
        return rows.isEmpty() || rows.get(0) == null ? 0 : rows.get(0);
    }

    private Map<String, Object> loadPreference(String uid) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT display_mode, selected_key FROM user_honor_preference WHERE uid = ?", uid);
        Map<String, Object> pref = new HashMap<>();
        if (rows.isEmpty()) {
            pref.put("displayMode", MODE_AUTO);
            pref.put("selectedKey", null);
            return pref;
        }
        String mode = rows.get(0).get("display_mode") == null ? MODE_AUTO : String.valueOf(rows.get(0).get("display_mode"));
        pref.put("displayMode", mode);
        pref.put("selectedKey", rows.get(0).get("selected_key"));
        return pref;
    }

    @Transactional
    public Map<String, Object> updatePreference(String uid, String displayMode, String selectedKey) {
        String mode = displayMode == null ? MODE_AUTO : displayMode.trim().toUpperCase();
        if (!Arrays.asList(MODE_AUTO, MODE_SELECTED, MODE_HIDDEN).contains(mode)) {
            throw new IllegalArgumentException("displayMode 必须是 AUTO / SELECTED / HIDDEN");
        }
        String cleanKey = selectedKey == null ? null : selectedKey.trim();
        if (MODE_SELECTED.equals(mode)) {
            if (cleanKey == null || cleanKey.isEmpty() || PRIMARY.equals(cleanKey)) {
                throw new IllegalArgumentException("请选择一个已获得的标签");
            }
            Integer exists = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM user_algorithm_title WHERE uid = ? AND group_code = ?",
                    Integer.class, uid, cleanKey);
            if (exists == null || exists == 0) {
                throw new IllegalArgumentException("尚未获得所选标签: " + cleanKey);
            }
        } else {
            cleanKey = null;
        }
        jdbc.update("DELETE FROM user_honor_preference WHERE uid = ?", uid);
        jdbc.update("INSERT INTO user_honor_preference (uid, display_mode, selected_key) VALUES (?, ?, ?)",
                uid, mode, cleanKey);
        return displayTitleOf(uid);
    }

    public Map<String, Object> batchDisplayTitles(List<String> uids, List<String> usernames) {
        Set<String> targetUids = new LinkedHashSet<>();
        if (uids != null) {
            for (String u : uids) {
                if (u != null && !u.trim().isEmpty()) {
                    targetUids.add(u.trim());
                }
                if (targetUids.size() >= 200) {
                    break;
                }
            }
        }
        Map<String, String> uidToUsername = new HashMap<>();
        List<String> cleanUsernames = new ArrayList<>();
        if (usernames != null) {
            for (String n : usernames) {
                if (n != null && !n.trim().isEmpty()) {
                    cleanUsernames.add(n.trim());
                }
                if (cleanUsernames.size() >= 200) {
                    break;
                }
            }
        }
        if (!cleanUsernames.isEmpty()) {
            String ph = String.join(",", Collections.nCopies(cleanUsernames.size(), "?"));
            List<Map<String, Object>> uRows = jdbc.queryForList(
                    "SELECT uuid, username FROM user_info WHERE username IN (" + ph + ")",
                    cleanUsernames.toArray());
            for (Map<String, Object> r : uRows) {
                String uuid = String.valueOf(r.get("uuid"));
                String uname = String.valueOf(r.get("username"));
                targetUids.add(uuid);
                uidToUsername.put(uuid, uname);
            }
        }

        Map<String, Object> byUid = new LinkedHashMap<>();
        Map<String, Object> byUsername = new LinkedHashMap<>();
        if (!targetUids.isEmpty()) {
            List<String> uidList = new ArrayList<>(targetUids);
            String ph = String.join(",", Collections.nCopies(uidList.size(), "?"));

            List<Map<String, Object>> infoRows = jdbc.queryForList(
                    "SELECT uuid, username FROM user_info WHERE uuid IN (" + ph + ")",
                    uidList.toArray());
            for (Map<String, Object> r : infoRows) {
                uidToUsername.put(String.valueOf(r.get("uuid")), String.valueOf(r.get("username")));
            }

            List<Map<String, Object>> prefRows = jdbc.queryForList(
                    "SELECT uid, display_mode, selected_key FROM user_honor_preference WHERE uid IN (" + ph + ")",
                    uidList.toArray());
            Map<String, Map<String, Object>> prefByUid = new HashMap<>();
            for (Map<String, Object> r : prefRows) {
                prefByUid.put(String.valueOf(r.get("uid")), r);
            }

            List<Map<String, Object>> titleRows = jdbc.queryForList(
                    "SELECT uid, group_code, title, school, badge_type, badge_color " +
                    "FROM user_algorithm_title WHERE uid IN (" + ph + ")",
                    uidList.toArray());
            Map<String, Map<String, Map<String, Object>>> titlesByUid = new HashMap<>();
            for (Map<String, Object> r : titleRows) {
                titlesByUid.computeIfAbsent(String.valueOf(r.get("uid")), k -> new HashMap<>())
                        .put(String.valueOf(r.get("group_code")), r);
            }

            for (String uid : uidList) {
                Map<String, Map<String, Object>> userTitles = titlesByUid.get(uid);
                if (userTitles == null || !userTitles.containsKey(PRIMARY)) {
                    continue;
                }
                Map<String, Object> pref = prefByUid.get(uid);
                String mode = pref == null || pref.get("display_mode") == null
                        ? MODE_AUTO : String.valueOf(pref.get("display_mode"));
                if (MODE_HIDDEN.equals(mode)) {
                    continue;
                }
                String selectedKey = pref == null || pref.get("selected_key") == null
                        ? null : String.valueOf(pref.get("selected_key"));
                Map<String, Object> chosen = userTitles.get(PRIMARY);
                if (MODE_SELECTED.equals(mode) && selectedKey != null && userTitles.containsKey(selectedKey) && !PRIMARY.equals(selectedKey)) {
                    chosen = userTitles.get(selectedKey);
                }
                Map<String, Object> badge = new LinkedHashMap<>();
                badge.put("uid", uid);
                String uname = uidToUsername.get(uid);
                badge.put("username", uname);
                badge.put("title", chosen.get("title"));
                badge.put("school", chosen.get("school"));
                badge.put("badgeType", chosen.get("badge_type"));
                badge.put("badgeColor", chosen.get("badge_color"));
                byUid.put(uid, badge);
                if (uname != null) {
                    byUsername.put(uname, badge);
                }
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("byUid", byUid);
        out.put("byUsername", byUsername);
        return out;
    }
}
