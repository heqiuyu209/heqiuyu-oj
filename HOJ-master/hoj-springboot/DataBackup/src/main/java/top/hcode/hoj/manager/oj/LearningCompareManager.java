package top.hcode.hoj.manager.oj;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.pojo.vo.UserCalendarHeatmapVO;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

/** Read-only multi-user comparison aggregator (heatmap, evidence profile, contest rating, complementary problems). */
@Component
public class LearningCompareManager {
    private static final int MAX_USERS = 4;
    private static final int MAX_SOLVED_FETCH = 500;
    private static final int MAX_COMPLEMENTARY = 25;
    private static final List<String> SOURCES = Collections.unmodifiableList(
            Arrays.asList("ALL", "HOJ", "CODEFORCES", "ATCODER", "NOWCODER"));

    @Autowired private JdbcTemplate jdbc;
    @Autowired private AccountManager accountManager;
    @Autowired private LearningEvidenceManager evidence;
    @Autowired private SiteRatingManager siteRatingManager;

    protected LocalDate today() {
        return LocalDate.now();
    }

    protected long now() {
        return System.currentTimeMillis();
    }

    public List<Map<String, Object>> searchUsers(String keyword) {
        String trimmed = keyword == null ? "" : keyword.trim();
        if (trimmed.isEmpty()) {
            return jdbc.queryForList(
                    "SELECT uuid AS uid, username, nickname, avatar, title_name AS titleName, title_color AS titleColor "
                            + "FROM user_info WHERE status=0 ORDER BY gmt_modified DESC, username LIMIT 10");
        }
        if (trimmed.length() > 50) trimmed = trimmed.substring(0, 50);
        String escaped = trimmed.replace("!", "!!").replace("%", "!%").replace("_", "!_");
        String like = "%" + escaped + "%";
        return jdbc.queryForList(
                "SELECT uuid AS uid, username, nickname, avatar, title_name AS titleName, title_color AS titleColor "
                        + "FROM user_info WHERE status=0 AND (username LIKE ? ESCAPE '!' OR nickname LIKE ? ESCAPE '!') "
                        + "ORDER BY CASE WHEN username=? THEN 0 ELSE 1 END, username LIMIT 10",
                like, like, trimmed);
    }

