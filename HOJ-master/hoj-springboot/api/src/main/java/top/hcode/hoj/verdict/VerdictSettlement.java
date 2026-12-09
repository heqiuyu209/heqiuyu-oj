package top.hcode.hoj.verdict;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * 裁决结算核心：DataBackup 与 JudgeServer 共用的唯一写入入口。
 *
 * 事务边界由本类自己开启（编程式事务），调用方不需要也不能再包一层事务，
 * 以保证“测试点 + 终态 + 修订号 + outbox”严格同事务：任一步失败整体回滚。
 *
 * 强制锁序（不得颠倒）：
 * 1. SELECT ... FROM judge WHERE submit_id=? FOR UPDATE
 * 2. SELECT ... FROM judge_verdict_state WHERE submit_id=? FOR UPDATE
 */
public final class VerdictSettlement {

    private static final Logger log = LoggerFactory.getLogger(VerdictSettlement.class);

    static final String CAUSE_PUBLISHED = "verdict_published";
    static final String CAUSE_CHANGED = "verdict_changed";
    static final String CAUSE_REVOKED = "verdict_revoked";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final ObjectMapper json = new ObjectMapper();
    private final boolean replaceCaseResult;

    public VerdictSettlement(JdbcTemplate jdbc, PlatformTransactionManager transactions) {
        this(jdbc, transactions, true);
    }

    /**
     * @param replaceCaseResult 写测试点前是否清空该提交的历史测试点。
     *                          重判入口沿用既有“先删后写”行为，故默认 true。
     */
    public VerdictSettlement(JdbcTemplate jdbc, PlatformTransactionManager transactions, boolean replaceCaseResult) {
        if (jdbc == null || transactions == null) {
            throw new IllegalArgumentException("jdbc and transactions are required");
        }
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
        this.replaceCaseResult = replaceCaseResult;
    }

