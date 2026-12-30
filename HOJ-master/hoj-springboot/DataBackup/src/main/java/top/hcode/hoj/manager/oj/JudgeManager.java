package top.hcode.hoj.manager.oj;

import cn.hutool.core.util.IdUtil;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import org.apache.shiro.SecurityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import top.hcode.hoj.annotation.HOJAccessEnum;
import top.hcode.hoj.common.exception.*;
import top.hcode.hoj.config.NacosSwitchConfig;
import top.hcode.hoj.config.SwitchConfig;
import top.hcode.hoj.dao.contest.ContestEntityService;
import top.hcode.hoj.dao.contest.ContestRecordEntityService;
import top.hcode.hoj.dao.judge.JudgeCaseEntityService;
import top.hcode.hoj.dao.judge.JudgeEntityService;
import top.hcode.hoj.dao.problem.ProblemEntityService;
import top.hcode.hoj.dao.user.UserAcproblemEntityService;
import top.hcode.hoj.exception.AccessException;
import top.hcode.hoj.judge.RejudgeDispatcher;
import top.hcode.hoj.judge.remote.RemoteJudgeDispatcher;
import top.hcode.hoj.judge.self.JudgeDispatcher;
import top.hcode.hoj.pojo.dto.*;
import top.hcode.hoj.pojo.entity.contest.Contest;
import top.hcode.hoj.pojo.entity.contest.ContestRecord;
import top.hcode.hoj.pojo.entity.judge.Judge;
import top.hcode.hoj.pojo.entity.judge.JudgeCase;
import top.hcode.hoj.pojo.entity.problem.Problem;
import top.hcode.hoj.pojo.entity.user.UserAcproblem;
import top.hcode.hoj.pojo.vo.*;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.utils.Constants;
import top.hcode.hoj.utils.IpUtils;
import top.hcode.hoj.utils.RedisUtils;
import top.hcode.hoj.validator.AccessValidator;
import top.hcode.hoj.validator.ContestValidator;
import top.hcode.hoj.validator.GroupValidator;
import top.hcode.hoj.validator.JudgeValidator;

import javax.servlet.http.HttpServletRequest;
import java.util.*;
import java.util.stream.Collectors;

/**
 * @Author: Himit_ZH
 * @Date: 2022/3/11 11:12
 * @Description:
 */
@Component
public class JudgeManager {
    @Autowired
    private top.hcode.hoj.judge.remote.PersonalRemoteSubmissionGuard personalRemoteSubmissionGuard;
    @Autowired
    private JudgeEntityService judgeEntityService;

    @Autowired
    private JudgeCaseEntityService judgeCaseEntityService;

    @Autowired
    private ProblemEntityService problemEntityService;

    @Autowired
    private ContestEntityService contestEntityService;

    @Autowired
    private ContestRecordEntityService contestRecordEntityService;

    @Autowired
    private UserAcproblemEntityService userAcproblemEntityService;

    @Autowired
    private JudgeDispatcher judgeDispatcher;

    @Autowired
    private RemoteJudgeDispatcher remoteJudgeDispatcher;

    @Autowired
    private RejudgeDispatcher rejudgeDispatcher;

    @Autowired
    private RedisUtils redisUtils;

    @Autowired
    private JudgeValidator judgeValidator;

    @Autowired
    private ContestValidator contestValidator;

    @Autowired
    private BeforeDispatchInitManager beforeDispatchInitManager;

    @Autowired
    private ProgrammingVirtualManager programmingVirtualManager;

    @Autowired
    private GroupValidator groupValidator;

    @Autowired
    private AccessValidator accessValidator;

    @Autowired
    private NacosSwitchConfig nacosSwitchConfig;

    @Autowired(required = false)
    private top.hcode.hoj.manager.oj.external.RemoteSubmitPolicyValidator remoteSubmitPolicyValidator;

    @Autowired(required = false)
    private top.hcode.hoj.manager.oj.guard.AlgoYuGuardClient algoYuGuardClient;

