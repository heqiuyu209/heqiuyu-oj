USE hoj;

SET @db := DATABASE();

SET @sql := IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA=@db AND TABLE_NAME='judge') > 0
  AND (SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA=@db AND TABLE_NAME='judge' AND INDEX_NAME='idx_judge_uid_pid_time') = 0,
  'ALTER TABLE judge ADD INDEX idx_judge_uid_pid_time (uid, pid, submit_time)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql := IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA=@db AND TABLE_NAME='judge') > 0
  AND (SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA=@db AND TABLE_NAME='judge' AND INDEX_NAME='idx_judge_cid_time') = 0,
  'ALTER TABLE judge ADD INDEX idx_judge_cid_time (cid, submit_time)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql := IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA=@db AND TABLE_NAME='verdict_change_outbox') > 0
  AND (SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA=@db AND TABLE_NAME='verdict_change_outbox' AND INDEX_NAME='idx_outbox_status_processed') = 0,
  'ALTER TABLE verdict_change_outbox ADD INDEX idx_outbox_status_processed (status, processed_at)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql := IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA=@db AND TABLE_NAME='learning_claim_evidence') > 0
  AND (SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA=@db AND TABLE_NAME='learning_claim_evidence' AND INDEX_NAME='idx_claim_evidence_recorded') = 0,
  'ALTER TABLE learning_claim_evidence ADD INDEX idx_claim_evidence_recorded (claim_id, recorded_at)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
