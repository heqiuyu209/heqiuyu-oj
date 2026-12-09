package top.hcode.hoj.verdict;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.shiro.mgt.DefaultSecurityManager;
import org.apache.shiro.subject.SimplePrincipalCollection;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import top.hcode.hoj.controller.admin.AdminJudgeController;
import top.hcode.hoj.advice.GlobalExceptionAdvice;
import top.hcode.hoj.dao.contest.ContestRecordEntityService;
import top.hcode.hoj.dao.judge.JudgeCaseEntityService;
import top.hcode.hoj.dao.judge.JudgeEntityService;
import top.hcode.hoj.dao.problem.ProblemEntityService;
import top.hcode.hoj.dao.user.UserAcproblemEntityService;
import top.hcode.hoj.judge.RejudgeDispatcher;
import top.hcode.hoj.judge.remote.PersonalRemoteSubmissionGuard;
import top.hcode.hoj.manager.admin.rejudge.RejudgeManager;
import top.hcode.hoj.pojo.entity.judge.Judge;
import top.hcode.hoj.service.admin.rejudge.impl.RejudgeServiceImpl;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.verdict.VerdictCaseResult;
import top.hcode.hoj.verdict.VerdictDigest;
import top.hcode.hoj.verdict.VerdictStatus;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A-07：人工改判从真实 HTTP 入口触发 outbox 写入失败时，整体回滚。
 *
 * <p>链路为 Controller → RejudgeService → RejudgeManager（事务代理）→ VerdictSettlement.settleManual
 * → ManualVerdictApplier → outbox。全部使用真实 JDBC 与真实 MySQL，仅 RejudgeDispatcher 用 mock
 * 顶替（人工改判不触达重判派发）。</p>
 *
 * <p>失败点用 BEFORE INSERT 触发器打在 verdict_change_outbox 上，即 applier 已经写完
 * judge 终态、user_acproblem 与 contest_record 之后。触发器把事务内的中间结果额外抄进
 * MyISAM 证据表（MyISAM 不参与事务回滚），用于证明“派生写入确实执行过”，再断言回滚后
 * judge / judge_verdict_state / user_acproblem / contest_record / 人工回执均无残留。</p>
 *
 * <p>默认跳过，与仓库既有 MySQL 集成测试一致：设置 HOJ_LOCAL_REMOTE_TASK_TEST=1 后运行。
 * 目标库为 127.0.0.1:13307 的隔离实例，每次建随机 schema 并在结束时删除。</p>
 */
@EnabledIfEnvironmentVariable(named = "HOJ_LOCAL_REMOTE_TASK_TEST", matches = "1")
class ManualJudgeOutboxTransactionTest {

    private static final String MYSQL_HOST_AND_PORT = "127.0.0.1:13307";
    private static final String MYSQL_USER = "root";
    private static final String MYSQL_PASSWORD = "";

    private static final long SUBMIT_ID = 1L;

