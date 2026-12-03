USE hoj;

CREATE TABLE IF NOT EXISTS ai_diagram_result (
    run_id CHAR(32) PRIMARY KEY,
    uid VARCHAR(32) NOT NULL,
    diagram_json TEXT NOT NULL,
    expires_ms BIGINT NOT NULL,
    KEY ix_ai_diagram_result_expiry(expires_ms)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
