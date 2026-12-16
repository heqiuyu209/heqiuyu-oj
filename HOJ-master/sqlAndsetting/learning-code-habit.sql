USE `hoj`;

SET @habit_col := (SELECT COUNT(*) FROM information_schema.columns
                   WHERE table_schema = DATABASE()
                     AND table_name = 'learning_claim'
                     AND column_name = 'habit_key');
SET @habit_sql := IF(@habit_col = 0,
  'ALTER TABLE `learning_claim`
     ADD COLUMN `habit_key` VARCHAR(64) NULL COMMENT ''固定习惯编码，如 habit:stack_large_array'' AFTER `claim_type`,
     ADD COLUMN `pass_streak` INT NOT NULL DEFAULT 0 COMMENT ''跨题正向复验连续通过次数'' AFTER `status`,
     ADD COLUMN `last_pass_pid` BIGINT UNSIGNED NULL COMMENT ''最近一次正向复验通过的题目 id'' AFTER `pass_streak`,
     ADD COLUMN `last_triggered_at` DATETIME NULL COMMENT ''最近一次触发或复发时间'' AFTER `event_at`',
  'DO 0');
PREPARE habit_stmt FROM @habit_sql;
EXECUTE habit_stmt;
DEALLOCATE PREPARE habit_stmt;
SET @habit_col := NULL;
SET @habit_sql := NULL;

SET @habit_idx := (SELECT COUNT(*) FROM information_schema.statistics
                   WHERE table_schema = DATABASE()
                     AND table_name = 'learning_claim'
                     AND index_name = 'idx_uid_habit');
SET @habit_idx_sql := IF(@habit_idx = 0,
  'ALTER TABLE `learning_claim` ADD INDEX `idx_uid_habit` (`uid`, `habit_key`)',
  'DO 0');
PREPARE habit_idx_stmt FROM @habit_idx_sql;
EXECUTE habit_idx_stmt;
DEALLOCATE PREPARE habit_idx_stmt;
SET @habit_idx := NULL;
SET @habit_idx_sql := NULL;

CREATE TABLE IF NOT EXISTS `user_code_style_profile` (
  `uid`              VARCHAR(32) NOT NULL COMMENT 'user_info.uuid',
  `sample_count`     INT NOT NULL DEFAULT 0 COMMENT '已分析的 C/C++ 提交样本数',
  `stl_vector_cnt`   INT NOT NULL DEFAULT 0 COMMENT '使用 vector 的样本数',
  `static_array_cnt` INT NOT NULL DEFAULT 0 COMMENT '使用全局/静态数组的样本数',
  `fast_io_cnt`      INT NOT NULL DEFAULT 0 COMMENT '使用 sync_with_stdio(false) 或 scanf 的样本数',
  `long_long_cnt`    INT NOT NULL DEFAULT 0 COMMENT '使用 long long 的样本数',
  `preferred_style`  VARCHAR(32) NOT NULL DEFAULT 'UNKNOWN' COMMENT 'STL / STATIC_ARRAY / MIXED / UNKNOWN',
  `updated_at`       DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`uid`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户代码风格自动画像';
