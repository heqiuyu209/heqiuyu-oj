USE hoj;

SET @db := DATABASE();

SET @sql := IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
   WHERE TABLE_SCHEMA = @db AND TABLE_NAME = 'knowledge_document' AND COLUMN_NAME = 'difficulty_tier') = 0,
  'ALTER TABLE knowledge_document ADD COLUMN difficulty_tier VARCHAR(32) DEFAULT NULL AFTER visibility',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql := IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
   WHERE TABLE_SCHEMA = @db AND TABLE_NAME = 'knowledge_document' AND COLUMN_NAME = 'topic_tags') = 0,
  'ALTER TABLE knowledge_document ADD COLUMN topic_tags VARCHAR(512) DEFAULT NULL AFTER difficulty_tier',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql := IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
   WHERE TABLE_SCHEMA = @db AND TABLE_NAME = 'knowledge_document' AND COLUMN_NAME = 'canonical_topic_id') = 0,
  'ALTER TABLE knowledge_document ADD COLUMN canonical_topic_id VARCHAR(80) DEFAULT NULL AFTER topic_tags',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql := IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS
   WHERE TABLE_SCHEMA = @db AND TABLE_NAME = 'knowledge_document' AND INDEX_NAME = 'idx_knowledge_canonical_topic') = 0,
  'ALTER TABLE knowledge_document ADD KEY idx_knowledge_canonical_topic (canonical_topic_id)',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql := IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
   WHERE TABLE_SCHEMA = @db AND TABLE_NAME = 'knowledge_source' AND COLUMN_NAME = 'storage_path') = 0,
  'ALTER TABLE knowledge_source ADD COLUMN storage_path VARCHAR(255) DEFAULT NULL AFTER empty_pages',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql := IF(
  (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
   WHERE TABLE_SCHEMA = @db AND TABLE_NAME = 'knowledge_source' AND COLUMN_NAME = 'source_data' AND IS_NULLABLE = 'NO') = 1,
  'ALTER TABLE knowledge_source MODIFY COLUMN source_data LONGBLOB DEFAULT NULL',
  'SELECT 1'
);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
