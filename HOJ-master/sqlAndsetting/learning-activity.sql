USE `hoj`;

CREATE TABLE IF NOT EXISTS learning_activity_event (
  id BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
  uid VARCHAR(32) NOT NULL,
  event_type VARCHAR(32) NOT NULL,
  target_id VARCHAR(64) NOT NULL,
  target_title VARCHAR(255) DEFAULT NULL,
  format VARCHAR(32) DEFAULT NULL,
  duration_sec INT NOT NULL DEFAULT 0,
  gmt_create DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_lae_type_time (event_type, gmt_create),
  KEY idx_lae_uid_time (uid, gmt_create),
  KEY idx_lae_target (event_type, target_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='站内资料、模板库与学习路线使用行为事件';
