package top.hcode.hoj.manager.admin.rejudge;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import org.apache.shiro.SecurityUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.dao.contest.ContestRecordEntityService;
import top.hcode.hoj.dao.judge.JudgeCaseEntityService;
import top.hcode.hoj.dao.judge.JudgeEntityService;
import top.hcode.hoj.dao.problem.ProblemEntityService;
import top.hcode.hoj.dao.user.UserAcproblemEntityService;
import top.hcode.hoj.judge.RejudgeDispatcher;
import top.hcode.hoj.pojo.entity.contest.ContestRecord;
import top.hcode.hoj.pojo.entity.judge.Judge;
import top.hcode.hoj.pojo.entity.judge.JudgeCase;
import top.hcode.hoj.pojo.entity.problem.Problem;
import top.hcode.hoj.pojo.entity.user.UserAcproblem;
import top.hcode.hoj.pojo.vo.ManualJudgeBaselineVO;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.utils.Constants;
import top.hcode.hoj.verdict.ManualVerdictApplier;
import top.hcode.hoj.verdict.VerdictCancelRequest;
import top.hcode.hoj.verdict.VerdictManualRequest;
import top.hcode.hoj.verdict.VerdictRevokeApplier;
import top.hcode.hoj.verdict.VerdictSettlement;
import top.hcode.hoj.verdict.VerdictSettlementResult;

import javax.annotation.Resource;
import java.util.*;

/**
 * @Author: Himit_ZH
 * @Date: 2022/3/9 16:21
 * @Description:
 */
@Component
public class RejudgeManager {

    @Resource
    private JudgeEntityService judgeEntityService;

    @Resource
    private UserAcproblemEntityService userAcproblemEntityService;

    @Resource
    private ContestRecordEntityService contestRecordEntityService;

    @Resource
    private JudgeCaseEntityService judgeCaseEntityService;

    @Resource
    private ProblemEntityService problemEntityService;

    @Resource
    private RejudgeDispatcher rejudgeDispatcher;

    @Resource
    private top.hcode.hoj.judge.remote.PersonalRemoteSubmissionGuard personalRemoteSubmissionGuard;

    @Resource
    private VerdictSettlement verdictSettlement;

    @Resource
    private JdbcTemplate jdbcTemplate;

    private void requireLegacySubmission(Long submitId) throws StatusFailException {
        if (personalRemoteSubmissionGuard.managed(submitId)) throw new StatusFailException("个人远程提交请从提交详情核对源站结果，不能通过旧重判入口重新投递");
    }

    private void requireJudgeable(Judge judge) throws StatusFailException {
        if (judge == null) throw new StatusFailException("错误：该提交数据已不存在！");
        if ("CodeforcesSync".equals(judge.getJudger())) throw new StatusFailException("请使用 Codeforces 记录同步刷新判定");
    }

    private static List<Integer> penaltyStatus = Arrays.asList(
            Constants.Judge.STATUS_PRESENTATION_ERROR.getStatus(),
            Constants.Judge.STATUS_WRONG_ANSWER.getStatus(),
            Constants.Judge.STATUS_TIME_LIMIT_EXCEEDED.getStatus(),
            Constants.Judge.STATUS_MEMORY_LIMIT_EXCEEDED.getStatus(),
            Constants.Judge.STATUS_RUNTIME_ERROR.getStatus());


    @Transactional(rollbackFor = Exception.class)
    public Judge rejudge(Long submitId) throws StatusFailException {
        requireLegacySubmission(submitId);
        Judge judge = judgeEntityService.getById(submitId);
        requireJudgeable(judge);
        if (judge.getPaperRunId() != null) throw new StatusFailException("套卷提交不参与题库重判");

        boolean isContestSubmission = judge.getCid() != 0;

        boolean hasSubmitIdRemoteRejudge = checkAndUpdateJudge(isContestSubmission, judge, submitId);
        QueryWrapper<Problem> problemQueryWrapper = new QueryWrapper<>();
        problemQueryWrapper.select("id", "is_remote", "problem_id")
                .eq("id", judge.getPid());
        Problem problem = problemEntityService.getOne(problemQueryWrapper);
        rejudgeDispatcher.enqueueAfterCommit(judge, problem, hasSubmitIdRemoteRejudge);
        return judge;
    }

