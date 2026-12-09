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
import top.hcode.hoj.advice.GlobalExceptionAdvice;
import top.hcode.hoj.controller.admin.AdminJudgeController;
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

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A-04 / A-09 / A-07：取消入口从真实 HTTP 链路验证基线、幂等与事务边界。
 *
 * <p>链路为 Controller → RejudgeService → RejudgeManager → VerdictSettlement.revoke
 * → VerdictRevokeApplier → outbox，全部使用真实 JDBC 与真实 MySQL；仅 RejudgeDispatcher
 * 与个人远程守卫用 mock 顶替（取消不触达重判派发）。</p>
 *
 * <p>覆盖：无旧裁决的首次取消、同 operationId 重放、三项绑定分别过期、漏传参数、
 * outbox 写入失败后 judge 取消写入与状态表整体回滚。默认跳过，设置
 * HOJ_LOCAL_REMOTE_TASK_TEST=1 后运行，目标库为 127.0.0.1:13307 的隔离实例。</p>
 */
@EnabledIfEnvironmentVariable(named = "HOJ_LOCAL_REMOTE_TASK_TEST", matches = "1")
class RejudgeCancelOutboxTransactionTest {

    private static final String MYSQL_HOST_AND_PORT = "127.0.0.1:13307";
    private static final String MYSQL_USER = "root";
    private static final String MYSQL_PASSWORD = "";

    private static final long SUBMIT_ID = 2L;

