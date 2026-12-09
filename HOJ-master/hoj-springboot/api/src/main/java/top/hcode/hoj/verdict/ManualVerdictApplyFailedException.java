package top.hcode.hoj.verdict;

/**
 * 人工改判源端写入失败。
 *
 * 由 {@link ManualVerdictApplier} 的实现方抛出，结算核心不捕获、直接向上传播，
 * 使外层事务回滚，保证提交终态、派生表、状态记录与操作回执同时回退。
 */
public class ManualVerdictApplyFailedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ManualVerdictApplyFailedException(String message) {
        super(message);
    }

    public ManualVerdictApplyFailedException(String message, Throwable cause) {
        super(message, cause);
    }
}