    @Transactional(rollbackFor = Exception.class)
    public void rejudgeContestProblem(Long cid, Long pid) throws StatusFailException {
        QueryWrapper<Judge> queryWrapper = new QueryWrapper<>();
        queryWrapper.isNull("paper_run_id");
        queryWrapper.notInSql("submit_id", "SELECT submit_id FROM personal_remote_task");
        queryWrapper.and(q -> q.isNull("judger").or().ne("judger", "CodeforcesSync"));
        queryWrapper.eq("cid", cid).eq("pid", pid);
        List<Judge> rejudgeList = judgeEntityService.list(queryWrapper);

        if (rejudgeList.size() == 0) {
            throw new StatusFailException("当前该题目无提交，不可重判！");
        }
        HashMap<Long, Integer> idMapStatus = new HashMap<>();
        // 全部设置默认值
        checkAndUpdateJudgeBatch(rejudgeList, idMapStatus);
        QueryWrapper<Problem> problemQueryWrapper = new QueryWrapper<>();
        problemQueryWrapper.select("id", "is_remote", "problem_id")
                .eq("id", pid);
        Problem problem = problemEntityService.getOne(problemQueryWrapper);
        for (Judge judge : rejudgeList) {
            boolean reuseRemoteSubmission =
                    isHasSubmitIdRemoteRejudge(judge.getVjudgeSubmitId(), idMapStatus.get(judge.getSubmitId()));
            rejudgeDispatcher.enqueueAfterCommit(judge, problem, reuseRemoteSubmission);
        }

    }

    @Transactional(rollbackFor = Exception.class)
    public boolean checkAndUpdateJudge(Boolean isContestSubmission, Judge judge, Long submitId) throws StatusFailException {
        requireLegacySubmission(submitId);
        requireJudgeable(judge);
        // 如果是非比赛题目
        boolean resetContestRecordResult = true;
        if (!isContestSubmission) {
            // 重判前，需要将该题目对应记录表一并更新
            // 如果该题已经是AC通过状态，更新该题目的用户ac做题表 user_acproblem
            if (judge.getStatus().intValue() == Constants.Judge.STATUS_ACCEPTED.getStatus().intValue()) {
                QueryWrapper<UserAcproblem> userAcproblemQueryWrapper = new QueryWrapper<>();
                userAcproblemQueryWrapper.eq("submit_id", judge.getSubmitId());
                userAcproblemEntityService.remove(userAcproblemQueryWrapper);
            }
        } else {
            // 将对应比赛记录设置成默认值
            UpdateWrapper<ContestRecord> updateWrapper = new UpdateWrapper<>();
            updateWrapper.eq("submit_id", submitId).setSql("status=null,score=null");
            resetContestRecordResult = contestRecordEntityService.update(updateWrapper);
        }

        // 清除该提交对应的测试点结果
        QueryWrapper<JudgeCase> judgeCaseQueryWrapper = new QueryWrapper<>();
        judgeCaseQueryWrapper.eq("submit_id", submitId);
        judgeCaseEntityService.remove(judgeCaseQueryWrapper);

        boolean hasSubmitIdRemoteRejudge = isHasSubmitIdRemoteRejudge(judge.getVjudgeSubmitId(), judge.getStatus());

        // 设置默认值
        judge.setStatus(Constants.Judge.STATUS_PENDING.getStatus()); // 开始进入判题队列
        judge.setVersion(judge.getVersion() + 1);
        judge.setJudger("")
                .setIsManual(false)
                .setTime(null)
                .setMemory(null)
                .setErrorMessage(null)
                .setOiRankScore(null)
                .setScore(null);
        boolean isUpdateJudgeOk = judgeEntityService.updateById(judge);

        if (!resetContestRecordResult || !isUpdateJudgeOk) {
            throw new StatusFailException("重判失败！请重新尝试！");
        }
        return hasSubmitIdRemoteRejudge;
    }

