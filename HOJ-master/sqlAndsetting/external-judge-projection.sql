CREATE TABLE IF NOT EXISTS external_judge_projection (
    platform VARCHAR(24) NOT NULL,
    external_id BIGINT NOT NULL,
    pid BIGINT UNSIGNED NOT NULL,
    submit_id BIGINT UNSIGNED NOT NULL,
    PRIMARY KEY (platform, external_id, pid),
    UNIQUE KEY uk_ext_judge_submit (submit_id),
    CONSTRAINT fk_ext_judge_projection_judge FOREIGN KEY (submit_id) REFERENCES judge(submit_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS external_judge_cursor (
    account_id BIGINT NOT NULL PRIMARY KEY,
    synced_at DATETIME(3) NOT NULL,
    CONSTRAINT fk_ext_judge_cursor_account FOREIGN KEY (account_id) REFERENCES external_account(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
