package top.hcode.hoj.manager.oj;

import org.apache.shiro.SecurityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.common.exception.StatusForbiddenException;
import top.hcode.hoj.dao.contest.ContestEntityService;
import top.hcode.hoj.pojo.entity.contest.Contest;
import top.hcode.hoj.pojo.vo.ACMContestRankVO;
import top.hcode.hoj.pojo.vo.OIContestRankVO;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.validator.ContestValidator;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class SiteRatingPredictionManager {
    private static final long CACHE_TTL_MS = 30_000L;
    private static final int MAX_CACHE_ENTRIES = 128;
    private static final int MAX_REQUESTED_UIDS = 200;
    private static final int MAX_UNFILTERED_ITEMS = 500;

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ContestEntityService contests;
    @Autowired private ContestCalculateRankManager ranks;
    @Autowired private MixedContestRankManager mixedRanks;
    @Autowired private ContestValidator contestValidator;
    @Autowired private SiteRatingManager siteRatingManager;

    private final ConcurrentHashMap<String, CacheEntry> cache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Object> keyLocks = new ConcurrentHashMap<>();

    protected AccountProfile currentUser() {
        return (AccountProfile) SecurityUtils.getSubject().getPrincipal();
    }

    protected boolean isRoot() {
        return SecurityUtils.getSubject().hasRole("root");
    }

    protected long now() {
        return System.currentTimeMillis();
    }

    private static final class CacheEntry {
        final String status;
        final int participantCount;
        final int initialRating;
        final long computedAt;
        final Map<String, Map<String, Object>> items;

        CacheEntry(String status, int participantCount, int initialRating, long computedAt,
                   Map<String, Map<String, Object>> items) {
            this.status = status;
            this.participantCount = participantCount;
            this.initialRating = initialRating;
            this.computedAt = computedAt;
            this.items = Collections.unmodifiableMap(items);
        }
    }

    public Map<String, Object> predictContest(Long cid, Boolean forceRefresh, List<String> requestedUids) {
        if (cid == null) {
            throw new ObjectiveException(400, "比赛 ID 不能为空");
        }
        AccountProfile actor = currentUser();
        if (actor == null || actor.getUid() == null) {
            throw new ObjectiveException(401, "请先登录后查看涨分预测");
        }
        boolean root = isRoot();
        Contest contest = contests.getById(cid);
        if (contest == null) {
            throw new ObjectiveException(404, "对不起，该比赛不存在！");
        }
        try {
            contestValidator.validateContestAuth(contest, actor, root);
        } catch (StatusFailException e) {
            throw new ObjectiveException(400, e.getMessage());
        } catch (StatusForbiddenException e) {
            throw new ObjectiveException(403, e.getMessage());
        }

        SiteRatingCalculator.Parameters parameters = siteRatingManager.currentParameters();
        if (!Boolean.TRUE.equals(contest.getRated())
                || !Boolean.TRUE.equals(contest.getVisible())
                || Boolean.TRUE.equals(contest.getIsGroup())
                || contest.getGid() != null) {
            return unratedResponse(parameters.initialRating);
        }

        boolean sealed = contest.getSealRank() != null
                && contestValidator.isSealRank(actor.getUid(), contest, Boolean.TRUE.equals(forceRefresh), root);

        if (!sealed) {
            List<Map<String, Object>> settled = jdbc.queryForList(
                    "SELECT uid, old_rating AS oldRating, rating AS newRating, delta, place "
                            + "FROM site_rating_history WHERE type='contest' AND source_key=?",
                    "CONTEST:" + cid);
            if (!settled.isEmpty()) {
                Map<String, Map<String, Object>> allItems = new LinkedHashMap<>();
                for (Map<String, Object> row : settled) {
                    String uid = (String) row.get("uid");
                    if (uid == null) continue;
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("uid", uid);
                    item.put("oldRating", ((Number) row.get("oldRating")).intValue());
                    item.put("delta", ((Number) row.get("delta")).intValue());
                    item.put("newRating", ((Number) row.get("newRating")).intValue());
                    item.put("place", row.get("place") == null ? null : ((Number) row.get("place")).doubleValue());
                    item.put("settled", true);
                    allItems.put(uid, Collections.unmodifiableMap(item));
                }
                Date settledAt = latestSettlementTime();
                return buildResponse(
                        "FINAL",
                        true,
                        false,
                        allItems.size(),
                        parameters.initialRating,
                        settledAt == null ? now() : settledAt.getTime(),
                        allItems,
                        actor.getUid(),
                        requestedUids);
            }
        }

        boolean bypassCache = Boolean.TRUE.equals(forceRefresh) && (root || Objects.equals(contest.getUid(), actor.getUid()));
        CacheEntry entry = loadOrCompute(contest, sealed, bypassCache, parameters);
        return buildResponse(
                entry.status,
                false,
                sealed,
                entry.participantCount,
                entry.initialRating,
                entry.computedAt,
                entry.items,
                actor.getUid(),
                requestedUids);
    }

    private CacheEntry loadOrCompute(Contest contest, boolean sealed, boolean bypassCache, SiteRatingCalculator.Parameters parameters) {
        String key = contest.getId() + ":" + (sealed ? "S" : "R");
        long currentTime = now();
        if (!bypassCache) {
            CacheEntry existing = cache.get(key);
            if (existing != null && currentTime - existing.computedAt < CACHE_TTL_MS && existing.initialRating == parameters.initialRating) {
                return existing;
            }
        }
        Object lock = keyLocks.computeIfAbsent(key, k -> new Object());
        synchronized (lock) {
            currentTime = now();
            if (!bypassCache) {
                CacheEntry existing = cache.get(key);
                if (existing != null && currentTime - existing.computedAt < CACHE_TTL_MS && existing.initialRating == parameters.initialRating) {
                    return existing;
                }
            }
            CacheEntry computed = computeSnapshot(contest, sealed, parameters, currentTime);
            pruneCacheIfNeeded(currentTime);
            cache.put(key, computed);
            return computed;
        }
    }

    private void pruneCacheIfNeeded(long currentTime) {
        if (cache.size() < MAX_CACHE_ENTRIES) return;
        for (Map.Entry<String, CacheEntry> e : cache.entrySet()) {
            if (currentTime - e.getValue().computedAt >= CACHE_TTL_MS && cache.remove(e.getKey(), e.getValue())) {
                keyLocks.remove(e.getKey());
            }
        }
        if (cache.size() >= MAX_CACHE_ENTRIES) {
            cache.clear();
            keyLocks.clear();
        }
    }

    private CacheEntry computeSnapshot(Contest contest, boolean sealed, SiteRatingCalculator.Parameters parameters, long computedAt) {
        Set<String> active = new HashSet<>(jdbc.queryForList(SiteRatingManager.ACTIVE, String.class));
        List<Map<String, Object>> raw = fetchStandings(contest, sealed);
        List<Map<String, Object>> eligibleRows = new ArrayList<>();
        Set<String> seenUids = new HashSet<>();
        for (Map<String, Object> row : raw) {
            if (row == null) continue;
            String uid = (String) row.get("uid");
            Object rankObj = row.get("rank");
            int rankVal = rankObj instanceof Number ? ((Number) rankObj).intValue() : -1;
            if (uid == null || !active.contains(uid) || Objects.equals(contest.getUid(), uid) || rankVal <= 0) {
                continue;
            }
            if (seenUids.add(uid)) {
                eligibleRows.add(row);
            }
        }
        if (eligibleRows.size() < 2) {
            return new CacheEntry("INSUFFICIENT", eligibleRows.size(), parameters.initialRating, computedAt, Collections.<String, Map<String, Object>>emptyMap());
        }

        List<String> participantUids = new ArrayList<>(eligibleRows.size());
        for (Map<String, Object> row : eligibleRows) {
            participantUids.add((String) row.get("uid"));
        }
        Map<String, Integer> priorRating = new HashMap<>();
        Map<String, Integer> priorCount = new HashMap<>();
        loadPriorProfiles(participantUids, priorRating, priorCount);

        List<SiteRatingCalculator.Player> players = new ArrayList<>();
        for (int begin = 0; begin < eligibleRows.size(); ) {
            int end = begin + 1;
            while (end < eligibleRows.size() && Objects.equals(eligibleRows.get(begin).get("rank"), eligibleRows.get(end).get("rank"))) {
                end++;
            }
            double place = (begin + 1 + end) / 2.0;
            for (int i = begin; i < end; i++) {
                String uid = (String) eligibleRows.get(i).get("uid");
                int rating = priorRating.getOrDefault(uid, parameters.initialRating);
                int count = priorCount.getOrDefault(uid, 0);
                players.add(new SiteRatingCalculator.Player(uid, rating, place, count));
            }
            begin = end;
        }

        Map<String, Integer> deltas = SiteRatingCalculator.contest(players, parameters);
        Map<String, Map<String, Object>> items = new LinkedHashMap<>();
        for (SiteRatingCalculator.Player player : players) {
            int delta = deltas.getOrDefault(player.uid, 0);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("uid", player.uid);
            item.put("oldRating", player.rating);
            item.put("delta", delta);
            item.put("newRating", player.rating + delta);
            item.put("place", player.place);
            item.put("ratedCount", player.ratedCount);
            item.put("settled", false);
            items.put(player.uid, Collections.unmodifiableMap(item));
        }
        String status = sealed ? "SEALED" : "LIVE";
        return new CacheEntry(status, players.size(), parameters.initialRating, computedAt, items);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> fetchStandings(Contest contest, boolean sealed) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM contest_paper WHERE contest_id=?", Integer.class, contest.getId()) > 0) {
            return (List<Map<String, Object>>) mixedRanks.calculate(contest, sealed).get("records");
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        if (Objects.equals(contest.getType(), 0)) {
            for (ACMContestRankVO row : ranks.calcACMRank(sealed, true, contest, null, null, null, false)) {
                rows.add(rankRow(row.getUid(), row.getRank()));
            }
        } else {
            for (OIContestRankVO row : ranks.calcOIRank(sealed, true, contest, null, null, null, false)) {
                rows.add(rankRow(row.getUid(), row.getRank()));
            }
        }
        return rows;
    }

    private void loadPriorProfiles(List<String> uids, Map<String, Integer> priorRating, Map<String, Integer> priorCount) {
        final int batchSize = 500;
        for (int start = 0; start < uids.size(); start += batchSize) {
            List<String> batch = uids.subList(start, Math.min(uids.size(), start + batchSize));
            if (batch.isEmpty()) continue;
            String placeholders = String.join(",", Collections.nCopies(batch.size(), "?"));
            Object[] params = new Object[batch.size()];
            for (int i = 0; i < batch.size(); i++) {
                params[i] = batch.get(i);
            }
            String sql = "SELECT uid, rating, rated_count AS ratedCount FROM site_rating_profile "
                    + "WHERE type='contest' AND uid IN (" + placeholders + ")";
            for (Map<String, Object> row : jdbc.queryForList(sql, params)) {
                String uid = (String) row.get("uid");
                if (uid == null) continue;
                Number rating = (Number) row.get("rating");
                Number count = (Number) row.get("ratedCount");
                if (rating != null) priorRating.put(uid, rating.intValue());
                if (count != null) priorCount.put(uid, Math.max(0, count.intValue()));
            }
        }
    }

    private static Map<String, Object> rankRow(String uid, Integer rank) {
        Map<String, Object> row = new HashMap<>();
        row.put("uid", uid);
        row.put("rank", rank);
        return row;
    }

    private Date latestSettlementTime() {
        List<Date> dates = jdbc.queryForList("SELECT updated_at FROM site_rating_lock WHERE id=1", Date.class);
        return dates.isEmpty() ? null : dates.get(0);
    }

    private static Map<String, Object> unratedResponse(int initialRating) {
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("eligible", false);
        res.put("settled", false);
        res.put("sealed", false);
        res.put("status", "UNRATED");
        res.put("reason", "该比赛未开启站内计分（仅公开非团队计分赛参与 Rating 计算）");
        res.put("participantCount", 0);
        res.put("initialRating", initialRating);
        res.put("updatedAt", null);
        res.put("self", null);
        res.put("items", Collections.emptyMap());
        return res;
    }

    private static Map<String, Object> buildResponse(
            String status,
            boolean settled,
            boolean sealed,
            int participantCount,
            int initialRating,
            long updatedAt,
            Map<String, Map<String, Object>> allItems,
            String actorUid,
            List<String> requestedUids) {
        Map<String, Map<String, Object>> filtered = new LinkedHashMap<>();
        if (requestedUids != null && !requestedUids.isEmpty()) {
            Set<String> allow = new LinkedHashSet<>();
            for (String raw : requestedUids) {
                if (raw == null) continue;
                String trimmed = raw.trim();
                if (!trimmed.isEmpty() && allow.size() < MAX_REQUESTED_UIDS) {
                    allow.add(trimmed);
                }
            }
            if (actorUid != null) allow.add(actorUid);
            for (String uid : allow) {
                Map<String, Object> item = allItems.get(uid);
                if (item != null) filtered.put(uid, item);
            }
        } else {
            int count = 0;
            for (Map.Entry<String, Map<String, Object>> e : allItems.entrySet()) {
                if (count < MAX_UNFILTERED_ITEMS || Objects.equals(actorUid, e.getKey())) {
                    filtered.put(e.getKey(), e.getValue());
                    count++;
                }
            }
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("eligible", true);
        res.put("settled", settled);
        res.put("sealed", sealed);
        res.put("status", status);
        res.put("participantCount", participantCount);
        res.put("initialRating", initialRating);
        res.put("updatedAt", updatedAt);
        res.put("self", actorUid == null ? null : allItems.get(actorUid));
        res.put("items", filtered);
        return res;
    }
}