    /**
     * @MethodName submitProblemJudge
     * @Description 核心方法 判题通过openfeign调用判题系统服务
     * @Since 2020/10/30
     */
    public Judge submitProblemJudge(SubmitJudgeDTO judgeDto) throws StatusForbiddenException, StatusFailException, StatusNotFoundException, StatusAccessDeniedException, AccessException {

        boolean virtual = judgeDto.getVirtualRunId() != null;
        if (!virtual) {
            judgeValidator.validateSubmissionInfo(judgeDto);
        } else if (!StringUtils.hasText(judgeDto.getCode()) || !StringUtils.hasText(judgeDto.getLanguage())) {
            throw new StatusFailException("请填写代码并选择提交语言");
        }

        // 需要获取一下该token对应用户的数据
        AccountProfile userRolesVo = (AccountProfile) SecurityUtils.getSubject().getPrincipal();

        boolean isContestSubmission = !virtual && judgeDto.getCid() != null && judgeDto.getCid() != 0;
        boolean isTrainingSubmission = !virtual && judgeDto.getTid() != null && judgeDto.getTid() != 0;
        boolean remote = Boolean.TRUE.equals(judgeDto.getIsRemote());

        if (remote && !virtual && remoteSubmitPolicyValidator != null) {
            try {
                remoteSubmitPolicyValidator.requireAllowed(
                        top.hcode.hoj.manager.oj.external.RemoteSubmitPolicyValidator.PUBLIC,
                        isContestSubmission ? judgeDto.getCid() : null,
                        isTrainingSubmission ? judgeDto.getTid() : null);
            } catch (top.hcode.hoj.common.exception.ObjectiveException e) {
                throw new StatusForbiddenException(e.getMessage());
            }
        } else if (remote && virtual && remoteSubmitPolicyValidator != null
                && !remoteSubmitPolicyValidator.isPublicPoolEnabled()) {
            throw new StatusForbiddenException("本站已关闭公共账号远程判题池，请使用个人账号同步或 HOJKit 插件提交");
        }

        HttpServletRequest request = ((ServletRequestAttributes) (RequestContextHolder.currentRequestAttributes())).getRequest();
        String clientIp = IpUtils.getUserIpAddr(request);
        if (algoYuGuardClient != null) {
            algoYuGuardClient.checkSubmit(
                    userRolesVo.getUid(),
                    clientIp,
                    judgeDto.getPid(),
                    judgeDto.getCid(),
                    isContestSubmission,
                    judgeDto.getLanguage(),
                    judgeDto.getCode());
        }

        SwitchConfig switchConfig = nacosSwitchConfig.getSwitchConfig();
        if (!isContestSubmission && switchConfig.getDefaultSubmitInterval() > 0) { // 非比赛提交有限制限制
            String lockKey = Constants.Account.SUBMIT_NON_CONTEST_LOCK.getCode() + userRolesVo.getUid();
            if (!redisUtils.isWithinRateLimit(lockKey, switchConfig.getDefaultSubmitInterval())) {
                throw new StatusForbiddenException("对不起，您的提交频率过快，请稍后再尝试！");
            }
        }

        // 将提交先写入数据库，准备调用判题服务器
        Judge judge = new Judge();
        judge.setShare(false) // 默认设置代码为单独自己可见
                .setCode(judgeDto.getCode())
                .setCid(judgeDto.getCid())
                .setGid(judgeDto.getGid())
                .setLanguage(judgeDto.getLanguage())
                .setLength(judgeDto.getCode().length())
                .setUid(userRolesVo.getUid())
                .setUsername(userRolesVo.getUsername())
                .setStatus(Constants.Judge.STATUS_PENDING.getStatus()) // 开始进入判题队列
                .setSubmitTime(new Date())
                .setVersion(0)
                .setIp(clientIp);

        // 如果比赛id不等于0，则说明为比赛提交
        if (virtual) {
            programmingVirtualManager.saveLocal(judgeDto, judge);
        } else if (isContestSubmission) {
            beforeDispatchInitManager.initContestSubmission(judgeDto.getCid(), judgeDto.getPid(), userRolesVo, judge);
        } else if (isTrainingSubmission) {
            beforeDispatchInitManager.initTrainingSubmission(judgeDto.getTid(), judgeDto.getPid(), userRolesVo, judge);
        } else { // 如果不是比赛提交和训练提交
            beforeDispatchInitManager.initCommonSubmission(judgeDto.getPid(), judgeDto.getGid(), judge);

        }

        // 将提交加入任务队列
        if (remote) { // 如果是远程oj判题
            remoteJudgeDispatcher.sendTask(judge.getSubmitId(),
                    judge.getPid(),
                    judge.getDisplayPid(),
                    isContestSubmission,
                    false);
        } else {
            judgeDispatcher.sendTask(judge.getSubmitId(),
                    judge.getPid(),
                    isContestSubmission);
        }

        return judge;
    }

    public String submitProblemTestJudge(TestJudgeDTO testJudgeDto) throws AccessException,
            StatusFailException, StatusForbiddenException, StatusSystemErrorException {
        judgeValidator.validateTestJudgeInfo(testJudgeDto);
        // 需要获取一下该token对应用户的数据
        AccountProfile userRolesVo = (AccountProfile) SecurityUtils.getSubject().getPrincipal();

        String lockKey = Constants.Account.TEST_JUDGE_LOCK.getCode() + userRolesVo.getUid();
        SwitchConfig switchConfig = nacosSwitchConfig.getSwitchConfig();
        if (switchConfig.getDefaultSubmitInterval() > 0) {
            if (!redisUtils.isWithinRateLimit(lockKey, switchConfig.getDefaultSubmitInterval())) {
                throw new StatusForbiddenException("对不起，您使用在线调试过于频繁，请稍后再尝试！");
            }
        }

        Problem problem = problemEntityService.getById(testJudgeDto.getPid());
        if (problem == null) {
            throw new StatusFailException("当前题目不存在！不支持在线调试！");
        }

        String uniqueKey = "TEST_JUDGE_" + IdUtil.simpleUUID();
        TestJudgeReq testJudgeReq = new TestJudgeReq();
        testJudgeReq.setMemoryLimit(problem.getMemoryLimit())
                .setTimeLimit(problem.getTimeLimit())
                .setStackLimit(problem.getStackLimit())
                .setCode(testJudgeDto.getCode())
                .setLanguage(testJudgeDto.getLanguage())
                .setUniqueKey(uniqueKey)
                .setExpectedOutput(testJudgeDto.getExpectedOutput())
                .setTestCaseInput(testJudgeDto.getUserInput())
                .setProblemJudgeMode(problem.getJudgeMode())
                .setIsRemoveEndBlank(problem.getIsRemoveEndBlank() || problem.getIsRemote())
                .setIsFileIO(problem.getIsFileIO())
                .setIoReadFileName(problem.getIoReadFileName())
                .setIoWriteFileName(problem.getIoWriteFileName());
        String userExtraFile = problem.getUserExtraFile();
        if (!StringUtils.isEmpty(userExtraFile)) {
            testJudgeReq.setExtraFile((HashMap<String, String>) JSONUtil.toBean(userExtraFile, Map.class));
        }
        judgeDispatcher.sendTestJudgeTask(testJudgeReq);
        redisUtils.set(uniqueKey, TestJudgeRes.builder()
                .status(Constants.Judge.STATUS_PENDING.getStatus())
                .build(), 10 * 60);
        return uniqueKey;
    }

