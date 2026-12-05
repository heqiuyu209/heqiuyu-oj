package top.hcode.hoj.judge.learning;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.utils.Constants;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static top.hcode.hoj.judge.learning.LearningClaimExtractor.COMPILE;
import static top.hcode.hoj.judge.learning.LearningClaimExtractor.FORMAT;
import static top.hcode.hoj.judge.learning.LearningClaimExtractor.VERIFIED;
import static top.hcode.hoj.judge.learning.LearningClaimExtractor.WA_EVIDENCE;

@Service
public class LearningClaimProgress {
    private static final int ACCEPTED = Constants.Judge.STATUS_ACCEPTED.getStatus();
    private static final int PE = Constants.Judge.STATUS_PRESENTATION_ERROR.getStatus();
    private static final int RE = Constants.Judge.STATUS_RUNTIME_ERROR.getStatus();
    private static final int OPEN = 1;
    private static final int RESOLVED = 2;
    private static final int DISPUTED = 3;
    private static final int STALE = 3;
    private static final String SAME_MECHANISM = "EXISTS (SELECT 1 FROM problem_mechanism src "
            + "JOIN problem_mechanism variant ON variant.mechanism=src.mechanism "
            + "WHERE src.pid=? AND variant.pid=p.id)";
    private final JdbcTemplate jdbc;
    private final LearningClaims claims;

    public LearningClaimProgress(JdbcTemplate jdbc, LearningClaims claims) {
        this.jdbc = jdbc;
        this.claims = claims;
    }

