package top.hcode.hoj;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import top.hcode.hoj.verdict.VerdictCancelRequest;
import top.hcode.hoj.verdict.VerdictCaseResult;
import top.hcode.hoj.verdict.VerdictRevokeApplier;
import top.hcode.hoj.verdict.VerdictSettlement;
import top.hcode.hoj.verdict.VerdictSettlementRequest;
import top.hcode.hoj.verdict.VerdictSettlementResult;
import top.hcode.hoj.verdict.VerdictStatus;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 段 2 事务性结算的 MySQL 实测验收（10 条断言 + 3 项必测）。
 *
 * 运行前提（不设变量时整类跳过，与既有 PersonalRemoteVerdictMySqlTest 风格一致）：
 * HOJ_LOCAL_VERDICT_TEST=1，且指向一个隔离的临时实例：
 * HOJ_LOCAL_MYSQL_HOST（默认 127.0.0.1）、HOJ_LOCAL_MYSQL_PORT（默认 13307）、
 * HOJ_LOCAL_MYSQL_USER（默认 root）、HOJ_LOCAL_MYSQL_PASSWORD（默认空）。
 *
 * 每个用例自建随机库 hoj_verdict_it_*，结束时 DROP，互不干扰，也不触碰 hoj 主库。
 */
@EnabledIfEnvironmentVariable(named = "HOJ_LOCAL_VERDICT_TEST", matches = "1")
class VerdictSettlementMySqlTest {

    private static final long SUBMIT_ID = 1L;
    private static final String ATTEMPT_1 = "att-1";
    private static final int CLAIMED_VERSION = 7;

    private String schema;
    private String baseUrl;
    private String user;
    private String password;
    private DataSource dataSource;
    private JdbcTemplate jdbc;
    private VerdictSettlement settlement;

    @BeforeEach
    void setUp() throws Exception {
        schema = "hoj_verdict_it_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String host = env("HOJ_LOCAL_MYSQL_HOST", "127.0.0.1");
        String port = env("HOJ_LOCAL_MYSQL_PORT", "13307");
        user = env("HOJ_LOCAL_MYSQL_USER", "root");
        password = System.getenv("HOJ_LOCAL_MYSQL_PASSWORD") == null ? "" : System.getenv("HOJ_LOCAL_MYSQL_PASSWORD");
        baseUrl = "jdbc:mysql://" + host + ":" + port + "/?useSSL=false&allowPublicKeyRetrieval=true"
                + "&useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&rewriteBatchedStatements=true";

        try (Connection connection = DriverManager.getConnection(baseUrl, user, password);
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE `" + schema + "` DEFAULT CHARACTER SET utf8mb4");
        }

        DriverManagerDataSource ds = new DriverManagerDataSource(
                baseUrl.replace("/?", "/" + schema + "?"), user, password);
        ds.setDriverClassName("com.mysql.cj.jdbc.Driver");
        dataSource = ds;
        jdbc = new JdbcTemplate(ds);
        settlement = new VerdictSettlement(jdbc, new DataSourceTransactionManager(ds));

        createTables();
        seedSubmission();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (schema == null) {
            return;
        }
        try (Connection connection = DriverManager.getConnection(baseUrl, user, password);
             Statement statement = connection.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS `" + schema + "`");
        }
    }

    // ------------------------------------------------------------------
    // A-01 并发单推进：同一尝试并发结算只推进一次修订，outbox 只一行
    // ------------------------------------------------------------------
    @Test
    void a01_concurrentSettlementAdvancesRevisionOnce() throws Exception {
        final CountDownLatch startGate = new CountDownLatch(1);
        final List<VerdictSettlementResult> results = new ArrayList<>();
        final List<Throwable> failures = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        for (int i = 0; i < 2; i++) {
            pool.submit(() -> {
                try {
                    startGate.await();
                    VerdictSettlementResult result = settlement.settle(
                            accepted(ATTEMPT_1, CLAIMED_VERSION).build());
                    synchronized (results) {
                        results.add(result);
                    }
                } catch (Throwable error) {
                    synchronized (failures) {
                        failures.add(error);
                    }
                }
            });
        }
        startGate.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(60, TimeUnit.SECONDS), "concurrent settlement did not finish");

        assertTrue(failures.isEmpty(), "unexpected failures: " + failures);
        assertEquals(2, results.size());

