USE `hoj`;

SET @col_tid := (
  SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'codeforces_browser_submit' AND column_name = 'tid'
);
SET @sql_tid := IF(@col_tid = 0,
  'ALTER TABLE `codeforces_browser_submit` ADD COLUMN `tid` bigint unsigned DEFAULT NULL AFTER `pid`',
  'SELECT 1');
PREPARE stmt_tid FROM @sql_tid;
EXECUTE stmt_tid;
DEALLOCATE PREPARE stmt_tid;

SET @col_gid := (
  SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'codeforces_browser_submit' AND column_name = 'gid'
);
SET @sql_gid := IF(@col_gid = 0,
  'ALTER TABLE `codeforces_browser_submit` ADD COLUMN `gid` bigint unsigned DEFAULT NULL AFTER `tid`',
  'SELECT 1');
PREPARE stmt_gid FROM @sql_gid;
EXECUTE stmt_gid;
DEALLOCATE PREPARE stmt_gid;
