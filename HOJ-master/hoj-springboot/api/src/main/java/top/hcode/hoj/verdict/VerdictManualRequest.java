package top.hcode.hoj.verdict;

/**
 * 一次人工改判请求。由管理端入口在拿到管理员的最终判定后构造。
 *
 * 入参约定：
 * - operationId 由前端为“一次人工改判操作”生成，网络失败重试必须复用同一个值；
 *   它只标识一次操作，不标识一次请求尝试，因此不能由服务端补生成；
 * - expectedRevision 为请求发起时读到的提交级 revision（judge_verdict_state.revision，
 *   无状态记录的历史提交为 0），用于拦住已看到旧修订号的过期请求；
 * - expectedJudgeVersion 为请求发起时读到的 judge.version，用于拦住重判已推进版本
 *   但修订号尚未变化的旧请求；
 * - score 为本次裁决最终保留的分数，null 表示不改写分数列。
 *
 * 三项均为必填，服务端不做任何隐式补值。
 */
public final class VerdictManualRequest {

    private final long submitId;
    private final String operationId;
    private final long expectedRevision;
    private final int expectedJudgeVersion;
    private final int status;
    private final Integer score;
    private final String judger;
    private final String source;

    private VerdictManualRequest(Builder builder) {
        this.submitId = builder.submitId;
        this.operationId = builder.operationId;
        this.expectedRevision = builder.expectedRevision;
        this.expectedJudgeVersion = builder.expectedJudgeVersion;
        this.status = builder.status;
        this.score = builder.score;
        this.judger = builder.judger;
        this.source = builder.source;
    }

    public static Builder builder(long submitId, String operationId, long expectedRevision,
                                  int expectedJudgeVersion, int status) {
        return new Builder(submitId, operationId, expectedRevision, expectedJudgeVersion, status);
    }

    public long getSubmitId() {
        return submitId;
    }

    public String getOperationId() {
        return operationId;
    }

    public long getExpectedRevision() {
        return expectedRevision;
    }

    public int getExpectedJudgeVersion() {
        return expectedJudgeVersion;
    }

    public int getStatus() {
        return status;
    }

    public Integer getScore() {
        return score;
    }

    public String getJudger() {
        return judger;
    }

    public String getSource() {
        return source;
    }

    public static final class Builder {

        private final long submitId;
        private final String operationId;
        private final long expectedRevision;
        private final int expectedJudgeVersion;
        private final int status;
        private Integer score;
        private String judger;
        private String source;

        private Builder(long submitId, String operationId, long expectedRevision,
                        int expectedJudgeVersion, int status) {
            this.submitId = submitId;
            this.operationId = operationId;
            this.expectedRevision = expectedRevision;
            this.expectedJudgeVersion = expectedJudgeVersion;
            this.status = status;
        }

        public Builder score(Integer score) {
            this.score = score;
            return this;
        }

        public Builder judger(String judger) {
            this.judger = judger;
            return this;
        }

        public Builder source(String source) {
            this.source = source;
            return this;
        }

        public VerdictManualRequest build() {
            return new VerdictManualRequest(this);
        }
    }
}
