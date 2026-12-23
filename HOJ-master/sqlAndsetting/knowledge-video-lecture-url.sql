USE hoj;

SET @col_exists := (
  SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'knowledge_video_source' AND COLUMN_NAME = 'source_url'
);
SET @sql := IF(@col_exists = 0,
  'ALTER TABLE knowledge_video_source ADD COLUMN source_url varchar(2048) DEFAULT NULL AFTER source_name',
  'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists := (
  SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'knowledge_lecture_source' AND COLUMN_NAME = 'source_url'
);
SET @sql := IF(@col_exists = 0,
  'ALTER TABLE knowledge_lecture_source ADD COLUMN source_url varchar(2048) DEFAULT NULL AFTER source_uploader_name',
  'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

UPDATE knowledge_video_source s
JOIN knowledge_video_import i
  ON i.result_document_id = s.document_id AND i.result_version = s.version
SET s.source_url = i.source_url
WHERE s.source_url IS NULL AND i.source_url IS NOT NULL;
