USE hoj;

CREATE TABLE IF NOT EXISTS learning_review_note (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,
  uid VARCHAR(32) NOT NULL,
  title VARCHAR(160) NOT NULL,
  content_md MEDIUMTEXT NOT NULL,
  source_kind VARCHAR(32) NOT NULL DEFAULT 'MANUAL',
  source_ref VARCHAR(128) DEFAULT '',
  tags_json TEXT,
  links_json TEXT,
  pinned TINYINT(1) NOT NULL DEFAULT 0,
  gmt_create DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  gmt_modified DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  KEY idx_review_note_uid_time (uid, pinned, gmt_modified),
  KEY idx_review_note_source (uid, source_kind, source_ref)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
