USE hoj;

CREATE TABLE IF NOT EXISTS `ai_policy_rule` (
  `rule_key` VARCHAR(64) NOT NULL,
  `rule_value_json` VARCHAR(1024) NOT NULL,
  `enabled` TINYINT(1) NOT NULL DEFAULT 1,
  `description` VARCHAR(255) DEFAULT NULL,
  `updated_by` VARCHAR(64) DEFAULT NULL,
  `gmt_modified` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`rule_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `ai_policy_audit_log` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `operator_uid` VARCHAR(64) NOT NULL,
  `rule_key` VARCHAR(64) NOT NULL,
  `old_value_json` VARCHAR(1024) DEFAULT NULL,
  `new_value_json` VARCHAR(1024) NOT NULL,
  `reason` VARCHAR(255) DEFAULT NULL,
  `gmt_create` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_policy_audit_time` (`gmt_create`),
  KEY `idx_policy_audit_key_time` (`rule_key`, `gmt_create`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT IGNORE INTO `ai_policy_rule` (`rule_key`, `rule_value_json`, `enabled`, `description`) VALUES
  ('site.contest_mode', '{"enabled":false}', 1, 'Global site-wide contest AI circuit breaker'),
  ('quota.shared_daily_limit', '{"limit":20}', 1, 'Shared model pool daily request limit per user (0 means unlimited)'),
  ('quota.cbm_user_daily_limit', '{"limit":8}', 1, 'CBM L2 automatic verification daily limit per user'),
  ('rate.mcp_token_rpm', '{"rpm":60}', 1, 'MCP API token requests per minute limit'),
  ('cbm.min_fail_streak_bounds', '{"min":2,"max":5,"default":3}', 1, 'CBM cloud minimum fail streak bounds and default'),
  ('cbm.cooldown_seconds', '{"default":900,"min":600,"max":1800}', 1, 'CBM cloud cooldown seconds bounds and default'),
  ('degrade.fallback_to_l0_on_quota_or_timeout', '{"enabled":true}', 1, 'Fallback to deterministic L0 hints when shared quota is exhausted or upstream times out');
