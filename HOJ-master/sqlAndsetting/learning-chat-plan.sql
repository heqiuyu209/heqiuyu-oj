USE hoj;

CREATE TABLE IF NOT EXISTS ai_chat_plan (
 id CHAR(32) PRIMARY KEY, uid VARCHAR(32) NOT NULL, scope_hash CHAR(64) NOT NULL,
 revision INT NOT NULL, plan_json TEXT NOT NULL, confirmed BOOLEAN NOT NULL DEFAULT FALSE,
 expires_ms BIGINT NOT NULL, KEY ix_chat_plan_expiry(expires_ms)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
