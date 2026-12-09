package top.hcode.hoj.verdict;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 一次结算请求。由各源端入口在拿到终态结果后构造，交给 {@link VerdictSettlement} 执行。
 *
 * 入参约定：
 * - attemptId / attemptClaimedVersion 为入口领题时登记的尝试身份，用于锁内前置校验；
 * - Integer 字段为 null 表示“不改写 judge 上该列”，不是写成 NULL；
 * - cases 为 null 表示本次不写测试点（如取消、人工改判），空列表表示清空旧测试点后不写；
 * - revokePrevious=true 表示源端明确撤回上一条有效裁决（A-E 类默认 false，不隐式撤回）。
 */
public final class VerdictSettlementRequest {

    private final long submitId;
    private final String attemptId;
    private final int attemptClaimedVersion;
    private final int status;
    private final Integer score;
    private final Integer time;
    private final Integer memory;
    private final String judger;
    private final String errorMessage;
    private final List<VerdictCaseResult> cases;
    private final boolean revokePrevious;
    private final String source;

    private VerdictSettlementRequest(Builder builder) {
        this.submitId = builder.submitId;
        this.attemptId = builder.attemptId;
        this.attemptClaimedVersion = builder.attemptClaimedVersion;
        this.status = builder.status;
        this.score = builder.score;
        this.time = builder.time;
        this.memory = builder.memory;
        this.judger = builder.judger;
        this.errorMessage = builder.errorMessage;
        this.cases = builder.cases == null ? null : Collections.unmodifiableList(new ArrayList<>(builder.cases));
        this.revokePrevious = builder.revokePrevious;
        this.source = builder.source;
    }

    public static Builder builder(long submitId, String attemptId, int attemptClaimedVersion, int status) {
        return new Builder(submitId, attemptId, attemptClaimedVersion, status);
    }

    public long getSubmitId() {
        return submitId;
    }

    public String getAttemptId() {
        return attemptId;
    }

    public int getAttemptClaimedVersion() {
        return attemptClaimedVersion;
    }

    public int getStatus() {
        return status;
    }

    public Integer getScore() {
        return score;
    }

    public Integer getTime() {
        return time;
    }

    public Integer getMemory() {
        return memory;
    }

    public String getJudger() {
        return judger;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public List<VerdictCaseResult> getCases() {
        return cases;
    }

    public boolean isRevokePrevious() {
        return revokePrevious;
    }

    public String getSource() {
        return source;
    }

    public static final class Builder {

        private final long submitId;
        private final String attemptId;
        private final int attemptClaimedVersion;
        private final int status;
        private Integer score;
        private Integer time;
        private Integer memory;
        private String judger;
        private String errorMessage;
        private List<VerdictCaseResult> cases;
        private boolean revokePrevious;
        private String source;

        private Builder(long submitId, String attemptId, int attemptClaimedVersion, int status) {
            this.submitId = submitId;
            this.attemptId = attemptId;
            this.attemptClaimedVersion = attemptClaimedVersion;
            this.status = status;
        }

        public Builder score(Integer score) {
            this.score = score;
            return this;
        }

        public Builder time(Integer time) {
            this.time = time;
            return this;
        }

        public Builder memory(Integer memory) {
            this.memory = memory;
            return this;
        }

        public Builder judger(String judger) {
            this.judger = judger;
            return this;
        }

        public Builder errorMessage(String errorMessage) {
            this.errorMessage = errorMessage;
            return this;
        }

        public Builder cases(List<VerdictCaseResult> cases) {
            this.cases = cases;
            return this;
        }

        public Builder revokePrevious(boolean revokePrevious) {
            this.revokePrevious = revokePrevious;
            return this;
        }

        public Builder source(String source) {
            this.source = source;
            return this;
        }

        public VerdictSettlementRequest build() {
            return new VerdictSettlementRequest(this);
        }
    }
}
