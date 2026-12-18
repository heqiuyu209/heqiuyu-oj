USE hoj;

CREATE TABLE IF NOT EXISTS ai_problem_constraint_cache (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  pid BIGINT NOT NULL,
  problem_fingerprint CHAR(64) NOT NULL,
  extractor_version VARCHAR(16) NOT NULL DEFAULT 'v1',
  constraints_json MEDIUMTEXT NOT NULL,
  gmt_create DATETIME DEFAULT CURRENT_TIMESTAMP,
  gmt_modified DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uk_pid_fp_ver (pid, problem_fingerprint, extractor_version)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS ai_proactive_hint_event (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  uid VARCHAR(32) NOT NULL,
  pid BIGINT NOT NULL,
  problem_fingerprint CHAR(64) NOT NULL,
  constraint_id VARCHAR(32) NOT NULL,
  category VARCHAR(32) NOT NULL,
  event_type VARCHAR(16) NOT NULL,
  gmt_create DATETIME DEFAULT CURRENT_TIMESTAMP,
  KEY idx_uid_time (uid, gmt_create),
  KEY idx_pid_event (pid, event_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
