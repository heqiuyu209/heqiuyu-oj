USE `hoj`;

SET @col_std_len := (
  SELECT COALESCE(CHARACTER_MAXIMUM_LENGTH, 0) FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'codeforces_browser_submit' AND column_name = 'cpp_standard'
);
SET @sql_std_len := IF(@col_std_len > 0 AND @col_std_len < 16,
  'ALTER TABLE `codeforces_browser_submit` MODIFY COLUMN `cpp_standard` varchar(16) NOT NULL',
  'SELECT 1');
PREPARE stmt_std_len FROM @sql_std_len;
EXECUTE stmt_std_len;
DEALLOCATE PREPARE stmt_std_len;
