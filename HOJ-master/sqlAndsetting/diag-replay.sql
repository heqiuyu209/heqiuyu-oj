USE hoj;

CREATE TABLE IF NOT EXISTS `diag_replay` (
    `id` BIGINT PRIMARY KEY AUTO_INCREMENT,
    `submit_id` BIGINT NOT NULL,
    `uid` VARCHAR(32) NOT NULL COMMENT 'Matches judge.uid',
    `pid` BIGINT NOT NULL,
    `case_version` BIGINT NULL,
    `evidence_state` TINYINT NOT NULL DEFAULT 2 COMMENT '1=VERIFIED 2=UNVERIFIED 3=STALE 4=FAILED 5=TIMEOUT',
    `compile_ms` INT NULL,
    `run_ms` INT NULL,
    `total_ms` INT NULL,
    `detail_json` LONGTEXT NULL COMMENT 'Per-case replay evidence with bounded output',
    `created_at` DATETIME NOT NULL,
    UNIQUE KEY `uk_submit` (`submit_id`),
    KEY `idx_uid_pid` (`uid`, `pid`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