    /** 建表语句；judge / judge_case / user_acproblem / contest_record 取最小列，语义两表与回执表取迁移脚本原文。 */
    private static final String[] DDL = new String[]{
            "CREATE TABLE `judge` ("
                    + " `submit_id` BIGINT UNSIGNED NOT NULL,"
                    + " `pid` BIGINT UNSIGNED NOT NULL,"
                    + " `uid` VARCHAR(32) NOT NULL,"
                    + " `status` INT NULL,"
                    + " `error_message` TEXT NULL,"
                    + " `time` INT NULL,"
                    + " `memory` INT NULL,"
                    + " `score` INT NULL,"
                    + " `cid` BIGINT NULL,"
                    + " `gid` BIGINT NULL,"
                    + " `paper_run_id` BIGINT NULL,"
                    + " `judger` VARCHAR(255) NULL,"
                    + " `version` INT NOT NULL DEFAULT 0,"
                    + " `oi_rank_score` INT NULL,"
                    + " `is_manual` TINYINT NOT NULL DEFAULT 0,"
                    + " `gmt_create` DATETIME NULL,"
                    + " PRIMARY KEY (`submit_id`)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4",
            "CREATE TABLE `judge_case` ("
                    + " `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,"
                    + " `submit_id` BIGINT UNSIGNED NOT NULL,"
                    + " `uid` VARCHAR(32) NOT NULL,"
                    + " `pid` BIGINT UNSIGNED NOT NULL,"
                    + " `case_id` BIGINT NULL,"
                    + " `status` INT NULL,"
                    + " `time` INT NULL,"
                    + " `memory` INT NULL,"
                    + " `score` INT NULL,"
                    + " `group_num` INT NULL,"
                    + " `seq` INT NULL,"
                    + " `mode` VARCHAR(255) NULL,"
                    + " PRIMARY KEY (`id`),"
                    + " KEY `idx_submit` (`submit_id`)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4",
            "CREATE TABLE `user_acproblem` ("
                    + " `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,"
                    + " `uid` VARCHAR(32) NOT NULL,"
                    + " `pid` BIGINT UNSIGNED NOT NULL,"
                    + " `submit_id` BIGINT UNSIGNED NOT NULL,"
                    + " `gmt_create` DATETIME NULL,"
                    + " `gmt_modified` DATETIME NULL,"
                    + " PRIMARY KEY (`id`),"
                    + " KEY `idx_submit` (`submit_id`)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4",
            "CREATE TABLE `contest_record` ("
                    + " `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,"
                    + " `cid` BIGINT UNSIGNED NOT NULL,"
                    + " `uid` VARCHAR(32) NOT NULL,"
                    + " `pid` BIGINT UNSIGNED NOT NULL,"
                    + " `submit_id` BIGINT UNSIGNED NOT NULL,"
                    + " `status` INT NOT NULL DEFAULT 0,"
                    + " `score` INT NULL,"
                    + " PRIMARY KEY (`id`),"
                    + " KEY `idx_submit` (`submit_id`)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4",
            "CREATE TABLE `personal_remote_task` ("
                    + " `submit_id` BIGINT UNSIGNED NOT NULL,"
                    + " PRIMARY KEY (`submit_id`)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4",
            "CREATE TABLE IF NOT EXISTS `judge_verdict_state` ("
                    + " `submit_id` BIGINT UNSIGNED NOT NULL,"
                    + " `revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,"
                    + " `attempt_id` VARCHAR(64) NULL,"
                    + " `attempt_claimed_version` INT NULL,"
                    + " `attempt_settled` TINYINT NOT NULL DEFAULT 0,"
                    + " `accepted_status` INT NULL,"
                    + " `accepted_score` INT NULL,"
                    + " `accepted_digest` CHAR(64) NULL,"
                    + " `current_status` INT NULL,"
                    + " `current_score` INT NULL,"
                    + " `current_revision` BIGINT UNSIGNED NULL,"
                    + " `current_digest` CHAR(64) NULL,"
                    + " `previous_status` INT NULL,"
                    + " `previous_score` INT NULL,"
                    + " `previous_revision` BIGINT UNSIGNED NULL,"
                    + " `baseline_state` TINYINT NOT NULL DEFAULT 0,"
                    + " `baseline_digest` CHAR(64) NULL,"
                    + " `last_cancel_op` VARCHAR(64) NULL,"
                    + " `last_cancel_revision` BIGINT UNSIGNED NULL,"
                    + " `cancel_settled_revision` BIGINT UNSIGNED NULL,"
                    + " `cancel_settled_attempt` VARCHAR(64) NULL,"
                    + " `cancel_settled_judge_version` INT NULL,"
                    + " `baseline_note` VARCHAR(255) NULL,"
                    + " `updated_at` DATETIME NOT NULL,"
                    + " PRIMARY KEY (`submit_id`)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4",
            "CREATE TABLE IF NOT EXISTS `verdict_change_outbox` ("
                    + " `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,"
                    + " `submit_id` BIGINT UNSIGNED NOT NULL,"
                    + " `verdict_revision` BIGINT UNSIGNED NOT NULL,"
                    + " `payload` JSON NOT NULL,"
                    + " `status` TINYINT NOT NULL DEFAULT 0,"
                    + " `retry_count` INT NOT NULL DEFAULT 0,"
                    + " `next_retry_at` DATETIME NULL,"
                    + " `created_at` DATETIME NOT NULL,"
                    + " `processed_at` DATETIME NULL,"
                    + " PRIMARY KEY (`id`),"
                    + " UNIQUE KEY `uk_submit_rev` (`submit_id`, `verdict_revision`),"
                    + " KEY `idx_status_retry` (`status`, `next_retry_at`)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4",
            "CREATE TABLE IF NOT EXISTS `judge_manual_receipt` ("
                    + " `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,"
                    + " `submit_id` BIGINT UNSIGNED NOT NULL,"
                    + " `operation_id` VARCHAR(64) NOT NULL,"
                    + " `status` INT NOT NULL,"
                    + " `score` INT NULL,"
                    + " `expected_revision` BIGINT UNSIGNED NOT NULL,"
                    + " `expected_judge_version` INT NOT NULL,"
                    + " `result_revision` BIGINT UNSIGNED NOT NULL,"
                    + " `outcome` VARCHAR(32) NOT NULL,"
                    + " `digest` CHAR(64) NULL,"
                    + " `operator` VARCHAR(255) NULL,"
                    + " `created_at` DATETIME NOT NULL,"
                    + " PRIMARY KEY (`id`),"
                    + " UNIQUE KEY `uk_submit_operation` (`submit_id`, `operation_id`),"
                    + " KEY `idx_submit_created` (`submit_id`, `created_at`)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4"
    };

    private String schema;
    private JdbcTemplate admin;
    private JdbcTemplate db;
    private AnnotationConfigApplicationContext context;

    @BeforeEach
    void setUp() {
        schema = "hoj_mj_a07_" + System.nanoTime();
        DataSource adminDataSource = new DriverManagerDataSource(
                "jdbc:mysql://" + MYSQL_HOST_AND_PORT + "/?useUnicode=true&characterEncoding=utf8"
                        + "&useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai",
                MYSQL_USER, MYSQL_PASSWORD);
        admin = new JdbcTemplate(adminDataSource);
        admin.execute("CREATE DATABASE `" + schema + "` DEFAULT CHARACTER SET utf8mb4");

        DataSource dataSource = new DriverManagerDataSource(
                "jdbc:mysql://" + MYSQL_HOST_AND_PORT + "/" + schema + "?useUnicode=true&characterEncoding=utf8"
                        + "&useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai",
                MYSQL_USER, MYSQL_PASSWORD);
        db = new JdbcTemplate(dataSource);
        for (String ddl : DDL) {
            db.execute(ddl);
        }

        context = buildContext(dataSource);
    }

    @AfterEach
    void tearDown() {
        ThreadContext.remove();
        if (context != null) {
            context.close();
        }
        if (admin != null && schema != null) {
            admin.execute("DROP DATABASE IF EXISTS `" + schema + "`");
        }
    }

    @Test
    @DisplayName("真实入口下派生写入会被执行并随成功提交落库（回滚场景的对照）")
    void manualJudgeCommitsDerivedWritesFromHttpEntry() throws Exception {
        seedSubmission();
        bindAdminSubject();

        MockMvc mockMvc = mockMvc();
        MvcResult applied = mockMvc.perform(get("/api/admin/judge/manual-judge")
                .param("submitId", String.valueOf(SUBMIT_ID))
                .param("status", "0")
                .param("operationId", "op-a07-ok")
                .param("expectedRevision", "0")
                .param("expectedJudgeVersion", "0"))
                .andReturn();
        assertEquals(200, applied.getResponse().getStatus());
        assertEquals(0, dataOf(applied).path("status").asInt(), "响应应回显本次改判结果");
        assertEquals("admin", dataOf(applied).path("judger").asText(), "响应应回显判题员");

        assertEquals(0, intOf("SELECT status FROM judge WHERE submit_id=?", SUBMIT_ID));
        assertEquals(1, intOf("SELECT is_manual FROM judge WHERE submit_id=?", SUBMIT_ID));
        assertEquals("admin", strOf("SELECT judger FROM judge WHERE submit_id=?", SUBMIT_ID));
        assertEquals(1, intOf("SELECT COUNT(*) FROM user_acproblem WHERE submit_id=?", SUBMIT_ID));
        assertEquals(1, intOf("SELECT status FROM contest_record WHERE submit_id=?", SUBMIT_ID));
        assertEquals(1L, longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertEquals(1, intOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID));
        assertEquals(1, intOf("SELECT COUNT(*) FROM judge_manual_receipt WHERE submit_id=?", SUBMIT_ID));
    }

