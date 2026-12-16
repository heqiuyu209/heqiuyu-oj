USE hoj;

-- Wave 2: Student Q&A resolution fields on discussion
SET @db := DATABASE();

SET @sql := IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=@db AND TABLE_NAME='discussion' AND COLUMN_NAME='resolved') = 0,
  'ALTER TABLE discussion ADD COLUMN resolved TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''0 unresolved, 1 resolved'', ADD COLUMN accepted_comment_id INT NULL DEFAULT NULL COMMENT ''Accepted answer comment id''',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