    @SuppressWarnings("unchecked")
    public String submitAiTestJudge(Long pid, String language, String code, String userInput, String expectedOutput)
            throws StatusFailException, StatusSystemErrorException {
        Problem problem = pid == null ? null : problemEntityService.getById(pid);
        if (problem == null) {
            throw new StatusFailException("当前题目不存在！不支持在线调试！");
        }
        if (StringUtils.isEmpty(code) || StringUtils.isEmpty(language)) {
            throw new StatusFailException("测试代码和语言不能为空");
        }
        String normalizedLanguage = normalizeAiTestLanguage(language);
        String uniqueKey = "AI_TEST_JUDGE_" + IdUtil.simpleUUID();
        int memLimit = problem.getMemoryLimit() == null ? 256 : Math.min(512, problem.getMemoryLimit());
        int timeLimit = problem.getTimeLimit() == null ? 2000 : Math.min(5000, problem.getTimeLimit());
        TestJudgeReq testJudgeReq = new TestJudgeReq();
        testJudgeReq.setMemoryLimit(memLimit)
                .setTimeLimit(timeLimit)
                .setStackLimit(problem.getStackLimit())
                .setCode(code)
                .setLanguage(normalizedLanguage)
                .setUniqueKey(uniqueKey)
                .setExpectedOutput(expectedOutput)
                .setTestCaseInput(userInput == null ? "" : userInput)
                .setProblemJudgeMode(problem.getJudgeMode())
                .setIsRemoveEndBlank(Boolean.TRUE.equals(problem.getIsRemoveEndBlank()) || Boolean.TRUE.equals(problem.getIsRemote()))
                .setIsFileIO(problem.getIsFileIO())
                .setIoReadFileName(problem.getIoReadFileName())
                .setIoWriteFileName(problem.getIoWriteFileName());
        String userExtraFile = problem.getUserExtraFile();
        if (!StringUtils.isEmpty(userExtraFile)) {
            testJudgeReq.setExtraFile((HashMap<String, String>) JSONUtil.toBean(userExtraFile, Map.class));
        }
        // Publish pending before enqueueing so a fast completion cannot be overwritten.
        if (!redisUtils.set(uniqueKey, TestJudgeRes.builder()
                .status(Constants.Judge.STATUS_PENDING.getStatus()).build(), 13)) {
            throw new StatusSystemErrorException("试跑状态暂不可用");
        }
        judgeDispatcher.sendTestJudgeTask(testJudgeReq);
        return uniqueKey;
    }


    public TestJudgeVO getTestJudgeResult(String testJudgeKey) throws StatusFailException {
        TestJudgeRes testJudgeRes = (TestJudgeRes) redisUtils.get(testJudgeKey);
        if (testJudgeRes == null) {
            throw new StatusFailException("查询错误！当前在线调试任务不存在！");
        }
        TestJudgeVO testJudgeVo = new TestJudgeVO();
        testJudgeVo.setStatus(testJudgeRes.getStatus());
        if (Constants.Judge.STATUS_PENDING.getStatus().equals(testJudgeRes.getStatus())) {
            return testJudgeVo;
        }
        testJudgeVo.setUserInput(testJudgeRes.getInput());
        testJudgeVo.setUserOutput(testJudgeRes.getStdout());
        testJudgeVo.setExpectedOutput(testJudgeRes.getExpectedOutput());
        testJudgeVo.setMemory(testJudgeRes.getMemory());
        testJudgeVo.setTime(testJudgeRes.getTime());
        testJudgeVo.setStderr(testJudgeRes.getStderr());
        testJudgeVo.setProblemJudgeMode(testJudgeRes.getProblemJudgeMode());
        redisUtils.del(testJudgeKey);
        return testJudgeVo;
    }


