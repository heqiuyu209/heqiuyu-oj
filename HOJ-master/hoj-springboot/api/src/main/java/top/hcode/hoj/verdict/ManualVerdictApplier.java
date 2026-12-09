package top.hcode.hoj.verdict;

/**
 * 人工改判的源端写入回调。
 *
 * 执行位置固定在 {@link VerdictSettlement#settleManual} 的锁内、发件箱入队之前：
 * 先由结算核心完成回执查重、修订号/版本校验与状态记录，再回调本接口写入
 * 提交终态、ac 记录与比赛记录，最后才入队语义事件。因此发件箱写入失败时，
 * 源端派生写入已经执行，必须随同一事务整体回滚。
 *
 * 实现方不得吞掉写入失败：失败一律抛 {@link ManualVerdictApplyFailedException}，
 * 以保证结算核心与调用方都不留下半截数据。
 */
public interface ManualVerdictApplier {

    /**
     * @param submitId 提交 id
     * @param status   本次人工裁决状态
     * @param score    本次裁决最终保留分数，null 表示不改写分数列
     * @param revision 本次操作对应的提交级修订号
     */
    void apply(long submitId, int status, Integer score, long revision);
}
