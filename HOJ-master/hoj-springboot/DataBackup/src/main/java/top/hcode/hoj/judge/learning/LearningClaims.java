package top.hcode.hoj.judge.learning;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import top.hcode.hoj.common.exception.ObjectiveException;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static top.hcode.hoj.utils.Constants.Judge.STATUS_PRESENTATION_ERROR;

@Service
public class LearningClaims {
    static final String PRACTICE = "j.cid=0 AND j.gid IS NULL AND j.paper_run_id IS NULL "
            + "AND j.paper_snapshot_id IS NULL AND COALESCE(j.is_manual,0)=0 "
            + "AND COALESCE(j.vjudge_submit_id,0)=0 AND COALESCE(j.judger,'')<>'CodeforcesSync'";
    static final String VISIBLE_PROBLEM = "p.auth=1 AND p.gid IS NULL AND COALESCE(p.is_group,0)=0 "
            + "AND COALESCE(p.is_remote,0)=0";
    private static final Logger LOG = LoggerFactory.getLogger(LearningClaims.class);
    private final JdbcTemplate jdbc;

    public LearningClaims(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public Map<String, Object> extract(String uid, long submitId) {
        Submission submission = submission(uid, submitId, true);
        LearningClaimExtractor.Result result = evidence(uid, submitId, submission);
        for (LearningClaimExtractor.Claim claim : result.claims) {
            save(uid, submission.pid, submitId, claim, LearningClaimExtractor.VERIFIED);
        }
        if (result.nonzeroExitCode != null) {
            LOG.debug("Learning evidence for submission {} reports nonzero exit {}", submitId, result.nonzeroExitCode);
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("claims", jdbc.queryForList(
                "SELECT * FROM learning_claim_v0 WHERE uid=? AND pid=? AND submit_id=? ORDER BY id",
                uid, submission.pid, submitId));
        if (result.legacyExitCode != null) {
            Map<String, Object> observation = new LinkedHashMap<>();
            observation.put("evidence_state", LearningClaimExtractor.UNVERIFIED);
            observation.put("exit_code", result.legacyExitCode);
            response.put("observation", observation);
        }
        return response;
    }

    LearningClaimExtractor.Result evidence(String uid, long submitId, Submission submission) {
        List<Integer> peCases = Collections.emptyList();
        if (STATUS_PRESENTATION_ERROR.getStatus().equals(submission.status)) {
            peCases = jdbc.queryForList("SELECT seq FROM judge_case WHERE uid=? AND pid=? AND submit_id=? "
                            + "AND status=? AND seq IS NOT NULL ORDER BY seq",
                    Integer.class, uid, submission.pid, submitId, STATUS_PRESENTATION_ERROR.getStatus());
        }
        return LearningClaimExtractor.extract(submission.status, submission.errorMessage, peCases);
    }

    Submission submission(String uid, long submitId, boolean lock) {
        String sql = "SELECT j.pid,j.status,j.error_message FROM judge j WHERE j.uid=? AND j.submit_id=? AND "
                + PRACTICE + " AND EXISTS (SELECT 1 FROM problem p WHERE p.id=j.pid AND " + VISIBLE_PROBLEM + ")";
        if (lock) {
            // Serialize writes of claims for this submission, without locking or changing its cases.
            sql += " FOR UPDATE";
        }
        List<Submission> rows = jdbc.query(sql,
                (rs, row) -> new Submission(rs.getLong("pid"), rs.getObject("status", Integer.class),
                        rs.getString("error_message")), uid, submitId);
        if (rows.size() != 1) {
            throw new ObjectiveException(404, "找不到可诊断的练习提交");
        }
        return rows.get(0);
    }

    void save(String uid, long pid, long submitId, LearningClaimExtractor.Claim claim, int evidenceState) {
        jdbc.update("INSERT INTO learning_claim_v0 (uid,pid,submit_id,claim_type,signal_no,signal_name,"
                        + "err_file,err_line,err_col,err_kind,case_seq,evidence_state,created_at) "
                        + "SELECT ?,?,?,?,?,?,?,?,?,?,?,?,NOW() FROM DUAL WHERE NOT EXISTS "
                        + "(SELECT 1 FROM learning_claim_v0 WHERE uid=? AND pid=? AND submit_id=? "
                        + "AND claim_type=? AND case_seq <=> ?)",
                uid, pid, submitId, claim.type, claim.signalNo, claim.signalName, claim.errFile, claim.errLine,
                claim.errCol, claim.errKind, claim.caseSeq, evidenceState, uid, pid, submitId, claim.type, claim.caseSeq);
    }

    static final class Submission {
        final long pid;
        final Integer status;
        final String errorMessage;

        Submission(long pid, Integer status, String errorMessage) {
            this.pid = pid;
            this.status = status;
            this.errorMessage = errorMessage;
        }
    }
}