    /**
     * @MethodName resubmit
     * @Description 调用判题服务器提交失败超过60s后，用户点击按钮重新提交判题进入的方法
     * @Since 2021/2/12
     */
    @Transactional(rollbackFor = Exception.class)
    public Judge resubmit(Long submitId) throws StatusNotFoundException, StatusForbiddenException {

        Judge judge = judgeEntityService.getById(submitId);
        if (judge == null) {
            throw new StatusNotFoundException("此提交数据不存在！");
        }

        if (judge.getPaperRunId() != null) throw new StatusForbiddenException("请从套卷答卷查看和操作本次提交");
        if ("CodeforcesSync".equals(judge.getJudger())) throw new StatusForbiddenException("请使用 Codeforces 记录同步刷新判定");
        if (personalRemoteSubmissionGuard.managed(submitId)) throw new StatusForbiddenException("个人远程提交请使用结果核对入口，不会重新向源站提交代码");

        // 需要获取一下该token对应用户的数据
        AccountProfile userRolesVo = (AccountProfile) SecurityUtils.getSubject().getPrincipal();
        if (!Objects.equals(judge.getUid(), userRolesVo.getUid())){
            throw new StatusForbiddenException("非提交该评测的用户不可操作！");
        }

        QueryWrapper<Problem> problemQueryWrapper = new QueryWrapper<>();
        problemQueryWrapper.select("id", "is_remote", "problem_id")
                .eq("id", judge.getPid());
        Problem problem = problemEntityService.getOne(problemQueryWrapper);

        // 如果是非比赛题目
        if (judge.getCid() == 0) {
            // 重判前，需要将该题目对应记录表一并更新
            // 如果该题已经是AC通过状态，更新该题目的用户ac做题表 user_acproblem
            if (judge.getStatus().intValue() == Constants.Judge.STATUS_ACCEPTED.getStatus().intValue()) {
                QueryWrapper<UserAcproblem> userAcproblemQueryWrapper = new QueryWrapper<>();
                userAcproblemQueryWrapper.eq("submit_id", judge.getSubmitId());
                userAcproblemEntityService.remove(userAcproblemQueryWrapper);
            }
        } else {
            if (problem.getIsRemote()) {
                // 将对应比赛记录设置成默认值
                UpdateWrapper<ContestRecord> updateWrapper = new UpdateWrapper<>();
                updateWrapper.eq("submit_id", submitId).setSql("status=null,score=null");
                contestRecordEntityService.update(updateWrapper);
            } else {
                throw new StatusNotFoundException("错误！非vJudge题目在比赛过程无权限重新提交");
            }
        }

        boolean isHasSubmitIdRemoteRejudge = false;
        if (Objects.nonNull(judge.getVjudgeSubmitId()) &&
                (judge.getStatus().intValue() == Constants.Judge.STATUS_SUBMITTED_FAILED.getStatus()
                        || judge.getStatus().intValue() == Constants.Judge.STATUS_PENDING.getStatus()
                        || judge.getStatus().intValue() == Constants.Judge.STATUS_JUDGING.getStatus()
                        || judge.getStatus().intValue() == Constants.Judge.STATUS_COMPILING.getStatus()
                        || judge.getStatus().intValue() == Constants.Judge.STATUS_SYSTEM_ERROR.getStatus())) {
            isHasSubmitIdRemoteRejudge = true;
        }

        // 重新进入等待队列
        judge.setStatus(Constants.Judge.STATUS_PENDING.getStatus());
        judge.setVersion(judge.getVersion() + 1);
        judge.setErrorMessage(null)
                .setOiRankScore(null)
                .setScore(null)
                .setTime(null)
                .setJudger("")
                .setMemory(null);
        if (!judgeEntityService.updateById(judge)) {
            throw new StatusNotFoundException("此提交数据不存在！");
        }
        rejudgeDispatcher.enqueueAfterCommit(judge, problem, isHasSubmitIdRemoteRejudge);
        judge.setVjudgeUsername(null);
        judge.setVjudgePassword(null);
        judge.setVjudgeSubmitId(null);
        return judge;
    }


    /**
     * @MethodName getSubmission
     * @Description 获取单个提交记录的详情
     * @Since 2021/1/2
     */
    public SubmissionInfoVO getSubmission(Long submitId) throws StatusNotFoundException, StatusAccessDeniedException {

        Judge judge = judgeEntityService.getById(submitId);
        if (judge == null) {
            throw new StatusNotFoundException("此提交数据不存在！");
        }

        if (judge.getPaperRunId() != null) throw new StatusAccessDeniedException("请从套卷答卷查看和操作本次提交");
        Long virtualRunId = programmingVirtualManager.runForSubmission(submitId);
        if (virtualRunId != null) programmingVirtualManager.requireReadableRun(virtualRunId);

        AccountProfile userRolesVo = (AccountProfile) SecurityUtils.getSubject().getPrincipal();

        boolean isRoot = SecurityUtils.getSubject().hasRole("root"); // 是否为超级管理员

        // 清空vj信息
        judge.setVjudgeUsername(null);
        judge.setVjudgeSubmitId(null);
        judge.setVjudgePassword(null);

        // 超级管理员与题目管理员有权限查看代码
        // 如果不是本人或者并未分享代码，则不可查看
        // 当此次提交代码不共享
        // 比赛提交只有比赛创建者和root账号可看代码

        SubmissionInfoVO submissionInfoVo = new SubmissionInfoVO();

        if (judge.getCid() != 0) {
            if (userRolesVo == null) {
                throw new StatusAccessDeniedException("请先登录！");
            }
            Contest contest = contestEntityService.getById(judge.getCid());
            if (!isRoot && !userRolesVo.getUid().equals(contest.getUid())
                    && !(judge.getGid() != null && groupValidator.isGroupRoot(userRolesVo.getUid(), judge.getGid()))) {
                // 如果是比赛,那么还需要判断是否为封榜,比赛管理员和超级管理员可以有权限查看(ACM题目除外)
                if (contest.getType().intValue() == Constants.Contest.TYPE_OI.getCode()
                        && contestValidator.isSealRank(userRolesVo.getUid(), contest, true, false)) {
                    submissionInfoVo.setSubmission(new Judge().setStatus(Constants.Judge.STATUS_SUBMITTED_UNKNOWN_RESULT.getStatus()));
                    return submissionInfoVo;
                }
                // 不是本人的话不能查看代码、时间，空间，长度
                if (!userRolesVo.getUid().equals(judge.getUid())) {
                    judge.setCode(null);
                    // 如果还在比赛时间，不是本人不能查看时间，空间，长度，错误提示信息
                    if (contest.getStatus().intValue() == Constants.Contest.STATUS_RUNNING.getCode()) {
                        judge.setTime(null);
                        judge.setMemory(null);
                        judge.setLength(null);
                        judge.setErrorMessage("The contest is in progress. You are not allowed to view other people's error information.");
                    }
                }
            }

            // 团队比赛的提交代码 如果不是超管，需要检查网站是否开启隐藏代码功能
            if (!isRoot && contest.getIsGroup() && judge.getCode() != null) {
                try {
                    accessValidator.validateAccess(HOJAccessEnum.HIDE_NON_CONTEST_SUBMISSION_CODE);
                } catch (AccessException e) {
                    judge.setCode("Because the super administrator has enabled " +
                            "the function of not viewing the submitted code outside the contest of master station, \n" +
                            "the code of this submission details has been hidden.");
                }
            }

        } else {
            boolean isProblemAdmin = SecurityUtils.getSubject().hasRole("problem_admin");// 是否为题目管理员
            if (!judge.getShare()
                    && !isRoot
                    && !isProblemAdmin
                    && !(judge.getGid() != null
                    && groupValidator.isGroupRoot(userRolesVo.getUid(), judge.getGid()))) {
                if (userRolesVo != null) { // 当前是登陆状态
                    // 需要判断是否为当前登陆用户自己的提交代码
                    if (!judge.getUid().equals(userRolesVo.getUid())) {
                        judge.setCode(null);
                    }
                } else { // 不是登陆状态，就直接无权限查看代码
                    judge.setCode(null);
                }
            }
            // 比赛外的提交代码 如果不是超管或题目管理员，需要检查网站是否开启隐藏代码功能
            if (!isRoot && !isProblemAdmin && judge.getCode() != null) {
                try {
                    accessValidator.validateAccess(HOJAccessEnum.HIDE_NON_CONTEST_SUBMISSION_CODE);
                } catch (AccessException e) {
                    judge.setCode("Because the super administrator has enabled " +
                            "the function of not viewing the submitted code outside the contest of master station, \n" +
                            "the code of this submission details has been hidden.");
                }
            }
        }

        Problem problem = problemEntityService.getById(judge.getPid());

        // 只允许用户查看ce错误,sf错误，se错误信息提示
        if (judge.getStatus().intValue() != Constants.Judge.STATUS_COMPILE_ERROR.getStatus() &&
                judge.getStatus().intValue() != Constants.Judge.STATUS_SYSTEM_ERROR.getStatus() &&
                judge.getStatus().intValue() != Constants.Judge.STATUS_SUBMITTED_FAILED.getStatus()) {
            judge.setErrorMessage("The error message does not support viewing.");
        }
        judge.setIp(null);
        submissionInfoVo.setSubmission(judge);
        submissionInfoVo.setCodeShare(virtualRunId == null && Boolean.TRUE.equals(problem.getCodeShare()));

        return submissionInfoVo;

    }

