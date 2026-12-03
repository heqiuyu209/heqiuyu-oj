USE hoj;
CREATE TABLE IF NOT EXISTS learning_reserved_problem (
 pid BIGINT PRIMARY KEY
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS learning_preference_trial (
 uid VARCHAR(32) PRIMARY KEY, arm VARCHAR(12) NOT NULL, expires_ms BIGINT NOT NULL,
 minutes SMALLINT, weekday_mask TINYINT UNSIGNED, preference_id CHAR(32), KEY ix_preference_expiry(expires_ms)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS learning_planning_trial (
 uid VARCHAR(32) PRIMARY KEY, arm VARCHAR(8) NOT NULL, starts_ms BIGINT NOT NULL, ends_ms BIGINT NOT NULL,
 entered_ms BIGINT, first_draft CHAR(32), displayed_ms BIGINT, first_interface VARCHAR(8)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS ai_site_policy (
 id TINYINT PRIMARY KEY, contest_mode BOOLEAN NOT NULL DEFAULT FALSE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
INSERT IGNORE INTO ai_site_policy(id,contest_mode) VALUES(1,FALSE);
CREATE TABLE IF NOT EXISTS ai_activity (
 uid VARCHAR(32) PRIMARY KEY, owner_token VARCHAR(64) NOT NULL, deadline_ms BIGINT NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS ai_planning_run (
 id CHAR(32) PRIMARY KEY, uid VARCHAR(32) NOT NULL, request_id VARCHAR(64) NOT NULL,
 request_hash CHAR(64) NOT NULL, model_fingerprint CHAR(64) NOT NULL,
 utterance TEXT, draft_ref CHAR(32), base_revision INT, preference_id CHAR(32),
 state VARCHAR(20) NOT NULL, phase VARCHAR(16) NOT NULL, attempts INT NOT NULL DEFAULT 0,
 created_ms BIGINT NOT NULL, deadline_ms BIGINT NOT NULL, lease_token CHAR(32), lease_ms BIGINT,
 step_no TINYINT, command_json TEXT, command_hash CHAR(64), result_ref CHAR(32), result_revision INT,
 error_code INT, message VARCHAR(240), input_tokens INT, output_tokens INT, cached_input_tokens INT,
 started_ms BIGINT, model_started_ms BIGINT, model_finished_ms BIGINT, finished_ms BIGINT,
 UNIQUE KEY uq_run_request(uid,request_id), KEY ix_queue(state,phase,created_ms),
 KEY ix_lease(state,lease_ms), KEY ix_deadline(state,deadline_ms)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS learning_schedule_draft (
 id CHAR(32) PRIMARY KEY, uid VARCHAR(32) NOT NULL, revision INT NOT NULL,
 created_ms BIGINT NOT NULL, updated_ms BIGINT NOT NULL, title VARCHAR(180) NOT NULL,
 snapshot_json MEDIUMTEXT NOT NULL, confirmed_revision INT, plan_id CHAR(32),
 KEY ix_draft_user(uid,updated_ms)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS learning_account_task (
 id CHAR(32) PRIMARY KEY, uid VARCHAR(32) NOT NULL, plan_id CHAR(32), kind VARCHAR(16) NOT NULL,
 problem_id BIGINT, title VARCHAR(255) NOT NULL, assigned_ms BIGINT NOT NULL,
 original_due DATE NOT NULL, current_due DATE NOT NULL, budget_minutes SMALLINT NOT NULL,
 self_done_ms BIGINT, observed_ac_ms BIGINT, first_submit_id BIGINT, revision INT NOT NULL DEFAULT 1, import_key CHAR(64),
 UNIQUE KEY uq_import(uid,import_key), KEY ix_task_user(uid,current_due), KEY ix_task_plan(plan_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS learning_task_slot (
 task_id CHAR(32) NOT NULL, uid VARCHAR(32) NOT NULL, slot_date DATE NOT NULL, minutes SMALLINT NOT NULL,
 PRIMARY KEY(task_id,slot_date), KEY ix_slot_owner(uid,slot_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS learning_task_event (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, task_id CHAR(32) NOT NULL, kind VARCHAR(24) NOT NULL,
 old_due DATE, new_due DATE, occurred_ms BIGINT NOT NULL, observed_ms BIGINT NOT NULL,
 KEY ix_task_event(task_id,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS ai_chat_history (
 id CHAR(32) PRIMARY KEY, uid VARCHAR(32) NOT NULL, scope_hash CHAR(64) NOT NULL,
 history_json MEDIUMTEXT NOT NULL, expires_ms BIGINT NOT NULL, KEY ix_history_expiry(expires_ms)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
