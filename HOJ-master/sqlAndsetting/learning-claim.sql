USE hoj;

CREATE TABLE IF NOT EXISTS learning_claim_v0 (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    uid VARCHAR(32) NOT NULL,
    pid BIGINT NOT NULL,
    submit_id BIGINT NOT NULL,
    claim_type TINYINT NOT NULL COMMENT '1=COMPILE_ERROR 2=PRESENTATION_ERROR 3=SIGNAL 4=WA_EVIDENCE',
    signal_no INT NULL,
    signal_name VARCHAR(64) NULL,
    err_file VARCHAR(255) NULL,
    err_line INT NULL,
    err_col INT NULL,
    err_kind VARCHAR(128) NULL,
    case_seq INT NULL,
    evidence_state TINYINT NOT NULL DEFAULT 2 COMMENT '1=VERIFIED 2=UNVERIFIED 3=STALE',
    state TINYINT NOT NULL DEFAULT 1 COMMENT '1=OPEN 2=RESOLVED 3=DISPUTED',
    retest_submit_id BIGINT NULL,
    variant_submit_id BIGINT NULL,
    created_at DATETIME NOT NULL,
    KEY idx_uid_pid (uid, pid),
    KEY idx_uid_state (uid, state),
    KEY idx_submit (submit_id, claim_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SET @u5_retest_upgrade = IF(EXISTS (
    SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
      AND table_name='learning_claim_v0' AND column_name='retest_submit_id'
), 'DO 0', 'ALTER TABLE learning_claim_v0 ADD COLUMN retest_submit_id BIGINT NULL');
PREPARE u5_retest_stmt FROM @u5_retest_upgrade;
EXECUTE u5_retest_stmt;
DEALLOCATE PREPARE u5_retest_stmt;

SET @u5_variant_upgrade = IF(EXISTS (
    SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
      AND table_name='learning_claim_v0' AND column_name='variant_submit_id'
), 'DO 0', 'ALTER TABLE learning_claim_v0 ADD COLUMN variant_submit_id BIGINT NULL');
PREPARE u5_variant_stmt FROM @u5_variant_upgrade;
EXECUTE u5_variant_stmt;
DEALLOCATE PREPARE u5_variant_stmt;

CREATE TABLE IF NOT EXISTS problem_mechanism (
    pid BIGINT NOT NULL,
    mechanism VARCHAR(64) NOT NULL,
    labeled_by VARCHAR(32) NOT NULL,
    labeled_at DATETIME NOT NULL,
    PRIMARY KEY (pid, mechanism),
    KEY idx_mechanism_pid (mechanism, pid)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
