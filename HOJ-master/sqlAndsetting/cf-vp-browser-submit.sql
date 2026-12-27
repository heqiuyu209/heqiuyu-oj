USE `hoj`;

SET @col_vrun := (
  SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'codeforces_browser_submit' AND column_name = 'virtual_run_id'
);
SET @sql_vrun := IF(@col_vrun = 0,
  'ALTER TABLE `codeforces_browser_submit` ADD COLUMN `virtual_run_id` bigint unsigned DEFAULT NULL AFTER `cid`',
  'SELECT 1');
PREPARE stmt_vrun FROM @sql_vrun;
EXECUTE stmt_vrun;
DEALLOCATE PREPARE stmt_vrun;

SET @idx_vrun := (
  SELECT COUNT(*) FROM information_schema.statistics
  WHERE table_schema = DATABASE() AND table_name = 'codeforces_browser_submit' AND index_name = 'idx_cf_bs_vrun'
);
SET @sql_idx_vrun := IF(@idx_vrun = 0,
  'ALTER TABLE `codeforces_browser_submit` ADD INDEX `idx_cf_bs_vrun` (`virtual_run_id`)',
  'SELECT 1');
PREPARE stmt_idx_vrun FROM @sql_idx_vrun;
EXECUTE stmt_idx_vrun;
DEALLOCATE PREPARE stmt_idx_vrun;