    @Transactional(rollbackFor = Exception.class)
    public void checkAndUpdateJudgeBatch(List<Judge> rejudgeList, HashMap<Long, Integer> idMapStatus) throws StatusFailException {
        for (Judge judge : rejudgeList) requireLegacySubmission(judge.getSubmitId());
        List<Long> submitIdList = new LinkedList<>();
        // 全部设置默认值
        for (Judge judge : rejudgeList) {
            idMapStatus.put(judge.getSubmitId(), judge.getStatus());
            judge.setStatus(Constants.Judge.STATUS_PENDING.getStatus()); // 开始进入判题队列
            judge.setVersion(judge.getVersion() + 1);
            judge.setJudger("")
                    .setTime(null)
                    .setMemory(null)
                    .setErrorMessage(null)
                    .setOiRankScore(null)
                    .setIsManual(false)
                    .setScore(null);
            submitIdList.add(judge.getSubmitId());
        }
        boolean resetJudgeResult = judgeEntityService.updateBatchById(rejudgeList);
        // 清除每个提交对应的测试点结果
        QueryWrapper<JudgeCase> judgeCaseQueryWrapper = new QueryWrapper<>();
        judgeCaseQueryWrapper.in("submit_id", submitIdList);
        judgeCaseEntityService.remove(judgeCaseQueryWrapper);
        // 将对应比赛记录设置成默认值
        UpdateWrapper<ContestRecord> updateWrapper = new UpdateWrapper<>();
        updateWrapper.in("submit_id", submitIdList).setSql("status=null,score=null");
        boolean resetContestRecordResult = contestRecordEntityService.update(updateWrapper);

        if (!resetContestRecordResult || !resetJudgeResult) {
            throw new StatusFailException("重判失败！请重新尝试！");
        }
    }

    private boolean isHasSubmitIdRemoteRejudge(Long vjudgeSubmitId, int status) {
        boolean isHasSubmitIdRemoteRejudge = false;
        if (vjudgeSubmitId != null &&
                (status == Constants.Judge.STATUS_SUBMITTED_FAILED.getStatus()
                        || status == Constants.Judge.STATUS_COMPILING.getStatus()
                        || status == Constants.Judge.STATUS_PENDING.getStatus()
                        || status == Constants.Judge.STATUS_JUDGING.getStatus()
                        || status == Constants.Judge.STATUS_SYSTEM_ERROR.getStatus())) {
            isHasSubmitIdRemoteRejudge = true;
        }
        return isHasSubmitIdRemoteRejudge;
    }

    /**
     * 读取人工改判前置版本：打开改判弹窗时调用。
     * revision 为提交级修订号（无修订记录的历史提交为 0），judge.version 用于识别期间的重新判题；
     * 前端把这两个值随本次操作提交，服务端据此拒绝看到旧结果的过期请求。
     */
    public ManualJudgeBaselineVO manualJudgeBaseline(Long submitId) throws StatusFailException {
        requireLegacySubmission(submitId);
        QueryWrapper<Judge> judgeQueryWrapper = new QueryWrapper<>();
        judgeQueryWrapper.isNull("paper_run_id");
        judgeQueryWrapper
                .select("submit_id", "status", "score", "version")
                .eq("submit_id", submitId);
        Judge judge = judgeEntityService.getOne(judgeQueryWrapper);
        requireJudgeable(judge);
        Long revision = jdbcTemplate.query("SELECT revision FROM judge_verdict_state WHERE submit_id=?",
                rs -> rs.next() ? rs.getLong("revision") : 0L, submitId);
        // 取消入口要绑定 attempt_id：基线明确显示无登记尝试时返回空串，由服务端按该状态校验
        String attemptId = jdbcTemplate.query("SELECT attempt_id FROM judge_verdict_state WHERE submit_id=?",
                rs -> rs.next() ? rs.getString("attempt_id") : null, submitId);
        return new ManualJudgeBaselineVO()
                .setSubmitId(submitId)
                .setRevision(revision == null ? 0L : revision)
                .setJudgeVersion(judge.getVersion() == null ? 0 : judge.getVersion())
                .setAttemptId(attemptId == null ? VerdictCancelRequest.NO_ATTEMPT : attemptId)
                .setStatus(judge.getStatus())
                .setScore(judge.getScore());
    }

