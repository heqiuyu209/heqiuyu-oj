-- Idempotent QOJ (qoj.ac) problem catalogue table.
CREATE TABLE IF NOT EXISTS remote_qoj_problem (
    problem_key VARCHAR(128) NOT NULL PRIMARY KEY,
    qoj_problem_id BIGINT NOT NULL,
    contest_id BIGINT NULL,
    problem_index VARCHAR(16) NULL,
    title VARCHAR(255) NOT NULL,
    tags_json TEXT NOT NULL,
    source_url VARCHAR(512) NOT NULL,
    content_hash CHAR(64) NOT NULL,
    revision INT NOT NULL DEFAULT 1,
    available TINYINT(1) NOT NULL DEFAULT 1,
    changed_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    KEY idx_remote_qoj_available_pid (available, qoj_problem_id),
    KEY idx_remote_qoj_contest (contest_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