    private static final Set<String> LOCAL_AI_TEST_LANGUAGES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "C++", "C++ With O2", "C++ 17", "C++ 17 With O2", "C++ 20", "C++ 20 With O2",
            "C", "C With O2", "Python3", "Python2", "PyPy3", "PyPy2", "Java", "Golang",
            "C#", "PHP", "JavaScript Node", "JavaScript V8", "Ruby", "Rust")));

    /** Normalize local or remote OJ language labels to JudgeServer's supported ME language names. */
    public static String normalizeAiTestLanguage(String language) throws StatusFailException {
        if (StringUtils.isEmpty(language)) {
            throw new StatusFailException("测试语言不能为空");
        }
        String trimmed = language.trim();
        if (LOCAL_AI_TEST_LANGUAGES.contains(trimmed)) {
            return trimmed;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.contains("kotlin") || lower.contains("scala") || lower.contains("haskell")
                || lower.contains("pascal") || lower.contains("delphi") || lower.contains("perl")
                || lower.contains("ocaml") || lower.contains("fortran")) {
            throw new StatusFailException("当前语言暂不支持本地沙箱试跑，已改用静态分析");
        }
        if (lower.contains("c++") || lower.contains("g++") || lower.contains("clang++") || lower.contains("visual c++")) {
            if (lower.contains("23") || lower.contains("20")) return "C++ 20 With O2";
            if (lower.contains("17")) return "C++ 17 With O2";
            return "C++ With O2";
        }
        if (lower.contains("pypy")) {
            return lower.contains("2") && !lower.contains("3") ? "PyPy2" : "PyPy3";
        }
        if (lower.contains("python")) {
            return lower.contains("2") && !lower.contains("3") ? "Python2" : "Python3";
        }
        if (lower.contains("javascript") || lower.contains("node")) {
            return lower.contains("v8") ? "JavaScript V8" : "JavaScript Node";
        }
        if (lower.contains("java")) return "Java";
        if (lower.startsWith("go") || lower.contains("golang")) return "Golang";
        if (lower.contains("rust")) return "Rust";
        if (lower.contains("c#") || lower.contains("csharp") || lower.contains("mono") || lower.contains(".net")) return "C#";
        if (lower.contains("php")) return "PHP";
        if (lower.contains("ruby")) return "Ruby";
        if (lower.contains("gcc") || lower.contains("clang") || lower.matches("^c(\\s.*|11|99|17|23)?$")) {
            return "C With O2";
        }
        throw new StatusFailException("当前语言暂不支持本地沙箱试跑，已改用静态分析");
    }

    /** Private practice-source projection for the authenticated student's own AI request. */
    public Judge ownPracticeSubmissionForAi(String uid, Long pid, Long submitId) {
        return ownPracticeSubmissionForAi(uid, pid, submitId, null);
    }

    public Judge ownPracticeSubmissionForAi(String uid, Long pid, Long submitId, Long groupId) {
        if (!SecurityUtils.getSubject().hasRole("root") && !SecurityUtils.getSubject().hasRole("problem_admin")) {
            try {
                accessValidator.validateAccess(HOJAccessEnum.HIDE_NON_CONTEST_SUBMISSION_CODE);
            } catch (AccessException e) {
                throw new ObjectiveException(403, "站点当前限制查看练习提交的源码");
            }
        }
        QueryWrapper<Judge> query = new QueryWrapper<Judge>()
                .select("submit_id", "code", "status", "language", "error_message")
                .eq("uid", uid).eq("pid", pid).eq("cid", 0).isNull("paper_run_id");
        if (groupId == null) query.isNull("gid");
        else query.eq("gid", groupId);
        if (submitId != null) query.eq("submit_id", submitId);
        else query.orderByDesc("submit_time", "submit_id");
        return judgeEntityService.getOne(query.last("LIMIT 1"), false);
    }

    /**
     * @MethodName updateSubmission
     * @Description 修改单个提交详情的分享权限
     * @Since 2021/1/2
     */
    public void updateSubmission(Judge judge) throws StatusForbiddenException, StatusFailException {

        if (judge == null || judge.getSubmitId() == null || judge.getShare() == null) {
            throw new StatusFailException("修改失败，请求参数错误！");
        }

        QueryWrapper<Judge> judgeQueryWrapper = new QueryWrapper<>();
        judgeQueryWrapper.select("submit_id", "cid", "uid", "paper_run_id")
                .eq("submit_id", judge.getSubmitId());

        Judge judgeInfo = judgeEntityService.getOne(judgeQueryWrapper);
        if (judgeInfo == null || judgeInfo.getPaperRunId() != null || programmingVirtualManager.runForSubmission(judge.getSubmitId()) != null) {
            throw new StatusForbiddenException("此提交不可分享");
        }

        // 需要获取一下该token对应用户的数据
        AccountProfile userRolesVo = (AccountProfile) SecurityUtils.getSubject().getPrincipal();

        if (!userRolesVo.getUid().equals(judgeInfo.getUid())) { // 判断该提交是否为当前用户的
            throw new StatusForbiddenException("对不起，您不能修改他人的代码分享权限！");
        }

        if (judgeInfo.getCid() != 0) { // 如果是比赛提交，不可分享！
            throw new StatusForbiddenException("对不起，您不能分享比赛题目的提交代码！");
        }
        UpdateWrapper<Judge> judgeUpdateWrapper = new UpdateWrapper<>();
        judgeUpdateWrapper.set("share", judge.getShare())
                .eq("submit_id", judge.getSubmitId());
        boolean isOk = judgeEntityService.update(judgeUpdateWrapper);
        if (!isOk) {
            throw new StatusFailException("修改代码权限失败！");
        }
    }

    /**
     * @MethodName getJudgeList
     * @Description 通用查询判题记录列表
     * @Since 2020/10/29
     */
    public IPage<JudgeVO> getJudgeList(Integer limit,
                                       Integer currentPage,
                                       Boolean onlyMine,
                                       String searchPid,
                                       Integer searchStatus,
                                       String searchUsername,
                                       Boolean completeProblemID,
                                       Long gid) throws StatusAccessDeniedException {
        // 页数，每页题数若为空，设置默认值
        if (currentPage == null || currentPage < 1) currentPage = 1;
        if (limit == null || limit < 1) limit = 30;

        String uid = null;
        // 只查看当前用户的提交
        if (onlyMine) {
            // 需要获取一下该token对应用户的数据（有token便能获取到）
            AccountProfile userRolesVo = (AccountProfile) SecurityUtils.getSubject().getPrincipal();

            if (userRolesVo == null) {
                throw new StatusAccessDeniedException("当前用户数据为空，请您重新登陆！");
            }
            uid = userRolesVo.getUid();
        }
        if (searchPid != null) {
            searchPid = searchPid.trim();
        }
        if (searchUsername != null) {
            searchUsername = searchUsername.trim();
        }

        return judgeEntityService.getCommonJudgeList(limit,
                currentPage,
                searchPid,
                searchStatus,
                searchUsername,
                uid,
                completeProblemID,
                gid);
    }


    /**
     * @MethodName checkJudgeResult
     * @Description 对提交列表状态为Pending和Judging的提交进行更新检查
     * @Since 2021/1/3
     */
    public HashMap<Long, Object> checkCommonJudgeResult(SubmitIdListDTO submitIdListDto) {
        List<Long> submitIds = submitIdListDto.getSubmitIds();
        if (CollectionUtils.isEmpty(submitIds)) {
            return new HashMap<>();
        }
        Long gid = submitIdListDto.getGid();
        if (gid != null) {
            AccountProfile viewer = (AccountProfile) SecurityUtils.getSubject().getPrincipal();
            if (viewer == null || (!SecurityUtils.getSubject().hasRole("root")
                    && !groupValidator.isGroupMember(viewer.getUid(), gid))) {
                return new HashMap<>();
            }
        }

        QueryWrapper<Judge> query = pollQuery(submitIds)
                .eq("cid", 0L).eq("cpid", 0L)
                .isNull(gid == null, "gid").eq(gid != null, "gid", gid);
        query.notExists("SELECT 1 FROM virtual_run_submission v WHERE v.submit_id=judge.submit_id");
        HashMap<Long, Object> result = new HashMap<>();
        for (Judge judge : judgeEntityService.list(query)) {
            result.put(judge.getSubmitId(), pollStatus(judge, true));
        }
        return result;
    }

    public HashMap<Long, Object> checkContestJudgeResult(SubmitIdListDTO submitIdListDto)
            throws StatusNotFoundException, StatusForbiddenException, StatusFailException {
        Long cid = submitIdListDto.getCid();
        if (cid == null) {
            throw new StatusNotFoundException("查询比赛id不能为空");
        }
        if (CollectionUtils.isEmpty(submitIdListDto.getSubmitIds())) {
            return new HashMap<>();
        }

        AccountProfile viewer = (AccountProfile) SecurityUtils.getSubject().getPrincipal();
        if (viewer == null) {
            throw new StatusForbiddenException("请先登录后查看比赛评测状态");
        }
        boolean isRoot = SecurityUtils.getSubject().hasRole("root");
        Contest contest = contestEntityService.getById(cid);
        contestValidator.validateContestAuth(contest, viewer, isRoot);

        String uid = viewer.getUid();
        boolean isContestAdmin = isRoot || uid.equals(contest.getUid())
                || (Boolean.TRUE.equals(contest.getIsGroup()) && groupValidator.isGroupRoot(uid, contest.getGid()));
        QueryWrapper<Judge> query = pollQuery(submitIdListDto.getSubmitIds()).eq("cid", cid);
        if (contestValidator.isSealRank(uid, contest, true, isRoot)) {
            boolean acm = Constants.Contest.TYPE_ACM.getCode().equals(contest.getType());
            query.and(visible -> visible.lt("submit_time", contest.getSealRankTime())
                    .or(acm, own -> own.eq("uid", uid)));
        }

        HashMap<Long, Object> result = new HashMap<>();
        for (Judge judge : judgeEntityService.list(query)) {
            result.put(judge.getSubmitId(), pollStatus(judge, isContestAdmin || uid.equals(judge.getUid())));
        }
        return result;
    }

    private QueryWrapper<Judge> pollQuery(List<Long> submitIds) {
        return new QueryWrapper<Judge>()
                .select("submit_id", "uid", "status", "score", "time", "memory", "judger", "is_manual")
                .in("submit_id", submitIds).isNull("paper_run_id");
    }

    private Map<String, Object> pollStatus(Judge judge, boolean showMetrics) {
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("status", judge.getStatus());
        status.put("score", judge.getScore());
        status.put("time", showMetrics ? judge.getTime() : null);
        status.put("memory", showMetrics ? judge.getMemory() : null);
        status.put("judger", judge.getJudger());
        status.put("isManual", judge.getIsManual());
        return status;
    }

    /**
     * @MethodName getJudgeCase
     * @Description 获得指定提交id的测试样例结果，暂不支持查看测试数据，只可看测试点结果，时间，空间，或者IO得分
     * @Since 2020/10/29
     */
    @GetMapping("/get-all-case-result")
    public JudgeCaseVO getALLCaseResult(Long submitId) throws StatusNotFoundException, StatusForbiddenException {

        Judge judge = judgeEntityService.getById(submitId);

        if (judge == null) {
            throw new StatusNotFoundException("此提交数据不存在！");
        }

        if (judge.getPaperRunId() != null) throw new StatusForbiddenException("请从套卷答卷查看和操作本次提交");
        Long virtualRunId = programmingVirtualManager.runForSubmission(submitId);
        if (virtualRunId != null) {
            try {
                programmingVirtualManager.requireReadableRun(virtualRunId);
            } catch (StatusAccessDeniedException denied) {
                throw new StatusForbiddenException(denied.getMessage());
            }
        }

        Problem problem = problemEntityService.getById(judge.getPid());

        // 如果该题不支持开放测试点结果查看
        if (!problem.getOpenCaseResult()) {
            return null;
        }

        AccountProfile userRolesVo = (AccountProfile) SecurityUtils.getSubject().getPrincipal();

        QueryWrapper<JudgeCase> wrapper = new QueryWrapper<>();
        if (judge.getCid() == 0) { // 非比赛提交
            if (userRolesVo == null) { // 没有登录
                wrapper.select("time", "memory", "score", "status", "user_output", "group_num", "seq", "mode");
            } else {
                boolean isRoot = SecurityUtils.getSubject().hasRole("root"); // 是否为超级管理员
                if (!isRoot
                        && !SecurityUtils.getSubject().hasRole("admin")
                        && !SecurityUtils.getSubject().hasRole("problem_admin")) { // 不是管理员
                    wrapper.select("time", "memory", "score", "status", "user_output", "group_num", "seq", "mode");
                }
            }
        } else { // 比赛提交
            if (userRolesVo == null) {
                throw new StatusForbiddenException("您还未登录！不可查看比赛提交的测试点详情！");
            }
            boolean isRoot = SecurityUtils.getSubject().hasRole("root"); // 是否为超级管理员
            if (!isRoot) {
                Contest contest = contestEntityService.getById(judge.getCid());
                // 如果不是比赛管理员 需要受到规则限制
                if (!contest.getUid().equals(userRolesVo.getUid()) ||
                        (contest.getIsGroup() && !groupValidator.isGroupRoot(userRolesVo.getUid(), contest.getGid()))) {
                    // ACM比赛期间强制禁止查看,比赛管理员除外（赛后恢复正常）
                    if (contest.getType().intValue() == Constants.Contest.TYPE_ACM.getCode()) {
                        if (contest.getStatus().intValue() == Constants.Contest.STATUS_RUNNING.getCode()) {
                            return null;
                        }
                    } else {
                        // 当前是oi比赛期间 同时处于封榜时间
                        if (contest.getSealRank() && contest.getStatus().intValue() == Constants.Contest.STATUS_RUNNING.getCode()
                                && contest.getSealRankTime().before(new Date())) {
                            return null;
                        }
                    }
                    wrapper.select("time", "memory", "score", "status", "user_output", "group_num", "seq", "mode");
                }
            }
        }

        wrapper.eq("submit_id", submitId);

        if (!problem.getIsRemote()) {
            wrapper.last("order by seq asc");
        }
        // 当前所有测试点只支持 空间 时间 状态码 IO得分 和错误信息提示查看而已
        List<JudgeCase> judgeCaseList = judgeCaseEntityService.list(wrapper);
        JudgeCaseVO judgeCaseVo = new JudgeCaseVO();
        if (!CollectionUtils.isEmpty(judgeCaseList)) {
            String mode = judgeCaseList.get(0).getMode();
            Constants.JudgeCaseMode judgeCaseMode = Constants.JudgeCaseMode.getJudgeCaseMode(mode);
            switch (judgeCaseMode) {
                case DEFAULT:
                case ERGODIC_WITHOUT_ERROR:
                    judgeCaseVo.setJudgeCaseList(judgeCaseList);
                    break;
                case SUBTASK_AVERAGE:
                case SUBTASK_LOWEST:
                    judgeCaseVo.setSubTaskJudgeCaseVoList(buildSubTaskDetail(judgeCaseList, judgeCaseMode));
                    break;
            }
            judgeCaseVo.setJudgeCaseMode(judgeCaseMode.getMode());
        } else {
            judgeCaseVo.setJudgeCaseList(judgeCaseList);
            judgeCaseVo.setJudgeCaseMode(Constants.JudgeCaseMode.DEFAULT.getMode());
        }
        return judgeCaseVo;
    }

    private List<SubTaskJudgeCaseVO> buildSubTaskDetail(List<JudgeCase> judgeCaseList, Constants.JudgeCaseMode judgeCaseMode) {
        List<SubTaskJudgeCaseVO> subTaskJudgeCaseVOS = new ArrayList<>();
        LinkedHashMap<Integer, List<JudgeCase>> groupJudgeCaseMap = judgeCaseList.stream()
                .sorted(Comparator.comparingInt(JudgeCase::getGroupNum).thenComparingInt(JudgeCase::getSeq))
                .collect(Collectors.groupingBy(JudgeCase::getGroupNum, LinkedHashMap::new, Collectors.toList()));
        if (judgeCaseMode == Constants.JudgeCaseMode.SUBTASK_AVERAGE) {
            for (Map.Entry<Integer, List<JudgeCase>> entry : groupJudgeCaseMap.entrySet()) {
                int sumScore = 0;
                boolean hasNotACJudgeCase = false;
                int acCount = 0;
                for (JudgeCase judgeCase : entry.getValue()) {
                    sumScore += judgeCase.getScore();
                    if (!Objects.equals(Constants.Judge.STATUS_ACCEPTED.getStatus(), judgeCase.getStatus())) {
                        hasNotACJudgeCase = true;
                    } else {
                        acCount++;
                    }
                }
                SubTaskJudgeCaseVO subTaskJudgeCaseVo = new SubTaskJudgeCaseVO();
                subTaskJudgeCaseVo.setGroupNum(entry.getKey());
                subTaskJudgeCaseVo.setSubtaskDetailList(entry.getValue());
                subTaskJudgeCaseVo.setAc(acCount);
                subTaskJudgeCaseVo.setTotal(entry.getValue().size());
                int score = (int) Math.round(sumScore * 1.0 / entry.getValue().size());
                subTaskJudgeCaseVo.setScore(score);
                if (hasNotACJudgeCase) {
                    if (score == 0){
                        subTaskJudgeCaseVo.setStatus(Constants.Judge.STATUS_WRONG_ANSWER.getStatus());
                    }else{
                        subTaskJudgeCaseVo.setStatus(Constants.Judge.STATUS_PARTIAL_ACCEPTED.getStatus());
                    }
                } else {
                    subTaskJudgeCaseVo.setStatus(Constants.Judge.STATUS_ACCEPTED.getStatus());
                }
                subTaskJudgeCaseVOS.add(subTaskJudgeCaseVo);
            }
        } else {
            for (Map.Entry<Integer, List<JudgeCase>> entry : groupJudgeCaseMap.entrySet()) {
                int minScore = 2147483647;
                JudgeCase finalResJudgeCase = null;
                int acCount = 0;
                for (JudgeCase judgeCase : entry.getValue()) {
                    if (!Constants.Judge.STATUS_CANCELLED.getStatus().equals(judgeCase.getStatus())) {
                        if (judgeCase.getScore() < minScore) {
                            finalResJudgeCase = judgeCase;
                            minScore = judgeCase.getScore();
                        }
                        if (Objects.equals(Constants.Judge.STATUS_ACCEPTED.getStatus(), judgeCase.getStatus())) {
                            acCount++;
                        }
                    }
                }
                SubTaskJudgeCaseVO subTaskJudgeCaseVo = new SubTaskJudgeCaseVO();
                subTaskJudgeCaseVo.setGroupNum(entry.getKey());
                subTaskJudgeCaseVo.setAc(acCount);
                subTaskJudgeCaseVo.setTotal(entry.getValue().size());
                if (finalResJudgeCase != null) {
                    subTaskJudgeCaseVo.setMemory(finalResJudgeCase.getMemory());
                    subTaskJudgeCaseVo.setScore(finalResJudgeCase.getScore());
                    subTaskJudgeCaseVo.setTime(finalResJudgeCase.getTime());
                    subTaskJudgeCaseVo.setStatus(finalResJudgeCase.getStatus());
                }
                subTaskJudgeCaseVo.setSubtaskDetailList(entry.getValue());
                subTaskJudgeCaseVOS.add(subTaskJudgeCaseVo);
            }
        }
        return subTaskJudgeCaseVOS;
    }
}
