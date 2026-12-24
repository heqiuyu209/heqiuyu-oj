USE hoj;

CREATE TABLE IF NOT EXISTS `ai_trace_log` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `trace_id` VARCHAR(64) NOT NULL,
  `uid` VARCHAR(64) DEFAULT NULL,
  `scene` VARCHAR(32) NOT NULL COMMENT 'CHAT/CBM/PLAN/LECTURE/KNOWLEDGE/MCP/AUTHOR',
  `model_provider` VARCHAR(64) DEFAULT NULL,
  `model_name` VARCHAR(128) DEFAULT NULL,
  `key_source` VARCHAR(16) DEFAULT NULL COMMENT 'USER/SHARED/NONE',
  `prompt_tokens` INT DEFAULT 0,
  `completion_tokens` INT DEFAULT 0,
  `cached_input_tokens` INT DEFAULT 0,
  `latency_ms` INT DEFAULT 0 COMMENT '总耗时',
  `ttft_ms` INT DEFAULT NULL COMMENT '流式首字耗时',
  `rag_ms` INT DEFAULT 0 COMMENT 'RAG检索耗时',
  `guard_decision` VARCHAR(32) NOT NULL DEFAULT 'ALLOW' COMMENT 'ALLOW/DENY/DEGRADE',
  `rule_code` VARCHAR(64) DEFAULT NULL COMMENT '命中策略或拦截原因码',
  `status` VARCHAR(16) NOT NULL COMMENT 'OK/ERROR/BLOCKED',
  `error_code` VARCHAR(64) DEFAULT NULL,
  `gmt_create` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_trace_time_scene` (`gmt_create`, `scene`),
  KEY `idx_trace_uid_time` (`uid`, `gmt_create`),
  KEY `idx_trace_decision_time` (`guard_decision`, `rule_code`, `gmt_create`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
