USE hoj;

SET @contest_upsolve_upgrade = IF(EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'contest' AND column_name = 'upsolve_days'
), 'SELECT 1', 'ALTER TABLE contest ADD COLUMN upsolve_days INT NOT NULL DEFAULT 7');
PREPARE contest_upsolve_stmt FROM @contest_upsolve_upgrade;
EXECUTE contest_upsolve_stmt;
DEALLOCATE PREPARE contest_upsolve_stmt;

ALTER TABLE contest ALTER COLUMN allow_end_submit SET DEFAULT 1;
