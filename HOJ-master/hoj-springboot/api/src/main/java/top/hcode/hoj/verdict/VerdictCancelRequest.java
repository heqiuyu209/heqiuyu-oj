package top.hcode.hoj.verdict;

/**
 * 一次撤回（取消）请求。
 *
 * 校验口径（锁内执行，任一不符即拒绝且零写入零事件）：
 * 1. cancelOpId 与 judge_verdict_state.last_cancel_op 相同 → 同一操作重试，回显库内当前裁决；
 * 2. expectedRevision 必须等于提交级单调递增的 revision（不是 current_revision）；
 * 3. expectedAttemptId 必须等于已登记的 attempt_id；调用方以 {@link #NO_ATTEMPT} 声明
 *    “基线明确显示无已登记尝试”，服务端按该状态校验；
 * 4. expectedJudgeVersion 必须等于 judge.version。
 *
 * 四项（cancelOpId 与三个期望值）全部必填：缺任何一项即拒绝，
 * 不存在“为 null 就跳过该项校验”的宽松分支。
 *
 * 取消的修订号基准是提交级 revision，而不是 current_revision：
 * 历史提交可能没有已知有效裁决（current_revision 为空），用它做比较会让校验恒不成立。
 */
public final class VerdictCancelRequest {

    /** expectedAttemptId 的取值约定：调用方基线确认该提交没有已登记的判题尝试。 */
    public static final String NO_ATTEMPT = "";

    private final long submitId;
    private final String cancelOpId;
    private final Long expectedRevision;
    private final String expectedAttemptId;
    private final Integer expectedJudgeVersion;
    private final String source;

    private VerdictCancelRequest(Builder builder) {
        this.submitId = builder.submitId;
        this.cancelOpId = builder.cancelOpId;
        this.expectedRevision = builder.expectedRevision;
        this.expectedAttemptId = builder.expectedAttemptId;
        this.expectedJudgeVersion = builder.expectedJudgeVersion;
        this.source = builder.source;
    }

    public static Builder builder(long submitId, String cancelOpId) {
        return new Builder(submitId, cancelOpId);
    }

    public long getSubmitId() {
        return submitId;
    }

    public String getCancelOpId() {
        return cancelOpId;
    }

    public Long getExpectedRevision() {
        return expectedRevision;
    }

    public String getExpectedAttemptId() {
        return expectedAttemptId;
    }

    public Integer getExpectedJudgeVersion() {
        return expectedJudgeVersion;
    }

    public String getSource() {
        return source;
    }

    /** 调用方是否在声明“无已登记尝试”。 */
    public boolean declaresNoAttempt() {
        return expectedAttemptId != null && expectedAttemptId.isEmpty();
    }

    public static final class Builder {

        private final long submitId;
        private final String cancelOpId;
        private Long expectedRevision;
        private String expectedAttemptId;
        private Integer expectedJudgeVersion;
        private String source;

        private Builder(long submitId, String cancelOpId) {
            this.submitId = submitId;
            this.cancelOpId = cancelOpId;
        }

        public Builder expectedRevision(Long expectedRevision) {
            this.expectedRevision = expectedRevision;
            return this;
        }

        /** 传 {@link #NO_ATTEMPT}（空串）表示基线明确显示无已登记尝试。 */
        public Builder expectedAttemptId(String expectedAttemptId) {
            this.expectedAttemptId = expectedAttemptId;
            return this;
        }

        public Builder expectedJudgeVersion(Integer expectedJudgeVersion) {
            this.expectedJudgeVersion = expectedJudgeVersion;
            return this;
        }

        public Builder source(String source) {
            this.source = source;
            return this;
        }

        public VerdictCancelRequest build() {
            return new VerdictCancelRequest(this);
        }
    }
}