    public Map<String, Object> compare(List<String> rawUsers) {
        List<String> keys = normalizeInputs(rawUsers);
        if (keys.isEmpty()) throw new ObjectiveException(400, "请至少选择 1 位用户进行对比");
        if (keys.size() > MAX_USERS) throw new ObjectiveException(400, "最多支持同时对比 4 位用户");

        List<Map<String, Object>> resolvedRows = new ArrayList<>();
        Set<String> seenUids = new LinkedHashSet<>();
        for (String key : keys) {
            List<Map<String, Object>> found = jdbc.queryForList(
                    "SELECT uuid AS uid, username, nickname, avatar, title_name AS titleName, title_color AS titleColor "
                            + "FROM user_info WHERE status=0 AND (uuid=? OR username=?) LIMIT 1",
                    key, key);
            if (found.isEmpty()) {
                throw new ObjectiveException(404, "未找到可用用户：" + key);
            }
            Map<String, Object> row = found.get(0);
            String uid = (String) row.get("uid");
            if (seenUids.add(uid)) {
                resolvedRows.add(row);
            }
        }
        if (resolvedRows.size() > MAX_USERS) {
            throw new ObjectiveException(400, "最多支持同时对比 4 位用户");
        }

        LocalDate today = today();
        List<Map<String, Object>> userEntries = new ArrayList<>();
        List<SolvedSnapshot> solvedSnapshots = new ArrayList<>();

        for (Map<String, Object> info : resolvedRows) {
            String uid = (String) info.get("uid");
            String username = (String) info.get("username");

            UserCalendarHeatmapVO heatmapVo = loadHeatmap(uid);
            Map<String, Object> heatmapSummary = summarizeHeatmap(heatmapVo, today);
            Map<String, Object> evidenceProfile = evidence.profile(uid);
            Map<String, Object> ratingProfile = siteRatingManager.profile(uid, "contest");
            List<Map<String, Object>> solvedRows = loadPublicSolvedProblems(uid);

            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("uid", uid);
            entry.put("username", username);
            entry.put("nickname", info.get("nickname"));
            entry.put("avatar", info.get("avatar"));
            entry.put("titleName", info.get("titleName"));
            entry.put("titleColor", info.get("titleColor"));
            entry.put("heatmap", heatmapSummary);
            entry.put("evidence", evidenceProfile);
            entry.put("rating", ratingProfile);
            entry.put("publicSolvedCount", solvedRows.size());
            userEntries.add(entry);

            solvedSnapshots.add(new SolvedSnapshot(uid, username, solvedRows));
        }

        Map<String, Object> comp = buildComplementaryProblems(solvedSnapshots);
        @SuppressWarnings("unchecked")
        Map<String, List<Map<String, Object>>> exclusiveByUid =
                (Map<String, List<Map<String, Object>>>) comp.get("exclusiveByUid");
        for (Map<String, Object> entry : userEntries) {
            String uid = (String) entry.get("uid");
            entry.put("exclusiveToOthers", exclusiveByUid.getOrDefault(uid, Collections.emptyList()));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("users", userEntries);
        result.put("commonSolvedCount", comp.get("commonSolvedCount"));
        result.put("generatedAt", now());
        return result;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> aiMaterial(List<String> uids, String requestedSource) {
        String source = requestedSource == null || requestedSource.trim().isEmpty()
                ? "ALL" : requestedSource.trim().toUpperCase(Locale.ROOT);
        if (!SOURCES.contains(source)) {
            throw new ObjectiveException(400, "不支持的对比来源：" + source);
        }
        Map<String, Object> full = compare(uids);
        List<Map<String, Object>> users = (List<Map<String, Object>>) full.get("users");
        if (users == null || users.size() < 2) {
            throw new ObjectiveException(400, "请至少选择 2 位不同用户进行 AI 对比分析");
        }

        List<Map<String, Object>> compactUsers = new ArrayList<>();
        for (Map<String, Object> u : users) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("uid", u.get("uid"));
            item.put("username", u.get("username"));
            item.put("nickname", u.get("nickname"));

            Map<String, Object> rawHeat = (Map<String, Object>) u.get("heatmap");
            Map<String, Object> heat = new LinkedHashMap<>();
            if (rawHeat != null) {
                heat.put("activeDays365", rawHeat.get("activeDays365"));
                heat.put("activeDays90", rawHeat.get("activeDays90"));
                heat.put("activeDays30", rawHeat.get("activeDays30"));
                heat.put("submissions365", rawHeat.get("submissions365"));
                heat.put("submissions30", rawHeat.get("submissions30"));
                heat.put("currentStreak", rawHeat.get("currentStreak"));
                heat.put("longestStreak", rawHeat.get("longestStreak"));
            }
            item.put("heatmap", heat);

            Map<String, Object> rawRating = (Map<String, Object>) u.get("rating");
            Map<String, Object> rating = new LinkedHashMap<>();
            if (rawRating != null) {
                rating.put("contestRating", rawRating.get("contestRating"));
                rating.put("contestPeak", rawRating.get("contestPeak"));
                rating.put("contestCount", rawRating.get("contestCount"));
                List<Map<String, Object>> history = (List<Map<String, Object>>) rawRating.get("history");
                if (history != null && !history.isEmpty()) {
                    rating.put("recentHistory", history.subList(0, Math.min(5, history.size())));
                }
            }
            item.put("rating", rating);

            Map<String, Object> ev = (Map<String, Object>) u.get("evidence");
            item.put("evidenceView", extractSourceView(ev, source));
            item.put("publicSolvedCount", u.get("publicSolvedCount"));
            List<Map<String, Object>> excl = (List<Map<String, Object>>) u.get("exclusiveToOthers");
            if (excl != null && !excl.isEmpty()) {
                item.put("recommendedFromPeersCount", excl.size());
                item.put("samplePeerProblems", excl.subList(0, Math.min(8, excl.size())));
            }
            compactUsers.add(item);
        }

        Map<String, Object> material = new LinkedHashMap<>();
        material.put("source", source);
        material.put("commonSolvedCount", full.get("commonSolvedCount"));
        material.put("users", compactUsers);
        return material;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> extractSourceView(Map<String, Object> evidenceProfile, String source) {
        if (evidenceProfile == null) return Collections.emptyMap();
        if ("ALL".equals(source)) {
            return (Map<String, Object>) evidenceProfile.get("combined");
        }
        List<Map<String, Object>> sources = (List<Map<String, Object>>) evidenceProfile.get("sources");
        if (sources == null) return Collections.emptyMap();
        for (Map<String, Object> view : sources) {
            if (source.equals(view.get("source"))) return view;
        }
        return Collections.emptyMap();
    }

    private UserCalendarHeatmapVO loadHeatmap(String uid) {
        try {
            UserCalendarHeatmapVO vo = accountManager.getUserCalendarHeatmap(uid, null);
            return vo == null ? new UserCalendarHeatmapVO() : vo;
        } catch (StatusFailException e) {
            UserCalendarHeatmapVO fallback = new UserCalendarHeatmapVO();
            fallback.setEndDate(today().toString());
            fallback.setDataList(Collections.<HashMap<String, Object>>emptyList());
            return fallback;
        }
    }

    private List<Map<String, Object>> loadPublicSolvedProblems(String uid) {
        return jdbc.queryForList(
                "SELECT p.id, p.problem_id AS problemId, p.title, p.difficulty, MAX(j.submit_time) AS solvedAt "
                        + "FROM judge j JOIN problem p ON p.id=j.pid "
                        + "WHERE j.uid=? AND j.status=0 AND j.cid=0 AND j.gid IS NULL "
                        + "AND p.auth=1 AND (p.is_group=0 OR p.is_group IS NULL) AND p.gid IS NULL "
                        + "GROUP BY p.id, p.problem_id, p.title, p.difficulty "
                        + "ORDER BY solvedAt DESC, p.id DESC LIMIT ?",
                uid, MAX_SOLVED_FETCH);
    }

    private static List<String> normalizeInputs(List<String> rawUsers) {
        if (rawUsers == null) return Collections.emptyList();
        Set<String> dedup = new LinkedHashSet<>();
        for (String item : rawUsers) {
            if (item == null) continue;
            String trimmed = item.trim();
            if (!trimmed.isEmpty()) dedup.add(trimmed);
        }
        return new ArrayList<>(dedup);
    }

    static Map<String, Object> summarizeHeatmap(UserCalendarHeatmapVO vo, LocalDate today) {
        LocalDate end = today != null ? today : LocalDate.now();
        if (vo != null && vo.getEndDate() != null && !vo.getEndDate().trim().isEmpty()) {
            try {
                end = LocalDate.parse(vo.getEndDate().trim());
            } catch (DateTimeParseException ignored) {
                // Keep provided today fallback
            }
        }
        List<HashMap<String, Object>> rawList = vo != null && vo.getDataList() != null
                ? vo.getDataList() : Collections.<HashMap<String, Object>>emptyList();

        Map<LocalDate, Integer> countsByDay = new TreeMap<>();
        for (HashMap<String, Object> item : rawList) {
            if (item == null) continue;
            Object dateObj = item.get("date");
            Object countObj = item.get("count");
            if (!(dateObj instanceof String) || !(countObj instanceof Number)) continue;
            int count = ((Number) countObj).intValue();
            if (count <= 0) continue;
            try {
                LocalDate day = LocalDate.parse(((String) dateObj).trim());
                if (!day.isAfter(end)) {
                    countsByDay.merge(day, count, Integer::sum);
                }
            } catch (DateTimeParseException ignored) {
                // Ignore malformed date rows
            }
        }

        LocalDate min365 = end.minusDays(364);
        LocalDate min90 = end.minusDays(89);
        LocalDate min30 = end.minusDays(29);
        int active365 = 0, active90 = 0, active30 = 0;
        long submissions365 = 0L, submissions30 = 0L;

        for (Map.Entry<LocalDate, Integer> e : countsByDay.entrySet()) {
            LocalDate d = e.getKey();
            int c = e.getValue();
            if (!d.isBefore(min365)) {
                active365++;
                submissions365 += c;
            }
            if (!d.isBefore(min90)) active90++;
            if (!d.isBefore(min30)) {
                active30++;
                submissions30 += c;
            }
        }

        int longestStreak = 0;
        int run = 0;
        LocalDate prev = null;
        for (LocalDate d : countsByDay.keySet()) {
            if (d.isBefore(min365)) continue;
            if (prev != null && prev.plusDays(1).equals(d)) {
                run++;
            } else {
                run = 1;
            }
            if (run > longestStreak) longestStreak = run;
            prev = d;
        }

        int currentStreak = 0;
        LocalDate cursor = countsByDay.containsKey(end) ? end
                : countsByDay.containsKey(end.minusDays(1)) ? end.minusDays(1) : null;
        while (cursor != null && !cursor.isBefore(min365) && countsByDay.containsKey(cursor)) {
            currentStreak++;
            cursor = cursor.minusDays(1);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("endDate", end.toString());
        summary.put("dataList", rawList);
        summary.put("activeDays365", active365);
        summary.put("activeDays90", active90);
        summary.put("activeDays30", active30);
        summary.put("submissions365", submissions365);
        summary.put("submissions30", submissions30);
        summary.put("currentStreak", currentStreak);
        summary.put("longestStreak", longestStreak);
        return summary;
    }

    static final class SolvedSnapshot {
        final String uid;
        final String username;
        final List<Map<String, Object>> solved;

        SolvedSnapshot(String uid, String username, List<Map<String, Object>> solved) {
            this.uid = uid;
            this.username = username;
            this.solved = solved == null ? Collections.<Map<String, Object>>emptyList() : solved;
        }
    }

    static Map<String, Object> buildComplementaryProblems(List<SolvedSnapshot> users) {
        Map<String, Set<String>> solvedIdsByUid = new LinkedHashMap<>();
        Map<String, Map<String, Object>> problemMeta = new LinkedHashMap<>();
        Map<String, List<String>> solversByProblemId = new LinkedHashMap<>();

        for (SolvedSnapshot u : users) {
            Set<String> ids = new LinkedHashSet<>();
            for (Map<String, Object> p : u.solved) {
                String problemId = p == null ? null : (String) p.get("problemId");
                if (problemId == null || problemId.trim().isEmpty()) continue;
                if (ids.add(problemId)) {
                    problemMeta.putIfAbsent(problemId, p);
                    solversByProblemId.computeIfAbsent(problemId, k -> new ArrayList<String>()).add(u.username);
                }
            }
            solvedIdsByUid.put(u.uid, ids);
        }

        int commonCount = 0;
        if (users.size() >= 2) {
            Set<String> intersection = new LinkedHashSet<>(solvedIdsByUid.get(users.get(0).uid));
            for (int i = 1; i < users.size(); i++) {
                intersection.retainAll(solvedIdsByUid.get(users.get(i).uid));
            }
            commonCount = intersection.size();
        }

        Map<String, List<Map<String, Object>>> exclusiveByUid = new LinkedHashMap<>();
        for (SolvedSnapshot target : users) {
            Set<String> targetSolved = solvedIdsByUid.get(target.uid);
            List<Map<String, Object>> candidates = new ArrayList<>();
            for (Map.Entry<String, Map<String, Object>> entry : problemMeta.entrySet()) {
                String pid = entry.getKey();
                if (targetSolved.contains(pid)) continue;
                List<String> solvers = solversByProblemId.getOrDefault(pid, Collections.<String>emptyList());
                if (solvers.isEmpty()) continue;
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("problemId", pid);
                item.put("title", entry.getValue().get("title"));
                item.put("difficulty", entry.getValue().get("difficulty"));
                item.put("solvedBy", solvers);
                candidates.add(item);
            }
            candidates.sort((a, b) -> {
                @SuppressWarnings("unchecked")
                int sa = ((List<String>) a.get("solvedBy")).size();
                @SuppressWarnings("unchecked")
                int sb = ((List<String>) b.get("solvedBy")).size();
                return Integer.compare(sb, sa);
            });
            exclusiveByUid.put(target.uid,
                    candidates.size() > MAX_COMPLEMENTARY
                            ? new ArrayList<>(candidates.subList(0, MAX_COMPLEMENTARY))
                            : candidates);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("commonSolvedCount", commonCount);
        out.put("exclusiveByUid", exclusiveByUid);
        return out;
    }
}