    /** 执行一次终态结算。异常向上抛出，事务由本方法回滚。 */
    public VerdictSettlementResult settle(final VerdictSettlementRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("request is required");
        }
        if (request.getAttemptId() == null || request.getAttemptId().isEmpty()) {
            throw new IllegalArgumentException("attemptId is required for verdict settlement");
        }
        return tx(new Supplier<VerdictSettlementResult>() {
            @Override
            public VerdictSettlementResult get() {
                return doSettle(request);
            }
        });
    }

    /** 执行一次撤回（取消），不写源端派生数据。 */
    public VerdictSettlementResult revoke(final VerdictCancelRequest request) {
        return revoke(request, null);
    }

    /**
     * 执行一次撤回（取消），并在锁内回调源端写入。
     *
     * 执行顺序固定为：同一操作识别 → 四项绑定校验 → 状态记录 → 源端写入回调 → 发件箱。
     * 校验不通过时零写入零事件，也不留下新建的基线行（基线在内存中参与校验，校验通过才落库）。
     */
    public VerdictSettlementResult revoke(final VerdictCancelRequest request,
                                          final VerdictRevokeApplier applier) {
        if (request == null) {
            throw new IllegalArgumentException("request is required");
        }
        return tx(new Supplier<VerdictSettlementResult>() {
            @Override
            public VerdictSettlementResult get() {
                return doRevoke(request, applier);
            }
        });
    }

    private <T> T tx(Supplier<T> action) {
        return transaction.execute(status -> action.get());
    }

    /**
     * 执行一次人工改判。
     *
     * 与远程结算的差异（不得混用）：
     * - 不校验 attempt 身份与领题版本，人工改判不是一次判题尝试；
     * - 以 operationId 为幂等标识，回执表与裁决同事务提交，锁内先查回执；
     * - 校验的是请求发起时看到的提交级 revision 与 judge.version，过期则零写入拒绝；
     * - 不写 judge_case：人工改判沿用既有测试点，只据其计算可信摘要。
     *
     * 执行顺序固定为：查回执 → 校验 → 状态记录 → 源端写入回调 → 发件箱 → 回执。
     * 发件箱写入失败时源端派生写入已经执行，全部随同一事务回滚。
     */
    public VerdictSettlementResult settleManual(VerdictManualRequest request) {
        return settleManual(request, null);
    }

    /**
     * @param applier 源端写入回调，可为 null（无源端派生表写入口的调用方）。
     */
    public VerdictSettlementResult settleManual(final VerdictManualRequest request, final ManualVerdictApplier applier) {
        if (request == null) {
            throw new IllegalArgumentException("request is required");
        }
        if (request.getOperationId() == null || request.getOperationId().isEmpty()) {
            throw new IllegalArgumentException("operationId is required for manual verdict settlement");
        }
        return tx(new Supplier<VerdictSettlementResult>() {
            @Override
            public VerdictSettlementResult get() {
                return doSettleManual(request, applier);
            }
        });
    }

    private VerdictSettlementResult doSettleManual(VerdictManualRequest request, ManualVerdictApplier applier) {
        long submitId = request.getSubmitId();
        int status = request.getStatus();

        // 锁序：judge → judge_verdict_state → judge_manual_receipt，与远程结算保持一致
        Map<String, Object> judge = lockJudge(submitId);
        if (judge == null) {
            throw new IllegalStateException("submission " + submitId + " does not exist");
        }
        Map<String, Object> state = lockState(submitId);

        // 1) 锁内先查回执：同一 operationId 只对应一次人工改判，
        //    期间即使发生过其他改判也不影响，重复操作一律零写入零事件
        Map<String, Object> receipt = lockManualReceipt(submitId, request.getOperationId());
        if (receipt != null) {
            if (manualRequestMatches(receipt, request)) {
                long appliedRevision = longValue(receipt.get("result_revision"));
                log.info("manual verdict replayed: submit={} op={} revision={}",
                        submitId, request.getOperationId(), appliedRevision);
                return VerdictSettlementResult.of(VerdictSettlementResult.Outcome.MANUAL_REPLAYED,
                        appliedRevision, null, str(receipt.get("digest")), "manual operation already applied");
            }
            log.info("manual verdict rejected: submit={} op={} reason=operation id reused",
                    submitId, request.getOperationId());
            return VerdictSettlementResult.of(VerdictSettlementResult.Outcome.MANUAL_CONFLICT,
                    state == null ? 0L : longValue(state.get("revision")), null, null,
                    "manual operation id reused with different parameters");
        }

        // 2) 只有有效裁决才允许人工改写
        if (!VerdictStatus.isVerdict(status)) {
            return reject(VerdictSettlementResult.Outcome.MANUAL_REJECTED_STATUS, submitId,
                    "status " + VerdictStatus.name(status) + " is not an effective verdict");
        }

        // 3) 提交级修订号：拦住已看到旧修订号的过期请求
        long revision = state == null ? 0L : longValue(state.get("revision"));
        if (request.getExpectedRevision() != revision) {
            return reject(VerdictSettlementResult.Outcome.MANUAL_REJECTED_STALE_REVISION, submitId,
                    "revision mismatch: expected=" + request.getExpectedRevision() + ", current=" + revision);
        }

        // 4) judge.version：拦住重判已推进版本但修订号尚未变化的过期请求
        Integer judgeVersion = integer(judge.get("version"));
        if (judgeVersion == null || request.getExpectedJudgeVersion() != judgeVersion.intValue()) {
            return reject(VerdictSettlementResult.Outcome.MANUAL_REJECTED_STALE_VERSION, submitId,
                    "judge version mismatch: expected=" + request.getExpectedJudgeVersion()
                            + ", actual=" + judgeVersion);
        }

        // 5) 历史提交首次登记：以改判前状态为基线，修订号从 0 起步，首次语义事件才推进到 1
        List<VerdictCaseResult> existingCases = loadCases(submitId);
        if (state == null) {
            state = registerManualBaseline(submitId, judge, existingCases);
        }

        Integer currentStatus = integer(state.get("current_status"));
        Integer currentScore = integer(state.get("current_score"));
        Long currentRevision = longOf(state.get("current_revision"));
        String currentDigest = str(state.get("current_digest"));

        // 旧 error_message 与旧测试点不为新的人工裁决生成信号或失败测试点证据，
        // 摘要只取本次状态与分数，加既有可归属测试点
        String digest = VerdictDigest.of(status, request.getScore(), null, existingCases);

        boolean changed = currentStatus == null
                || !currentStatus.equals(status)
                || !Objects.equals(currentScore, request.getScore())
                || currentDigest == null
                || !currentDigest.equals(digest);

        String cause = null;
        long newRevision = revision;
        if (changed) {
            newRevision = revision + 1;
            cause = currentStatus == null ? CAUSE_PUBLISHED : CAUSE_CHANGED;
        }

        // 6) 状态记录：只推进修订号与当前/上一次有效裁决；
        //    attempt 身份与 accepted 结果属于判题尝试，不被人工改判覆盖。
        //    新操作重复同一裁决时不做任何字段写入，revision 保持原值。
        if (changed) {
            jdbc.update("UPDATE judge_verdict_state SET revision=?,"
                            + " current_status=?, current_score=?, current_revision=?, current_digest=?,"
                            + " previous_status=?, previous_score=?, previous_revision=?, updated_at=NOW()"
                            + " WHERE submit_id=?",
                    newRevision, status, request.getScore(), newRevision, digest,
                    currentStatus, currentScore, currentRevision, submitId);
        }

        // 7) 源端写入：提交终态、ac 记录与比赛记录，失败必须整体回滚
        if (applier != null) {
            applier.apply(submitId, status, request.getScore(), newRevision);
        }

        // 8) 语义事件：与裁决、修订号、源端写入同事务，失败则一起回滚
        Long outboxId = null;
        if (cause != null) {
            outboxId = enqueue(submitId, newRevision, cause, status, request.getScore(),
                    currentStatus, currentRevision, digest, request.getSource(), false, null,
                    request.getOperationId());
        }

        // 9) 操作回执：最后写入，保证失败时不留“已处理”标记
        VerdictSettlementResult.Outcome outcome = cause == null
                ? VerdictSettlementResult.Outcome.APPLIED_NO_EVENT
                : VerdictSettlementResult.Outcome.APPLIED_WITH_EVENT;
        try {
            jdbc.update("INSERT INTO judge_manual_receipt(submit_id, operation_id, status, score,"
                            + " expected_revision, expected_judge_version, result_revision,"
                            + " outcome, digest, operator, created_at)"
                            + " VALUES(?,?,?,?,?,?,?,?,?,?,NOW())",
                    submitId, request.getOperationId(), status, request.getScore(),
                    request.getExpectedRevision(), request.getExpectedJudgeVersion(), newRevision,
                    outcome.name(), digest, request.getJudger());
        } catch (DuplicateKeyException e) {
            // 并发同标识操作由唯一键兜底：后到者整体回滚，避免两次裁决都落库
            throw new IllegalStateException("duplicate manual operation " + request.getOperationId()
                    + " for submission " + submitId, e);
        }

        log.info("manual verdict settled: submit={} op={} status={} outcome={} revision={} outbox={}",
                submitId, request.getOperationId(), VerdictStatus.name(status), outcome, newRevision, outboxId);
        return VerdictSettlementResult.of(outcome, newRevision, outboxId, digest,
                cause == null ? "no semantic event" : cause);
    }

    /**
     * 历史提交首次进入修订体系：把改判前状态登记为当前有效裁决基线。
     * 能确认改判前状态是有效裁决时 baseline_state=1 并记录基线摘要；
     * 无法核验时 baseline_state=2，只留不可核验说明。
     *
     * 判定用 isVerdict 而不是 isTerminal：后者还接受 SYSTEM_ERROR、SUBMITTED_FAILED 与
     * CANCELLED，这些终态不是可信的旧裁决。
     * 不可核验的状态一律不得写进 current_*：
     * 一旦写入，它既会随本次改判被挪进 previous_*（冒充「上一有效裁决」），
     * 也会让首次确认的有效裁决因「与当前值不同」被记成 changed 而不是 published。
     */
    private Map<String, Object> registerManualBaseline(long submitId, Map<String, Object> judge,
                                                      List<VerdictCaseResult> existingCases) {
        Integer priorStatus = integer(judge.get("status"));
        Integer priorScore = integer(judge.get("score"));
        boolean confirmed = priorStatus != null && VerdictStatus.isVerdict(priorStatus.intValue());
        Integer baselineStatus = confirmed ? priorStatus : null;
        Integer baselineScore = confirmed ? priorScore : null;
        String baselineDigest = confirmed
                ? VerdictDigest.of(priorStatus, priorScore, null, existingCases)
                : null;
        jdbc.update("INSERT INTO judge_verdict_state(submit_id, revision, attempt_settled,"
                        + " current_status, current_score, current_revision, current_digest,"
                        + " baseline_state, baseline_digest, baseline_note, updated_at)"
                        + " VALUES(?,0,0,?,?,NULL,?,?,?,?,NOW())",
                submitId, baselineStatus, baselineScore, baselineDigest,
                confirmed ? 1 : 2, baselineDigest,
                confirmed
                        ? "manual baseline from verified verdict"
                        : "manual baseline unverified: judge status is not a verdict");
        return lockState(submitId);
    }

    private Map<String, Object> lockManualReceipt(long submitId, String operationId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM judge_manual_receipt WHERE submit_id=? AND operation_id=? FOR UPDATE",
                submitId, operationId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private boolean manualRequestMatches(Map<String, Object> receipt, VerdictManualRequest request) {
        return Objects.equals(integer(receipt.get("status")), Integer.valueOf(request.getStatus()))
                && Objects.equals(integer(receipt.get("score")), request.getScore())
                && longValue(receipt.get("expected_revision")) == request.getExpectedRevision()
                && Objects.equals(integer(receipt.get("expected_judge_version")),
                Integer.valueOf(request.getExpectedJudgeVersion()));
    }

    /** 读取既有测试点作为可信证据；状态缺失的测试点无法归属裁决，不参与摘要。 */
    private List<VerdictCaseResult> loadCases(long submitId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT case_id, status, time, memory, score, group_num, seq, mode FROM judge_case"
                        + " WHERE submit_id=? ORDER BY seq ASC, case_id ASC", submitId);
        List<VerdictCaseResult> cases = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Integer caseStatus = integer(row.get("status"));
            if (caseStatus == null) {
                continue;
            }
            cases.add(VerdictCaseResult.builder(caseStatus.intValue())
                    .caseId(longOf(row.get("case_id")))
                    .time(integer(row.get("time")))
                    .memory(integer(row.get("memory")))
                    .score(integer(row.get("score")))
                    .groupNum(integer(row.get("group_num")))
                    .seq(integer(row.get("seq")))
                    .mode(str(row.get("mode")))
                    .build());
        }
        return cases;
    }

    private VerdictSettlementResult doSettle(VerdictSettlementRequest request) {
        long submitId = request.getSubmitId();
        int status = request.getStatus();

        Map<String, Object> judge = lockJudge(submitId);
        if (judge == null) {
            throw new IllegalStateException("submission " + submitId + " does not exist");
        }
        Map<String, Object> state = lockState(submitId);

        // 前置校验 1：尝试身份（旧任务不得覆盖新尝试，未登记尝试一律拒绝）
        if (state == null) {
            return reject(VerdictSettlementResult.Outcome.REJECTED_STALE_ATTEMPT, submitId, "attempt not registered");
        }
        if (!Objects.equals(request.getAttemptId(), str(state.get("attempt_id")))) {
            return reject(VerdictSettlementResult.Outcome.REJECTED_STALE_ATTEMPT, submitId,
                    "attempt mismatch: registered=" + str(state.get("attempt_id")) + ", incoming=" + request.getAttemptId());
        }

        // 前置校验 2：领题版本（迟到任务不得结算）
        // 两道都要过：
        //   a) 任务自身领题时看到的版本（request.attemptClaimedVersion）必须等于当前 judge.version，否则是迟到任务；
        //   b) 状态表登记的本轮领题版本也必须等于 judge.version，否则说明本轮已被重置推进。
        Integer claimedVersion = integer(state.get("attempt_claimed_version"));
        Integer judgeVersion = integer(judge.get("version"));
        if (judgeVersion == null
                || request.getAttemptClaimedVersion() != judgeVersion.intValue()
                || !Objects.equals(claimedVersion, judgeVersion)) {
            return reject(VerdictSettlementResult.Outcome.REJECTED_STALE_VERSION, submitId,
                    "version mismatch: taskClaimed=" + request.getAttemptClaimedVersion()
                            + ", registered=" + claimedVersion + ", judge=" + judgeVersion);
        }

        // 过渡态不进入结算核心
        if (VerdictStatus.isTransitional(status) || !VerdictStatus.isTerminal(status)) {
            return reject(VerdictSettlementResult.Outcome.IGNORED_TRANSITIONAL, submitId,
                    "status " + VerdictStatus.name(status) + " is not a terminal status");
        }

        String digest = VerdictDigest.of(status, request.getScore(), request.getErrorMessage(), request.getCases());
        long revision = longValue(state.get("revision"));

        // 已结算：同结果重放，异结果冲突，均零写入
        if (integer(state.get("attempt_settled")) != null && integer(state.get("attempt_settled")) == 1) {
            Integer acceptedStatus = integer(state.get("accepted_status"));
            Integer acceptedScore = integer(state.get("accepted_score"));
            String acceptedDigest = str(state.get("accepted_digest"));
            if (acceptedStatus != null && acceptedStatus == status
                    && Objects.equals(acceptedScore, request.getScore())
                    && digest.equals(acceptedDigest)) {
                return VerdictSettlementResult.of(VerdictSettlementResult.Outcome.REPLAYED, revision, null, digest,
                        "attempt already settled with identical result");
            }
            return VerdictSettlementResult.of(VerdictSettlementResult.Outcome.CONFLICT, revision, null, digest,
                    "attempt already settled with a different result; accepted result is preserved");
        }

        // 1) 测试点先落库（与既有入口顺序一致）
        if (request.getCases() != null) {
            writeCases(judge, request);
        }

        // 2) 终态
        updateTerminal(judge, request);

        // 3) 事件判定 + 状态记录（同一事务内）
        Integer currentStatus = integer(state.get("current_status"));
        Integer currentScore = integer(state.get("current_score"));
        Long currentRevision = longOf(state.get("current_revision"));
        String currentDigest = str(state.get("current_digest"));

        boolean verdict = VerdictStatus.isVerdict(status);
        String cause = null;
        long newRevision = revision;
        if (verdict) {
            boolean changed = currentStatus == null
                    || !currentStatus.equals(status)
                    || !Objects.equals(currentScore, request.getScore())
                    || currentDigest == null
                    || !currentDigest.equals(digest);
            if (changed) {
                newRevision = revision + 1;
                cause = currentStatus == null ? CAUSE_PUBLISHED : CAUSE_CHANGED;
            }
        } else if (request.isRevokePrevious() && currentStatus != null) {
            newRevision = revision + 1;
            cause = CAUSE_REVOKED;
        }

        Integer nextCurrentStatus = currentStatus;
        Integer nextCurrentScore = currentScore;
        Long nextCurrentRevision = currentRevision;
        String nextCurrentDigest = currentDigest;
        Integer previousStatus = integer(state.get("previous_status"));
        Integer previousScore = integer(state.get("previous_score"));
        Long previousRevision = longOf(state.get("previous_revision"));

        if (cause != null) {
            previousStatus = currentStatus;
            previousScore = currentScore;
            previousRevision = currentRevision;
            if (CAUSE_REVOKED.equals(cause)) {
                nextCurrentStatus = null;
                nextCurrentScore = null;
                nextCurrentRevision = null;
                nextCurrentDigest = null;
            } else {
                nextCurrentStatus = status;
                nextCurrentScore = request.getScore();
                nextCurrentRevision = newRevision;
                nextCurrentDigest = digest;
            }
        }

        jdbc.update("UPDATE judge_verdict_state SET revision=?, attempt_settled=1,"
                        + " accepted_status=?, accepted_score=?, accepted_digest=?,"
                        + " current_status=?, current_score=?, current_revision=?, current_digest=?,"
                        + " previous_status=?, previous_score=?, previous_revision=?,"
                        + " last_cancel_revision=?, updated_at=NOW() WHERE submit_id=?",
                newRevision, status, request.getScore(), digest,
                nextCurrentStatus, nextCurrentScore, nextCurrentRevision, nextCurrentDigest,
                previousStatus, previousScore, previousRevision,
                CAUSE_REVOKED.equals(cause) ? currentRevision : longOf(state.get("last_cancel_revision")),
                submitId);

        // 4) 语义事件（失败则整体回滚，不留半截结算）
        Long outboxId = null;
        if (cause != null) {
            outboxId = enqueue(request.getSubmitId(), newRevision, cause, status, request.getScore(),
                    currentStatus, currentRevision, digest, request.getSource(), request.isRevokePrevious(), null);
        }

        VerdictSettlementResult.Outcome outcome = cause == null
                ? VerdictSettlementResult.Outcome.APPLIED_NO_EVENT
                : (CAUSE_REVOKED.equals(cause) ? VerdictSettlementResult.Outcome.REVOKED
                : VerdictSettlementResult.Outcome.APPLIED_WITH_EVENT);
        log.info("verdict settled: submit={} status={} attempt={} outcome={} revision={} outbox={}",
                submitId, VerdictStatus.name(status), request.getAttemptId(), outcome, newRevision, outboxId);
        return VerdictSettlementResult.of(outcome, newRevision, outboxId, digest,
                cause == null ? "no semantic event" : cause);
    }

    private VerdictSettlementResult doRevoke(VerdictCancelRequest request, VerdictRevokeApplier applier) {
        long submitId = request.getSubmitId();
        // 锁序固定：先锁 judge，再锁 judge_verdict_state
        Map<String, Object> judge = lockJudge(submitId);
        if (judge == null) {
            throw new IllegalStateException("submission " + submitId + " does not exist");
        }
        Map<String, Object> state = lockState(submitId);
        String cancelOpId = request.getCancelOpId();

        // 1) 同一操作重试：只认 last_cancel_op，不看 current_status
        //    （取消成功后 current_status 必然为空，用状态去重会把重试误判成“无可撤回”）
        if (state != null && cancelOpId != null && cancelOpId.equals(str(state.get("last_cancel_op")))) {
            return VerdictSettlementResult.of(VerdictSettlementResult.Outcome.CANCEL_REPLAYED,
                    longValue(state.get("revision")), null, str(state.get("current_digest")),
                    "cancel operation already applied");
        }

        // 2) 四项绑定缺一不可：漏传参数不得跳过比较
        if (cancelOpId == null || cancelOpId.isEmpty()) {
            return rejectCancel(submitId, state, "cancel operation id is required");
        }
        if (request.getExpectedRevision() == null) {
            return rejectCancel(submitId, state, "expected revision is required");
        }
        if (request.getExpectedAttemptId() == null) {
            return rejectCancel(submitId, state, "expected attempt is required");
        }
        if (request.getExpectedJudgeVersion() == null) {
            return rejectCancel(submitId, state, "expected judge version is required");
        }

        // 3) 历史提交缺 B8 行：先按取消前的裁决构造基线参与校验，
        //    校验通过才落库，被拒请求不得留下新建的基线行
        boolean baselinePending = false;
        if (state == null) {
            state = buildCancelBaseline(submitId, judge);
            baselinePending = true;
        }

        // 4) 提交级修订号：基准是本次取消之前刚看到的 revision，不是 current_revision
        long revision = longValue(state.get("revision"));
        if (request.getExpectedRevision().longValue() != revision) {
            return rejectCancel(submitId, state, "revision mismatch: expected=" + request.getExpectedRevision()
                    + ", registered=" + revision);
        }

        // 5) 尝试标识：声明“无已登记尝试”时，服务端必须确实无登记尝试
        String registeredAttempt = str(state.get("attempt_id"));
        boolean registeredAbsent = registeredAttempt == null || registeredAttempt.isEmpty();
        boolean expectedAbsent = request.declaresNoAttempt();
        if (registeredAbsent != expectedAbsent
                || (!registeredAbsent && !request.getExpectedAttemptId().equals(registeredAttempt))) {
            return rejectCancel(submitId, state, "attempt mismatch: expected="
                    + (expectedAbsent ? "<none>" : request.getExpectedAttemptId())
                    + ", registered=" + (registeredAbsent ? "<none>" : registeredAttempt));
        }

        // 6) 领题版本
        Integer judgeVersion = integer(judge.get("version"));
        if (!Objects.equals(request.getExpectedJudgeVersion(), judgeVersion)) {
            return rejectCancel(submitId, state, "judge version mismatch: expected="
                    + request.getExpectedJudgeVersion() + ", actual=" + judgeVersion);
        }

        // 6.1) 本轮已经成功取消：三项绑定都有效，但提交级修订号仍然停在上次取消推进到的那个值，
        //      且这一轮判题轮次没有重新入队（judge.version 未变）。
        //      D7：撤回一次只产生一次语义事件，重复撤回不得再推进修订号、不得再发撤回事件，
        //      也不得重复写派生表。只认服务端自己落下的取消结案标记：
        //      历史 Cancelled 状态、current_status 为空两者单独都不足以判定重复。
        Long cancelSettledRevision = longOf(state.get("cancel_settled_revision"));
        if (cancelSettledRevision != null
                && cancelSettledRevision.longValue() == revision
                && Objects.equals(integer(state.get("cancel_settled_judge_version")), judgeVersion)
                && sameAttempt(str(state.get("cancel_settled_attempt")), registeredAttempt)) {
            log.info("cancel skipped: submit={} op={} already cancelled at revision={} judgeVersion={}",
                    submitId, cancelOpId, revision, judgeVersion);
            return VerdictSettlementResult.of(VerdictSettlementResult.Outcome.CANCEL_ALREADY_SETTLED,
                    revision, null, str(state.get("current_digest")),
                    "this round is already cancelled; no new semantic event");
        }

        if (baselinePending) {
            persistCancelBaseline(submitId, state);
            state = lockState(submitId);
            if (state == null) {
                throw new IllegalStateException("cancel baseline not registered for submission " + submitId);
            }
        }

        // 7) 校验通过：无论是否存在已知有效裁决，都推进一次修订号并发出一条撤回事件。
        //    历史提交可能从未有过有效裁决，此时被撤回的旧修订号留空。
        Integer currentStatus = integer(state.get("current_status"));
        Integer currentScore = integer(state.get("current_score"));
        Long currentRevision = longOf(state.get("current_revision"));
        String currentDigest = str(state.get("current_digest"));
        long newRevision = revision + 1;

        //    cancel_settled_* 记录本次取消落在哪一轮：修订号 + 判题轮次版本 + 尝试标识。
        //    后续不同操作标识的取消请求据此认定“本轮已取消”，不再产生第二条撤回事件。
        if (currentStatus == null) {
            jdbc.update("UPDATE judge_verdict_state SET revision=?,"
                            + " current_status=NULL, current_score=NULL, current_revision=NULL, current_digest=NULL,"
                            + " last_cancel_op=?, last_cancel_revision=?,"
                            + " cancel_settled_revision=?, cancel_settled_attempt=?, cancel_settled_judge_version=?,"
                            + " updated_at=NOW() WHERE submit_id=?",
                    newRevision, cancelOpId, currentRevision,
                    newRevision, registeredAttempt, judgeVersion, submitId);
        } else {
            // accepted_* 属于已接受的判题结果，取消不覆盖；attempt 身份同样保留
            jdbc.update("UPDATE judge_verdict_state SET revision=?,"
                            + " previous_status=?, previous_score=?, previous_revision=?,"
                            + " current_status=NULL, current_score=NULL, current_revision=NULL, current_digest=NULL,"
                            + " last_cancel_op=?, last_cancel_revision=?,"
                            + " cancel_settled_revision=?, cancel_settled_attempt=?, cancel_settled_judge_version=?,"
                            + " updated_at=NOW() WHERE submit_id=?",
                    newRevision, currentStatus, currentScore, currentRevision,
                    cancelOpId, currentRevision,
                    newRevision, registeredAttempt, judgeVersion, submitId);
        }

        // 8) 源端写入：提交终态、ac 记录与比赛记录，失败必须整体回滚
        if (applier != null) {
            applier.apply(submitId, newRevision);
        }

        // 9) 语义事件：与修订号、源端写入同事务，失败则一起回滚
        Long outboxId = enqueue(submitId, newRevision, CAUSE_REVOKED, null, null,
                currentStatus, currentRevision, currentDigest, request.getSource(), true, cancelOpId);

        log.info("verdict revoked: submit={} op={} fromRevision={} revision={} revokedStatus={} outbox={}",
                submitId, cancelOpId, currentRevision, newRevision,
                currentStatus == null ? "<none>" : VerdictStatus.name(currentStatus), outboxId);
        return VerdictSettlementResult.of(VerdictSettlementResult.Outcome.REVOKED, newRevision, outboxId,
                currentDigest, currentStatus == null
                        ? "revoked without a known effective verdict"
                        : "revoked previous status " + VerdictStatus.name(currentStatus));
    }

    private VerdictSettlementResult rejectCancel(long submitId, Map<String, Object> state, String detail) {
        log.info("cancel rejected: submit={} revision={} detail={}", submitId,
                state == null ? null : state.get("revision"), detail);
        return VerdictSettlementResult.of(VerdictSettlementResult.Outcome.CANCEL_REJECTED,
                state == null ? 0L : longValue(state.get("revision")), null,
                state == null ? null : str(state.get("current_digest")), detail);
    }

    /**
     * 历史提交首次进入取消流程时，用取消前的裁决构造基线（尚未落库）。
     * 判定与人工改判一致用 isVerdict：SYSTEM_ERROR、SUBMITTED_FAILED、CANCELLED 与过渡态
     * 都不是可信的旧裁决，只留不可核验说明，不写 current_*。
     */
    private Map<String, Object> buildCancelBaseline(long submitId, Map<String, Object> judge) {
        Integer priorStatus = integer(judge.get("status"));
        Integer priorScore = integer(judge.get("score"));
        boolean confirmed = priorStatus != null && VerdictStatus.isVerdict(priorStatus.intValue());
        String baselineDigest = confirmed
                ? VerdictDigest.of(priorStatus, priorScore, null, loadCases(submitId))
                : null;
        Map<String, Object> baseline = new LinkedHashMap<>();
        baseline.put("revision", 0L);
        baseline.put("attempt_id", null);
        baseline.put("current_status", confirmed ? priorStatus : null);
        baseline.put("current_score", confirmed ? priorScore : null);
        baseline.put("current_revision", null);
        baseline.put("current_digest", baselineDigest);
        baseline.put("baseline_state", confirmed ? 1 : 2);
        baseline.put("baseline_digest", baselineDigest);
        baseline.put("baseline_note", confirmed
                ? "cancel baseline from verified verdict"
                : "cancel baseline unverified: judge status is not a verdict");
        return baseline;
    }

    private void persistCancelBaseline(long submitId, Map<String, Object> baseline) {
        jdbc.update("INSERT INTO judge_verdict_state(submit_id, revision, attempt_settled,"
                        + " current_status, current_score, current_revision, current_digest,"
                        + " baseline_state, baseline_digest, baseline_note, updated_at)"
                        + " VALUES(?,0,0,?,?,NULL,?,?,?,?,NOW())",
                submitId, baseline.get("current_status"), baseline.get("current_score"),
                baseline.get("current_digest"), baseline.get("baseline_state"),
                baseline.get("baseline_digest"), baseline.get("baseline_note"));
    }

    private void writeCases(Map<String, Object> judge, VerdictSettlementRequest request) {
        long submitId = request.getSubmitId();
        if (replaceCaseResult) {
            jdbc.update("DELETE FROM judge_case WHERE submit_id=?", submitId);
        }
        if (request.getCases().isEmpty()) {
            return;
        }
        String uid = str(judge.get("uid"));
        Object pid = judge.get("pid");
        for (VerdictCaseResult item : request.getCases()) {
            jdbc.update("INSERT INTO judge_case(submit_id, uid, pid, case_id, status, time, memory, score,"
                            + " group_num, seq, mode, gmt_create, gmt_modified)"
                            + " VALUES(?,?,?,?,?,?,?,?,?,?,?,NOW(),NOW())",
                    submitId, uid, pid, item.getCaseId(), item.getStatus(), item.getTime(), item.getMemory(),
                    item.getScore(), item.getGroupNum(), item.getSeq(),
                    item.getMode() == null ? "default" : item.getMode());
        }
    }

    private void updateTerminal(Map<String, Object> judge, VerdictSettlementRequest request) {
        StringBuilder sql = new StringBuilder("UPDATE judge SET status=?, gmt_modified=NOW()");
        List<Object> args = new ArrayList<>();
        args.add(request.getStatus());
        if (request.getScore() != null) {
            sql.append(", score=?");
            args.add(request.getScore());
        }
        if (request.getTime() != null) {
            sql.append(", time=?");
            args.add(request.getTime());
        }
        if (request.getMemory() != null) {
            sql.append(", memory=?");
            args.add(request.getMemory());
        }
        if (request.getErrorMessage() != null) {
            sql.append(", error_message=?");
            args.add(request.getErrorMessage());
        }
        if (request.getJudger() != null) {
            sql.append(", judger=?");
            args.add(request.getJudger());
        }
        sql.append(" WHERE submit_id=?");
        args.add(request.getSubmitId());
        int affected = jdbc.update(sql.toString(), args.toArray());
        if (affected != 1) {
            throw new IllegalStateException("terminal update touched " + affected + " rows for submission "
                    + request.getSubmitId());
        }
    }

    private Long enqueue(long submitId, long revision, String cause, Integer status, Integer score,
                         Integer previousStatus, Long previousRevision, String digest,
                         String source, boolean revokePrevious, String cancelOpId) {
        return enqueue(submitId, revision, cause, status, score, previousStatus, previousRevision, digest,
                source, revokePrevious, cancelOpId, null);
    }

    private Long enqueue(long submitId, long revision, String cause, Integer status, Integer score,
                         Integer previousStatus, Long previousRevision, String digest,
                         String source, boolean revokePrevious, String cancelOpId, String manualOpId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("submitId", submitId);
        payload.put("verdictRevision", revision);
        payload.put("cause", cause);
        payload.put("status", status);
        payload.put("score", score);
        payload.put("previousStatus", previousStatus);
        payload.put("previousRevision", previousRevision);
        payload.put("digest", digest);
        payload.put("source", source);
        payload.put("revokePrevious", revokePrevious);
        if (cancelOpId != null) {
            payload.put("cancelOpId", cancelOpId);
        }
        if (manualOpId != null) {
            payload.put("manualOperationId", manualOpId);
        }
        String body;
        try {
            body = json.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("outbox payload is not serializable", e);
        }
        try {
            jdbc.update("INSERT INTO verdict_change_outbox(submit_id, verdict_revision, payload, status, retry_count, created_at)"
                    + " VALUES(?,?,?,0,0,NOW())", submitId, revision, body);
        } catch (DuplicateKeyException e) {
            // uk_submit_rev 命中说明同一修订号被重复入队，必须整体回滚而不是吞掉
            throw new IllegalStateException("duplicate outbox revision " + revision + " for submission " + submitId, e);
        }
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private VerdictSettlementResult reject(VerdictSettlementResult.Outcome outcome, long submitId, String detail) {
        log.info("verdict settlement rejected: submit={} outcome={} detail={}", submitId, outcome, detail);
        return VerdictSettlementResult.of(outcome, 0L, null, null, detail);
    }

    private Map<String, Object> lockJudge(long submitId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM judge WHERE submit_id=? FOR UPDATE", submitId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private Map<String, Object> lockState(long submitId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM judge_verdict_state WHERE submit_id=? FOR UPDATE", submitId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private static String str(Object value) {
        return value == null ? null : value.toString();
    }

    private static Integer integer(Object value) {
        return value == null ? null : ((Number) value).intValue();
    }

    private static Long longOf(Object value) {
        return value == null ? null : ((Number) value).longValue();
    }

    private static long longValue(Object value) {
        Long parsed = longOf(value);
        return parsed == null ? 0L : parsed;
    }

    /** 尝试标识等价比较：未登记尝试以空串参与比较，null 与空串视为同一身份。 */
    private static boolean sameAttempt(String left, String right) {
        String normalizedLeft = left == null ? "" : left;
        String normalizedRight = right == null ? "" : right;
        return normalizedLeft.equals(normalizedRight);
    }
}
