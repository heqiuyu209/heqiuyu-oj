package top.hcode.hoj.remoteJudge;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.stereotype.Component;
import top.hcode.hoj.dao.JudgeEntityService;
import top.hcode.hoj.judge.JudgeContext;
import top.hcode.hoj.pojo.entity.judge.Judge;
import top.hcode.hoj.remoteJudge.entity.RemoteJudgeDTO;
import top.hcode.hoj.remoteJudge.task.RemoteJudgeStrategy;
import top.hcode.hoj.service.RemoteJudgeService;
import top.hcode.hoj.util.Constants;
import top.hcode.hoj.utils.JudgeRelease;

@Component
@Slf4j(topic = "hoj")
@RefreshScope
public class RemoteJudgeToSubmit {

    @Autowired
    private JudgeEntityService judgeEntityService;

    @Autowired
    private RemoteJudgeService remoteJudgeService;

    @Autowired
    private JudgeContext judgeContext;

    public boolean process(RemoteJudgeStrategy remoteJudgeStrategy) {

        RemoteJudgeDTO remoteJudgeDTO = remoteJudgeStrategy.getRemoteJudgeDTO();
        log.info("Ready Send Task to RemoteJudgeDTO => {}", remoteJudgeDTO);

        Long submitId = null;
        try {
            if (!Thread.currentThread().isInterrupted()) {
                remoteJudgeStrategy.submit();
                submitId = remoteJudgeDTO.getSubmitId();
            }
        } catch (Exception e) {
            log.warn("Remote submission failed for judge task [{}]; type [{}]",
                    remoteJudgeDTO.getJudgeId(), e.getClass().getSimpleName());
        }

        if (submitId == null || submitId == -1L) {
            log.error("[{}] Submit Failed! Begin to return the account to other task!", remoteJudgeDTO.getOj());
            remoteJudgeService.changeAccountStatus(remoteJudgeDTO.getOj(),
                    remoteJudgeDTO.getUsername());

            if (RemoteJudgeContext.openCodeforcesFixServer) {
                if (remoteJudgeDTO.getOj().equals(Constants.RemoteJudge.GYM_JUDGE.getName())
                        || remoteJudgeDTO.getOj().equals(Constants.RemoteJudge.CF_JUDGE.getName())) {
                    // 对CF特殊，归还判题机权限
                    log.error("[{}] Submit Failed! Begin to return the Server Status to other task!", remoteJudgeDTO.getOj());
                    remoteJudgeService.changeServerSubmitCFStatus(remoteJudgeDTO.getServerIp(), remoteJudgeDTO.getServerPort());
                }
            }

            String errLog = "[" + remoteJudgeDTO.getOj() + "] Submitted Failed! Failed to obtain the ID submitted by the platform!";

            UpdateWrapper<Judge> judgeUpdateWrapper = new UpdateWrapper<>();
            judgeUpdateWrapper.set("status", Constants.Judge.STATUS_SUBMITTED_FAILED.getStatus())
                    .set("error_message", errLog)
                    .eq("submit_id", remoteJudgeDTO.getJudgeId());
            JudgeRelease.persist(() -> {
                boolean updated = judgeEntityService.update(judgeUpdateWrapper);
                judgeContext.updateOtherTable(remoteJudgeDTO.getJudgeId(), Constants.Judge.STATUS_SYSTEM_ERROR.getStatus(),
                        remoteJudgeDTO.getCid(), remoteJudgeDTO.getUid(), remoteJudgeDTO.getPid(),
                        remoteJudgeDTO.getGid(), null, null);
                return updated;
            });
            return false;
        }

        Judge pending = new Judge()
                .setSubmitId(remoteJudgeDTO.getJudgeId())
                .setStatus(Constants.Judge.STATUS_PENDING.getStatus())
                .setVjudgeSubmitId(submitId)
                .setVjudgeUsername(remoteJudgeDTO.getUsername());
        JudgeRelease.persist(() -> judgeEntityService.updateById(pending));

        log.info("[{}] Submit Successfully! The submit_id of remote judge is [{}]. Waiting the result of the task!",
                remoteJudgeDTO.getOj(), submitId);
        return true;
    }
}
