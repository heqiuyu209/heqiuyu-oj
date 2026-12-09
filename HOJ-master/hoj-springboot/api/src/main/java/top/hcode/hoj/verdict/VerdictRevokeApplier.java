package top.hcode.hoj.verdict;

/**
 * 取消（撤回）的源端写入回调。
 *
 * 执行位置固定在 {@link VerdictSettlement#revoke(VerdictCancelRequest, VerdictRevokeApplier)}
 * 的锁内、发件箱入队之前：结算核心先完成同一操作识别、revision/attempt_id/judge.version
 * 三项绑定校验与状态记录，再回调本接口写提交终态、ac 记录与比赛记录，最后才入队
 * {@code verdict_revoked} 语义事件。因此发件箱写入失败时，源端派生写入必须随同一事务整体回滚。
 *
 * 实现方不得吞掉写入失败：失败一律抛出异常，保证结算核心与调用方都不留下半截数据。
 */
public interface VerdictRevokeApplier {

    /**
     * @param submitId 提交 id
     * @param revision 本次取消操作推进后的提交级修订号
     */
    void apply(long submitId, long revision);
}
