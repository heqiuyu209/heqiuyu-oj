USE `hoj`;

CREATE TABLE IF NOT EXISTS honor_system_config (
  id INT PRIMARY KEY,
  config_json LONGTEXT NOT NULL,
  updated_by VARCHAR(64) DEFAULT NULL,
  gmt_modified DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='荣誉体系配置（学校简称、段位门槛、周榜开关）';

CREATE TABLE IF NOT EXISTS user_honor_preference (
  uid VARCHAR(32) PRIMARY KEY,
  display_mode VARCHAR(16) NOT NULL DEFAULT 'AUTO' COMMENT 'AUTO/SELECTED/HIDDEN',
  selected_key VARCHAR(64) DEFAULT NULL COMMENT '展示指定标签对应的 group_code',
  gmt_modified DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户荣誉标签佩戴偏好';

SET @col_badge_type := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'user_algorithm_title' AND COLUMN_NAME = 'badge_type'
);
SET @sql_badge_type := IF(@col_badge_type = 0,
  'ALTER TABLE user_algorithm_title ADD COLUMN badge_type VARCHAR(24) DEFAULT NULL COMMENT ''CHAMPION/WEEKLY/TIER''',
  'SELECT 1');
PREPARE stmt_bt FROM @sql_badge_type;
EXECUTE stmt_bt;
DEALLOCATE PREPARE stmt_bt;

SET @col_badge_color := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'user_algorithm_title' AND COLUMN_NAME = 'badge_color'
);
SET @sql_badge_color := IF(@col_badge_color = 0,
  'ALTER TABLE user_algorithm_title ADD COLUMN badge_color VARCHAR(32) DEFAULT NULL COMMENT ''HEX 颜色''',
  'SELECT 1');
PREPARE stmt_bc FROM @sql_badge_color;
EXECUTE stmt_bc;
DEALLOCATE PREPARE stmt_bc;
