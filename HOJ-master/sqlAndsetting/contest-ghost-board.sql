CREATE TABLE IF NOT EXISTS contest_ghost_team (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    cid BIGINT UNSIGNED NOT NULL,
    team_key VARCHAR(128) NOT NULL,
    team_name VARCHAR(255) NOT NULL,
    school VARCHAR(255) NULL,
    is_unofficial TINYINT(1) NOT NULL DEFAULT 0,
    medal VARCHAR(32) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ghost_team_cid_key (cid, team_key),
    KEY idx_ghost_team_cid (cid),
    CONSTRAINT fk_ghost_team_contest FOREIGN KEY (cid) REFERENCES contest(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS contest_ghost_submission (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    cid BIGINT UNSIGNED NOT NULL,
    team_id BIGINT UNSIGNED NOT NULL,
    display_id VARCHAR(32) NOT NULL,
    status INT NOT NULL,
    submit_seconds BIGINT NOT NULL,
    PRIMARY KEY (id),
    KEY idx_ghost_sub_cid_time (cid, submit_seconds, id),
    KEY idx_ghost_sub_team (team_id),
    CONSTRAINT fk_ghost_sub_team FOREIGN KEY (team_id) REFERENCES contest_ghost_team(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
