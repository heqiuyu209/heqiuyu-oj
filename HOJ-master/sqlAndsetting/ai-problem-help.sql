CREATE TABLE IF NOT EXISTS ai_problem_help (
  pid BIGINT NOT NULL,
  statement_hash CHAR(64) NOT NULL,
  revision BIGINT NOT NULL DEFAULT 1,
  published TINYINT NOT NULL DEFAULT 1,
  material_json TEXT NOT NULL,
  PRIMARY KEY (pid, statement_hash)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
