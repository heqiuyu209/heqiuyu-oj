USE `hoj`;

CREATE TABLE IF NOT EXISTS knowledge_async_job (
  id char(32) NOT NULL,
  job_type varchar(32) NOT NULL,
  requested_by varchar(32) NOT NULL,
  request_id varchar(64) NOT NULL,
  input_hash char(64) NOT NULL,
  document_id char(32) DEFAULT NULL,
  version int DEFAULT NULL,
  state varchar(16) NOT NULL,
  progress_done int NOT NULL DEFAULT 0,
  progress_total int NOT NULL DEFAULT 0,
  stage_message varchar(255) DEFAULT NULL,
  payload_json mediumtext DEFAULT NULL,
  result_json mediumtext DEFAULT NULL,
  error_status int DEFAULT NULL,
  error_message varchar(500) DEFAULT NULL,
  created_at datetime(3) NOT NULL,
  updated_at datetime(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_knowledge_async_job_req (requested_by, job_type, request_id),
  KEY idx_knowledge_async_job_state (state, created_at),
  KEY idx_knowledge_async_job_owner (requested_by, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