    @Test
    @DisplayName("outbox 写入失败：派生写入已执行，整体回滚后五处均无残留")
    void outboxFailureFromHttpEntryRollsBackDerivedWrites() throws Exception {
        seedSubmission();
        installOutboxFailureTrigger();
        bindAdminSubject();

        MockMvc mockMvc = mockMvc();
        MvcResult result = mockMvc.perform(
                get("/api/admin/judge/manual-judge")
                        .param("submitId", String.valueOf(SUBMIT_ID))
                        .param("status", "0")
                        .param("operationId", "op-a07-fail")
                        .param("expectedRevision", "0")
                        .param("expectedJudgeVersion", "0"))
                .andReturn();
        assertTrue(result.getResponse().getStatus() >= 500,
                "outbox 写入失败应让真实入口返回 5xx，实际：" + result.getResponse().getStatus());
        Throwable thrown = result.getResolvedException();
        assertNotNull(thrown, "真实入口应把 outbox 写入失败抛到异常处理器，而不是静默成功");
        assertTrue(messageChainContains(thrown, "outbox write failure"),
                "应命中 outbox 写入失败触发器，实际异常：" + thrown);

        // 派生写入确实执行过：MyISAM 证据表不随事务回滚，记录的是触发器命中瞬间、同一事务内可见的中间结果
        List<Map<String, Object>> evidence = db.queryForList(
                "SELECT stage, judge_status, judge_is_manual, ac_rows, record_status FROM a07_evidence");
        assertEquals(1, evidence.size(), "触发器应已捕获一次派生写入后的中间态");
        Map<String, Object> captured = evidence.get(0);
        assertEquals("after-applier", captured.get("stage"));
        assertEquals(0, ((Number) captured.get("judge_status")).intValue(), "派生写入已把 judge 改成 AC");
        assertEquals(1, ((Number) captured.get("judge_is_manual")).intValue());
        assertEquals(1, ((Number) captured.get("ac_rows")).intValue(), "user_acproblem 当时已插入");
        assertEquals(1, ((Number) captured.get("record_status")).intValue(), "contest_record 当时已改成 AC");

        // 回滚后：judge 终态未变
        assertEquals(-1, intOf("SELECT status FROM judge WHERE submit_id=?", SUBMIT_ID));
        assertEquals(0, intOf("SELECT is_manual FROM judge WHERE submit_id=?", SUBMIT_ID));
        assertEquals(null, strOf("SELECT judger FROM judge WHERE submit_id=?", SUBMIT_ID));
        assertEquals(0, intOf("SELECT version FROM judge WHERE submit_id=?", SUBMIT_ID));

        // 回滚后：状态记录、AC 记录、比赛记录、outbox、人工回执全部零残留
        assertEquals(0, intOf("SELECT COUNT(*) FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertEquals(0, intOf("SELECT COUNT(*) FROM user_acproblem WHERE submit_id=?", SUBMIT_ID));
        assertEquals(0, intOf("SELECT status FROM contest_record WHERE submit_id=?", SUBMIT_ID));
        assertEquals(0, intOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID));
        assertEquals(0, intOf("SELECT COUNT(*) FROM judge_manual_receipt WHERE submit_id=?", SUBMIT_ID));

        // 回执未落库，同一 operationId 仍可被真实重试使用
        assertEquals(0, intOf("SELECT COUNT(*) FROM judge_manual_receipt WHERE operation_id=?", "op-a07-fail"));
    }

    @Test
    @DisplayName("同一 operationId 重试：返回已处理，零写入零事件，即使 revision 已经推进")
    void sameOperationRetryIsReplayedWithoutWrites() throws Exception {
        seedSubmission();
        bindAdminSubject();
        MockMvc mockMvc = mockMvc();

        mockMvc.perform(manualJudgeRequest("op-ok", 0, 0L, 0)).andExpect(status().isOk());
        assertEquals(0, intOf("SELECT status FROM judge WHERE submit_id=?", SUBMIT_ID));
        assertEquals(1, longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        long outboxAfterFirst = longOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID);

        // 重试时 expectedRevision 已过期（实际已是 1），但回执命中优先，应返回「已处理」而不是过期拒绝
        mockMvc.perform(manualJudgeRequest("op-ok", 0, 0L, 0)).andExpect(status().isOk());

        assertEquals(0, intOf("SELECT status FROM judge WHERE submit_id=?", SUBMIT_ID));
        assertEquals(1, longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertEquals(outboxAfterFirst,
                longOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID));
        assertEquals(1, longOf("SELECT COUNT(*) FROM judge_manual_receipt WHERE submit_id=?", SUBMIT_ID));
        assertEquals(1, longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
    }

    @Test
    @DisplayName("同一 operationId 携带不同参数：拒绝，且不产生任何新写入")
    void sameOperationWithDifferentParamsIsRejected() throws Exception {
        seedSubmission();
        bindAdminSubject();
        MockMvc mockMvc = mockMvc();

        mockMvc.perform(manualJudgeRequest("op-dup", 0, 0L, 0)).andExpect(status().isOk());
        long revisionAfterFirst = longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID);

        MvcResult conflict = mockMvc.perform(manualJudgeRequest("op-dup", -1, 0L, 0)).andReturn();
        assertTrue(bodyOf(conflict).contains("本次改判操作已被其他参数使用"),
                "应提示同一操作标识携带了不同参数，实际：" + bodyOf(conflict));

        assertEquals(0, intOf("SELECT status FROM judge WHERE submit_id=?", SUBMIT_ID), "裁决不得被覆盖");
        assertEquals(revisionAfterFirst,
                longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertEquals(1, longOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID));
        assertEquals(1, longOf("SELECT COUNT(*) FROM judge_manual_receipt WHERE submit_id=?", SUBMIT_ID));
    }

    @Test
    @DisplayName("新 operationId 提交同一结果：结算完成、回执新增，但 revision 与事件保持不变")
    void newOperationWithIdenticalVerdictKeepsRevision() throws Exception {
        seedSubmission();
        bindAdminSubject();
        MockMvc mockMvc = mockMvc();

        mockMvc.perform(manualJudgeRequest("op-first", 0, 0L, 0)).andExpect(status().isOk());
        long revisionAfterFirst = longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID);
        long outboxAfterFirst = longOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID);

