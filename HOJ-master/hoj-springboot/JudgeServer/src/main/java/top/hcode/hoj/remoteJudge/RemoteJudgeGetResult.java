package top.hcode.hoj.remoteJudge;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;
import top.hcode.hoj.dao.JudgeCaseEntityService;
import top.hcode.hoj.dao.JudgeEntityService;
import top.hcode.hoj.judge.JudgeContext;
import top.hcode.hoj.pojo.entity.judge.Judge;
import top.hcode.hoj.remoteJudge.entity.RemoteJudgeDTO;
import top.hcode.hoj.remoteJudge.entity.RemoteJudgeRes;
import top.hcode.hoj.remoteJudge.task.RemoteJudgeStrategy;
import top.hcode.hoj.service.RemoteJudgeService;
import top.hcode.hoj.util.Constants;
import top.hcode.hoj.utils.JudgePolling;
import top.hcode.hoj.utils.JudgeRelease;

import javax.annotation.Resource;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;


@Slf4j(topic = "hoj")
@Component
public class RemoteJudgeGetResult {

    @Autowired
    private JudgeEntityService judgeEntityService;

    @Autowired
    private JudgeContext judgeContext;

    @Autowired
    private RemoteJudgeService remoteJudgeService;

    @Resource
    private JudgeCaseEntityService judgeCaseEntityService;

    private final static ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(Runtime.getRuntime().availableProcessors() * 2);

    public void process(RemoteJudgeStrategy remoteJudgeStrategy) {

        RemoteJudgeDTO remoteJudgeDTO = remoteJudgeStrategy.getRemoteJudgeDTO();
        AtomicInteger count = new AtomicInteger(0);
        JudgePolling polling = new JudgePolling();
        Runnable getResultTask = new Runnable() {
            @Override
            public void run() {

                if (count.get() >= 60) { // 超过60次失败则判为提交失败
                    // 更新此次提交状态为提交失败！
                    UpdateWrapper<Judge> judgeUpdateWrapper = new UpdateWrapper<>();
                    judgeUpdateWrapper.set("status", Constants.Judge.STATUS_SUBMITTED_FAILED.getStatus())
                            .set("error_message", "Waiting for remote judge result exceeds the maximum number of times, please try submitting again!")
                            .eq("submit_id", remoteJudgeDTO.getJudgeId());
                    judgeEntityService.update(judgeUpdateWrapper);

                    log.error("[{}] Get Result Failed!", remoteJudgeDTO.getOj());
                    changeRemoteJudgeLock(remoteJudgeDTO.getOj(),
                            remoteJudgeDTO.getUsername(),
                            remoteJudgeDTO.getServerIp(),
                            remoteJudgeDTO.getServerPort(),
                            remoteJudgeDTO.getSubmitId());

                    polling.stop();
                    return;
                }

                count.getAndIncrement();

                RemoteJudgeRes remoteJudgeRes;
                try {
                    remoteJudgeRes = remoteJudgeStrategy.result();
                } catch (Exception e) {
                    if (count.get() == 60) {
                        log.error("The Error of getting the `remote judge` result:", e);
                    }
                    return;
                }

                // 保留各个测试点的结果数据
                if (!CollectionUtils.isEmpty(remoteJudgeRes.getJudgeCaseList())) {
                    judgeCaseEntityService.saveBatch(remoteJudgeRes.getJudgeCaseList());
                }

                Integer status = remoteJudgeRes.getStatus();
                if (status.intValue() != Constants.Judge.STATUS_PENDING.getStatus() &&
                        status.intValue() != Constants.Judge.STATUS_JUDGING.getStatus() &&
                        status.intValue() != Constants.Judge.STATUS_COMPILING.getStatus()) {
                    log.info("[{}] Get Result Successfully! Status:[{}]", remoteJudgeDTO.getOj(), status);

                    changeRemoteJudgeLock(remoteJudgeDTO.getOj(),
                            remoteJudgeDTO.getUsername(),
                            remoteJudgeDTO.getServerIp(),
                            remoteJudgeDTO.getServerPort(),
                            remoteJudgeDTO.getSubmitId());

                    Integer time = remoteJudgeRes.getTime();
                    Integer memory = remoteJudgeRes.getMemory();
                    String errorInfo = remoteJudgeRes.getErrorInfo();
                    Judge finalJudgeRes = new Judge();

                    finalJudgeRes.setSubmitId(remoteJudgeDTO.getJudgeId())
                            .setStatus(status)
                            .setTime(time)
                            .setMemory(memory);

                    if (status.intValue() == Constants.Judge.STATUS_COMPILE_ERROR.getStatus()) {
                        finalJudgeRes.setErrorMessage(errorInfo);
                    } else if (status.intValue() == Constants.Judge.STATUS_SYSTEM_ERROR.getStatus()) {
                        finalJudgeRes.setErrorMessage("There is something wrong with the " + remoteJudgeDTO.getOj() + ", please try again later");
                    }

                    boolean contest = remoteJudgeDTO.getCid() != 0;
                    if (contest) {
                        finalJudgeRes.setScore(Objects.equals(status, Constants.Judge.STATUS_ACCEPTED.getStatus()) ? 100 : 0);
                    }
                    JudgeRelease.persist(() -> {
                        boolean updated = judgeEntityService.updateById(finalJudgeRes);
                        judgeContext.updateOtherTable(remoteJudgeDTO.getJudgeId(), status,
                                remoteJudgeDTO.getCid(), remoteJudgeDTO.getUid(), remoteJudgeDTO.getPid(),
                                remoteJudgeDTO.getGid(), finalJudgeRes.getScore(), contest ? finalJudgeRes.getTime() : null);
                        return updated;
                    });
                    polling.stop();
                } else {

                    Judge judge = new Judge();
                    judge.setSubmitId(remoteJudgeDTO.getJudgeId())
                            .setStatus(status);
                    // 写回数据库
                    judgeEntityService.updateById(judge);
                }
            }
        };
        polling.schedule(scheduler, getResultTask, 2500, TimeUnit.MILLISECONDS);
    }


    private void changeRemoteJudgeLock(String remoteJudge, String username, String ip, Integer port, Long resultSubmitId) {
        log.info("After Get Result,remote_judge:[{}],submit_id: [{}]! Begin to return the account to other task!",
                remoteJudge, resultSubmitId);
        // 将账号变为可用
        remoteJudgeService.changeAccountStatus(remoteJudge, username);
        if (RemoteJudgeContext.openCodeforcesFixServer) {
            if (remoteJudge.equals(Constants.RemoteJudge.GYM_JUDGE.getName())
                    || remoteJudge.equals(Constants.RemoteJudge.CF_JUDGE.getName())) {
                log.info("After Get Result,remote_judge:[{}],submit_id: [{}] !Begin to return the Server Status to other task!",
                        remoteJudge, resultSubmitId);
                remoteJudgeService.changeServerSubmitCFStatus(ip, port);
            }
        }
    }


}
