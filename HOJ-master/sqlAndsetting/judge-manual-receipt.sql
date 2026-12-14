-- ============================================================
-- B9 人工改判操作回执（段 3 · 人工改判入口）
-- 一次人工改判由 (submit_id, operation_id) 唯一标识，operation_id 由前端生成：
--   同一标识携带同一请求 → 视为重试，返回「已处理」，零写入零事件；
--   同一标识携带不同参数 → 拒绝，零写入；
--   新标识重复同一裁决   → 正常结算并留回执，revision 保持原值。
-- 回执与裁决同事务提交：最后写入，发件箱失败时随事务一起回滚。
-- 不修改 judge / judge_case / judge_verdict_state 结构。
-- ============================================================
USE hoj;
CREATE TABLE IF NOT EXISTS `judge_manual_receipt` (
  `id`                      BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `submit_id`               BIGINT UNSIGNED NOT NULL COMMENT '提交id',
  `operation_id`            VARCHAR(64) NOT NULL
                            COMMENT '前端为一次人工改判生成的幂等标识；重试必须复用',
  `status`                  INT NOT NULL COMMENT '请求写入的裁决状态',
  `score`                   INT NULL COMMENT '请求写入的分数；null 表示不改写',
  `expected_revision`       BIGINT UNSIGNED NOT NULL
                            COMMENT '请求发起时读到的提交级 revision',
  `expected_judge_version`  INT NOT NULL
                            COMMENT '请求发起时读到的 judge.version',
  `result_revision`         BIGINT UNSIGNED NOT NULL
                            COMMENT '本次操作落库后的提交级 revision',
  `outcome`                 VARCHAR(32) NOT NULL
                            COMMENT 'APPLIED_WITH_EVENT / APPLIED_NO_EVENT',
  `digest`                  CHAR(64) NULL COMMENT '本次人工裁决摘要',
  `operator`                VARCHAR(255) NULL COMMENT '发起人工改判的管理员账号',
  `created_at`              DATETIME NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_submit_operation` (`submit_id`, `operation_id`),
  KEY `idx_submit_created` (`submit_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='人工改判操作回执；与裁决同事务提交';


-- 建表后自检
-- SELECT COUNT(*) FROM information_schema.tables
--  WHERE table_schema = DATABASE() AND table_name = 'judge_manual_receipt';