        mockMvc.perform(manualJudgeRequest("op-second", 0, revisionAfterFirst, 0)).andExpect(status().isOk());

        assertEquals(revisionAfterFirst,
                longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                "同一裁决不应推进 revision");
        assertEquals(outboxAfterFirst,
                longOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID),
                "同一裁决不应新增事件");
        assertEquals(2, longOf("SELECT COUNT(*) FROM judge_manual_receipt WHERE submit_id=?", SUBMIT_ID));
        assertEquals(0, intOf("SELECT status FROM judge WHERE submit_id=?", SUBMIT_ID));
    }

    @Test
    @DisplayName("revision 过期：锁内拒绝，终态、状态表、事件与回执全部零写入")
    void staleRevisionIsRejectedWithZeroWrites() throws Exception {
        seedSubmission();
        bindAdminSubject();
        MockMvc mockMvc = mockMvc();

        MvcResult stale = mockMvc.perform(manualJudgeRequest("op-stale", 0, 5L, 0)).andReturn();
        assertTrue(bodyOf(stale).contains("判题结果已发生变化"),
                "应提示版本已变化，实际：" + bodyOf(stale));

        assertEquals(-1, intOf("SELECT status FROM judge WHERE submit_id=?", SUBMIT_ID));
        assertEquals(0, intOf("SELECT is_manual FROM judge WHERE submit_id=?", SUBMIT_ID));
        assertEquals(0, longOf("SELECT COUNT(*) FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertEquals(0, longOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID));
        assertEquals(0, longOf("SELECT COUNT(*) FROM judge_manual_receipt WHERE submit_id=?", SUBMIT_ID));
    }

    @Test
    @DisplayName("只过期 judge.version：锁内拒绝且零写入，版本对齐后同参数即可落地")
    void staleJudgeVersionIsRejectedWithZeroWrites() throws Exception {
        seedSubmission();
        bindAdminSubject();
        MockMvc mockMvc = mockMvc();

        // 第一笔改判成功，形成「已登记修订、已产生事件」的既有状态
        mockMvc.perform(manualJudgeRequest("op-ver-1", 0, 0L, 0)).andExpect(status().isOk());
        assertEquals(1, longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        long outboxAfterFirst = longOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID);

        // 只让 judge.version 前进（重判已推进判题版本，但提交级修订号尚未变化）：
        // 此时 revision 与请求一致，唯一不匹配的就是 judge.version
        db.update("UPDATE judge SET version=7 WHERE submit_id=?", SUBMIT_ID);

        MvcResult staleVersion = mockMvc.perform(manualJudgeRequest("op-ver-2", -1, 1L, 0)).andReturn();
        assertTrue(bodyOf(staleVersion).contains("判题结果已发生变化"),
                "judge.version 不符应提示版本已变化，实际：" + bodyOf(staleVersion));

        // 零写入：终态、版本、当前/上一次裁决、事件与回执都停在第一笔改判之后
        assertEquals(0, intOf("SELECT status FROM judge WHERE submit_id=?", SUBMIT_ID), "终态不得被改写");
        assertEquals(1, intOf("SELECT is_manual FROM judge WHERE submit_id=?", SUBMIT_ID));
        assertEquals("admin", strOf("SELECT judger FROM judge WHERE submit_id=?", SUBMIT_ID));
        assertEquals(7, intOf("SELECT version FROM judge WHERE submit_id=?", SUBMIT_ID), "版本不得被重置");
        assertEquals(1, longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertEquals(0, nullableInt("SELECT current_status FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertEquals(1L, nullableLong("SELECT current_revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertEquals(-1, nullableInt("SELECT previous_status FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                "版本拒绝不得把当前裁决挪进上一次裁决");
        assertEquals(outboxAfterFirst,
                longOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID));
        assertEquals(1L, longOf("SELECT COUNT(*) FROM judge_manual_receipt WHERE submit_id=?", SUBMIT_ID));
        assertEquals(0L, longOf("SELECT COUNT(*) FROM judge_manual_receipt WHERE operation_id=?", "op-ver-2"),
                "被拒绝的操作不得留下回执");

        // 版本对齐后同样的改判参数即可落地：证明上一步被拦下的唯一原因就是 judge.version
        mockMvc.perform(manualJudgeRequest("op-ver-3", -1, 1L, 7)).andExpect(status().isOk());
        assertEquals(-1, intOf("SELECT status FROM judge WHERE submit_id=?", SUBMIT_ID));
        assertEquals(2, longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertEquals(2L, longOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID));
        assertEquals(2L, longOf("SELECT COUNT(*) FROM judge_manual_receipt WHERE submit_id=?", SUBMIT_ID));
    }

    @Test
    @DisplayName("另一笔改判成功后重试旧操作：仍命中旧回执并回放，不回写第二笔结果")
    void retryingOldOperationAfterAnotherManualJudgeStillReplaysReceipt() throws Exception {
        seedSubmission();
        bindAdminSubject();
        MockMvc mockMvc = mockMvc();

        // 第一笔：WA → AC
        MvcResult first = mockMvc.perform(manualJudgeRequest("op-a", 0, 0L, 0)).andReturn();
        assertEquals(200, first.getResponse().getStatus());
        assertEquals(0, dataOf(first).path("status").asInt(), "第一笔响应应回显当次结果 AC");
        // 第二笔：AC → WA，修订号推进到 2，AC 记录被移除
        MvcResult second = mockMvc.perform(manualJudgeRequest("op-b", -1, 1L, 0)).andReturn();
        assertEquals(200, second.getResponse().getStatus());
        assertEquals(-1, dataOf(second).path("status").asInt(), "第二笔响应应回显当次结果 WA");
        assertEquals(-1, intOf("SELECT status FROM judge WHERE submit_id=?", SUBMIT_ID));
        assertEquals(2, longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertEquals(-1, nullableInt("SELECT current_status FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertEquals(2L, longOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID));
        assertEquals(0L, longOf("SELECT COUNT(*) FROM user_acproblem WHERE submit_id=?", SUBMIT_ID));
        int recordStatusAfterSecond = intOf("SELECT status FROM contest_record WHERE submit_id=?", SUBMIT_ID);

        // 重试第一笔的操作：其期望 revision=0 早已过期，但同一操作标识应优先命中回执并回放
        MvcResult replayed = mockMvc.perform(manualJudgeRequest("op-a", 0, 0L, 0)).andReturn();
        assertEquals(200, replayed.getResponse().getStatus());

        // 回放的响应体必须回显库内当前裁决：前端直接拿它覆盖列表行，
        // 若沿用旧请求的 AC，页面会把已经改回 WA 的行显示成 AC。
        JsonNode replayData = dataOf(replayed);
        assertEquals(-1, replayData.path("status").asInt(),
                "重放旧操作不得回显旧裁决 AC，应回显库内当前裁决 WA");
        assertEquals(intOf("SELECT status FROM judge WHERE submit_id=?", SUBMIT_ID),
                replayData.path("status").asInt(), "响应裁决必须与库内终态一致");
        assertEquals(strOf("SELECT judger FROM judge WHERE submit_id=?", SUBMIT_ID),
                replayData.path("judger").asText(), "响应判题员必须与库内一致");

        assertEquals(-1, intOf("SELECT status FROM judge WHERE submit_id=?", SUBMIT_ID), "终态应保持第二笔结果");
        assertEquals(1, intOf("SELECT is_manual FROM judge WHERE submit_id=?", SUBMIT_ID));
        assertEquals(2, longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                "回放不得推进修订号");
        assertEquals(-1, nullableInt("SELECT current_status FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                "回放不得把第一笔的 AC 写回当前裁决");
        assertEquals(0, nullableInt("SELECT previous_status FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                "回放不得覆盖上一次裁决");
        assertEquals(2L, longOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID),
                "回放不得新增事件");
        assertEquals(2L, longOf("SELECT COUNT(*) FROM judge_manual_receipt WHERE submit_id=?", SUBMIT_ID),
                "回放不得新增回执");
        assertEquals(0L, longOf("SELECT COUNT(*) FROM user_acproblem WHERE submit_id=?", SUBMIT_ID),
                "回放不得补回已被第二笔移除的 AC 记录");
        assertEquals(recordStatusAfterSecond,
                intOf("SELECT status FROM contest_record WHERE submit_id=?", SUBMIT_ID));
    }

    @Test
    @DisplayName("A-13 历史基线可核验：基线字段与可信摘要逐项正确，旧证据不被复用")
    void historicalBaselineIsRegisteredWithTrustedDigest() throws Exception {
        seedSubmission();
        // 历史提交：改判前是 WA 且有分数与旧错误文本，另带两个可归属测试点
        db.update("UPDATE judge SET score=50, error_message='old wa detail' WHERE submit_id=?", SUBMIT_ID);
        seedExistingCases();
        bindAdminSubject();

        List<VerdictCaseResult> cases = existingCaseSnapshot();
        String expectedBaselineDigest = VerdictDigest.of(VerdictStatus.WRONG_ANSWER, 50, null, cases);
        // 旧 error_message 不参与新的人工裁决摘要：这里用会追加错误指纹的 RE 状态把差异放大
        String expectedNewDigest = VerdictDigest.of(VerdictStatus.RUNTIME_ERROR, null, null, cases);

        mockMvc().perform(manualJudgeRequest("op-a13-ok", VerdictStatus.RUNTIME_ERROR, 0L, 0)).andExpect(status().isOk());

        // 基线：以改判前终态登记，baseline_state=1 且有可信摘要
        assertEquals(1, intOf("SELECT baseline_state FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertEquals(expectedBaselineDigest,
                strOf("SELECT baseline_digest FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                "基线摘要应由改判前的状态、分数与既有测试点算出");
        assertEquals("manual baseline from verified verdict",
                strOf("SELECT baseline_note FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));

        // 基线裁决在改判后成为「上一次裁决」，改判前没有修订号
        assertEquals(-1, nullableInt("SELECT previous_status FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertEquals(50, nullableInt("SELECT previous_score FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertNull(nullableLong("SELECT previous_revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                "历史基线此前没有修订号");

        // 当前裁决是本次人工结果
        assertEquals(3, nullableInt("SELECT current_status FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertNull(nullableInt("SELECT current_score FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                "非 OI 提交不接受分数，当前分数应为空");
        assertEquals(1L, nullableLong("SELECT current_revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertEquals(expectedNewDigest,
                strOf("SELECT current_digest FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertEquals(1, longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));

        // 人工改判不覆盖判题尝试留下的证据
        assertNull(nullableInt("SELECT accepted_status FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertNull(nullableInt("SELECT accepted_score FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertNull(strOf("SELECT accepted_digest FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));

        // 旧裁决的测试点与错误文本原样保留，未按新裁决改写
        assertEquals(2, intOf("SELECT COUNT(*) FROM judge_case WHERE submit_id=?", SUBMIT_ID));
        assertEquals(1, intOf("SELECT COUNT(*) FROM judge_case WHERE submit_id=? AND status=?", SUBMIT_ID, -1),
                "旧的失败测试点不得被人工裁决改写");
        assertEquals(1, intOf("SELECT COUNT(*) FROM judge_case WHERE submit_id=? AND status=?", SUBMIT_ID, 0),
                "旧的通过测试点同样保持原样");
        assertEquals("old wa detail", strOf("SELECT error_message FROM judge WHERE submit_id=?", SUBMIT_ID));
        assertEquals(0L, longOf("SELECT COUNT(*) FROM user_acproblem WHERE submit_id=?", SUBMIT_ID),
                "原非 AC、改判后仍非 AC，不应产生 AC 记录");
        assertEquals(3, intOf("SELECT status FROM judge WHERE submit_id=?", SUBMIT_ID));
    }

    @Test
    @DisplayName("A-13 历史基线无法核验：baseline_state=2、摘要为空并注明原因，仍允许人工改判")
    void historicalBaselineUnverifiedMarksStateAndAllowsManualVerdict() throws Exception {
        seedSubmission();
        // 改判前不是终态，无法确认基线
        db.update("UPDATE judge SET status=9 WHERE submit_id=?", SUBMIT_ID);
        bindAdminSubject();

        mockMvc().perform(manualJudgeRequest("op-a13-unverified", 0, 0L, 0)).andExpect(status().isOk());

        assertEquals(2, intOf("SELECT baseline_state FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertNull(strOf("SELECT baseline_digest FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                "无法核验的基线不应留下摘要");
        assertEquals("manual baseline unverified: judge status is not a verdict",
                strOf("SELECT baseline_note FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));

        // D7：不可核验的过渡态不是有效裁决，不能冒充「上一有效裁决」进 previous_*
        assertNull(nullableInt("SELECT previous_status FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                "不可核验的 SUBMITTING(9) 不得被写进上一有效裁决");
        assertNull(nullableInt("SELECT previous_score FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                "不可核验基线没有分数，上一有效裁决分数应为空");
        assertNull(nullableLong("SELECT previous_revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                "首次有效裁决之前没有上一修订号");

        // 本次人工结果是首个确认有效的裁决：修订号从 1 起，且不存在「当前值的前身」
        assertEquals(0, nullableInt("SELECT current_status FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertNull(nullableInt("SELECT current_score FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                "非 OI 提交不接受分数，当前分数应为空");
        assertEquals(1L, nullableLong("SELECT current_revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                "当前有效裁决应记在自己的修订号上");
        assertEquals(1, longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertEquals(1L, longOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID));
        assertEquals(1L, longOf("SELECT COUNT(*) FROM judge_manual_receipt WHERE submit_id=?", SUBMIT_ID));

        // 按 D7，首次确认的有效裁决应记作 published，而不是「相对过渡态发生了变化」
        assertEquals("verdict_published", payloadOf("$.cause"),
                "首次有效裁决的事件原因应为 verdict_published");
        assertEquals("0", payloadOf("$.status"));
        // JSON null 经 JSON_UNQUOTE 会变成字符串 "null"，故用 JSON_TYPE 判断是否携带上一有效裁决
        assertEquals("NULL", jsonTypeOf("$.previousStatus"),
                "首次发布不得携带上一有效裁决，过渡态 9 不得进入事件");
        assertEquals("NULL", jsonTypeOf("$.previousRevision"),
                "首次发布不得携带上一修订号");
        assertEquals(0, intOf("SELECT status FROM judge WHERE submit_id=?", SUBMIT_ID));

        // 首次发布已把摘要写成当前有效裁决：同一裁决再来一次不会重复发布
        mockMvc().perform(manualJudgeRequest("op-a13-unverified-2", 0, 1L, 0)).andExpect(status().isOk());
        assertEquals(1, longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                "同一裁决不得重复推进修订号");
        assertEquals(1L, longOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID),
                "同一裁决不得重复发事件");
        assertEquals(2L, longOf("SELECT COUNT(*) FROM judge_manual_receipt WHERE submit_id=?", SUBMIT_ID));
        assertNull(nullableInt("SELECT previous_status FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                "重复提交同一裁决仍不得回填上一有效裁决");
    }

    @Test
    @DisplayName("A-13 非裁决终态不得作为历史基线：SYSTEM_ERROR、SUBMITTED_FAILED、CANCELLED 一律登记为不可核验")
    void nonVerdictTerminalBaselineIsRegisteredAsUnverified() throws Exception {
        // 这三种状态 isTerminal() 都返回 true，只有 isVerdict() 会把它们排除在可信旧裁决之外
        int[] priorStatuses = new int[]{
                VerdictStatus.SYSTEM_ERROR, VerdictStatus.SUBMITTED_FAILED, VerdictStatus.CANCELLED
        };
        for (int priorStatus : priorStatuses) {
            resetSubmissionState();
            seedSubmission();
            db.update("UPDATE judge SET status=? WHERE submit_id=?", priorStatus, SUBMIT_ID);
            bindAdminSubject();

            mockMvc().perform(manualJudgeRequest("op-a13-nonverdict-" + priorStatus, VerdictStatus.ACCEPTED, 0L, 0))
                    .andExpect(status().isOk());

            assertNonVerdictBaselineIgnored(priorStatus);
        }
    }

    /** 逐状态断言：不可核验基线、empty previous_*、首个有效裁决只发一次 verdict_published。 */
    private void assertNonVerdictBaselineIgnored(int priorStatus) {
        String label = "prior=" + VerdictStatus.name(priorStatus);
        assertEquals(2, intOf("SELECT baseline_state FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                label + "：非有效裁决的历史状态必须登记为不可核验基线");
        assertNull(strOf("SELECT baseline_digest FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                label + "：不可核验基线不得留下摘要");
        assertEquals("manual baseline unverified: judge status is not a verdict",
                strOf("SELECT baseline_note FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID), label);

        // 不可核验的历史状态不是有效裁决，不得冒充「上一有效裁决」
        assertNull(nullableInt("SELECT previous_status FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                label + "：旧状态不得被写进上一有效裁决");
        assertNull(nullableInt("SELECT previous_score FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                label + "：不可核验基线没有分数");
        assertNull(nullableLong("SELECT previous_revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                label + "：首次有效裁决之前没有上一修订号");

        assertEquals(VerdictStatus.ACCEPTED,
                nullableInt("SELECT current_status FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                label + "：当前有效裁决应为本次人工结果");
        assertEquals(1L, nullableLong("SELECT current_revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                label + "：当前有效裁决记在修订号 1");
        assertEquals(1L, longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID), label);
        assertEquals(1L, longOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID),
                "首次有效裁决只发一次事件: " + label);
        assertEquals(1L, longOf("SELECT COUNT(*) FROM judge_manual_receipt WHERE submit_id=?", SUBMIT_ID), label);

        assertEquals("verdict_published", payloadOf("$.cause"),
                label + "：首次有效裁决的事件原因应为 verdict_published");
        assertEquals("NULL", jsonTypeOf("$.previousStatus"),
                label + "：首次发布不得携带上一有效裁决");
        assertEquals("NULL", jsonTypeOf("$.previousRevision"),
                label + "：首次发布不得携带上一修订号");
        assertEquals(VerdictStatus.ACCEPTED, intOf("SELECT status FROM judge WHERE submit_id=?", SUBMIT_ID), label);
    }

    /** 同一测试内多轮复用同一 schema：逐轮清掉上一轮的业务数据与事务产物。 */
    private void resetSubmissionState() {
        db.update("DELETE FROM judge_manual_receipt");
        db.update("DELETE FROM verdict_change_outbox");
        db.update("DELETE FROM judge_verdict_state");
        db.update("DELETE FROM user_acproblem");
        db.update("DELETE FROM contest_record");
        db.update("DELETE FROM judge_case");
        db.update("DELETE FROM judge");
    }

    @Test
    @DisplayName("缺参数的旧调用：真实 HTTP 入口返回 400，服务端不补当前值，且零写入")
    void legacyCallWithoutVersionParamsIsRejectedWithBadRequest() throws Exception {
        seedSubmission();
        bindAdminSubject();

        MockMvc mockMvc = mockMvc();
        mockMvc.perform(get("/api/admin/judge/manual-judge")
                        .param("submitId", String.valueOf(SUBMIT_ID))
                        .param("status", "0"))
                .andExpect(status().isBadRequest());

        // 服务端没有替调用方补 operationId / expectedRevision / expectedJudgeVersion
        assertEquals(-1, intOf("SELECT status FROM judge WHERE submit_id=?", SUBMIT_ID));
        assertEquals(0, intOf("SELECT is_manual FROM judge WHERE submit_id=?", SUBMIT_ID));
        assertEquals(0, intOf("SELECT COUNT(*) FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertEquals(0, intOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID));
        assertEquals(0, intOf("SELECT COUNT(*) FROM judge_manual_receipt WHERE submit_id=?", SUBMIT_ID));
    }

    private void seedSubmission() {
        db.update("INSERT INTO judge(submit_id, pid, uid, status, score, cid, gid, paper_run_id,"
                        + " judger, version, is_manual, gmt_create) VALUES(?,?,?,?,NULL,?,NULL,NULL,NULL,0,0,NOW())",
                SUBMIT_ID, 1L, "u1", -1, 1L);
        db.update("INSERT INTO contest_record(cid, uid, pid, submit_id, status) VALUES(?,?,?,?,0)",
                1L, "u1", 1L, SUBMIT_ID);
    }

    /**
     * outbox 写入失败触发器：此时 applier 已经写完全部派生数据。
     * 先把中间态抄进 MyISAM 表（不参与事务），再 SIGNAL 让整个事务失败。
     */
    private void installOutboxFailureTrigger() {
        db.execute("CREATE TABLE `a07_evidence` ("
                + " `id` INT NOT NULL AUTO_INCREMENT,"
                + " `stage` VARCHAR(32) NOT NULL,"
                + " `judge_status` INT NULL,"
                + " `judge_is_manual` INT NULL,"
                + " `ac_rows` INT NULL,"
                + " `record_status` INT NULL,"
                + " PRIMARY KEY (`id`)"
                + ") ENGINE=MyISAM DEFAULT CHARSET=utf8mb4");
        db.execute("CREATE TRIGGER trg_a07_outbox_failure BEFORE INSERT ON verdict_change_outbox"
                + " FOR EACH ROW"
                + " BEGIN"
                + "   INSERT INTO a07_evidence(stage, judge_status, judge_is_manual, ac_rows, record_status)"
                + "   SELECT 'after-applier', j.status, j.is_manual,"
                + "     (SELECT COUNT(*) FROM user_acproblem WHERE submit_id = NEW.submit_id),"
                + "     (SELECT status FROM contest_record WHERE submit_id = NEW.submit_id LIMIT 1)"
                + "   FROM judge j WHERE j.submit_id = NEW.submit_id;"
                + "   SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'A-07 outbox write failure';"
                + " END");
    }

    private MockMvc mockMvc() {
        AdminJudgeController controller = context.getBean(AdminJudgeController.class);
        return MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionAdvice())
                .build();
    }

    private void bindAdminSubject() {
        AccountProfile profile = new AccountProfile();
        profile.setUsername("admin");
        DefaultSecurityManager securityManager = new DefaultSecurityManager();
        Subject subject = new Subject.Builder(securityManager)
                .principals(new SimplePrincipalCollection(profile, "a07-realm"))
                .authenticated(true)
                .buildSubject();
        ThreadContext.bind(subject);
    }

    private AnnotationConfigApplicationContext buildContext(DataSource dataSource) {
        PlatformTransactionManager transactionManager = new DataSourceTransactionManager(dataSource);
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);

        // 读路径用 mock 顶替（人工改判的读取只有一条 judge 查询与个人远程守卫），
        // 写路径（judge 终态、user_acproblem、contest_record、状态表、outbox、回执）全部走真实 JDBC，
        // 以保证 A-07 验证的是真实事务边界而不是 mock 行为。
        JudgeEntityService judgeEntityService = mock(JudgeEntityService.class);
        when(judgeEntityService.getOne(any(Wrapper.class))).thenAnswer(invocation -> loadJudgeRow());
        PersonalRemoteSubmissionGuard guard = mock(PersonalRemoteSubmissionGuard.class);
        when(guard.managed(any(Long.class))).thenReturn(false);

        AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext();
        ctx.registerBean("dataSource", DataSource.class, () -> dataSource);
        ctx.registerBean("jdbcTemplate", JdbcTemplate.class, () -> jdbcTemplate);
        ctx.registerBean("transactionManager", PlatformTransactionManager.class, () -> transactionManager);
        ctx.registerBean("rejudgeDispatcher", RejudgeDispatcher.class, () -> mock(RejudgeDispatcher.class));
        ctx.registerBean("personalRemoteSubmissionGuard", PersonalRemoteSubmissionGuard.class, () -> guard);
        ctx.registerBean("judgeEntityService", JudgeEntityService.class, () -> judgeEntityService);
        ctx.registerBean("judgeCaseEntityService", JudgeCaseEntityService.class,
                () -> mock(JudgeCaseEntityService.class));
        ctx.registerBean("userAcproblemEntityService", UserAcproblemEntityService.class,
                () -> mock(UserAcproblemEntityService.class));
        ctx.registerBean("contestRecordEntityService", ContestRecordEntityService.class,
                () -> mock(ContestRecordEntityService.class));
        ctx.registerBean("problemEntityService", ProblemEntityService.class,
                () -> mock(ProblemEntityService.class));
        ctx.registerBean("verdictSettlement", VerdictSettlement.class,
                () -> new VerdictSettlement(jdbcTemplate, transactionManager));
        ctx.register(RejudgeManager.class);
        ctx.register(RejudgeServiceImpl.class);
        ctx.register(AdminJudgeController.class);
        ctx.refresh();
        assertNotNull(ctx.getBean(RejudgeManager.class));
        return ctx;
    }

    /** judge 行读取走真实库表快照，避免 mock 固定值让「同判零推进」等断言失真。 */
    private Judge loadJudgeRow() {
        List<Map<String, Object>> rows = db.queryForList(
                "SELECT submit_id, pid, uid, status, score, cid, gid, judger, version, is_manual"
                        + " FROM judge WHERE submit_id=?", SUBMIT_ID);
        if (rows.isEmpty()) {
            return null;
        }
        Map<String, Object> row = rows.get(0);
        Judge judge = new Judge();
        judge.setSubmitId(((Number) row.get("submit_id")).longValue());
        judge.setPid(((Number) row.get("pid")).longValue());
        judge.setUid((String) row.get("uid"));
        judge.setStatus(row.get("status") == null ? null : ((Number) row.get("status")).intValue());
        judge.setScore(row.get("score") == null ? null : ((Number) row.get("score")).intValue());
        judge.setCid(row.get("cid") == null ? null : ((Number) row.get("cid")).longValue());
        judge.setGid(row.get("gid") == null ? null : ((Number) row.get("gid")).longValue());
        judge.setJudger((String) row.get("judger"));
        judge.setVersion(((Number) row.get("version")).intValue());
        judge.setIsManual(row.get("is_manual") != null && ((Number) row.get("is_manual")).intValue() == 1);
        return judge;
    }

    private MockHttpServletRequestBuilder manualJudgeRequest(String operationId, Integer status,
                                                             Long expectedRevision, Integer expectedJudgeVersion) {
        return get("/api/admin/judge/manual-judge")
                .param("submitId", String.valueOf(SUBMIT_ID))
                .param("status", String.valueOf(status))
                .param("operationId", operationId)
                .param("expectedRevision", String.valueOf(expectedRevision))
                .param("expectedJudgeVersion", String.valueOf(expectedJudgeVersion));
    }

    private String bodyOf(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }

    /** 接口返回给前端的数据体：前端就是用其中的 status/score 覆盖当前列表行。 */
    private JsonNode dataOf(MvcResult result) throws Exception {
        return new ObjectMapper().readTree(bodyOf(result)).path("data");
    }

    private String payloadOf(String jsonPath) {
        return strOf("SELECT JSON_UNQUOTE(JSON_EXTRACT(payload, ?)) FROM verdict_change_outbox"
                + " WHERE submit_id=? ORDER BY id LIMIT 1", jsonPath, SUBMIT_ID);
    }

    private String jsonTypeOf(String jsonPath) {
        return strOf("SELECT JSON_TYPE(JSON_EXTRACT(payload, ?)) FROM verdict_change_outbox"
                + " WHERE submit_id=? ORDER BY id LIMIT 1", jsonPath, SUBMIT_ID);
    }

    private int intOf(String sql, Object... args) {
        Integer value = db.queryForObject(sql, args, Integer.class);
        return value == null ? 0 : value;
    }

    private long longOf(String sql, Object... args) {
        Long value = db.queryForObject(sql, args, Long.class);
        return value == null ? 0L : value;
    }

    private String strOf(String sql, Object... args) {
        return db.queryForObject(sql, args, String.class);
    }

    private Integer nullableInt(String sql, Object... args) {
        return db.queryForObject(sql, args, Integer.class);
    }

    private Long nullableLong(String sql, Object... args) {
        return db.queryForObject(sql, args, Long.class);
    }

    /** 历史提交的既有测试点：一个 AC 点与一个 WA 点，状态缺失的点不参与摘要，故不放空状态行。 */
    private void seedExistingCases() {
        db.update("INSERT INTO judge_case(submit_id, uid, pid, case_id, status, time, memory, score,"
                        + " group_num, seq, mode) VALUES(?,?,?,?,?,?,?,NULL,?,?,?)",
                SUBMIT_ID, "u1", 1L, 11L, 0, 15, 1024, 1, 1, "default");
        db.update("INSERT INTO judge_case(submit_id, uid, pid, case_id, status, time, memory, score,"
                        + " group_num, seq, mode) VALUES(?,?,?,?,?,?,?,NULL,?,?,NULL)",
                SUBMIT_ID, "u1", 1L, 12L, -1, 20, 2048, 2, 2);
    }

    /** 与 VerdictSettlement.loadCases 同口径地独立复算证据，用于核对摘要而不是读库自证。 */
    private List<VerdictCaseResult> existingCaseSnapshot() {
        List<VerdictCaseResult> cases = new ArrayList<>();
        cases.add(VerdictCaseResult.builder(VerdictStatus.ACCEPTED)
                .caseId(11L).time(15).memory(1024).groupNum(1).seq(1).mode("default").build());
        cases.add(VerdictCaseResult.builder(VerdictStatus.WRONG_ANSWER)
                .caseId(12L).time(20).memory(2048).groupNum(2).seq(2).mode(null).build());
        return cases;
    }

    private boolean messageChainContains(Throwable thrown, String keyword) {
        Throwable current = thrown;
        while (current != null) {
            String message = current.getMessage();
            if (message != null && message.toLowerCase().contains(keyword.toLowerCase())) {
                return true;
            }
            current = current.getCause() == current ? null : current.getCause();
        }
        return false;
    }
}
