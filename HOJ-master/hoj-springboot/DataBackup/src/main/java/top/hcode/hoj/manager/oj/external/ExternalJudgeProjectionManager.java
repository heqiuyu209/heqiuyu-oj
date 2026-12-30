package top.hcode.hoj.manager.oj.external;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import top.hcode.hoj.mapper.JudgeMapper;
import top.hcode.hoj.pojo.entity.judge.Judge;

import java.sql.Timestamp;
import java.util.*;

@Component
public class ExternalJudgeProjectionManager {
    public static final String JUDGER_PREFIX = "ExternalSync:";
    private static final Logger log = LoggerFactory.getLogger(ExternalJudgeProjectionManager.class);
    private static final String PLATFORMS = "('ATCODER','NOWCODER','QOJ')";
    private static final String VERIFIED = "a.platform IN " + PLATFORMS
            + " AND a.verified_identity=a.handle_key AND u.status=0";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final JudgeMapper judges;

    public ExternalJudgeProjectionManager(JdbcTemplate jdbc, PlatformTransactionManager transactionManager,
                                          JudgeMapper judges) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
        this.judges = judges;
    }

    @Scheduled(fixedDelay = 5000, initialDelay = 7000)
    public void projectReadyAccounts() {
        List<Long> pending = jdbc.queryForList(
                "SELECT a.id FROM external_account a JOIN user_info u ON u.uuid=a.uid "
                        + "JOIN external_sync_job j ON j.account_id=a.id "
                        + "LEFT JOIN external_judge_cursor c ON c.account_id=a.id "
                        + "WHERE " + VERIFIED + " AND j.stage='DONE' AND a.last_success_at IS NOT NULL "
                        + "AND (c.synced_at IS NULL OR c.synced_at<a.last_success_at) "
                        + "ORDER BY a.last_success_at,a.id LIMIT 16",
                Long.class);
        for (long id : pending) {
            try {
                transactions.execute(status -> {
                    project(id);
                    return null;
                });
            } catch (RuntimeException error) {
                log.warn("External result projection failed for account {}", id, error);
            }
        }
    }

    void project(long accountId) {
        List<Map<String, Object>> accounts = jdbc.queryForList(
                "SELECT a.*,u.username FROM external_account a JOIN user_info u ON u.uuid=a.uid "
                        + "WHERE a.id=? AND " + VERIFIED + " FOR UPDATE",
                accountId);
        if (accounts.isEmpty()) return;
        Map<String, Object> account = accounts.get(0);
        if (account.get("last_success_at") == null) return;
        List<String> stage = jdbc.queryForList(
                "SELECT stage FROM external_sync_job WHERE account_id=? FOR UPDATE",
                String.class, accountId);
        if (!stage.contains("DONE")) return;
        Timestamp fetched = (Timestamp) account.get("last_success_at");
        List<Timestamp> applied = jdbc.queryForList(
                "SELECT synced_at FROM external_judge_cursor WHERE account_id=? FOR UPDATE",
                Timestamp.class, accountId);
        if (!applied.isEmpty() && !applied.get(0).before(fetched)) return;

        String platform = (String) account.get("platform");
        String prefix = problemPrefix(platform);
        if (prefix == null) return;
        Set<String> keys = new HashSet<>(jdbc.queryForList(
                "SELECT DISTINCT problem_key FROM external_submission WHERE account_id=?",
                String.class, accountId));
        if (!keys.isEmpty()) {
            String judger = JUDGER_PREFIX + platform;
            String uid = (String) account.get("uid");
            List<Map<String, Object>> problems = jdbc.queryForList(
                    "SELECT p.id,p.problem_id FROM problem p "
                            + "WHERE p.auth=1 AND p.gid IS NULL AND p.is_remote=1 AND p.problem_id LIKE ?",
                    prefix + "%");
            for (Map<String, Object> problem : problems) {
                long pid = number(problem.get("id"));
                String displayId = (String) problem.get("problem_id");
                String key = ProblemIdentity.local(pid, displayId, true);
                if (!keys.contains(key)) continue;
                List<Map<String, Object>> receipts = jdbc.queryForList(
                        "SELECT s.external_id,s.submitted_at,s.verdict,s.programming_language,s.time_ms,s.memory_kb,"
                                + "m.submit_id,j.uid AS judge_uid,j.status AS judge_status,"
                                + "j.language AS judge_language,j.time AS judge_time,j.memory AS judge_memory "
                                + "FROM external_submission s "
                                + "LEFT JOIN external_judge_projection m ON m.platform=? AND m.external_id=s.external_id AND m.pid=? "
                                + "LEFT JOIN judge j ON j.submit_id=m.submit_id "
                                + "WHERE s.account_id=? AND s.problem_key=? "
                                + "ORDER BY s.submitted_at,s.external_id",
                        platform, pid, accountId, key);
                for (Map<String, Object> receipt : receipts) {
                    apply(account, platform, judger, pid, displayId, receipt);
                }
                if (!receipts.isEmpty()) {
                    linkTraining(uid, pid, judger);
                }
            }
        }
        int updated = jdbc.update(
                "UPDATE external_judge_cursor SET synced_at=? WHERE account_id=?",
                fetched, accountId);
        if (updated == 0) {
            jdbc.update(
                    "INSERT INTO external_judge_cursor(account_id,synced_at) VALUES(?,?)",
                    accountId, fetched);
        }
    }

    private void apply(Map<String, Object> account, String platform, String judger,
                       long pid, String displayId, Map<String, Object> receipt) {
        Integer status = verdict((String) receipt.get("verdict"));
        if (status == null) return;
        String uid = (String) account.get("uid");
        long externalId = number(receipt.get("external_id"));
        String language = (String) receipt.get("programming_language");
        Integer runtime = receipt.get("time_ms") == null ? null : ((Number) receipt.get("time_ms")).intValue();
        Integer memory = receipt.get("memory_kb") == null ? null : ((Number) receipt.get("memory_kb")).intValue();
        if (receipt.get("submit_id") != null) {
            if (!uid.equals(receipt.get("judge_uid"))) return;
            long submitId = number(receipt.get("submit_id"));
            boolean metaChanged = (language != null && !language.equals(receipt.get("judge_language")))
                    || (runtime != null && !runtime.equals(receipt.get("judge_time")))
                    || (memory != null && !memory.equals(receipt.get("judge_memory")));
            if (metaChanged) {
                jdbc.update(
                        "UPDATE judge SET language=COALESCE(?,language),time=COALESCE(?,time),memory=COALESCE(?,memory) WHERE submit_id=?",
                        language, runtime, memory, submitId);
            }
            if (!status.equals(receipt.get("judge_status"))) {
                jdbc.update("UPDATE judge SET status=? WHERE submit_id=?", status, submitId);
            }
            return;
        }
        List<Long> prior = jdbc.queryForList(
                "SELECT submit_id FROM judge WHERE uid=? AND pid=? AND cid=0 AND cpid=0 "
                        + "AND gid IS NULL AND vjudge_submit_id=? LIMIT 1",
                Long.class, uid, pid, externalId);
        if (!prior.isEmpty()) return;
        Date submittedAt = new Timestamp(Math.multiplyExact(number(receipt.get("submitted_at")), 1000L));
        Judge judge = new Judge()
                .setPid(pid)
                .setDisplayPid(displayId)
                .setGid(null)
                .setCid(0L)
                .setCpid(0L)
                .setUid(uid)
                .setUsername((String) account.get("username"))
                .setSubmitTime(submittedAt)
                .setStatus(status)
                .setCode("")
                .setLanguage(language)
                .setTime(runtime)
                .setMemory(memory)
                .setShare(false)
                .setJudger(judger)
                .setVjudgeSubmitId(externalId);
        judges.insert(judge);
        jdbc.update(
                "INSERT INTO external_judge_projection(platform,external_id,pid,submit_id) VALUES(?,?,?,?)",
                platform, externalId, pid, judge.getSubmitId());
    }

    private void linkTraining(String uid, long pid, String judger) {
        jdbc.update(
                "INSERT INTO training_record(tid,tpid,pid,uid,submit_id) "
                        + "SELECT t.id,tp.id,tp.pid,j.uid,j.submit_id FROM judge j "
                        + "JOIN training_problem tp ON tp.pid=j.pid JOIN training t ON t.id=tp.tid "
                        + "WHERE j.uid=? AND j.pid=? AND j.cid=0 AND j.gid IS NULL AND j.paper_run_id IS NULL "
                        + "AND j.judger=? AND t.status=1 AND t.auth='Private' AND t.gid IS NULL "
                        + "AND EXISTS (SELECT 1 FROM training_register tr WHERE tr.tid=t.id AND tr.uid=j.uid AND tr.status=1) "
                        + "AND NOT EXISTS (SELECT 1 FROM training_record tr WHERE tr.tpid=tp.id AND tr.submit_id=j.submit_id)",
                uid, pid, judger);
    }

    static String problemPrefix(String platform) {
        if ("ATCODER".equals(platform)) return "AC-";
        if ("NOWCODER".equals(platform)) return "NC-";
        if ("QOJ".equals(platform)) return "QOJ-";
        return null;
    }

    static Integer verdict(String value) {
        if (value == null) return null;
        switch (value.trim().toUpperCase(Locale.ROOT)) {
            case "OK":
            case "AC":
                return 0;
            case "WRONG_ANSWER":
            case "WA":
                return -1;
            case "COMPILATION_ERROR":
            case "CE":
                return -2;
            case "PRESENTATION_ERROR":
            case "PE":
                return -3;
            case "TIME_LIMIT_EXCEEDED":
            case "TLE":
                return 1;
            case "MEMORY_LIMIT_EXCEEDED":
            case "MLE":
                return 2;
            case "RUNTIME_ERROR":
            case "RE":
            case "OLE":
            case "QLE":
            case "IDLENESS_LIMIT_EXCEEDED":
                return 3;
            case "PENDING":
            case "WJ":
            case "TESTING":
            case "JUDGING":
                return 7;
            case "PARTIAL":
                return 8;
            default:
                return null;
        }
    }

    private static long number(Object value) {
        return ((Number) value).longValue();
    }
}