    /**
     * 人工改判：一次操作由前端生成的 operationId 唯一标识，重试必须复用同一标识与同一参数。
     * 结算、操作回执、源端派生写入与语义事件同事务提交；任一环节失败整体回滚。
     */
    @Transactional(rollbackFor = Exception.class)
    public Judge manualJudge(Long submitId, Integer status, Integer score, String operationId,
                             Long expectedRevision, Integer expectedJudgeVersion) throws StatusFailException {
        requireLegacySubmission(submitId);
        if (operationId == null || operationId.trim().isEmpty()) {
            throw new StatusFailException("错误：缺少本次改判的操作标识，请刷新列表后重新操作！");
        }
        if (expectedRevision == null || expectedJudgeVersion == null) {
            throw new StatusFailException("错误：缺少判题版本信息，请刷新列表后重新操作！");
        }
        QueryWrapper<Judge> judgeQueryWrapper = new QueryWrapper<>();
        judgeQueryWrapper.isNull("paper_run_id");
        judgeQueryWrapper
                .select("submit_id", "status", "judger", "cid", "pid", "uid", "gid", "score", "version")
                .eq("submit_id", submitId);
        Judge judge = judgeEntityService.getOne(judgeQueryWrapper);
        requireJudgeable(judge);
        Integer priorStatus = judge.getStatus();
        if (Objects.equals(priorStatus, Constants.Judge.STATUS_JUDGING.getStatus())
                || Objects.equals(priorStatus, Constants.Judge.STATUS_COMPILING.getStatus())
                || Objects.equals(priorStatus, Constants.Judge.STATUS_PENDING.getStatus())) {
            throw new StatusFailException("错误：该提交正在评测中，无法修改，请稍后再尝试！");
        }
        if (Objects.equals(priorStatus, Constants.Judge.STATUS_COMPILE_ERROR.getStatus())) {
            throw new StatusFailException("错误：编译失败的提交无法修改！");
        }
        AccountProfile userRolesVo = (AccountProfile) SecurityUtils.getSubject().getPrincipal();
        String operator = userRolesVo.getUsername();

        Integer oiRankScore = null;
        if (score != null) {
            Problem problem = problemEntityService.getById(judge.getPid());
            if (problem != null && Objects.equals(problem.getType(), Constants.Contest.TYPE_OI.getCode())
                    && problem.getIoScore() != null) {
                if (score > problem.getIoScore()) {
                    score = problem.getIoScore();
                } else if (score < 0) {
                    score = 0;
                }
                oiRankScore = (int) Math.round(problem.getDifficulty() * 2 + 0.1 * score);
            } else {
                score = null;
            }
        }

        VerdictManualRequest request = VerdictManualRequest
                .builder(submitId, operationId.trim(), expectedRevision, expectedJudgeVersion, status)
                .score(score)
                .judger(operator)
                .source("manual")
                .build();

        final Integer writeOiRankScore = oiRankScore;
        ManualVerdictApplier applier = (id, newStatus, newScore, revision) -> {
            // 提交终态：人工标记与判题员与既有行为一致
            if (newScore != null) {
                jdbcTemplate.update("UPDATE judge SET status=?, is_manual=1, judger=?, score=?,"
                                + " oi_rank_score=? WHERE submit_id=?",
                        newStatus, operator, newScore, writeOiRankScore, id);
            } else {
                jdbcTemplate.update("UPDATE judge SET status=?, is_manual=1, judger=? WHERE submit_id=?",
                        newStatus, operator, id);
            }

            boolean priorAc = Objects.equals(priorStatus, Constants.Judge.STATUS_ACCEPTED.getStatus());
            boolean newAc = Objects.equals(newStatus, Constants.Judge.STATUS_ACCEPTED.getStatus());
            if (priorAc && !newAc) {
                // 原是AC、改判后不是AC：移除 user_acproblem 中该提交的记录
                jdbcTemplate.update("DELETE FROM user_acproblem WHERE submit_id=?", id);
            } else if (!priorAc && newAc && judge.getGid() == null) {
                // 原不是AC、改判后是AC：非团队提交补一条 AC 记录（同一提交只补一次）
                Integer exists = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM user_acproblem WHERE submit_id=?", Integer.class, id);
                if (exists == null || exists == 0) {
                    jdbcTemplate.update("INSERT INTO user_acproblem(uid, pid, submit_id) VALUES(?,?,?)",
                            judge.getUid(), judge.getPid(), id);
                }
            }

            if (judge.getCid() != null && judge.getCid() != 0) {
                int recordStatus;
                if (newAc) {
                    recordStatus = Constants.Contest.RECORD_AC.getCode();
                } else if (penaltyStatus.contains(newStatus)) {
                    recordStatus = Constants.Contest.RECORD_NOT_AC_PENALTY.getCode();
                } else {
                    recordStatus = Constants.Contest.RECORD_NOT_AC_NOT_PENALTY.getCode();
                }
                if (newScore != null) {
                    jdbcTemplate.update("UPDATE contest_record SET status=?, score=?"
                            + " WHERE submit_id=? AND cid=?", recordStatus, newScore, id, judge.getCid());
                } else {
                    jdbcTemplate.update("UPDATE contest_record SET status=?"
                            + " WHERE submit_id=? AND cid=?", recordStatus, id, judge.getCid());
                }
            }
        };

        VerdictSettlementResult result = verdictSettlement.settleManual(request, applier);
        if (result.isManualApplied() || result.isManualReplayed()) {
            // 回显库内当前真实裁决，而不是本次请求参数。
            // 重放旧操作时请求里的 status 属于那次早已被后续改判覆盖的裁决，
            // 直接回显会让前端用旧值刷新列表行，页面显示与库内状态不一致。
            return loadJudgeAfterSettlement(submitId);
        }
        switch (result.getOutcome()) {
            case MANUAL_CONFLICT:
                throw new StatusFailException("错误：本次改判操作已被其他参数使用，请刷新列表后重新操作！");
            case MANUAL_REJECTED_STALE_REVISION:
            case MANUAL_REJECTED_STALE_VERSION:
                throw new StatusFailException("错误：该提交的判题结果已发生变化，请刷新列表后重新确认！");
            case MANUAL_REJECTED_STATUS:
                throw new StatusFailException("错误：目标状态不是有效裁决，无法人工改判！");
            default:
                throw new StatusFailException("错误：人工改判未完成，" + result.getDetail());
        }
    }

