USE hoj;

-- Contest Proctoring & Anti-Cheat (L1 Web Behavior + L2 HOJKit Extension)
-- Idempotent incremental migration for existing HOJ databases.

SET @col_proctor := (
  SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'contest' AND COLUMN_NAME = 'proctor_mode'
);
SET @sql_proctor := IF(@col_proctor = 0,
  'ALTER TABLE contest ADD COLUMN proctor_mode TINYINT NOT NULL DEFAULT 0 COMMENT ''0=关闭, 1=L1网页取证, 2=L2插件监考''',
  'SELECT 1');
PREPARE stmt FROM @sql_proctor;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_ide := (
  SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'contest' AND COLUMN_NAME = 'allow_local_ide'
);
SET @sql_ide := IF(@col_ide = 0,
  'ALTER TABLE contest ADD COLUMN allow_local_ide TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''1=允许本地IDE(不统计切屏与粘贴次数)''',
  'SELECT 1');
PREPARE stmt FROM @sql_ide;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS contest_proctor_session (
  id BIGINT NOT NULL AUTO_INCREMENT,
  cid BIGINT NOT NULL,
  uid VARCHAR(32) NOT NULL,
  username VARCHAR(64) NOT NULL DEFAULT '',
  mode TINYINT NOT NULL DEFAULT 1,
  ext_bound TINYINT(1) NOT NULL DEFAULT 0,
  ext_version VARCHAR(32) DEFAULT NULL,
  last_heartbeat_at DATETIME DEFAULT NULL,
  heartbeat_gap_count INT NOT NULL DEFAULT 0,
  last_ip VARCHAR(64) DEFAULT NULL,
  ip_change_count INT NOT NULL DEFAULT 0,
  ua_hash VARCHAR(64) DEFAULT NULL,
  blur_count INT NOT NULL DEFAULT 0,
  blur_total_sec INT NOT NULL DEFAULT 0,
  large_paste_count INT NOT NULL DEFAULT 0,
  blacklist_hit_count INT NOT NULL DEFAULT 0,
  internal_ai_attempts INT NOT NULL DEFAULT 0,
  risk_score INT NOT NULL DEFAULT 0,
  review_status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
  review_note VARCHAR(500) DEFAULT NULL,
  reviewed_by VARCHAR(64) DEFAULT NULL,
  gmt_create DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  gmt_modified DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY UK_cid_uid (cid, uid),
  KEY IDX_cid_risk (cid, risk_score)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS contest_proctor_event (
  id BIGINT NOT NULL AUTO_INCREMENT,
  cid BIGINT NOT NULL,
  uid VARCHAR(32) NOT NULL,
  display_id VARCHAR(32) DEFAULT NULL,
  event_type VARCHAR(32) NOT NULL,
  severity VARCHAR(12) NOT NULL DEFAULT 'INFO',
  duration_sec INT NOT NULL DEFAULT 0,
  char_count INT NOT NULL DEFAULT 0,
  detail_json TEXT,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY IDX_cid_uid_time (cid, uid, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS contest_code_snapshot (
  id BIGINT NOT NULL AUTO_INCREMENT,
  cid BIGINT NOT NULL,
  uid VARCHAR(32) NOT NULL,
  display_id VARCHAR(32) NOT NULL,
  language VARCHAR(40) NOT NULL DEFAULT '',
  trigger_type VARCHAR(16) NOT NULL DEFAULT 'TIMER',
  char_count INT NOT NULL DEFAULT 0,
  delta_chars INT NOT NULL DEFAULT 0,
  code_text MEDIUMTEXT,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY IDX_cid_uid_prob_time (cid, uid, display_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
