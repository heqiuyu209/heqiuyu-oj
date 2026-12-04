USE hoj;

CREATE TABLE IF NOT EXISTS `study_resume` (
  `uid`             BIGINT UNSIGNED NOT NULL COMMENT '账号',
  `target_kind`     TINYINT  NOT NULL COMMENT '1=题目 2=待办任务',
  `target_id`       BIGINT UNSIGNED NOT NULL COMMENT '题目 pid 或任务 taskId',
  `last_action_ref` VARCHAR(128) NULL COMMENT '最后一项可核验动作引用，如 submit:314',
  `last_action_seq` BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '单调序号，乱序回包据此拒绝',
  `resume_epoch`    BIGINT UNSIGNED NOT NULL DEFAULT 1 COMMENT '自习编号；切换/清除时 +1，旧回包失效',
  `state`           TINYINT NOT NULL DEFAULT 10 COMMENT '10=有效 20=目标已失效待重选 30=已清除',
  `version`         BIGINT UNSIGNED NOT NULL DEFAULT 1 COMMENT '记录版本',
  `event_at`        DATETIME NOT NULL COMMENT '上述动作实际发生时间',
  `recorded_at`     DATETIME NOT NULL COMMENT '本行写入时间',
  `updated_at`      DATETIME NOT NULL,
  PRIMARY KEY (`uid`),
  KEY `idx_target` (`target_kind`, `target_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='首版续学目标';