    /**
     * 结算完成后读取提交的真实终态，作为人工改判入口的返回值。
     * 与本次事务同连接可见，因此正常改判读到本次结果，重放读到后续改判的结果。
     */
    private Judge loadJudgeAfterSettlement(Long submitId) throws StatusFailException {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT status, score, oi_rank_score, judger FROM judge WHERE submit_id=?", submitId);
        if (rows.isEmpty()) {
            throw new StatusFailException("错误：提交不存在，无法返回改判结果！");
        }
        Map<String, Object> row = rows.get(0);
        Judge res = new Judge();
        res.setSubmitId(submitId)
                .setStatus(intValueOf(row.get("status")))
                .setScore(intValueOf(row.get("score")))
                .setOiRankScore(intValueOf(row.get("oi_rank_score")))
                .setJudger(row.get("judger") == null ? null : row.get("judger").toString());
        return res;
    }

    private static Integer intValueOf(Object value) {
        return value == null ? null : ((Number) value).intValue();
    }

    @Transactional(rollbackFor = Exception.class)
    public Judge cancelJudge(Long submitId, String operationId, Long expectedRevision,
                             String expectedAttemptId, Integer expectedJudgeVersion) throws StatusFailException {
        requireLegacySubmission(submitId);
        if (operationId == null || operationId.trim().isEmpty()) {
            throw new StatusFailException("错误：缺少本次取消的操作标识，请刷新列表后重新操作！");
        }
        if (expectedRevision == null || expectedAttemptId == null || expectedJudgeVersion == null) {
            throw new StatusFailException("错误：缺少判题版本信息，请刷新列表后重新操作！");
        }
        QueryWrapper<Judge> judgeQueryWrapper = new QueryWrapper<>();
        judgeQueryWrapper.isNull("paper_run_id");
        judgeQueryWrapper
                .select("submit_id", "status", "judger", "cid", "pid", "uid", "gid", "score", "version")
                .eq("submit_id", submitId);
        Judge judge = judgeEntityService.getOne(judgeQueryWrapper);
        requireJudgeable(judge);
        Integer priorStatus = judge.getStatus();
        if (Objects.equals(priorStatus, Constants.Judge.STATUS_JUDGING.getStatus())
                || Objects.equals(priorStatus, Constants.Judge.STATUS_COMPILING.getStatus())
                || (Objects.equals(priorStatus, Constants.Judge.STATUS_PENDING.getStatus())
                && !StringUtils.isEmpty(judge.getJudger()))) {
            throw new StatusFailException("错误：该提交正在评测中，无法取消，请稍后再尝试！");
        }
        AccountProfile userRolesVo = (AccountProfile) SecurityUtils.getSubject().getPrincipal();
        String operator = userRolesVo.getUsername();
        boolean priorAc = Objects.equals(priorStatus, Constants.Judge.STATUS_ACCEPTED.getStatus());
        Long cid = judge.getCid();

        VerdictCancelRequest request = VerdictCancelRequest
                .builder(submitId, operationId.trim())
                .expectedRevision(expectedRevision)
                .expectedAttemptId(expectedAttemptId)
                .expectedJudgeVersion(expectedJudgeVersion)
                .source("cancel")
                .build();

        VerdictRevokeApplier applier = (id, revision) -> {
            // 提交终态：取消状态与人工标记、判题员与既有行为一致
            jdbcTemplate.update("UPDATE judge SET status=?, score=NULL, oi_rank_score=NULL,"
                            + " is_manual=1, judger=? WHERE submit_id=?",
                    Constants.Judge.STATUS_CANCELLED.getStatus(), operator, id);
            if (priorAc) {
                jdbcTemplate.update("DELETE FROM user_acproblem WHERE submit_id=?", id);
            }
            if (cid != null && cid != 0) {
                jdbcTemplate.update("UPDATE contest_record SET status=?, score=NULL"
                                + " WHERE submit_id=? AND cid=?",
                        Constants.Contest.RECORD_NOT_AC_NOT_PENALTY.getCode(), id, cid);
            }
        };

        VerdictSettlementResult result = verdictSettlement.revoke(request, applier);
        if (result.isCancelApplied() || result.isCancelReplayed()) {
            // 回显库内当前真实裁决：重放旧操作时请求里的参数属于早已被覆盖的那次操作
            return loadJudgeAfterSettlement(submitId);
        }
        String detail = result.getDetail() == null ? "" : result.getDetail();
        if (detail.contains("required")) {
            throw new StatusFailException("错误：取消请求缺少操作标识或判题版本信息，请刷新列表后重新操作！");
        }
        throw new StatusFailException("错误：该提交的判题结果已发生变化，请刷新列表后重新确认！");
    }
}
