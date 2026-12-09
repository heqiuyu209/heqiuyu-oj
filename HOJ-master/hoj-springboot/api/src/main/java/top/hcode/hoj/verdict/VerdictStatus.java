package top.hcode.hoj.verdict;

/**
 * 结算状态分类。与 Constants.Judge 的状态码保持一致，但不依赖任何一端模块，
 * 便于业务后端（DataBackup）与判题端（JudgeServer）共用同一份判定口径。
 */
public final class VerdictStatus {

    public static final int CANCELLED = -4;
    public static final int PRESENTATION_ERROR = -3;
    public static final int COMPILE_ERROR = -2;
    public static final int WRONG_ANSWER = -1;
    public static final int ACCEPTED = 0;
    public static final int TIME_LIMIT_EXCEEDED = 1;
    public static final int MEMORY_LIMIT_EXCEEDED = 2;
    public static final int RUNTIME_ERROR = 3;
    public static final int SYSTEM_ERROR = 4;
    public static final int PENDING = 5;
    public static final int COMPILING = 6;
    public static final int JUDGING = 7;
    public static final int PARTIAL_ACCEPTED = 8;
    public static final int SUBMITTING = 9;
    public static final int SUBMITTED_FAILED = 10;
    public static final int NULL_STATUS = 15;

    private VerdictStatus() {
    }

    /** 有效裁决：唯一会触发语义事件（裁决发布/变更）的状态集合。 */
    public static boolean isVerdict(int status) {
        return status == PRESENTATION_ERROR
                || status == COMPILE_ERROR
                || status == WRONG_ANSWER
                || status == ACCEPTED
                || status == TIME_LIMIT_EXCEEDED
                || status == MEMORY_LIMIT_EXCEEDED
                || status == RUNTIME_ERROR
                || status == PARTIAL_ACCEPTED;
    }

    /** 非裁决终态：结算但不产生裁决事件（不改变当前有效裁决）。 */
    public static boolean isNonVerdictTerminal(int status) {
        return status == SYSTEM_ERROR || status == SUBMITTED_FAILED;
    }

    /** 过渡态：不进入结算核心，零修订零事件。 */
    public static boolean isTransitional(int status) {
        return status == PENDING
                || status == COMPILING
                || status == JUDGING
                || status == SUBMITTING
                || status == NULL_STATUS;
    }

    public static boolean isTerminal(int status) {
        return isVerdict(status) || isNonVerdictTerminal(status) || status == CANCELLED;
    }

    public static String name(int status) {
        switch (status) {
            case CANCELLED:
                return "CANCELLED";
            case PRESENTATION_ERROR:
                return "PRESENTATION_ERROR";
            case COMPILE_ERROR:
                return "COMPILE_ERROR";
            case WRONG_ANSWER:
                return "WRONG_ANSWER";
            case ACCEPTED:
                return "ACCEPTED";
            case TIME_LIMIT_EXCEEDED:
                return "TIME_LIMIT_EXCEEDED";
            case MEMORY_LIMIT_EXCEEDED:
                return "MEMORY_LIMIT_EXCEEDED";
            case RUNTIME_ERROR:
                return "RUNTIME_ERROR";
            case SYSTEM_ERROR:
                return "SYSTEM_ERROR";
            case PENDING:
                return "PENDING";
            case COMPILING:
                return "COMPILING";
            case JUDGING:
                return "JUDGING";
            case PARTIAL_ACCEPTED:
                return "PARTIAL_ACCEPTED";
            case SUBMITTING:
                return "SUBMITTING";
            case SUBMITTED_FAILED:
                return "SUBMITTED_FAILED";
            case NULL_STATUS:
                return "NULL_STATUS";
            default:
                return "UNKNOWN(" + status + ")";
        }
    }
}