    /** 建表语句与人工改判入口测试保持一致，语义两表取迁移脚本原文。 */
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
        schema = "hoj_cancel_a07_" + System.nanoTime();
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
    @DisplayName("A-04 无旧裁决的首次取消：真实入口推进一次修订号并只发一条 verdict_revoked")
    void firstCancelWithoutPriorVerdictFromHttpEntry() throws Exception {
        seedSubmission();
        bindAdminSubject();
        MockMvc mockMvc = mockMvc();

        MvcResult result = mockMvc.perform(cancelRequest("cj-first", 0L, "", 0))
                .andExpect(status().isOk())
                .andReturn();
        assertEquals(-4, dataOf(result).path("status").asInt(), "响应应回显库内取消后的裁决");
        assertEquals("admin", dataOf(result).path("judger").asText());

        assertEquals(-4, intOf("SELECT status FROM judge WHERE submit_id=?", SUBMIT_ID));
        assertNull(nullableInt("SELECT score FROM judge WHERE submit_id=?", SUBMIT_ID));
        assertEquals(1, intOf("SELECT is_manual FROM judge WHERE submit_id=?", SUBMIT_ID));
        assertEquals("admin", strOf("SELECT judger FROM judge WHERE submit_id=?", SUBMIT_ID));

        assertEquals(1L, longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertNull(nullableInt("SELECT current_status FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertNull(nullableLong("SELECT current_revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertNull(nullableInt("SELECT previous_status FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertEquals(2, intOf("SELECT baseline_state FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                "PENDING 不是可核验裁决基线");
        assertEquals("cj-first", strOf("SELECT last_cancel_op FROM judge_verdict_state WHERE submit_id=?",
                SUBMIT_ID));
        assertNull(nullableLong("SELECT last_cancel_revision FROM judge_verdict_state WHERE submit_id=?",
                SUBMIT_ID), "无旧裁决时 last_cancel_revision 仅供审计且为空");

        assertEquals(1, intOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID));
        assertEquals("verdict_revoked", payloadOf("$.cause"));
        assertEquals(0, intOf("SELECT COUNT(*) FROM judge_manual_receipt WHERE submit_id=?", SUBMIT_ID),
                "取消不得写人工改判回执表");
    }

    @Test
    @DisplayName("A-09 同一 operationId 重试：回显库内当前裁决，零写入零事件")
    void sameCancelOperationIsReplayedWithoutWrites() throws Exception {
        seedSubmission();
        bindAdminSubject();
        MockMvc mockMvc = mockMvc();

        mockMvc.perform(cancelRequest("cj-same", 0L, "", 0)).andExpect(status().isOk());
        long revisionAfterFirst = longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID);
        int outboxAfterFirst = intOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID);

        // 重试时 operationId 命中，即使请求里的 revision 早已过期也应回显「已处理」
        MvcResult replay = mockMvc.perform(cancelRequest("cj-same", 0L, "", 0))
                .andExpect(status().isOk())
                .andReturn();
        assertEquals(-4, dataOf(replay).path("status").asInt());

        assertEquals(revisionAfterFirst,
                longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertEquals(outboxAfterFirst,
                intOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID));
        assertEquals(-4, intOf("SELECT status FROM judge WHERE submit_id=?", SUBMIT_ID));
    }

    @Test
    @DisplayName("A-09 不同 operationId 再次取消同一轮：回显当前 Cancelled，不推进修订号、不发第二条撤回、派生表零写入")
    void secondCancelWithNewOperationIdDoesNotRevokeTwice() throws Exception {
        seedAcceptedSubmission();
        bindAdminSubject();
        MockMvc mockMvc = mockMvc();

        long revisionBefore = longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID);
        mockMvc.perform(cancelRequest("cj-509-a", revisionBefore, "att-1", 0)).andExpect(status().isOk());
        long revisionAfterFirst = longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID);
        int outboxAfterFirst = intOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID);
        assertEquals(revisionBefore + 1, revisionAfterFirst);
        assertEquals(1, outboxAfterFirst, "首次取消必须发出且仅发出一条撤回事件");
        assertEquals("verdict_revoked", payloadOf("$.cause"));
        assertEquals(0, intOf("SELECT COUNT(*) FROM user_acproblem WHERE submit_id=?", SUBMIT_ID));

        // 509 样本：换了 operationId，但期间既没有重新入队，也没有发布新裁决。
        // 把被删的 AC 记录补回来，用来验证第二次请求确实没有落到 applier 上。
        db.update("INSERT INTO user_acproblem(uid, pid, submit_id, gmt_create, gmt_modified)"
                + " VALUES(?,?,?,NOW(),NOW())", "u1", 1L, SUBMIT_ID);

        MvcResult second = mockMvc.perform(cancelRequest("cj-509-b", revisionAfterFirst, "att-1", 0))
                .andExpect(status().isOk())
                .andReturn();

        assertEquals(-4, dataOf(second).path("status").asInt(), "应回显库内当前 Cancelled");
        assertEquals(revisionAfterFirst,
                longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                "重复撤回不得推进修订号");
        assertEquals(outboxAfterFirst,
                intOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID),
                "不得产生第二条撤回事件");
        assertEquals(1, intOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?"
                        + " AND JSON_UNQUOTE(JSON_EXTRACT(payload,'$.cause'))='verdict_revoked'", SUBMIT_ID),
                "撤回语义事件全程只有一条");
        assertEquals(1, intOf("SELECT COUNT(*) FROM user_acproblem WHERE submit_id=?", SUBMIT_ID),
                "派生表必须零写入");
        assertEquals("cj-509-a", strOf("SELECT last_cancel_op FROM judge_verdict_state WHERE submit_id=?",
                SUBMIT_ID), "重复请求不得顶替原操作标识");
        assertEquals(-4, intOf("SELECT status FROM judge WHERE submit_id=?", SUBMIT_ID));
    }

    @Test
    @DisplayName("A-09 重新入队后取消新一轮：仍可生效（撤回保护不得误伤）")
    void cancelAfterRequeueStillRevokes() throws Exception {
        seedAcceptedSubmission();
        bindAdminSubject();
        MockMvc mockMvc = mockMvc();

        long revisionBefore = longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID);
        mockMvc.perform(cancelRequest("cj-first", revisionBefore, "att-1", 0)).andExpect(status().isOk());
        long revisionAfterFirst = longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID);

        // 重新入队：判题版本推进、尝试换代、清空判题员并回到 PENDING
        db.update("UPDATE judge SET status=?, version=?, judger=NULL WHERE submit_id=?", 5, 1, SUBMIT_ID);
        db.update("UPDATE judge_verdict_state SET attempt_id=?, attempt_claimed_version=?,"
                + " attempt_settled=0 WHERE submit_id=?", "att-2", 1, SUBMIT_ID);

        mockMvc.perform(cancelRequest("cj-second", revisionAfterFirst, "att-2", 1))
                .andExpect(status().isOk());

        assertEquals(revisionAfterFirst + 1,
                longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                "新一轮取消必须推进一次修订号");
        assertEquals(2, intOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID));
        assertEquals(-4, intOf("SELECT status FROM judge WHERE submit_id=?", SUBMIT_ID));
    }

    @Test
    @DisplayName("A-09 三项绑定分别过期：逐项拒绝且零写入，正确参数随后可落地")
    void eachCancelBindingExpiresWithZeroWrites() throws Exception {
        seedAcceptedSubmission();
        bindAdminSubject();
        MockMvc mockMvc = mockMvc();

        long revisionBefore = longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID);
        int outboxBefore = intOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID);

        assertRejected(mockMvc.perform(cancelRequest("cj-r", revisionBefore - 1, "att-1", 0)).andReturn(),
                "修订号过期");
        assertRejected(mockMvc.perform(cancelRequest("cj-a", revisionBefore, "att-other", 0)).andReturn(),
                "尝试标识过期");
        assertRejected(mockMvc.perform(cancelRequest("cj-v", revisionBefore, "att-1", 9)).andReturn(),
                "判题版本过期");
        assertRejected(mockMvc.perform(cancelRequest("cj-n", revisionBefore, "", 0)).andReturn(),
                "基线有已登记尝试却声明无尝试");

        assertEquals(revisionBefore,
                longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertEquals(outboxBefore,
                intOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID));
        assertEquals(0, intOf("SELECT status FROM judge WHERE submit_id=?", SUBMIT_ID), "裁决不得被清除");
        assertNull(strOf("SELECT last_cancel_op FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID),
                "被拒请求不得占用操作标识");

        mockMvc.perform(cancelRequest("cj-ok", revisionBefore, "att-1", 0)).andExpect(status().isOk());
        assertEquals(revisionBefore + 1,
                longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertEquals(-4, intOf("SELECT status FROM judge WHERE submit_id=?", SUBMIT_ID));
    }

    @Test
    @DisplayName("漏传 expectedAttemptId：拒绝且零写入（不得跳过校验）")
    void missingBindingIsRejected() throws Exception {
        seedAcceptedSubmission();
        bindAdminSubject();
        MockMvc mockMvc = mockMvc();
        long revisionBefore = longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID);

        MvcResult result = mockMvc.perform(get("/api/admin/judge/cancel-judge")
                .param("submitId", String.valueOf(SUBMIT_ID))
                .param("operationId", "cj-missing")
                .param("expectedRevision", String.valueOf(revisionBefore))
                .param("expectedJudgeVersion", "0"))
                .andReturn();
        assertTrue(result.getResponse().getStatus() >= 400,
                "缺少必填参数应被拒绝，实际：" + result.getResponse().getStatus());

        assertEquals(revisionBefore,
                longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertEquals(0, intOf("SELECT status FROM judge WHERE submit_id=?", SUBMIT_ID));
        assertEquals(0, intOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID));
    }

    @Test
    @DisplayName("A-07 取消时 outbox 写入失败：judge 取消写入、AC 记录与状态表整体回滚")
    void cancelOutboxFailureRollsBackSourceWrites() throws Exception {
        seedAcceptedSubmission();
        installOutboxFailureTrigger();
        bindAdminSubject();
        MockMvc mockMvc = mockMvc();

        long revisionBefore = longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID);

        MvcResult result = mockMvc.perform(cancelRequest("cj-fail", revisionBefore, "att-1", 0)).andReturn();
        assertTrue(bodyOf(result).contains("A-07 outbox write failure")
                        || result.getResponse().getStatus() >= 500
                        || result.getResponse().getStatus() == 400,
                "取消应因 outbox 失败而失败，实际：" + bodyOf(result));

        // 证据表（MyISAM，不参与回滚）证明派生写入确实执行过
        assertEquals(1, intOf("SELECT COUNT(*) FROM a07_evidence WHERE stage='after-applier'"),
                "applier 应在 outbox 之前执行");
        assertEquals(-4, intOf("SELECT judge_status FROM a07_evidence WHERE stage='after-applier'"));
        assertEquals(0, intOf("SELECT ac_rows FROM a07_evidence WHERE stage='after-applier'"));

        // 回滚后：judge 终态、AC 记录、比赛记录、状态表与事件均无残留
        assertEquals(0, intOf("SELECT status FROM judge WHERE submit_id=?", SUBMIT_ID), "取消写入必须回滚");
        assertEquals(100, intOf("SELECT score FROM judge WHERE submit_id=?", SUBMIT_ID));
        assertEquals(0, intOf("SELECT is_manual FROM judge WHERE submit_id=?", SUBMIT_ID));
        assertEquals(1, intOf("SELECT COUNT(*) FROM user_acproblem WHERE submit_id=?", SUBMIT_ID),
                "AC 记录必须随事务回滚");
        assertEquals(0, intOf("SELECT status FROM contest_record WHERE submit_id=?", SUBMIT_ID));
        assertEquals(revisionBefore,
                longOf("SELECT revision FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertEquals(0, intOf("SELECT current_status FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertNull(strOf("SELECT last_cancel_op FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID));
        assertEquals(0, intOf("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?", SUBMIT_ID));
    }

    private void assertRejected(MvcResult result, String scene) throws Exception {
        String body = bodyOf(result);
        assertTrue(result.getResponse().getStatus() >= 400 || body.contains("已发生变化"),
                scene + " 应被拒绝，实际：" + body);
    }

    /** 历史提交：无 B8 行、judge 停在 PENDING、从未有有效裁决。 */
    private void seedSubmission() {
        db.update("INSERT INTO judge(submit_id, pid, uid, status, score, cid, gid, paper_run_id,"
                        + " judger, version, is_manual, gmt_create) VALUES(?,?,?,?,NULL,?,NULL,NULL,NULL,0,0,NOW())",
                SUBMIT_ID, 1L, "u1", 5, 1L);
        db.update("INSERT INTO contest_record(cid, uid, pid, submit_id, status) VALUES(?,?,?,?,0)",
                1L, "u1", 1L, SUBMIT_ID);
    }

    /** 已发布有效裁决的提交：judge AC、用户 AC 记录、B8 行 revision=1。 */
    private void seedAcceptedSubmission() {
        db.update("INSERT INTO judge(submit_id, pid, uid, status, score, cid, gid, paper_run_id,"
                        + " judger, version, is_manual, gmt_create) VALUES(?,?,?,?,?,?,NULL,NULL,?,0,0,NOW())",
                SUBMIT_ID, 1L, "u1", 0, 100, 1L, "judge-1");
        db.update("INSERT INTO user_acproblem(uid, pid, submit_id, gmt_create, gmt_modified)"
                + " VALUES(?,?,?,NOW(),NOW())", "u1", 1L, SUBMIT_ID);
        db.update("INSERT INTO contest_record(cid, uid, pid, submit_id, status) VALUES(?,?,?,?,0)",
                1L, "u1", 1L, SUBMIT_ID);
        db.update("INSERT INTO judge_verdict_state(submit_id, revision, attempt_id, attempt_claimed_version,"
                        + " attempt_settled, current_status, current_score, current_revision,"
                        + " baseline_state, updated_at)"
                        + " VALUES(?,1,?,0,1,?,1,1,1,NOW())",
                SUBMIT_ID, "att-1", 0);
    }

    /** outbox 写入失败触发器：先把中间态抄进 MyISAM 证据表，再让整个事务失败。 */
    private void installOutboxFailureTrigger() {
        db.execute("CREATE TABLE `a07_evidence` ("
                + " `id` INT NOT NULL AUTO_INCREMENT,"
                + " `stage` VARCHAR(32) NOT NULL,"
                + " `judge_status` INT NULL,"
                + " `ac_rows` INT NULL,"
                + " PRIMARY KEY (`id`)"
                + ") ENGINE=MyISAM DEFAULT CHARSET=utf8mb4");
        db.execute("CREATE TRIGGER trg_cancel_a07_outbox_failure BEFORE INSERT ON verdict_change_outbox"
                + " FOR EACH ROW"
                + " BEGIN"
                + "   INSERT INTO a07_evidence(stage, judge_status, ac_rows)"
                + "   SELECT 'after-applier', j.status,"
                + "     (SELECT COUNT(*) FROM user_acproblem WHERE submit_id = NEW.submit_id)"
                + "   FROM judge j WHERE j.submit_id = NEW.submit_id;"
                + "   SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'A-07 outbox write failure';"
                + " END");
    }

    private MockHttpServletRequestBuilder cancelRequest(String operationId, Long expectedRevision,
                                                        String expectedAttemptId, Integer expectedJudgeVersion) {
        return get("/api/admin/judge/cancel-judge")
                .param("submitId", String.valueOf(SUBMIT_ID))
                .param("operationId", operationId)
                .param("expectedRevision", String.valueOf(expectedRevision))
                .param("expectedAttemptId", expectedAttemptId)
                .param("expectedJudgeVersion", String.valueOf(expectedJudgeVersion));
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
                .principals(new SimplePrincipalCollection(profile, "cancel-realm"))
                .authenticated(true)
                .buildSubject();
        ThreadContext.bind(subject);
    }

    private AnnotationConfigApplicationContext buildContext(DataSource dataSource) {
        PlatformTransactionManager transactionManager = new DataSourceTransactionManager(dataSource);
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);

        // 读路径用 mock 顶替，写路径（judge 终态、user_acproblem、contest_record、状态表、outbox）
        // 全部真实 JDBC，保证验证的是真实事务边界。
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

    private String bodyOf(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private JsonNode dataOf(MvcResult result) throws Exception {
        return new ObjectMapper().readTree(bodyOf(result)).path("data");
    }

    private String payloadOf(String jsonPath) {
        return strOf("SELECT JSON_UNQUOTE(JSON_EXTRACT(payload, ?)) FROM verdict_change_outbox"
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
}