    public Map<String, Object> variants(String uid, long claimId) {
        Map<String, Object> claim = find(uid, claimId, false);
        long pid = ((Number) claim.get("pid")).longValue();
        List<Map<String, Object>> variants = jdbc.queryForList(
                "SELECT p.id AS pid,p.problem_id,p.title FROM problem p WHERE p.id<>? AND "
                        + LearningClaims.VISIBLE_PROBLEM + " AND " + SAME_MECHANISM
                        + " AND NOT EXISTS (SELECT 1 FROM judge j WHERE j.uid=? AND j.pid=p.id AND j.status=?)"
                        + " ORDER BY p.id",
                pid, pid, uid, ACCEPTED);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("claimId", claimId);
        response.put("variants", variants);
        return response;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> review(String uid, long claimId) {
        Map<String, Object> claim = find(uid, claimId, true);
        if (number(claim, "state").intValue() != OPEN) {
            return claim;
        }
        long original = number(claim, "submit_id").longValue();
        long pid = number(claim, "pid").longValue();
        int type = number(claim, "claim_type").intValue();
        int evidence = number(claim, "evidence_state").intValue();
        if (evidence == STALE || (type == WA_EVIDENCE && replayStale(uid, original))) {
            return dispute(uid, claimId);
        }
        if (evidence != VERIFIED || type == WA_EVIDENCE) {
            return claim;
        }
        if (!sourceMatches(uid, original, pid, claim)) {
            return dispute(uid, claimId);
        }
        Long retest = originalRetest(uid, pid, original, type, (Integer) claim.get("case_seq"));
        Long variant = retest == null ? null : acceptedVariant(uid, pid, original);
        if (variant == null) {
            return claim;
        }
        jdbc.update("UPDATE learning_claim_v0 SET state=?,retest_submit_id=?,variant_submit_id=? "
                        + "WHERE uid=? AND id=? AND state=? AND evidence_state=?",
                RESOLVED, retest, variant, uid, claimId, OPEN, VERIFIED);
        return find(uid, claimId, false);
    }

    public List<Map<String, Object>> resumeCandidates(String uid, long pid) {
        List<Map<String, Object>> rows;
        try {
            rows = jdbc.queryForList("SELECT c.* FROM learning_claim_v0 c "
                            + "JOIN judge j ON j.submit_id=c.submit_id AND j.uid=c.uid AND j.pid=c.pid "
                            + "JOIN problem p ON p.id=c.pid WHERE c.uid=? AND c.pid=? AND c.state=? "
                            + "AND c.evidence_state=? AND c.claim_type IN (1,2,3) AND j.status IN (-3,-2,3) AND "
                            + LearningClaims.PRACTICE + " AND " + LearningClaims.VISIBLE_PROBLEM
                            + " ORDER BY j.submit_time DESC,c.id DESC LIMIT 1",
                    uid, pid, OPEN, VERIFIED);
        } catch (BadSqlGrammarException missingMigration) {
            if ("42S02".equals(missingMigration.getSQLException().getSQLState())) {
                return Collections.emptyList();
            }
            throw missingMigration;
        }
        if (rows.isEmpty()) {
            return Collections.emptyList();
        }
        Map<String, Object> claim = rows.get(0);
        Map<String, Object> card = new LinkedHashMap<>();
        card.put("slot", 1);
        card.put("claimId", claim.get("id"));
        card.put("title", title(claim));
        card.put("state", "OPEN");
        card.put("coverage", null);
        card.put("reviewAt", null);
        return Collections.singletonList(card);
    }

    private static String title(Map<String, Object> claim) {
        int type = number(claim, "claim_type").intValue();
        if (type == COMPILE) {
            return "第 " + claim.get("err_line") + " 行编译错误";
        }
        if (type == FORMAT) {
            return "output_limit_exceeded".equals(claim.get("err_kind"))
                    ? "输出超限" : "测试点 " + claim.get("case_seq") + " 输出格式不符";
        }
        Object signalName = claim.get("signal_name");
        return signalName == null ? "信号 " + claim.get("signal_no") : signalName.toString();
    }

    private boolean sourceMatches(String uid, long submitId, long pid, Map<String, Object> claim) {
        LearningClaims.Submission source;
        try {
            source = claims.submission(uid, submitId, false);
        } catch (ObjectiveException withdrawn) {
            if (withdrawn.getStatus() == 404) {
                return false;
            }
            throw withdrawn;
        }
        return source.pid == pid && claims.evidence(uid, submitId, source).claims.stream().anyMatch(value ->
                value.type == number(claim, "claim_type").intValue()
                        && Objects.equals(value.signalNo, claim.get("signal_no"))
                        && Objects.equals(value.signalName, claim.get("signal_name"))
                        && Objects.equals(value.errFile, claim.get("err_file"))
                        && Objects.equals(value.errLine, claim.get("err_line"))
                        && Objects.equals(value.errCol, claim.get("err_col"))
                        && Objects.equals(value.errKind, claim.get("err_kind"))
                        && Objects.equals(value.caseSeq, claim.get("case_seq")));
    }

    private Long originalRetest(String uid, long pid, long original, int type, Integer caseSeq) {
        String pair = "SELECT j.submit_id FROM judge j JOIN judge src "
                + "ON src.submit_id=? AND src.uid=j.uid AND src.pid=j.pid";
        String criteria = " WHERE j.uid=? AND j.pid=? AND j.submit_id>src.submit_id AND j.status=? "
                + "AND j.language=src.language AND " + LearningClaims.PRACTICE;
        String first = " ORDER BY j.submit_id LIMIT 1";
        if (type == COMPILE) {
            return firstId(pair + criteria + first, original, uid, pid, ACCEPTED);
        }
        return firstId(pair + " JOIN problem p ON p.id=j.pid "
                        + "JOIN judge_case old_case ON old_case.submit_id=src.submit_id "
                        + "AND old_case.uid=src.uid AND old_case.pid=src.pid "
                        + "AND ((? IS NOT NULL AND old_case.status=? AND old_case.seq=?) OR "
                        + "(? IS NULL AND old_case.status=? AND BINARY old_case.user_output=BINARY src.error_message)) "
                        + "LEFT JOIN judge_case new_case ON new_case.submit_id=j.submit_id "
                        + "AND new_case.uid=j.uid AND new_case.pid=j.pid AND new_case.case_id=old_case.case_id "
                        + "AND new_case.status=?"
                        + criteria + " AND p.case_version REGEXP '^[0-9]{1,13}$' "
                        + "AND CAST(p.case_version AS UNSIGNED) BETWEEN 1 AND UNIX_TIMESTAMP(src.submit_time)*1000+999 "
                        + "GROUP BY j.submit_id HAVING COUNT(*)=COUNT(new_case.id)" + first,
                original, caseSeq, PE, caseSeq, caseSeq, RE, ACCEPTED, uid, pid, ACCEPTED);
    }

    private Long acceptedVariant(String uid, long pid, long original) {
        return firstId("SELECT j.submit_id FROM judge j JOIN problem p ON p.id=j.pid "
                        + "WHERE j.uid=? AND j.submit_id>? AND j.status=? AND p.id<>? AND "
                        + LearningClaims.PRACTICE + " AND " + LearningClaims.VISIBLE_PROBLEM
                        + " AND " + SAME_MECHANISM + " AND NOT EXISTS (SELECT 1 FROM judge previous "
                        + "WHERE previous.pid=p.id AND previous.uid=j.uid AND previous.submit_id<=? "
                        + "AND previous.status=?) ORDER BY j.submit_id LIMIT 1",
                uid, original, ACCEPTED, pid, pid, original, ACCEPTED);
    }

    private Long firstId(String sql, Object... parameters) {
        List<Long> ids = jdbc.queryForList(sql, Long.class, parameters);
        return ids.isEmpty() ? null : ids.get(0);
    }

    private boolean replayStale(String uid, long original) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM diag_replay "
                + "WHERE uid=? AND submit_id=? AND evidence_state=?)", Boolean.class, uid, original, STALE));
    }

    private Map<String, Object> dispute(String uid, long claimId) {
        jdbc.update("UPDATE learning_claim_v0 SET state=?,evidence_state=? WHERE uid=? AND id=? AND state=?",
                DISPUTED, STALE, uid, claimId, OPEN);
        return find(uid, claimId, false);
    }

    private static Number number(Map<String, Object> row, String field) {
        return (Number) row.get(field);
    }

    private Map<String, Object> find(String uid, long claimId, boolean lock) {
        String sql = "SELECT c.* FROM learning_claim_v0 c WHERE c.id=? AND c.uid=? AND "
                + "EXISTS (SELECT 1 FROM problem p WHERE p.id=c.pid AND " + LearningClaims.VISIBLE_PROBLEM + ")";
        if (lock) {
            sql += " FOR UPDATE";
        }
        List<Map<String, Object>> rows = jdbc.queryForList(sql, claimId, uid);
        if (rows.size() != 1) {
            throw new ObjectiveException(404, "找不到这条学习卡点");
        }
        return rows.get(0);
    }
}
