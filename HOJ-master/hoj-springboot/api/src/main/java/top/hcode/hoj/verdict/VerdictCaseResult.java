package top.hcode.hoj.verdict;

/**
 * 单个测试点的裁决证据快照，用于写入 judge_case 与参与可信信号摘要计算。
 * 不可变；seq 为稳定排序键，signal 为判题侧可选信号指纹，不落库。
 */
public final class VerdictCaseResult {

    private final Long caseId;
    private final int status;
    private final Integer time;
    private final Integer memory;
    private final Integer score;
    private final Integer groupNum;
    private final Integer seq;
    private final String mode;
    private final String signal;

    private VerdictCaseResult(Builder builder) {
        this.caseId = builder.caseId;
        this.status = builder.status;
        this.time = builder.time;
        this.memory = builder.memory;
        this.score = builder.score;
        this.groupNum = builder.groupNum;
        this.seq = builder.seq;
        this.mode = builder.mode;
        this.signal = builder.signal;
    }

    public static Builder builder(int status) {
        return new Builder(status);
    }

    public Long getCaseId() {
        return caseId;
    }

    public int getStatus() {
        return status;
    }

    public Integer getTime() {
        return time;
    }

    public Integer getMemory() {
        return memory;
    }

    public Integer getScore() {
        return score;
    }

    public Integer getGroupNum() {
        return groupNum;
    }

    public Integer getSeq() {
        return seq;
    }

    public String getMode() {
        return mode;
    }

    public String getSignal() {
        return signal;
    }

    public static final class Builder {

        private final int status;
        private Long caseId;
        private Integer time;
        private Integer memory;
        private Integer score;
        private Integer groupNum;
        private Integer seq;
        private String mode;
        private String signal;

        private Builder(int status) {
            this.status = status;
        }

        public Builder caseId(Long caseId) {
            this.caseId = caseId;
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

        public Builder score(Integer score) {
            this.score = score;
            return this;
        }

        public Builder groupNum(Integer groupNum) {
            this.groupNum = groupNum;
            return this;
        }

        public Builder seq(Integer seq) {
            this.seq = seq;
            return this;
        }

        public Builder mode(String mode) {
            this.mode = mode;
            return this;
        }

        public Builder signal(String signal) {
            this.signal = signal;
            return this;
        }

        public VerdictCaseResult build() {
            return new VerdictCaseResult(this);
        }
    }
}
