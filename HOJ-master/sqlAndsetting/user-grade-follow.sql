USE `hoj`;

SET @grade_col := (SELECT COUNT(*) FROM information_schema.columns
                   WHERE table_schema = DATABASE()
                     AND table_name = 'user_info'
                     AND column_name = 'grade');
SET @grade_sql := IF(@grade_col = 0,
  'ALTER TABLE `user_info` ADD COLUMN `grade` SMALLINT UNSIGNED NULL COMMENT ''入学年级，如 2024、2025'' AFTER `number`',
  'DO 0');
PREPARE grade_stmt FROM @grade_sql;
EXECUTE grade_stmt;
DEALLOCATE PREPARE grade_stmt;
SET @grade_col := NULL;
SET @grade_sql := NULL;

SET @grade_idx := (SELECT COUNT(*) FROM information_schema.statistics
                   WHERE table_schema = DATABASE()
                     AND table_name = 'user_info'
                     AND index_name = 'idx_user_grade');
SET @grade_idx_sql := IF(@grade_idx = 0,
  'ALTER TABLE `user_info` ADD INDEX `idx_user_grade` (`grade`, `status`)',
  'DO 0');
PREPARE grade_idx_stmt FROM @grade_idx_sql;
EXECUTE grade_idx_stmt;
DEALLOCATE PREPARE grade_idx_stmt;
SET @grade_idx := NULL;
SET @grade_idx_sql := NULL;

UPDATE `user_info`
SET `grade` = 2000 + CAST(SUBSTRING(TRIM(`number`), 2, 2) AS UNSIGNED)
WHERE `grade` IS NULL
  AND `number` IS NOT NULL
  AND TRIM(`number`) REGEXP '^[12][0-9]{9}$';

CREATE TABLE IF NOT EXISTS `user_follow` (
  `follower_uid` VARCHAR(32) NOT NULL COMMENT '关注者 uuid',
  `followee_uid` VARCHAR(32) NOT NULL COMMENT '被关注者 uuid',
  `gmt_create`   DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`follower_uid`, `followee_uid`),
  KEY `idx_followee` (`followee_uid`, `gmt_create`),
  KEY `idx_follower_time` (`follower_uid`, `gmt_create`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户关注关系';
