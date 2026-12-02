package top.hcode.hoj.judge;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import top.hcode.hoj.judge.remote.RemoteJudgeDispatcher;
import top.hcode.hoj.judge.self.JudgeDispatcher;
import top.hcode.hoj.pojo.entity.judge.Judge;
import top.hcode.hoj.pojo.entity.problem.Problem;

@Component
@Slf4j(topic = "hoj")
public class RejudgeDispatcher {
    private final JudgeDispatcher localDispatcher;
    private final RemoteJudgeDispatcher remoteDispatcher;
    private final TransactionTemplate outsideTransaction;

    public RejudgeDispatcher(JudgeDispatcher localDispatcher, RemoteJudgeDispatcher remoteDispatcher,
                              PlatformTransactionManager transactionManager) {
        this.localDispatcher = localDispatcher;
        this.remoteDispatcher = remoteDispatcher;
        this.outsideTransaction = new TransactionTemplate(transactionManager);
        this.outsideTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
    }

    public void enqueueAfterCommit(Judge judge, Problem problem, boolean reuseRemoteSubmission) {
        Long submitId = judge.getSubmitId();
        Long pid = judge.getPid();
        boolean contest = judge.getCid() != 0;
        boolean remote = problem.getIsRemote();
        String remoteProblemId = problem.getProblemId();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    // The reset transaction is still bound here. Dispatcher error writes need their own connection.
                    outsideTransaction.executeWithoutResult(status -> {
                        if (remote) {
                            remoteDispatcher.sendTask(submitId, pid, remoteProblemId, contest, reuseRemoteSubmission);
                        } else {
                            localDispatcher.sendTask(submitId, pid, contest);
                        }
                    });
                } catch (RuntimeException e) {
                    log.error("重判任务入队处理失败，提交编号 {}", submitId, e);
                }
            }
        });
    }
}
