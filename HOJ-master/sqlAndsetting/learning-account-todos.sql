USE hoj;

SET @todo_upgrade = IF(EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'ai_planning_run' AND column_name = 'purpose'
), 'DO 0', 'ALTER TABLE ai_planning_run ADD COLUMN purpose VARCHAR(16) NOT NULL DEFAULT ''TRAINING_PLAN''');
PREPARE todo_upgrade_stmt FROM @todo_upgrade;
EXECUTE todo_upgrade_stmt;
DEALLOCATE PREPARE todo_upgrade_stmt;

SET @todo_upgrade = IF(EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'learning_account_task' AND column_name = 'deleted_ms'
), 'DO 0', 'ALTER TABLE learning_account_task ADD COLUMN deleted_ms BIGINT NULL');
PREPARE todo_upgrade_stmt FROM @todo_upgrade;
EXECUTE todo_upgrade_stmt;
DEALLOCATE PREPARE todo_upgrade_stmt;

SET @todo_upgrade = IF(EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'learning_account_task'
        AND column_name IN ('original_due','current_due') AND is_nullable = 'NO'
), 'ALTER TABLE learning_account_task MODIFY original_due DATE NULL, MODIFY current_due DATE NULL', 'DO 0');
PREPARE todo_upgrade_stmt FROM @todo_upgrade;
EXECUTE todo_upgrade_stmt;
DEALLOCATE PREPARE todo_upgrade_stmt;
