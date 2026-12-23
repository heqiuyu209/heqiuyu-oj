USE hoj;

CREATE TABLE IF NOT EXISTS algorithm_trd_snippet (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,
  uid VARCHAR(32) NOT NULL,
  author_name VARCHAR(64) NOT NULL DEFAULT '',
  title VARCHAR(160) NOT NULL,
  domain_code VARCHAR(64) NOT NULL DEFAULT 'basics',
  topic_code VARCHAR(64) DEFAULT '',
  visibility VARCHAR(16) NOT NULL DEFAULT 'PRIVATE',
  language VARCHAR(24) NOT NULL DEFAULT 'cpp',
  code MEDIUMTEXT NOT NULL,
  complexity VARCHAR(120) DEFAULT '',
  notes_md TEXT,
  source_doc_id VARCHAR(64) DEFAULT '',
  pinned TINYINT(1) NOT NULL DEFAULT 0,
  gmt_create DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  gmt_modified DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  KEY idx_trd_uid_domain (uid, domain_code, gmt_modified),
  KEY idx_trd_visibility_domain (visibility, domain_code, gmt_modified)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
