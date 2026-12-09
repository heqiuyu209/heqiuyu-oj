package top.hcode.hoj.verdict;

/**
 * 结算结果。Outcome 是唯一可观测的判定出口，调用方据此决定是否重试或上报，
 * 不得依赖异常类型区分业务结果。
 */
public final class VerdictSettlementResult {

    public enum Outcome {
        /** 正常结算并产生语义事件（修订号 +1、outbox 一行）。 */
        APPLIED_WITH_EVENT,
        /** 正常结算但零事件（结果与当前有效裁决一致，或非裁决终态）。 */
        APPLIED_NO_EVENT,
        /** 同一尝试重放：已接受结果完全一致，零写入。 */
        REPLAYED,
        /** 同一尝试但结果不一致：拒绝覆盖，零写入。 */
        CONFLICT,
        /** 尝试标识不匹配（旧任务/未登记尝试）：零写入。 */
        REJECTED_STALE_ATTEMPT,
        /** 领题版本落后于 judge.version：零写入。 */
        REJECTED_STALE_VERSION,
        /** 过渡态：不进入结算，零写入。 */
        IGNORED_TRANSITIONAL,
        /** 源端明确撤回，已发布撤回事件。 */
        REVOKED,
        /** 取消请求重复（同一操作标识）：零写入。 */
        CANCEL_REPLAYED,
        /** 本轮已成功取消后，另一个操作标识再次请求取消：已处理，零写入零事件（D7 只允许一次撤回）。 */
        CANCEL_ALREADY_SETTLED,
        /** 取消请求校验失败（修订号/尝试/版本任一不符）：零写入。 */
        CANCEL_REJECTED,
        /** 无当前有效裁决可撤回：零写入。 */
        CANCEL_NOTHING_TO_REVOKE,
        /** 人工改判重复提交（同一 operationId 且请求参数一致）：已处理，零写入零事件。 */
        MANUAL_REPLAYED,
        /** 人工改判 operationId 被不同参数复用：拒绝，零写入。 */
        MANUAL_CONFLICT,
        /** 人工改判请求的 expectedRevision 落后：拒绝，零写入。 */
        MANUAL_REJECTED_STALE_REVISION,
        /** 人工改判请求的 expectedJudgeVersion 落后：拒绝，零写入。 */
        MANUAL_REJECTED_STALE_VERSION,
        /** 人工改判目标状态不是有效裁决：拒绝，零写入。 */
        MANUAL_REJECTED_STATUS
    }

    private final Outcome outcome;
    private final long revision;
    private final Long outboxId;
    private final String digest;
    private final String detail;

    private VerdictSettlementResult(Outcome outcome, long revision, Long outboxId, String digest, String detail) {
        this.outcome = outcome;
        this.revision = revision;
        this.outboxId = outboxId;
        this.digest = digest;
        this.detail = detail;
    }

    public static VerdictSettlementResult of(Outcome outcome, long revision, Long outboxId, String digest, String detail) {
        return new VerdictSettlementResult(outcome, revision, outboxId, digest, detail);
    }

    public Outcome getOutcome() {
        return outcome;
    }

    public long getRevision() {
        return revision;
    }

    public Long getOutboxId() {
        return outboxId;
    }

    public String getDigest() {
        return digest;
    }

    public String getDetail() {
        return detail;
    }

    /** 是否产生了写操作（含事件）。 */
    public boolean isApplied() {
        return outcome == Outcome.APPLIED_WITH_EVENT || outcome == Outcome.APPLIED_NO_EVENT || outcome == Outcome.REVOKED;
    }

    /** 人工改判是否已通过校验并完成结算，源端可以继续写入。 */
    public boolean isManualApplied() {
        return outcome == Outcome.APPLIED_WITH_EVENT || outcome == Outcome.APPLIED_NO_EVENT;
    }

    /** 人工改判是否为重复操作（同一标识同一请求，已处理）。 */
    public boolean isManualReplayed() {
        return outcome == Outcome.MANUAL_REPLAYED;
    }

    /** 人工改判是否为新操作且语义结果未变（结算完成但零事件）。 */
    public boolean isManualNoEvent() {
        return outcome == Outcome.APPLIED_NO_EVENT;
    }

    /** 取消是否为重复操作（同一操作标识，或本轮已取消后的又一次取消请求）：已处理，零写入。 */
    public boolean isCancelReplayed() {
        return outcome == Outcome.CANCEL_REPLAYED || outcome == Outcome.CANCEL_ALREADY_SETTLED;
    }

    /** 取消是否已通过校验并完成撤回（源端写入与事件同事务提交）。 */
    public boolean isCancelApplied() {
        return outcome == Outcome.REVOKED;
    }

    @Override
    public String toString() {
        return "VerdictSettlementResult{outcome=" + outcome + ", revision=" + revision
                + ", outboxId=" + outboxId + ", digest=" + digest + ", detail=" + detail + '}';
    }
}
