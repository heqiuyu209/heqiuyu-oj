-- ============================================================
-- HOJ 学习记忆系统 · 语义层（PART B）落地迁移
-- 依据：docs/docs/ai/memory-system/schema.sql（草案 v1）
--
-- 与草案的唯一差异：
--   草案使用 DROP TABLE IF EXISTS + CREATE TABLE，
--   本脚本改为 CREATE TABLE IF NOT EXISTS，不带 DROP。
--   原因：草案是空库设计稿，本脚本要能在已有数据的库上反复执行。
--
-- 执行顺序：被引用表在前（learning_claim -> evidence/group/display -> outbox）
-- 幂等性：可重复执行，已存在的表不会重建
--
-- 【重要】uid 类型说明
--   learning_claim_v0（U5 实验表）使用 uid VARCHAR(32)，
--   本套正式表按 schema.sql 设计使用 uid BIGINT UNSIGNED。
--   两者不能直接 JOIN。迁移 v0 数据时必须显式 CAST，或先把 v0 的 uid 规整。
--   新代码一律用 BIGINT UNSIGNED。
-- ============================================================

USE hoj;


-- ------------------------------------------------------------
-- B1 学习主张（一条卡点）
-- 最小语义单元：同一学生、明确适用范围内、可独立核验和修正的一项学习主张
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `learning_claim` (
  `id`                   BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `uid`                  BIGINT UNSIGNED NOT NULL,
  `claim_type`           TINYINT NOT NULL DEFAULT 1 COMMENT '1=实现类卡点 2=到期复验项',
  `title`                VARCHAR(200) NOT NULL COMMENT '主张正文，如「半开区间循环访问了右端点」',
  `scope_kind`           TINYINT NOT NULL COMMENT '适用范围类型 1=知识点 2=单题 3=专题',
  `scope_ref`            BIGINT UNSIGNED NULL COMMENT '适用范围对象 id',
  `status`               TINYINT NOT NULL DEFAULT 10
     COMMENT '10=待验证 20=已复现 30=已复验通过 40=待复核 50=证据冲突·待复验 60=已解决 70=待归类',
  `diagnostic_coverage`  VARCHAR(500) NULL COMMENT '专项覆盖范围（D12 正式字段）',
  `next_review_at`       DATETIME NULL COMMENT '约定复验到期时间',
  `version`              BIGINT UNSIGNED NOT NULL DEFAULT 1 COMMENT '实体内单调（D6）',
  `event_at`             DATETIME NOT NULL COMMENT '事件时间',
  `recorded_at`          DATETIME NOT NULL COMMENT '记录时间',
  `updated_at`           DATETIME NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_uid_scope_status` (`uid`, `scope_kind`, `scope_ref`, `status`),
  KEY `idx_uid_status_event` (`uid`, `status`, `event_at`),
  KEY `idx_uid_review`       (`uid`, `next_review_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='学习主张 / 卡点';


-- ------------------------------------------------------------
-- B2 主张与证据的多对多
-- 一条卡点可挂多条证据；verdict_revision 用于检测证据翻转
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `learning_claim_evidence` (
  `claim_id`         BIGINT UNSIGNED NOT NULL,
  `evidence_kind`    TINYINT NOT NULL COMMENT '1=提交裁决 2=专项检查 3=待办操作 4=展示回执',
  `evidence_ref`     VARCHAR(128) NOT NULL COMMENT 'submitId / diagRunId / actionId',
  `verdict_revision` BIGINT UNSIGNED NULL COMMENT '证据自身的裁决修订号，翻转检测用',
  `supports`         TINYINT NOT NULL COMMENT '1=支持 2=反驳',
  `scope_note`       VARCHAR(200) NULL COMMENT '该证据覆盖到哪一段（作用域限定）',
  `recorded_at`      DATETIME NOT NULL,
  PRIMARY KEY (`claim_id`, `evidence_kind`, `evidence_ref`),
  KEY `idx_evidence` (`evidence_kind`, `evidence_ref`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='主张-证据引用';


-- ------------------------------------------------------------
-- B3 分组：合并只建关系，原记录不动（D4.2）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `learning_claim_group` (
  `group_id`   BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `uid`        BIGINT UNSIGNED NOT NULL,
  `created_at` DATETIME NOT NULL,
  PRIMARY KEY (`group_id`),
  KEY `idx_uid` (`uid`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='同机制分组合并';

CREATE TABLE IF NOT EXISTS `learning_claim_group_member` (
  `group_id`  BIGINT UNSIGNED NOT NULL,
  `claim_id`  BIGINT UNSIGNED NOT NULL,
  `joined_at` DATETIME NOT NULL,
  PRIMARY KEY (`group_id`, `claim_id`),
  UNIQUE KEY `uk_claim` (`claim_id`)   -- 一条卡点只能属于一个分组，拆开=删行
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='分组成员；删行即拆开';


-- ------------------------------------------------------------
-- B4 合并提案（拒绝也是要留痕的动作，D4.1）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `learning_claim_merge_proposal` (
  `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `uid`         BIGINT UNSIGNED NOT NULL,
  `claim_ids`   JSON NOT NULL COMMENT '参与合并的 claim id 列表',
  `reason`      VARCHAR(500) NULL COMMENT '判据与理由（教练定义，模型可提议）',
  `status`      TINYINT NOT NULL DEFAULT 0 COMMENT '0=待决 1=已接受 2=已拒绝',
  `note`        VARCHAR(500) NULL COMMENT '拒绝时学生的原话备注',
  `created_at`  DATETIME NOT NULL,
  `reviewed_at` DATETIME NULL,
  PRIMARY KEY (`id`),
  KEY `idx_uid_status` (`uid`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='合并提案与审核动作';


-- ------------------------------------------------------------
-- B5 展示回执（只证明「发布过 + 上报过」，D15）
-- uk_claim_ver_slot 是折叠写入的关键：
--   INSERT ... ON DUPLICATE KEY UPDATE last_shown_at=NOW(), shown_count=shown_count+1
-- 注意：ON DUPLICATE KEY 对无唯一约束的表无效（历史踩坑），本表有唯一键，可用。
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `learning_claim_display` (
  `id`               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `uid`              BIGINT UNSIGNED NOT NULL,
  `claim_id`         BIGINT UNSIGNED NOT NULL,
  `claim_version`    BIGINT UNSIGNED NOT NULL COMMENT '展示时的记忆版本',
  `evidence_version` VARCHAR(200) NOT NULL COMMENT '展示时的证据版本快照，用于按记录时间还原',
  `slot`             TINYINT NOT NULL COMMENT '1=当前卡点 2=待复验 3=分页',
  `first_shown_at`   DATETIME NOT NULL,
  `last_shown_at`    DATETIME NOT NULL,
  `shown_count`      INT UNSIGNED NOT NULL DEFAULT 1 COMMENT '同版本连续刷新折叠计数',
  `adopted`          TINYINT NOT NULL DEFAULT 0 COMMENT '学生是否据此创建练习任务',
  `created_at`       DATETIME NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_claim_ver_slot` (`claim_id`, `claim_version`, `slot`),
  KEY `idx_uid_time` (`uid`, `first_shown_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='展示回执；明细保留30天，到期只留汇总';


-- ------------------------------------------------------------
-- B6 事务性发件箱（D7）
-- 最终裁决、verdictRevision、outbox 行必须在同一 MySQL 事务内提交
-- uk_submit_rev 让重复入队天然幂等
-- status: 0=待处理 1=处理中 2=完成 3=死信
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `verdict_change_outbox` (
  `id`               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `submit_id`        BIGINT UNSIGNED NOT NULL,
  `verdict_revision` BIGINT UNSIGNED NOT NULL COMMENT '覆盖终态入口：正常判题/重判/人工改判',
  `payload`          JSON NOT NULL,
  `status`           TINYINT NOT NULL DEFAULT 0 COMMENT '0=待处理 1=处理中 2=完成 3=死信',
  `retry_count`      INT NOT NULL DEFAULT 0,
  `next_retry_at`    DATETIME NULL,
  `created_at`       DATETIME NOT NULL,
  `processed_at`     DATETIME NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_submit_rev` (`submit_id`, `verdict_revision`),
  KEY `idx_status_retry` (`status`, `next_retry_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='裁决变更发件箱';


-- ------------------------------------------------------------
-- B7 消费幂等（与目标更新同事务提交，D7）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `memory_event_consumed` (
  `submit_id`        BIGINT UNSIGNED NOT NULL,
  `verdict_revision` BIGINT UNSIGNED NOT NULL,
  `outbox_id`        BIGINT UNSIGNED NOT NULL,
  `consumed_at`      DATETIME NOT NULL,
  PRIMARY KEY (`submit_id`, `verdict_revision`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='消费去重；与业务更新同事务';


-- ------------------------------------------------------------
-- B8 裁决修订状态（D7 实现层）
-- 只设一份当前有效裁决：current_* = 最后发布的有效裁决，撤回后置 NULL
-- revision 为提交级单调递增计数器：供 outbox 幂等与取消请求 expected_revision 校验
-- current_revision 供证据翻转比对；取消校验不得用它（可空且在 NULL↔有值间来回跳）
-- 上一有效裁决由判题源端保存，不由卡点证据反推
-- 不修改 judge / judge_case 结构
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `judge_verdict_state` (
  `submit_id`               BIGINT UNSIGNED NOT NULL,
  `revision`                BIGINT UNSIGNED NOT NULL DEFAULT 0
                            COMMENT '已分配最大修订号；仅语义事件+1',
  `attempt_id`              VARCHAR(64) NULL COMMENT '当前逻辑尝试标识',
  `attempt_claimed_version` INT NULL COMMENT '本轮领题时 judge.version 快照',
  `attempt_settled`         TINYINT NOT NULL DEFAULT 0
                            COMMENT '本尝试是否已结算；零事件也必须结算',
  `accepted_status`         INT NULL COMMENT '已接受结果摘要：状态',
  `accepted_score`          INT NULL COMMENT '已接受结果摘要：分数',
  `accepted_digest`         CHAR(64) NULL
                            COMMENT '已接受结果摘要：可信信号摘要（测试点/信号/编译行指纹）',
  `current_status`          INT NULL COMMENT '最后发布的有效裁决；撤回后置 NULL',
  `current_score`           INT NULL,
  `current_revision`        BIGINT UNSIGNED NULL COMMENT '该有效裁决对应修订号',
  `current_digest`          CHAR(64) NULL
                            COMMENT '当前有效裁决摘要；供下一轮重放/冲突比对',
  `previous_status`         INT NULL COMMENT '历史快照，仅追溯用',
  `previous_score`          INT NULL,
  `previous_revision`       BIGINT UNSIGNED NULL COMMENT '历史修订号缺失时留空',
  `baseline_state`          TINYINT NOT NULL DEFAULT 0
                            COMMENT '0=未建基线 1=已建 2=无法核验',
  `baseline_digest`         CHAR(64) NULL
                            COMMENT '基线证据摘要：error_message 指纹、originalStatus、PE seq 集合',
  `last_cancel_op`          VARCHAR(64) NULL
                            COMMENT '最近一次取消的操作标识；重复取消据此去重',
  `last_cancel_revision`    BIGINT UNSIGNED NULL
                            COMMENT '被撤回的旧修订号；旧修订不可知时留空，仅审计用',
  `cancel_settled_revision`     BIGINT UNSIGNED NULL
                            COMMENT '最近一次成功取消落在哪个修订号；重复撤回据此判定本轮已取消',
  `cancel_settled_attempt`      VARCHAR(64) NULL
                            COMMENT '该次取消时的尝试标识；换轮后不再是本轮',
  `cancel_settled_judge_version` INT NULL
                            COMMENT '该次取消时的 judge.version 快照；重新入队后不再是本轮',
  `baseline_note`           VARCHAR(255) NULL,
  `updated_at`              DATETIME NOT NULL,
  PRIMARY KEY (`submit_id`),
  KEY `idx_baseline` (`baseline_state`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='裁决修订状态；上一有效裁决由判题源端保存';


-- ------------------------------------------------------------
-- B8 增量列（重复撤回保护，D7「仅语义事件递增」）
-- CREATE TABLE IF NOT EXISTS 无法给已存在的表补列，这里用可重复执行的条件 ALTER。
-- 三列为同一组取消结案快照：由 cancel_settled_revision 标识快照是否存在，
-- 快照存在时再核对 cancel_settled_judge_version 与 cancel_settled_attempt。
-- 未登记尝试的提交允许 cancel_settled_attempt 合法为空，因此不能把「任一列为空」当作无快照。
-- ------------------------------------------------------------
SET @b8_col := (SELECT COUNT(*) FROM information_schema.columns
                 WHERE table_schema = DATABASE()
                   AND table_name = 'judge_verdict_state'
                   AND column_name = 'cancel_settled_revision');
SET @b8_sql := IF(@b8_col = 0,
  'ALTER TABLE `judge_verdict_state`
     ADD COLUMN `cancel_settled_revision` BIGINT UNSIGNED NULL
       COMMENT ''最近一次成功取消落在哪个修订号；重复撤回据此判定本轮已取消'',
     ADD COLUMN `cancel_settled_attempt` VARCHAR(64) NULL
       COMMENT ''该次取消时的尝试标识；换轮后不再是本轮'',
     ADD COLUMN `cancel_settled_judge_version` INT NULL
       COMMENT ''该次取消时的 judge.version 快照；重新入队后不再是本轮''',
  'DO 0');
PREPARE b8_stmt FROM @b8_sql;
EXECUTE b8_stmt;
DEALLOCATE PREPARE b8_stmt;
SET @b8_col := NULL;
SET @b8_sql := NULL;


-- ============================================================
-- 建表后自检（执行完请手动跑这两条，确认 9 张表都在）
-- ============================================================
-- SELECT table_name, table_comment FROM information_schema.tables
--  WHERE table_schema='hoj'
--    AND table_name IN ('learning_claim','learning_claim_evidence',
--        'learning_claim_group','learning_claim_group_member',
--        'learning_claim_merge_proposal','learning_claim_display',
--        'verdict_change_outbox','memory_event_consumed',
--        'judge_verdict_state');

-- SELECT COUNT(*) AS outbox_rows FROM verdict_change_outbox;
-- SELECT COUNT(*) AS claim_rows  FROM learning_claim;
