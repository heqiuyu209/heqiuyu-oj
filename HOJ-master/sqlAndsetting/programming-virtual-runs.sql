USE hoj;

SET @programming_vp_exists = (
    SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'contest_virtual_run' AND column_name = 'program_kind'
);
SET @programming_vp_change = IF(@programming_vp_exists = 0,
    'ALTER TABLE contest_virtual_run
       MODIFY cid BIGINT UNSIGNED NULL,
       ADD tid BIGINT UNSIGNED NULL,
       ADD program_kind TINYINT NULL,
       ADD oi_score_type VARCHAR(32) NULL,
       ADD cf_round_id INT UNSIGNED NULL,
       ADD cf_account_id BIGINT NULL,
       ADD cf_handle VARCHAR(64) NULL,
       ADD cf_checked_at DATETIME(3) NULL,
       ADD KEY idx_vp_training(tid,uid,id),
       ADD UNIQUE KEY uk_vp_cf_start(cf_handle,cf_round_id,started_at),
       ADD CONSTRAINT fk_vp_training FOREIGN KEY(tid) REFERENCES training(id) ON DELETE CASCADE,
       ADD CONSTRAINT ck_vp_target CHECK ((cid IS NULL) <> (tid IS NULL))',
    'SELECT 1');
PREPARE programming_vp_upgrade FROM @programming_vp_change;
EXECUTE programming_vp_upgrade;
DEALLOCATE PREPARE programming_vp_upgrade;

SET @programming_vp_cf_column = IF(EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'external_submission' AND column_name = 'cf_virtual'
), 'SELECT 1', 'ALTER TABLE external_submission ADD cf_virtual TINYINT(1) NOT NULL DEFAULT 0');
PREPARE programming_vp_cf_upgrade FROM @programming_vp_cf_column;
EXECUTE programming_vp_cf_upgrade;
DEALLOCATE PREPARE programming_vp_cf_upgrade;

CREATE TABLE IF NOT EXISTS virtual_run_problem (
    run_id BIGINT UNSIGNED NOT NULL,
    slot_id BIGINT UNSIGNED NOT NULL,
    pid BIGINT UNSIGNED NOT NULL,
    display_id VARCHAR(255) NOT NULL,
    problem_id VARCHAR(255) NOT NULL,
    title VARCHAR(255) NOT NULL,
    sort_order INT NOT NULL,
    is_remote TINYINT(1) NOT NULL,
    max_score INT NOT NULL,
    PRIMARY KEY (run_id, slot_id),
    CONSTRAINT fk_vp_problem_run FOREIGN KEY (run_id) REFERENCES contest_virtual_run(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS virtual_run_submission (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    run_id BIGINT UNSIGNED NOT NULL,
    slot_id BIGINT UNSIGNED NOT NULL,
    submit_id BIGINT UNSIGNED NULL,
    cf_submit_id BIGINT UNSIGNED NULL,
    submitted_at DATETIME(3) NOT NULL,
    cf_status INT NULL,
    cf_language VARCHAR(255) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_vp_local_submit (submit_id),
    UNIQUE KEY uk_vp_cf_submit (cf_submit_id),
    KEY idx_vp_submissions (run_id,submitted_at,id),
    CONSTRAINT fk_vp_submit_problem FOREIGN KEY (run_id,slot_id) REFERENCES virtual_run_problem(run_id,slot_id) ON DELETE CASCADE,
    CONSTRAINT fk_vp_submit_judge FOREIGN KEY (submit_id) REFERENCES judge(submit_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