        int applied = 0;
        int replayed = 0;
        for (VerdictSettlementResult result : results) {
            if (result.getOutcome() == VerdictSettlementResult.Outcome.APPLIED_WITH_EVENT) {
                applied++;
            } else if (result.getOutcome() == VerdictSettlementResult.Outcome.REPLAYED) {
                replayed++;
            }
        }
        assertEquals(1, applied, "exactly one settlement must win the row lock");
        assertEquals(1, replayed, "the loser must observe an identical settled attempt and replay");
        assertEquals(1L, revision(), "revision must advance exactly once");
        assertEquals(1, outboxCount(), "exactly one outbox row");
        assertEquals(2, caseCount(), "test points must not be duplicated by the replay");
        assertEquals(VerdictStatus.ACCEPTED, judgeStatus());
    }

    // ------------------------------------------------------------------
    // A-02 领题版本落后于 judge.version：拒绝且四类零写入
    // ------------------------------------------------------------------
    @Test
    void a02_staleClaimedVersionIsRejectedWithZeroWrites() {
        jdbc.update("UPDATE judge SET version=? WHERE submit_id=?", CLAIMED_VERSION + 1, SUBMIT_ID);

        VerdictSettlementResult result = settlement.settle(accepted(ATTEMPT_1, CLAIMED_VERSION).build());

        assertEquals(VerdictSettlementResult.Outcome.REJECTED_STALE_VERSION, result.getOutcome());
        assertZeroWrite();
    }

    // ------------------------------------------------------------------
    // A-05 同一尝试、同一结果、同一摘要：重放，零写入
    // ------------------------------------------------------------------
    @Test
    void a05_identicalReplayDoesNotWriteAnything() {
        VerdictSettlementResult first = settlement.settle(accepted(ATTEMPT_1, CLAIMED_VERSION).build());
        assertEquals(VerdictSettlementResult.Outcome.APPLIED_WITH_EVENT, first.getOutcome());

        long revisionAfterFirst = revision();
        int outboxAfterFirst = outboxCount();

        VerdictSettlementResult second = settlement.settle(accepted(ATTEMPT_1, CLAIMED_VERSION).build());

        assertEquals(VerdictSettlementResult.Outcome.REPLAYED, second.getOutcome());
        assertEquals(revisionAfterFirst, revision(), "replay must not allocate a revision");
        assertEquals(outboxAfterFirst, outboxCount(), "replay must not enqueue an event");
        assertEquals(first.getDigest(), second.getDigest(), "digest must be stable for identical evidence");
    }

    // ------------------------------------------------------------------
    // A-06 过渡态：零修订、零事件、零写入
    // ------------------------------------------------------------------
    @Test
    void a06_transitionalStatusIsIgnored() {
        VerdictSettlementResult result = settlement.settle(
                VerdictSettlementRequest.builder(SUBMIT_ID, ATTEMPT_1, CLAIMED_VERSION, VerdictStatus.JUDGING)
                        .score(0).source("test").build());

        assertEquals(VerdictSettlementResult.Outcome.IGNORED_TRANSITIONAL, result.getOutcome());
        assertZeroWrite();
        assertEquals(VerdictStatus.PENDING, judgeStatus());
    }

    // ------------------------------------------------------------------
    // A-07 outbox 插入失败：测试点、终态、修订号整体回滚
    // ------------------------------------------------------------------
    @Test
    void a07_outboxFailureRollsBackWholeSettlement() {
        // 预先占用修订号 1，使结算时的 uk_submit_rev 冲突
        jdbc.update("INSERT INTO verdict_change_outbox(submit_id, verdict_revision, payload, status, retry_count, created_at)"
                + " VALUES(?,?,?,0,0,NOW())", SUBMIT_ID, 1L, "{\"preoccupied\":true}");

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> settlement.settle(accepted(ATTEMPT_1, CLAIMED_VERSION).build()));
        assertTrue(error.getMessage().contains("duplicate outbox revision"), "unexpected error: " + error.getMessage());

        assertEquals(VerdictStatus.PENDING, judgeStatus(), "terminal status must be rolled back");
        assertEquals(0, caseCount(), "test points must be rolled back");
        assertEquals(0L, revision(), "revision must be rolled back");
        assertEquals(0, settled(), "attempt must remain unsettled");
        assertNull(currentStatus(), "no effective verdict may be published");
        assertEquals(1, outboxCount(), "only the pre-existing outbox row may remain");
    }

    // ------------------------------------------------------------------
    // A-04 无旧裁决的首次取消：仍推进一次修订号并发出一条撤回事件
    // ------------------------------------------------------------------
    @Test
    void a04_firstCancelWithoutPriorVerdictEmitsOneRevocation() {
        // 历史提交从未有过有效裁决：无 B8 行，judge 仍停在 PENDING
        jdbc.update("DELETE FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID);

        VerdictSettlementResult revoked = settlement.revoke(
                cancel("op-first", 0L, VerdictCancelRequest.NO_ATTEMPT, CLAIMED_VERSION));

        assertEquals(VerdictSettlementResult.Outcome.REVOKED, revoked.getOutcome());
        assertEquals(1L, revision(), "first cancel must allocate the first revision");
        assertEquals(1, outboxCount(), "exactly one revocation event");
        assertEquals("verdict_revoked", payload(1, "cause"));
        assertNull(currentStatus());
        assertNull(currentRevision(), "no known effective verdict to revoke");
        assertNull(previousStatus(), "nothing may be recorded as the revoked verdict");
        assertNull(previousRevision());
        assertEquals(2, baselineState().intValue(), "PENDING is not a verifiable verdict baseline");
        assertEquals("op-first", lastCancelOp());

        // 同操作重放：零写入
        VerdictSettlementResult replay = settlement.revoke(
                cancel("op-first", 0L, VerdictCancelRequest.NO_ATTEMPT, CLAIMED_VERSION));
        assertEquals(VerdictSettlementResult.Outcome.CANCEL_REPLAYED, replay.getOutcome());
        assertEquals(1L, revision());
        assertEquals(1, outboxCount());
    }

    // ------------------------------------------------------------------
    // A-04b 被拒的首次取消不得留下新建的基线行
    // ------------------------------------------------------------------
    @Test
    void a04b_rejectedFirstCancelLeavesNoBaselineRow() {
        jdbc.update("DELETE FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID);

        // 基线返回“无已登记尝试”时，状态本身也要参与校验：这里声明了 attempt 却被拒
        VerdictSettlementResult rejected = settlement.revoke(
                cancel("op-bad", 0L, ATTEMPT_1, CLAIMED_VERSION));
        assertEquals(VerdictSettlementResult.Outcome.CANCEL_REJECTED, rejected.getOutcome());
        assertEquals(0, stateRowCount(), "a rejected cancel must not create the baseline row");
        assertEquals(0, outboxCount());
        assertEquals(VerdictStatus.PENDING, judgeStatus());

        // 漏传参数同样不得建行
        VerdictSettlementResult missing = settlement.revoke(VerdictCancelRequest
                .builder(SUBMIT_ID, "op-missing").source("test").build());
        assertEquals(VerdictSettlementResult.Outcome.CANCEL_REJECTED, missing.getOutcome());
        assertEquals(0, stateRowCount(), "missing bindings must not create the baseline row");
    }

    // ------------------------------------------------------------------
    // A-09 取消：操作标识去重 + revision/attempt/version 三项绑定
    // ------------------------------------------------------------------
    @Test
    void a09_cancelDeduplicatesByOperationIdAndBindsThreeFields() {
        settlement.settle(accepted(ATTEMPT_1, CLAIMED_VERSION).build());
        assertEquals(1L, revision());
        assertNotNull(currentRevision());

        // 三项绑定齐全 → 撤回成功
        VerdictSettlementResult revoked = settlement.revoke(cancel("op-1", 1L, ATTEMPT_1, CLAIMED_VERSION));
        assertEquals(VerdictSettlementResult.Outcome.REVOKED, revoked.getOutcome());
        assertEquals(2L, revision(), "revocation allocates the next revision");
        assertNull(currentStatus(), "current verdict must be cleared after revocation");
        assertEquals(2, outboxCount());
        assertEquals("verdict_revoked", payload(2, "cause"));
        assertEquals("op-1", lastCancelOp());
        assertEquals(1L, lastCancelRevision().longValue(),
                "last_cancel_revision only keeps an audit copy of the revoked revision");

        // 同一操作标识重试 → 去重，零写入（不得以 current_status 为空去重）
        VerdictSettlementResult replay = settlement.revoke(cancel("op-1", 1L, ATTEMPT_1, CLAIMED_VERSION));
        assertEquals(VerdictSettlementResult.Outcome.CANCEL_REPLAYED, replay.getOutcome());
        assertEquals(2L, revision());
        assertEquals(2, outboxCount());

        // 新尝试重新发布有效裁决
        jdbc.update("UPDATE judge_verdict_state SET attempt_id=?, attempt_settled=0 WHERE submit_id=?",
                "att-2", SUBMIT_ID);
        settlement.settle(accepted("att-2", CLAIMED_VERSION).build());
        assertEquals(3L, revision());

        // 新操作标识但修订号过期 → 拒绝，零写入
        VerdictSettlementResult stale = settlement.revoke(cancel("op-2", 1L, "att-2", CLAIMED_VERSION));
        assertEquals(VerdictSettlementResult.Outcome.CANCEL_REJECTED, stale.getOutcome());
        assertEquals(3L, revision());
        assertEquals(3, outboxCount());
        assertEquals(VerdictStatus.ACCEPTED, currentStatus().intValue());
    }

    // ------------------------------------------------------------------
    // A-09b 提交级修订号有值而 current_revision 为空：仍按 revision 校验
    //       （若拿可空的 current_revision 比对，这里必然被拒）
    //       重新入队后属于新一轮，取消必须仍可生效
    // ------------------------------------------------------------------
    @Test
    void a09b_cancelUsesSubmitLevelRevisionWhenCurrentRevisionIsNull() {
        settlement.settle(accepted(ATTEMPT_1, CLAIMED_VERSION).build());
        settlement.revoke(cancel("op-1", 1L, ATTEMPT_1, CLAIMED_VERSION));
        assertEquals(2L, revision());
        assertNull(currentRevision(), "cancel cleared the current revision");

        // 重新入队：判题轮次推进、尝试换代，但这一轮没有任何语义事件，修订号保持 2
        requeue("att-2", CLAIMED_VERSION + 1);

        VerdictSettlementResult second = settlement.revoke(cancel("op-2", 2L, "att-2", CLAIMED_VERSION + 1));

        assertEquals(VerdictSettlementResult.Outcome.REVOKED, second.getOutcome(),
                "the baseline is the submit-level revision, not the nullable current revision");
        assertEquals(3L, revision());
        assertEquals(3, outboxCount());
        assertEquals("verdict_revoked", payload(3, "cause"));
        assertNull(currentStatus(), "cancelling without an effective verdict stays verdict-less");
    }

    // ------------------------------------------------------------------
    // A-09d 509 样本：不同操作标识、三项校验全部通过，但本轮已经取消过
    //       必须返回已处理，不得推进修订号、不得发第二条撤回、派生表零写入（D7）
    // ------------------------------------------------------------------
    @Test
    void a09d_secondCancelWithNewOperationIdDoesNotRevokeTwice() {
        settlement.settle(accepted(ATTEMPT_1, CLAIMED_VERSION).build());
        AtomicInteger applierCalls = new AtomicInteger();
        VerdictRevokeApplier countingApplier = (id, revision) -> applierCalls.incrementAndGet();

        VerdictSettlementResult first = settlement.revoke(
                cancel("cj-509-a", 1L, ATTEMPT_1, CLAIMED_VERSION), countingApplier);
        assertEquals(VerdictSettlementResult.Outcome.REVOKED, first.getOutcome());
        assertEquals(2L, revision());
        assertEquals(2, outboxCount(), "accepted + revoked");
        assertEquals(1, applierCalls.get());
        assertNull(currentStatus(), "the cancellation is exactly what makes current_status NULL");

        // 期间没有重新入队、也没有发布新裁决：不同操作标识，三项绑定全部有效
        VerdictSettlementResult second = settlement.revoke(
                cancel("cj-509-b", 2L, ATTEMPT_1, CLAIMED_VERSION), countingApplier);

        assertEquals(VerdictSettlementResult.Outcome.CANCEL_ALREADY_SETTLED, second.getOutcome());
        assertTrue(second.isCancelReplayed(), "调用方应把它当作已处理，回显库内当前裁决");
        assertEquals(2L, revision(), "重复撤回不得推进修订号");
        assertEquals(2L, second.getRevision());
        assertEquals(2, outboxCount(), "不得产生第二条撤回事件");
        assertEquals("verdict_revoked", payload(2, "cause"), "仅有的撤回事件仍是第一次那条");
        assertEquals(1, applierCalls.get(), "派生表必须零写入");
        assertNull(currentStatus());
        assertEquals("cj-509-a", lastCancelOp(), "重复请求不得顶替原操作标识");
        assertEquals(1L, lastCancelRevision().longValue(), "审计副本仍指向被撤回的旧修订号");
    }

    // ------------------------------------------------------------------
    // A-09f 撤回保护不得误伤新一轮：重新入队（judge.version 推进）后再次取消必须生效
    // ------------------------------------------------------------------
    @Test
    void a09f_cancelAfterRequeueStillRevokes() {
        settlement.settle(accepted(ATTEMPT_1, CLAIMED_VERSION).build());
        settlement.revoke(cancel("op-1", 1L, ATTEMPT_1, CLAIMED_VERSION));
        assertEquals(2L, revision());

        // 重新入队后发布新裁决：语义事件使修订号推进到 3
        requeue("att-2", CLAIMED_VERSION + 1);
        settlement.settle(accepted("att-2", CLAIMED_VERSION + 1).build());
        assertEquals(3L, revision());

        VerdictSettlementResult revoked = settlement.revoke(
                cancel("op-2", 3L, "att-2", CLAIMED_VERSION + 1));
        assertEquals(VerdictSettlementResult.Outcome.REVOKED, revoked.getOutcome(),
                "a re-enqueued round must be cancellable again");
        assertEquals(4L, revision());
        assertEquals(4, outboxCount());
        assertEquals("verdict_revoked", payload(4, "cause"));
        assertNull(currentStatus());

        // 本轮取消后再来一个不同操作：仍然只有一次撤回
        VerdictSettlementResult again = settlement.revoke(cancel("op-3", 4L, "att-2", CLAIMED_VERSION + 1));
        assertEquals(VerdictSettlementResult.Outcome.CANCEL_ALREADY_SETTLED, again.getOutcome());
        assertEquals(4L, revision());
        assertEquals(4, outboxCount());
    }

    // ------------------------------------------------------------------
    // A-09g 历史 Cancelled 状态与 current_status 为空单独都不足以判定重复：
    //       标记缺失时（老库）不得凭这两点跳过撤回
    // ------------------------------------------------------------------
    @Test
    void a09g_cancelledStatusAloneDoesNotProveDuplicate() {
        settlement.settle(accepted(ATTEMPT_1, CLAIMED_VERSION).build());
        settlement.revoke(cancel("op-1", 1L, ATTEMPT_1, CLAIMED_VERSION));
        assertEquals(2L, revision());
        // 模拟升级前落库的老记录：没有 cancel_settled_* 快照
        jdbc.update("UPDATE judge_verdict_state SET cancel_settled_revision=NULL,"
                + " cancel_settled_attempt=NULL, cancel_settled_judge_version=NULL WHERE submit_id=?", SUBMIT_ID);
        jdbc.update("UPDATE judge SET status=? WHERE submit_id=?", VerdictStatus.CANCELLED, SUBMIT_ID);

        VerdictSettlementResult second = settlement.revoke(cancel("op-2", 2L, ATTEMPT_1, CLAIMED_VERSION));

        assertEquals(VerdictSettlementResult.Outcome.REVOKED, second.getOutcome(),
                "无快照时只能按定稿口径推进，不得以状态表或空 current_status 去重");
        assertEquals(3L, revision());
        assertEquals(3, outboxCount());
        // 这次撤回后快照补齐，后续不同操作即被挡住
        assertEquals(VerdictSettlementResult.Outcome.CANCEL_ALREADY_SETTLED,
                settlement.revoke(cancel("op-3", 3L, ATTEMPT_1, CLAIMED_VERSION)).getOutcome());
        assertEquals(3L, revision());
        assertEquals(3, outboxCount());
    }

    // ------------------------------------------------------------------
    // A-09c 三项绑定分别过期：逐项拒绝且零写入，正确参数随后仍可落地
    // ------------------------------------------------------------------
    @Test
    void a09c_eachBindingExpiresIndependentlyWithZeroWrites() {
        settlement.settle(accepted(ATTEMPT_1, CLAIMED_VERSION).build());
        long revisionBefore = revision();
        int outboxBefore = outboxCount();

        assertEquals(VerdictSettlementResult.Outcome.CANCEL_REJECTED,
                settlement.revoke(cancel("op-r", revisionBefore - 1, ATTEMPT_1, CLAIMED_VERSION)).getOutcome(),
                "stale revision must be rejected");
        assertEquals(VerdictSettlementResult.Outcome.CANCEL_REJECTED,
                settlement.revoke(cancel("op-a", revisionBefore, "att-from-previous-round", CLAIMED_VERSION)).getOutcome(),
                "stale attempt must be rejected");
        assertEquals(VerdictSettlementResult.Outcome.CANCEL_REJECTED,
                settlement.revoke(cancel("op-v", revisionBefore, ATTEMPT_1, CLAIMED_VERSION - 1)).getOutcome(),
                "stale judge version must be rejected");
        assertEquals(VerdictSettlementResult.Outcome.CANCEL_REJECTED,
                settlement.revoke(cancel("op-n", revisionBefore, VerdictCancelRequest.NO_ATTEMPT,
                        CLAIMED_VERSION)).getOutcome(),
                "declaring no attempt while one is registered must be rejected");

        assertEquals(revisionBefore, revision(), "rejected cancels must not allocate a revision");
        assertEquals(outboxBefore, outboxCount(), "rejected cancels must not enqueue events");
        assertEquals(VerdictStatus.ACCEPTED, currentStatus().intValue(),
                "rejected cancels must not clear the verdict");
        assertNull(lastCancelOp(), "rejected cancels must not claim the operation id");

        assertEquals(VerdictSettlementResult.Outcome.REVOKED,
                settlement.revoke(cancel("op-ok", revisionBefore, ATTEMPT_1, CLAIMED_VERSION)).getOutcome());
        assertEquals(revisionBefore + 1, revision());
    }

    // ------------------------------------------------------------------
    // A-09e 取消后到期的旧回调：不得把提交重新写回有效裁决
    // ------------------------------------------------------------------
    @Test
    void a09e_lateCallbackAfterCancelCannotRestoreVerdict() {
        settlement.settle(accepted(ATTEMPT_1, CLAIMED_VERSION).build());
        settlement.revoke(cancel("op-1", 1L, ATTEMPT_1, CLAIMED_VERSION));
        long revisionAfterCancel = revision();
        int outboxAfterCancel = outboxCount();
        assertNull(currentStatus());

        // 同一尝试、同一证据的迟到回调：重放，零写入
        VerdictSettlementResult late = settlement.settle(accepted(ATTEMPT_1, CLAIMED_VERSION).build());
        assertEquals(VerdictSettlementResult.Outcome.REPLAYED, late.getOutcome());
        assertEquals(revisionAfterCancel, revision());
        assertEquals(outboxAfterCancel, outboxCount());
        assertNull(currentStatus(), "a late callback must not restore the revoked verdict");

        // 同一尝试、不同证据的迟到回调：冲突，同样不得写回
        List<VerdictCaseResult> differentCases = Arrays.asList(
                VerdictCaseResult.builder(VerdictStatus.WRONG_ANSWER).caseId(1L).time(999).memory(2048)
                        .score(0).groupNum(1).seq(0).build(),
                VerdictCaseResult.builder(VerdictStatus.ACCEPTED).caseId(2L).time(13).memory(1024)
                        .score(50).groupNum(1).seq(1).build());
        VerdictSettlementResult conflict = settlement.settle(VerdictSettlementRequest
                .builder(SUBMIT_ID, ATTEMPT_1, CLAIMED_VERSION, VerdictStatus.ACCEPTED)
                .score(100).time(13).memory(1024).judger("local")
                .cases(differentCases).source("test").build());
        assertEquals(VerdictSettlementResult.Outcome.CONFLICT, conflict.getOutcome());
        assertEquals(revisionAfterCancel, revision());
        assertNull(currentStatus());
        assertEquals(VerdictStatus.ACCEPTED, acceptedStatus().intValue(),
                "the accepted result must stay untouched");
    }

    // ------------------------------------------------------------------
    // A-07c 取消时 outbox 失败：源端写入、修订号与状态整体回滚
    // ------------------------------------------------------------------
    @Test
    void a07c_cancelOutboxFailureRollsBackSourceWrites() {
        settlement.settle(accepted(ATTEMPT_1, CLAIMED_VERSION).build());
        long revisionBefore = revision();
        Integer currentBefore = currentStatus();
        Integer scoreBefore = judgeScore();
        // 预先占用下一个修订号，使撤回事件的 uk_submit_rev 冲突
        jdbc.update("INSERT INTO verdict_change_outbox(submit_id, verdict_revision, payload, status, retry_count, created_at)"
                + " VALUES(?,?,?,0,0,NOW())", SUBMIT_ID, revisionBefore + 1, "{\"preoccupied\":true}");
        int outboxBefore = outboxCount();

        IllegalStateException error = assertThrows(IllegalStateException.class, () -> settlement.revoke(
                cancel("op-fail", revisionBefore, ATTEMPT_1, CLAIMED_VERSION),
                (id, revision) -> {
                    // 模拟真实入口的源端写入：提交终态清空分数
                    jdbc.update("UPDATE judge SET status=?, score=NULL WHERE submit_id=?",
                            VerdictStatus.CANCELLED, id);
                }));
        assertTrue(error.getMessage().contains("duplicate outbox revision"),
                "unexpected error: " + error.getMessage());

        assertEquals(VerdictStatus.ACCEPTED, judgeStatus(), "source write must be rolled back");
        assertEquals(scoreBefore, judgeScore(), "the source write must be rolled back with the revision");
        assertEquals(revisionBefore, revision(), "revision must be rolled back");
        assertEquals(currentBefore, currentStatus(), "the revoked verdict must stay effective");
        assertNull(lastCancelOp(), "the failed operation must not be recorded");
        assertEquals(outboxBefore, outboxCount());
    }

    // ------------------------------------------------------------------
    // A-10 非裁决终态：零事件也必须完成结算
    // ------------------------------------------------------------------
    @Test
    void a10_nonVerdictTerminalSettlesWithoutEvent() {
        VerdictSettlementResult result = settlement.settle(VerdictSettlementRequest
                .builder(SUBMIT_ID, ATTEMPT_1, CLAIMED_VERSION, VerdictStatus.SYSTEM_ERROR)
                .errorMessage("judge crashed").source("test").build());

        assertEquals(VerdictSettlementResult.Outcome.APPLIED_NO_EVENT, result.getOutcome());
        assertEquals(1, settled(), "zero-event settlement must still mark the attempt settled");
        assertEquals(0L, revision(), "non-verdict terminal must not allocate a revision");
        assertEquals(0, outboxCount(), "non-verdict terminal must not enqueue a verdict event");
        assertEquals(VerdictStatus.SYSTEM_ERROR, judgeStatus());
        assertNull(currentStatus(), "non-verdict terminal must not publish an effective verdict");
    }

    // ------------------------------------------------------------------
    // A-11 锁内前置校验：尝试不匹配、未登记尝试均零写入
    // ------------------------------------------------------------------
    @Test
    void a11_attemptBindingIsCheckedInsideLockWithZeroWrites() {
        VerdictSettlementResult staleAttempt = settlement.settle(
                accepted("att-from-a-previous-round", CLAIMED_VERSION).build());
        assertEquals(VerdictSettlementResult.Outcome.REJECTED_STALE_ATTEMPT, staleAttempt.getOutcome());
        assertZeroWrite();

        jdbc.update("DELETE FROM judge_verdict_state WHERE submit_id=?", SUBMIT_ID);
        VerdictSettlementResult unregistered = settlement.settle(accepted(ATTEMPT_1, CLAIMED_VERSION).build());
        assertEquals(VerdictSettlementResult.Outcome.REJECTED_STALE_ATTEMPT, unregistered.getOutcome());
        assertEquals(0, caseCount(), "test points must never be written before the binding check");
        assertEquals(0, outboxCount());
        assertEquals(VerdictStatus.PENDING, judgeStatus());
    }

    // ------------------------------------------------------------------
    // A-11a 已结算但证据不同：冲突，不覆盖已接受结果
    // ------------------------------------------------------------------
    @Test
    void a11a_settledAttemptWithDifferentEvidenceIsConflict() {
        VerdictSettlementResult first = settlement.settle(accepted(ATTEMPT_1, CLAIMED_VERSION).build());
        assertEquals(VerdictSettlementResult.Outcome.APPLIED_WITH_EVENT, first.getOutcome());
        long revisionAfterFirst = revision();
        Integer acceptedStatus = acceptedStatus();
        assertEquals(VerdictStatus.ACCEPTED, acceptedStatus);

        // 同一尝试回写，但测试点证据不同（digest 变化）
        List<VerdictCaseResult> differentCases = Arrays.asList(
                VerdictCaseResult.builder(VerdictStatus.WRONG_ANSWER).caseId(1L).time(999).memory(2048)
                        .score(0).groupNum(1).seq(0).build(),
                VerdictCaseResult.builder(VerdictStatus.ACCEPTED).caseId(2L).time(13).memory(1024)
                        .score(50).groupNum(1).seq(1).build());
        VerdictSettlementResult conflict = settlement.settle(VerdictSettlementRequest
                .builder(SUBMIT_ID, ATTEMPT_1, CLAIMED_VERSION, VerdictStatus.ACCEPTED)
                .score(100).time(13).memory(1024).judger("local")
                .cases(differentCases).source("test").build());

        assertEquals(VerdictSettlementResult.Outcome.CONFLICT, conflict.getOutcome());
        assertEquals(revisionAfterFirst, revision(), "conflict must not allocate a revision");
        assertEquals(1, outboxCount(), "conflict must not enqueue an event");
        assertEquals(VerdictStatus.ACCEPTED, judgeStatus(), "conflict must not overwrite the terminal status");
        assertEquals(VerdictStatus.ACCEPTED, acceptedStatus(), "accepted result must be preserved");
        assertEquals(2, caseCount(), "conflict must not rewrite test points");
    }

    // ------------------------------------------------------------------
    // A-11b 新尝试：先测试点后终态再置已结算；结果未变时零事件但仍完成结算
    // ------------------------------------------------------------------
    @Test
    void a11b_newAttemptSettlesWithZeroEventWhenResultUnchanged() {
        settlement.settle(accepted(ATTEMPT_1, CLAIMED_VERSION).build());
        long revisionAfterFirst = revision();

        // 模拟重判重置入口：换尝试标识、清结算标记，但保留当前有效裁决
        jdbc.update("UPDATE judge_verdict_state SET attempt_id=?, attempt_settled=0 WHERE submit_id=?",
                "att-2", SUBMIT_ID);

        VerdictSettlementResult second = settlement.settle(accepted("att-2", CLAIMED_VERSION).build());

        assertEquals(VerdictSettlementResult.Outcome.APPLIED_NO_EVENT, second.getOutcome(),
                "identical verdict on a new attempt must not emit an event");
        assertEquals(revisionAfterFirst, revision(), "zero-event settlement must not allocate a revision");
        assertEquals(1, outboxCount());
        assertEquals(1, settled(), "new attempt must be marked settled");
        assertEquals(2, caseCount(), "test points must be rewritten exactly once");
        assertEquals(VerdictStatus.ACCEPTED, judgeStatus());
    }

    // ------------------------------------------------------------------
    // 必测 1：行锁阻塞 —— judge 行被占时结算必须等待，不得读到中间态
    // ------------------------------------------------------------------
    @Test
    void mustTest_rowLockBlocksSettlementUntilHolderCommits() throws Exception {
        final long holdMillis = 800L;
        final CountDownLatch locked = new CountDownLatch(1);
        final TransactionTemplate holderTx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));

        Thread holder = new Thread(() -> holderTx.execute(status -> {
            jdbc.queryForList("SELECT * FROM judge WHERE submit_id=? FOR UPDATE", SUBMIT_ID);
            locked.countDown();
            try {
                Thread.sleep(holdMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        }));
        holder.start();
        assertTrue(locked.await(10, TimeUnit.SECONDS), "holder failed to acquire the judge row lock");

        long begin = System.currentTimeMillis();
        VerdictSettlementResult result = settlement.settle(accepted(ATTEMPT_1, CLAIMED_VERSION).build());
        long cost = System.currentTimeMillis() - begin;

        holder.join(TimeUnit.SECONDS.toMillis(20));
        assertTrue(cost >= holdMillis - 150,
                "settlement must block on the judge row lock, cost=" + cost + "ms");
        assertEquals(VerdictSettlementResult.Outcome.APPLIED_WITH_EVENT, result.getOutcome());
        assertEquals(1, outboxCount());
    }

    // ------------------------------------------------------------------
    // 必测 2：并发多入口混合（一个正常结算 + 一个迟到旧版本）只允许一次推进
    // ------------------------------------------------------------------
    @Test
    void mustTest_lateAttemptFromPreviousVersionCannotAdvance() throws Exception {
        final AtomicInteger applied = new AtomicInteger();
        final AtomicInteger rejected = new AtomicInteger();
        final List<String> trace = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        final CountDownLatch gate = new CountDownLatch(1);

        pool.submit(() -> {
            try {
                gate.await();
                VerdictSettlementResult r = settlement.settle(accepted(ATTEMPT_1, CLAIMED_VERSION).build());
                synchronized (trace) {
                    trace.add("current=" + r.getOutcome() + "/" + r.getDetail());
                }
                if (r.isApplied()) {
                    applied.incrementAndGet();
                }
            } catch (Throwable error) {
                synchronized (trace) {
                    trace.add("current threw " + error);
                }
            }
        });
        pool.submit(() -> {
            try {
                gate.await();
                VerdictSettlementResult stale = settlement.settle(accepted(ATTEMPT_1, CLAIMED_VERSION - 1).build());
                synchronized (trace) {
                    trace.add("stale=" + stale.getOutcome() + "/" + stale.getDetail());
                }
                if (stale.getOutcome() == VerdictSettlementResult.Outcome.REJECTED_STALE_VERSION) {
                    rejected.incrementAndGet();
                }
            } catch (Throwable error) {
                synchronized (trace) {
                    trace.add("stale threw " + error);
                }
            }
        });
        gate.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(60, TimeUnit.SECONDS));

        assertEquals(1, applied.get(), "only the current attempt may settle; trace=" + trace);
        assertEquals(1, rejected.get(), "a stale claim must be rejected; trace=" + trace);
        assertEquals(1L, revision());
        assertEquals(1, outboxCount());
    }

    // ------------------------------------------------------------------
    // 辅助
    // ------------------------------------------------------------------

    private VerdictSettlementRequest.Builder accepted(String attemptId, int claimedVersion) {
        List<VerdictCaseResult> cases = Arrays.asList(
                VerdictCaseResult.builder(VerdictStatus.ACCEPTED).caseId(1L).time(12).memory(1024)
                        .score(50).groupNum(1).seq(0).build(),
                VerdictCaseResult.builder(VerdictStatus.ACCEPTED).caseId(2L).time(13).memory(1024)
                        .score(50).groupNum(1).seq(1).build());
        return VerdictSettlementRequest.builder(SUBMIT_ID, attemptId, claimedVersion, VerdictStatus.ACCEPTED)
                .score(100).time(25).memory(1024).judger("local").cases(cases).source("test");
    }

    private VerdictCancelRequest cancel(String opId, long expectedRevision, String expectedAttemptId,
                                        int expectedJudgeVersion) {
        return VerdictCancelRequest.builder(SUBMIT_ID, opId)
                .expectedRevision(expectedRevision)
                .expectedAttemptId(expectedAttemptId)
                .expectedJudgeVersion(expectedJudgeVersion)
                .source("test")
                .build();
    }

    private void createTables() {
        jdbc.execute("CREATE TABLE `judge` ("
                + "  `submit_id` BIGINT NOT NULL,"
                + "  `pid` BIGINT NOT NULL,"
                + "  `display_pid` VARCHAR(64) NULL,"
                + "  `uid` VARCHAR(64) NOT NULL,"
                + "  `cid` BIGINT NOT NULL DEFAULT 0,"
                + "  `status` INT NULL,"
                + "  `score` INT NULL,"
                + "  `time` INT NULL,"
                + "  `memory` INT NULL,"
                + "  `error_message` TEXT NULL,"
                + "  `judger` VARCHAR(64) NULL,"
                + "  `version` INT NOT NULL DEFAULT 0,"
                + "  `gmt_create` DATETIME NULL,"
                + "  `gmt_modified` DATETIME NULL,"
                + "  PRIMARY KEY (`submit_id`)"
                + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");

        jdbc.execute("CREATE TABLE `judge_case` ("
                + "  `id` BIGINT NOT NULL AUTO_INCREMENT,"
                + "  `submit_id` BIGINT NOT NULL,"
                + "  `uid` VARCHAR(64) NOT NULL,"
                + "  `pid` BIGINT NOT NULL,"
                + "  `case_id` BIGINT NOT NULL,"
                + "  `status` INT NULL,"
                + "  `time` INT NULL,"
                + "  `memory` INT NULL,"
                + "  `score` INT NULL,"
                + "  `group_num` INT NULL,"
                + "  `seq` INT NULL,"
                + "  `mode` VARCHAR(32) NOT NULL DEFAULT 'default',"
                + "  `input_data` LONGTEXT NULL,"
                + "  `output_data` LONGTEXT NULL,"
                + "  `user_output` LONGTEXT NULL,"
                + "  `gmt_create` DATETIME NULL,"
                + "  `gmt_modified` DATETIME NULL,"
                + "  PRIMARY KEY (`id`),"
                + "  KEY `idx_judge_case_submit` (`submit_id`)"
                + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");

        jdbc.execute("CREATE TABLE `verdict_change_outbox` ("
                + "  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,"
                + "  `submit_id` BIGINT UNSIGNED NOT NULL,"
                + "  `verdict_revision` BIGINT UNSIGNED NOT NULL,"
                + "  `payload` JSON NOT NULL,"
                + "  `status` TINYINT NOT NULL DEFAULT 0,"
                + "  `retry_count` INT NOT NULL DEFAULT 0,"
                + "  `next_retry_at` DATETIME NULL,"
                + "  `created_at` DATETIME NOT NULL,"
                + "  `processed_at` DATETIME NULL,"
                + "  PRIMARY KEY (`id`),"
                + "  UNIQUE KEY `uk_submit_rev` (`submit_id`, `verdict_revision`),"
                + "  KEY `idx_status_retry` (`status`, `next_retry_at`)"
                + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");

        jdbc.execute("CREATE TABLE `judge_verdict_state` ("
                + "  `submit_id` BIGINT UNSIGNED NOT NULL,"
                + "  `revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,"
                + "  `attempt_id` VARCHAR(64) NULL,"
                + "  `attempt_claimed_version` INT NULL,"
                + "  `attempt_settled` TINYINT NOT NULL DEFAULT 0,"
                + "  `accepted_status` INT NULL,"
                + "  `accepted_score` INT NULL,"
                + "  `accepted_digest` CHAR(64) NULL,"
                + "  `current_status` INT NULL,"
                + "  `current_score` INT NULL,"
                + "  `current_revision` BIGINT UNSIGNED NULL,"
                + "  `current_digest` CHAR(64) NULL,"
                + "  `previous_status` INT NULL,"
                + "  `previous_score` INT NULL,"
                + "  `previous_revision` BIGINT UNSIGNED NULL,"
                + "  `baseline_state` TINYINT NOT NULL DEFAULT 0,"
                + "  `baseline_digest` CHAR(64) NULL,"
                + "  `last_cancel_op` VARCHAR(64) NULL,"
                + "  `last_cancel_revision` BIGINT UNSIGNED NULL,"
                + "  `cancel_settled_revision` BIGINT UNSIGNED NULL,"
                + "  `cancel_settled_attempt` VARCHAR(64) NULL,"
                + "  `cancel_settled_judge_version` INT NULL,"
                + "  `baseline_note` VARCHAR(255) NULL,"
                + "  `updated_at` DATETIME NOT NULL,"
                + "  PRIMARY KEY (`submit_id`),"
                + "  KEY `idx_baseline` (`baseline_state`)"
                + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
    }

    private void seedSubmission() {
        jdbc.update("INSERT INTO judge(submit_id, pid, display_pid, uid, cid, status, version, gmt_create, gmt_modified)"
                + " VALUES(?,?,?,?,?,?,?,NOW(),NOW())",
                SUBMIT_ID, 1000L, "A", "u-1", 0L, VerdictStatus.PENDING, CLAIMED_VERSION);
        jdbc.update("INSERT INTO judge_verdict_state(submit_id, revision, attempt_id, attempt_claimed_version,"
                        + " attempt_settled, baseline_state, updated_at) VALUES(?,?,?,?,?,?,NOW())",
                SUBMIT_ID, 0L, ATTEMPT_1, CLAIMED_VERSION, 0, 0);
    }

    /**
     * 模拟管理员重新入队：判题版本推进、尝试换代、回到 PENDING。
     * 重新入队本身不是语义事件，修订号不变；正因如此，不能用修订号判断“是否新一轮”。
     */
    private void requeue(String attemptId, int judgeVersion) {
        jdbc.update("UPDATE judge SET version=?, status=?, judger=NULL WHERE submit_id=?",
                judgeVersion, VerdictStatus.PENDING, SUBMIT_ID);
        jdbc.update("UPDATE judge_verdict_state SET attempt_id=?, attempt_claimed_version=?,"
                        + " attempt_settled=0 WHERE submit_id=?",
                attemptId, judgeVersion, SUBMIT_ID);
    }

    private void assertZeroWrite() {
        assertEquals(VerdictStatus.PENDING, judgeStatus(), "judge status must stay untouched");
        assertEquals(0, caseCount(), "test points must stay untouched");
        assertEquals(0L, revision(), "revision must stay untouched");
        assertEquals(0, settled(), "settlement flag must stay untouched");
        assertEquals(0, outboxCount(), "outbox must stay untouched");
        assertNull(currentStatus(), "no effective verdict may be published");
    }

    private int judgeStatus() {
        return jdbc.queryForObject("SELECT status FROM judge WHERE submit_id=?", Integer.class, SUBMIT_ID);
    }

    private int caseCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM judge_case WHERE submit_id=?", Integer.class, SUBMIT_ID);
    }

    private long revision() {
        return jdbc.queryForObject("SELECT revision FROM judge_verdict_state WHERE submit_id=?",
                Long.class, SUBMIT_ID);
    }

    private int settled() {
        return jdbc.queryForObject("SELECT attempt_settled FROM judge_verdict_state WHERE submit_id=?",
                Integer.class, SUBMIT_ID);
    }

    private Integer currentStatus() {
        return jdbc.queryForObject("SELECT current_status FROM judge_verdict_state WHERE submit_id=?",
                Integer.class, SUBMIT_ID);
    }

    private Long currentRevision() {
        return jdbc.queryForObject("SELECT current_revision FROM judge_verdict_state WHERE submit_id=?",
                Long.class, SUBMIT_ID);
    }

    private Integer acceptedStatus() {
        return jdbc.queryForObject("SELECT accepted_status FROM judge_verdict_state WHERE submit_id=?",
                Integer.class, SUBMIT_ID);
    }

    private Integer previousStatus() {
        return jdbc.queryForObject("SELECT previous_status FROM judge_verdict_state WHERE submit_id=?",
                Integer.class, SUBMIT_ID);
    }

    private Long previousRevision() {
        return jdbc.queryForObject("SELECT previous_revision FROM judge_verdict_state WHERE submit_id=?",
                Long.class, SUBMIT_ID);
    }

    private Integer baselineState() {
        return jdbc.queryForObject("SELECT baseline_state FROM judge_verdict_state WHERE submit_id=?",
                Integer.class, SUBMIT_ID);
    }

    private String lastCancelOp() {
        return jdbc.queryForObject("SELECT last_cancel_op FROM judge_verdict_state WHERE submit_id=?",
                String.class, SUBMIT_ID);
    }

    private Long lastCancelRevision() {
        return jdbc.queryForObject("SELECT last_cancel_revision FROM judge_verdict_state WHERE submit_id=?",
                Long.class, SUBMIT_ID);
    }

    private int stateRowCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM judge_verdict_state WHERE submit_id=?",
                Integer.class, SUBMIT_ID);
    }

    private Integer judgeScore() {
        return jdbc.queryForObject("SELECT score FROM judge WHERE submit_id=?", Integer.class, SUBMIT_ID);
    }

    private int outboxCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM verdict_change_outbox WHERE submit_id=?",
                Integer.class, SUBMIT_ID);
    }

    private String payload(long revision, String field) {
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT JSON_UNQUOTE(JSON_EXTRACT(payload, ?)) AS v FROM verdict_change_outbox"
                        + " WHERE submit_id=? AND verdict_revision=?",
                "$." + field, SUBMIT_ID, revision);
        return (String) row.get("v");
    }

    private static String env(String key, String fallback) {
        String value = System.getenv(key);
        return value == null || value.isEmpty() ? fallback : value;
    }
}
