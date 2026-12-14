USE `hoj`;

CREATE TABLE IF NOT EXISTS `ai_shared_model` (
  `id` tinyint NOT NULL DEFAULT 1,
  `enabled` tinyint(1) NOT NULL DEFAULT 0,
  `base_url` varchar(512) NOT NULL DEFAULT '',
  `model` varchar(120) NOT NULL DEFAULT '',
  `key_ciphertext` varchar(6000) NOT NULL DEFAULT '',
  `daily_limit` int unsigned NOT NULL DEFAULT 20,
  `updated_by` varchar(32) DEFAULT NULL,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT IGNORE INTO `ai_shared_model` (`id`, `enabled`, `base_url`, `model`, `key_ciphertext`, `daily_limit`)
VALUES (1, 0, '', '', '', 20);

CREATE TABLE IF NOT EXISTS `ai_shared_quota_usage` (
  `uid` varchar(32) NOT NULL,
  `usage_date` date NOT NULL,
  `used_count` int unsigned NOT NULL DEFAULT 0,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`uid`, `usage_date`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
