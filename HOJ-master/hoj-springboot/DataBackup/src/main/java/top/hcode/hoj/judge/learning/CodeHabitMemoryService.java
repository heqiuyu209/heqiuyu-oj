package top.hcode.hoj.judge.learning;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class CodeHabitMemoryService {

    private static final Logger LOG = LoggerFactory.getLogger(CodeHabitMemoryService.class);
    static final int GRADUATION_STREAK = 2;
    private static final long DECAY_RECENT_MS = 14L * 24 * 3600 * 1000;
    private static final long DECAY_ACTIVE_MS = 60L * 24 * 3600 * 1000;

    private final JdbcTemplate jdbc;

    public CodeHabitMemoryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void processSubmission(long submitId, long verdictRevision) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT j.uid, j.pid, j.code, j.language, j.status, j.cid, j.gid, j.paper_run_id, "
                        + "p.description, p.input, p.output, p.hint "
                        + "FROM judge j LEFT JOIN problem p ON p.id = j.pid WHERE j.submit_id = ?",
                submitId);
        if (rows.isEmpty()) {
            return;
        }
        Map<String, Object> row = rows.get(0);
        long cid = longVal(row.get("cid"));
        if (cid != 0L || row.get("gid") != null || row.get("paper_run_id") != null) {
            return;
        }
        String uid = strVal(row.get("uid"));
        long pid = longVal(row.get("pid"));
        String language = strVal(row.get("language"));
        String code = strVal(row.get("code"));
        Integer status = row.get("status") instanceof Number ? ((Number) row.get("status")).intValue() : null;
        if (uid.isEmpty() || pid <= 0 || status == null) {
            return;
        }

        String problemText = strVal(row.get("description")) + "\n" + strVal(row.get("input"))
                + "\n" + strVal(row.get("output")) + "\n" + strVal(row.get("hint"));
        CppCodeHabitInspector.Inspection inspection = CppCodeHabitInspector.inspectSubmission(
                language, code, status, problemText);
        if (!inspection.analyzed) {
            return;
        }

        updateCodeStyle(uid, inspection.style);

        long owner;
        try {
            owner = SemanticClaimStore.uidOf(jdbc, uid);
        } catch (Exception e) {
            LOG.debug("Skip habit memory for uid {}: {}", uid, e.getMessage());
            return;
        }

        for (CppCodeHabitInspector.Hit hit : inspection.violations) {
            recordViolation(owner, pid, submitId, verdictRevision, hit);
        }
        for (String positiveKey : inspection.positiveHabitKeys) {
            recordPositivePass(owner, pid, submitId, verdictRevision, positiveKey);
        }
    }

    private void updateCodeStyle(String uid, CppCodeHabitInspector.StyleObservation obs) {
        if (obs == null) {
            return;
        }
        int vec = obs.usesVector ? 1 : 0;
        int arr = obs.usesStaticArray ? 1 : 0;
        int fio = obs.usesFastIo ? 1 : 0;
        int ll = obs.usesLongLong ? 1 : 0;

        jdbc.update(
                "INSERT INTO user_code_style_profile "
                        + "(uid, sample_count, stl_vector_cnt, static_array_cnt, fast_io_cnt, long_long_cnt, preferred_style, updated_at) "
                        + "VALUES (?, 1, ?, ?, ?, ?, 'UNKNOWN', NOW()) "
                        + "ON DUPLICATE KEY UPDATE "
                        + "sample_count = sample_count + 1, "
                        + "stl_vector_cnt = stl_vector_cnt + VALUES(stl_vector_cnt), "
                        + "static_array_cnt = static_array_cnt + VALUES(static_array_cnt), "
                        + "fast_io_cnt = fast_io_cnt + VALUES(fast_io_cnt), "
                        + "long_long_cnt = long_long_cnt + VALUES(long_long_cnt), "
                        + "updated_at = NOW()",
                uid, vec, arr, fio, ll);

        List<Map<String, Object>> stats = jdbc.queryForList(
                "SELECT sample_count, stl_vector_cnt, static_array_cnt FROM user_code_style_profile WHERE uid = ?",
                uid);
        if (!stats.isEmpty()) {
            Map<String, Object> s = stats.get(0);
            int samples = (int) longVal(s.get("sample_count"));
            int stlCnt = (int) longVal(s.get("stl_vector_cnt"));
            int arrCnt = (int) longVal(s.get("static_array_cnt"));
            String preferred = classifyStyle(samples, stlCnt, arrCnt);
            jdbc.update("UPDATE user_code_style_profile SET preferred_style = ? WHERE uid = ?", preferred, uid);
        }
    }

    static String classifyStyle(int samples, int stlCnt, int staticArrCnt) {
        if (samples < 3) {
            return "UNKNOWN";
        }
        if (stlCnt >= 3 && stlCnt >= staticArrCnt * 2) {
            return "STL";
        }
        if (staticArrCnt >= 3 && staticArrCnt >= stlCnt * 2) {
            return "STATIC_ARRAY";
        }
        return "MIXED";
    }

    private void recordViolation(long owner, long pid, long submitId, long verdictRevision, CppCodeHabitInspector.Hit hit) {
        CppCodeHabitInspector.HabitMeta meta = CppCodeHabitInspector.metaOf(hit.habitKey);
        String title = meta != null ? meta.title : hit.habitKey;

        List<Map<String, Object>> existing = jdbc.queryForList(
                "SELECT id FROM learning_claim WHERE uid = ? AND habit_key = ? ORDER BY id ASC LIMIT 1",
                owner, hit.habitKey);
        long claimId;
        if (existing.isEmpty()) {
            jdbc.update(
                    "INSERT INTO learning_claim "
                            + "(uid, claim_type, habit_key, title, scope_kind, scope_ref, diagnostic_coverage, status, "
                            + "pass_streak, last_pass_pid, version, event_at, last_triggered_at, recorded_at, updated_at) "
                            + "VALUES (?, 1, ?, ?, 1, ?, NULL, ?, 0, NULL, 1, NOW(), NOW(), NOW(), NOW())",
                    owner, hit.habitKey, title, pid, SemanticClaimStore.PENDING);
            List<Long> ids = jdbc.queryForList(
                    "SELECT id FROM learning_claim WHERE uid = ? AND habit_key = ? ORDER BY id ASC LIMIT 1",
                    Long.class, owner, hit.habitKey);
            if (ids.isEmpty()) {
                return;
            }
            claimId = ids.get(0);
        } else {
            claimId = longVal(existing.get(0).get("id"));
            int nextStatus = SemanticClaimStore.REPRODUCED;
            jdbc.update(
                    "UPDATE learning_claim SET status = ?, pass_streak = 0, last_pass_pid = NULL, "
                            + "scope_ref = ?, last_triggered_at = NOW(), event_at = NOW(), "
                            + "version = version + 1, updated_at = NOW() WHERE id = ?",
                    nextStatus, pid, claimId);
        }

        jdbc.update(
                "INSERT INTO learning_claim_evidence "
                        + "(claim_id, evidence_kind, evidence_ref, verdict_revision, supports, scope_note, recorded_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, NOW()) "
                        + "ON DUPLICATE KEY UPDATE verdict_revision = VALUES(verdict_revision), "
                        + "supports = VALUES(supports), scope_note = VALUES(scope_note)",
                claimId, SemanticClaimStore.EVIDENCE_SUBMIT, String.valueOf(submitId),
                verdictRevision, SemanticClaimStore.SUPPORTS, SemanticClaimStore.truncate(hit.detail, 200));
    }

    private void recordPositivePass(long owner, long pid, long submitId, long verdictRevision, String habitKey) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, scope_ref, pass_streak, last_pass_pid, status FROM learning_claim "
                        + "WHERE uid = ? AND habit_key = ? AND status < ? ORDER BY id ASC LIMIT 1",
                owner, habitKey, SemanticClaimStore.RESOLVED);
        if (rows.isEmpty()) {
            return;
        }
        Map<String, Object> claim = rows.get(0);
        long claimId = longVal(claim.get("id"));
        Long triggerPid = claim.get("scope_ref") instanceof Number ? ((Number) claim.get("scope_ref")).longValue() : null;
        Long lastPassPid = claim.get("last_pass_pid") instanceof Number ? ((Number) claim.get("last_pass_pid")).longValue() : null;
        if ((triggerPid != null && triggerPid == pid) || (lastPassPid != null && lastPassPid == pid)) {
            return;
        }

        int nextStreak = (int) longVal(claim.get("pass_streak")) + 1;
        int nextStatus = nextStreak >= GRADUATION_STREAK
                ? SemanticClaimStore.RESOLVED
                : SemanticClaimStore.REVERIFIED;

        jdbc.update(
                "UPDATE learning_claim SET pass_streak = ?, last_pass_pid = ?, status = ?, "
                        + "version = version + 1, updated_at = NOW() WHERE id = ?",
                nextStreak, pid, nextStatus, claimId);

        String note = nextStreak >= GRADUATION_STREAK
                ? "跨题正向复验达标 (" + nextStreak + "/" + GRADUATION_STREAK + ")，自动毕业"
                : "跨题正向复验通过 (" + nextStreak + "/" + GRADUATION_STREAK + ")";
        jdbc.update(
                "INSERT INTO learning_claim_evidence "
                        + "(claim_id, evidence_kind, evidence_ref, verdict_revision, supports, scope_note, recorded_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, NOW()) "
                        + "ON DUPLICATE KEY UPDATE scope_note = VALUES(scope_note)",
                claimId, SemanticClaimStore.EVIDENCE_ACTION, "pass:" + submitId,
                verdictRevision, SemanticClaimStore.SUPPORTS, note);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> retrieveRelevantClaims(String uid, String problemText,
                                                            List<String> problemTags,
                                                            List<String> liveHabitKeys,
                                                            int limit) {
        if (uid == null || uid.trim().isEmpty() || limit <= 0) {
            return Collections.emptyList();
        }
        long owner;
        try {
            owner = SemanticClaimStore.uidOf(jdbc, uid);
        } catch (Exception e) {
            return Collections.emptyList();
        }

        List<Map<String, Object>> rows;
        try {
            rows = jdbc.queryForList(
                    "SELECT c.id, c.habit_key, c.title, c.status, c.pass_streak, c.event_at, c.last_triggered_at, "
                            + "(SELECT e.scope_note FROM learning_claim_evidence e "
                            + " WHERE e.claim_id = c.id AND e.scope_note IS NOT NULL AND e.scope_note <> '' "
                            + " ORDER BY e.recorded_at DESC LIMIT 1) AS scope_note "
                            + "FROM learning_claim c "
                            + "WHERE c.uid = ? AND c.status < ? "
                            + "ORDER BY COALESCE(c.last_triggered_at, c.event_at) DESC, c.id DESC LIMIT 40",
                    owner, SemanticClaimStore.RESOLVED);
        } catch (Exception e) {
            LOG.debug("Skip relevant claim lookup for uid {}: {}", uid, e.getMessage());
            return Collections.emptyList();
        }
        if (rows.isEmpty()) {
            return Collections.emptyList();
        }

        Set<String> liveSet = liveHabitKeys == null ? Collections.emptySet() : new HashSet<>(liveHabitKeys);
        Set<String> tagTokens = normalizeTags(problemTags);
        Set<String> textTokens = extractTextKeywords(problemText);
        long now = System.currentTimeMillis();
        long expireMs = 180L * 24 * 3600 * 1000;

        List<ScoredClaim> scored = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            String habitKey = strVal(row.get("habit_key"));
            String title = strVal(row.get("title"));
            String note = strVal(row.get("scope_note"));
            long ts = timestampMs(row.get("last_triggered_at"), row.get("event_at"), now);
            long ageMs = Math.max(0L, now - ts);

            boolean liveHit = !habitKey.isEmpty() && liveSet.contains(habitKey);
            String combined = title + " " + note;
            int tagOverlap = countOverlap(combined, tagTokens);
            int textOverlap = countOverlap(combined, textTokens);
            if (ageMs > expireMs && !liveHit && tagOverlap == 0 && textOverlap == 0) {
                continue;
            }

            int score = 0;
            if (liveHit) {
                score += 100;
            }
            score += tagOverlap * 35 + textOverlap * 15;
            if (ageMs <= DECAY_RECENT_MS) {
                score += 15;
            } else if (ageMs <= DECAY_ACTIVE_MS) {
                score += 8;
            }

            Map<String, Object> item = new LinkedHashMap<>(row);
            Integer st = row.get("status") instanceof Number ? ((Number) row.get("status")).intValue() : null;
            item.put("status_name", st == null ? "未知" : SemanticClaimStore.statusName(st));
            item.put("live_hit", liveHit);
            scored.add(new ScoredClaim(item, score, ts));
        }

        scored.sort(Comparator.comparingInt((ScoredClaim s) -> s.score).reversed()
                .thenComparing(Comparator.comparingLong((ScoredClaim s) -> s.timestamp).reversed()));

        List<Map<String, Object>> result = new ArrayList<>();
        for (int i = 0; i < Math.min(limit, scored.size()); i++) {
            result.add(scored.get(i).claim);
        }
        return result;
    }

    @Transactional(readOnly = true)
    public String codeStyleHint(String uid) {
        if (uid == null || uid.trim().isEmpty()) {
            return null;
        }
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT preferred_style FROM user_code_style_profile WHERE uid = ?",
                    uid);
            if (rows.isEmpty()) {
                return null;
            }
            String style = strVal(rows.get(0).get("preferred_style"));
            if ("STL".equals(style)) {
                return "该学生日常编码偏好 STL 容器（如 vector），建议优先给 STL 风格的改进思路。";
            }
            if ("STATIC_ARRAY".equals(style)) {
                return "该学生日常编码偏好全局静态数组，涉及大内存时优先引导其检查全局或 static 声明。";
            }
            return null;
        } catch (Exception e) {
            LOG.debug("Skip code style hint for uid {}: {}", uid, e.getMessage());
            return null;
        }
    }

    private static Set<String> normalizeTags(List<String> tags) {
        Set<String> tokens = new HashSet<>();
        if (tags != null) {
            for (String tag : tags) {
                if (tag != null && tag.trim().length() >= 2) {
                    tokens.add(tag.trim().toLowerCase(Locale.ROOT));
                }
            }
        }
        return tokens;
    }

    private static Set<String> extractTextKeywords(String text) {
        Set<String> tokens = new HashSet<>();
        if (text != null && !text.isEmpty()) {
            String lower = text.toLowerCase(Locale.ROOT);
            String[] known = {
                    "二分", "dp", "动态规划", "图论", "最短路", "dfs", "bfs", "递归", "栈",
                    "队列", "线段树", "树状数组", "并查集", "贪心", "字符串", "背包",
                    "前缀和", "差分", "双指针", "滑动窗口", "排序", "数论", "模", "long long",
                    "memset", "cin", "cout", "vector", "边界", "溢出", "多测"
            };
            for (String k : known) {
                if (lower.contains(k)) {
                    tokens.add(k);
                }
            }
        }
        return tokens;
    }

    private static int countOverlap(String claimText, Set<String> queryTokens) {
        if (claimText == null || claimText.isEmpty() || queryTokens.isEmpty()) {
            return 0;
        }
        String lower = claimText.toLowerCase(Locale.ROOT);
        int hits = 0;
        for (String token : queryTokens) {
            if (lower.contains(token)) {
                hits++;
            }
        }
        return hits;
    }

    private static long timestampMs(Object primary, Object fallback, long now) {
        Object val = primary != null ? primary : fallback;
        if (val instanceof Timestamp) {
            return ((Timestamp) val).getTime();
        }
        if (val instanceof LocalDateTime) {
            return ((LocalDateTime) val).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        }
        if (val instanceof Date) {
            return ((Date) val).getTime();
        }
        return now;
    }

    private static long longVal(Object value) {
        return value instanceof Number ? ((Number) value).longValue() : 0L;
    }

    private static String strVal(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static final class ScoredClaim {
        final Map<String, Object> claim;
        final int score;
        final long timestamp;

        ScoredClaim(Map<String, Object> claim, int score, long timestamp) {
            this.claim = claim;
            this.score = score;
            this.timestamp = timestamp;
        }
    }
}
