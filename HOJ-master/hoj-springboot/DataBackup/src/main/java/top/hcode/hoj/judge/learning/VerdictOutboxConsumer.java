package top.hcode.hoj.judge.learning;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;

@Component
public class VerdictOutboxConsumer {
    private static final Logger LOG = LoggerFactory.getLogger(VerdictOutboxConsumer.class);
    private static final int BATCH_SIZE = 50;
    private static final int MAX_RETRIES = 5;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    @Autowired(required = false)
    private CodeHabitMemoryService codeHabitMemory;

    public VerdictOutboxConsumer(JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Scheduled(fixedDelay = 30000L, initialDelay = 20000L)
    public void poll() {
        List<Map<String, Object>> pending;
        try {
            pending = jdbc.queryForList(
                    "SELECT id, submit_id, verdict_revision, retry_count "
                            + "FROM verdict_change_outbox "
                            + "WHERE status = 0 AND (next_retry_at IS NULL OR next_retry_at <= NOW()) "
                            + "ORDER BY id ASC LIMIT ?",
                    BATCH_SIZE);
        } catch (Exception e) {
            LOG.debug("Outbox poll skipped: {}", e.getMessage());
            return;
        }
        for (Map<String, Object> row : pending) {
            long id = ((Number) row.get("id")).longValue();
            long submitId = ((Number) row.get("submit_id")).longValue();
            long revision = ((Number) row.get("verdict_revision")).longValue();
            int retries = row.get("retry_count") == null ? 0 : ((Number) row.get("retry_count")).intValue();
            try {
                consumeOne(id, submitId, revision);
            } catch (Exception e) {
                LOG.warn("Failed to consume verdict outbox id={}: {}", id, e.getMessage());
                markRetryOrDead(id, retries + 1);
            }
        }
    }

    @Scheduled(cron = "0 30 3 * * *", zone = "Asia/Shanghai")
    public void purgeCompleted() {
        try {
            jdbc.update("DELETE FROM verdict_change_outbox WHERE status = 2 AND processed_at < DATE_SUB(NOW(), INTERVAL 30 DAY) LIMIT 2000");
        } catch (Exception e) {
            LOG.debug("Outbox purge skipped: {}", e.getMessage());
        }
    }

    void consumeOne(long outboxId, long submitId, long revision) {
        Boolean newlyConsumed = tx.execute(status -> {
            int inserted = jdbc.update(
                    "INSERT IGNORE INTO memory_event_consumed(submit_id, verdict_revision, outbox_id, consumed_at) "
                            + "VALUES (?, ?, ?, NOW())",
                    submitId, revision, outboxId);
            if (inserted > 0) {
                String ref = String.valueOf(submitId);
                List<Long> disputeClaimIds = jdbc.queryForList(
                        "SELECT DISTINCT claim_id FROM learning_claim_evidence "
                                + "WHERE evidence_kind = ? AND evidence_ref = ? "
                                + "AND ((verdict_revision IS NOT NULL AND verdict_revision < ?) "
                                + "OR (verdict_revision IS NULL AND ? > 1))",
                        Long.class, SemanticClaimStore.EVIDENCE_SUBMIT, ref, revision, revision);
                jdbc.update(
                        "UPDATE learning_claim_evidence SET verdict_revision = ? "
                                + "WHERE evidence_kind = ? AND evidence_ref = ? "
                                + "AND (verdict_revision IS NULL OR verdict_revision < ?)",
                        revision, SemanticClaimStore.EVIDENCE_SUBMIT, ref, revision);
                for (Long claimId : disputeClaimIds) {
                    jdbc.update(
                            "UPDATE learning_claim SET status = ?, version = version + 1, updated_at = NOW() "
                                    + "WHERE id = ? AND status < ?",
                            SemanticClaimStore.DISPUTED, claimId, SemanticClaimStore.RESOLVED);
                }
            }
            jdbc.update("UPDATE verdict_change_outbox SET status = 2, processed_at = NOW() WHERE id = ?", outboxId);
            return inserted > 0;
        });
        if (Boolean.TRUE.equals(newlyConsumed) && codeHabitMemory != null) {
            try {
                codeHabitMemory.processSubmission(submitId, revision);
            } catch (Exception e) {
                LOG.debug("Code habit processing skipped for submit {}: {}", submitId, e.getMessage());
            }
        }
    }

    private void markRetryOrDead(long outboxId, int nextRetries) {
        try {
            if (nextRetries >= MAX_RETRIES) {
                jdbc.update("UPDATE verdict_change_outbox SET status = 3, retry_count = ?, processed_at = NOW() WHERE id = ?",
                        nextRetries, outboxId);
            } else {
                int delaySec = Math.min(600, 30 * nextRetries);
                jdbc.update("UPDATE verdict_change_outbox SET retry_count = ?, next_retry_at = DATE_ADD(NOW(), INTERVAL ? SECOND) WHERE id = ?",
                        nextRetries, delaySec, outboxId);
            }
        } catch (Exception ignored) {
        }
    }
}
