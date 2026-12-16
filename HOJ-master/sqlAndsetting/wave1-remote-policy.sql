USE hoj;

-- Wave 1: Contest/Training remote submission policy & Contest CF browser submit columns
SET @db := DATABASE();

SET @sql := IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=@db AND TABLE_NAME='contest' AND COLUMN_NAME='remote_submit_methods') = 0,
  'ALTER TABLE contest ADD COLUMN remote_submit_methods VARCHAR(128) DEFAULT ''SYNC'' COMMENT ''Allowed remote submit methods: SYNC,PLUGIN,COOKIE,PUBLIC''',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql := IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=@db AND TABLE_NAME='training' AND COLUMN_NAME='remote_submit_methods') = 0,
  'ALTER TABLE training ADD COLUMN remote_submit_methods VARCHAR(128) DEFAULT ''SYNC,PLUGIN,COOKIE'' COMMENT ''Allowed remote submit methods: SYNC,PLUGIN,COOKIE,PUBLIC''',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql := IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA=@db AND TABLE_NAME='codeforces_browser_submit') > 0
  AND (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=@db AND TABLE_NAME='codeforces_browser_submit' AND COLUMN_NAME='cid') = 0,
  'ALTER TABLE codeforces_browser_submit ADD COLUMN cid BIGINT NULL DEFAULT NULL AFTER tid, ADD COLUMN display_id VARCHAR(64) NULL DEFAULT NULL AFTER cid, ADD INDEX idx_cf_bs_cid (cid)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
