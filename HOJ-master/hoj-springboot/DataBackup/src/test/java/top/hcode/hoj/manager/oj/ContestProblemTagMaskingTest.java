package top.hcode.hoj.manager.oj;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.dao.contest.ContestEntityService;
import top.hcode.hoj.dao.contest.ContestProblemEntityService;
import top.hcode.hoj.dao.judge.JudgeEntityService;
import top.hcode.hoj.dao.problem.CodeTemplateEntityService;
import top.hcode.hoj.dao.problem.LanguageEntityService;
import top.hcode.hoj.dao.problem.ProblemEntityService;
import top.hcode.hoj.dao.problem.ProblemLanguageEntityService;
import top.hcode.hoj.dao.problem.ProblemTagEntityService;
import top.hcode.hoj.dao.problem.TagEntityService;
import top.hcode.hoj.dao.user.UserInfoEntityService;
import top.hcode.hoj.manager.oj.ai.AiAccessGuard;
import top.hcode.hoj.pojo.entity.contest.Contest;
import top.hcode.hoj.pojo.entity.contest.ContestProblem;
import top.hcode.hoj.pojo.entity.problem.Problem;
import top.hcode.hoj.pojo.entity.problem.ProblemTag;
import top.hcode.hoj.pojo.entity.problem.Tag;
import top.hcode.hoj.pojo.vo.ProblemCountVO;
import top.hcode.hoj.pojo.vo.ProblemInfoVO;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.utils.Constants;
import top.hcode.hoj.validator.ContestValidator;
import top.hcode.hoj.validator.GroupValidator;

import java.util.Collections;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ContestProblemTagMaskingTest {
    private static final long CONTEST_ID = 10L;
    private static final long PROBLEM_ID = 20L;
    private static final long CONTEST_PROBLEM_ID = 30L;

    private final ContestManager manager = new ContestManager();
    private final ContestEntityService contestEntityService = mock(ContestEntityService.class);
    private final ContestProblemEntityService contestProblemEntityService = mock(ContestProblemEntityService.class);
    private final ProblemEntityService problemEntityService = mock(ProblemEntityService.class);
    private final ProblemTagEntityService problemTagEntityService = mock(ProblemTagEntityService.class);
    private final TagEntityService tagEntityService = mock(TagEntityService.class);
    private final ContestValidator contestValidator = mock(ContestValidator.class);
    private final Subject subject = mock(Subject.class);
    private final AccountProfile profile = new AccountProfile();

    private Contest contest;
    private Problem problem;

    @BeforeEach
    void setUp() {
        profile.setUid("student-uid");
        profile.setUsername("student");
        when(subject.getPrincipal()).thenReturn(profile);
        ThreadContext.bind(subject);

        contest = new Contest()
                .setId(CONTEST_ID)
                .setUid("creator-uid")
                .setIsGroup(false)
                .setStartTime(new Date(1000L))
                .setEndTime(new Date(5000L))
                .setStatus(Constants.Contest.STATUS_RUNNING.getCode());
        ContestProblem contestProblem = new ContestProblem()
                .setId(CONTEST_PROBLEM_ID)
                .setCid(CONTEST_ID)
                .setPid(PROBLEM_ID)
                .setDisplayId("A")
                .setDisplayTitle("Problem A");
        problem = new Problem()
                .setId(PROBLEM_ID)
                .setAuth(1)
                .setSource("CF")
                .setAuthor("setter")
                .setDifficulty(2);

        when(contestEntityService.getById(CONTEST_ID)).thenReturn(contest);
        when(contestProblemEntityService.getOne(any(Wrapper.class))).thenReturn(contestProblem);
        when(problemEntityService.getById(PROBLEM_ID)).thenReturn(problem);
        when(contestValidator.isSealRank(any(), eq(contest), anyBoolean(), anyBoolean())).thenReturn(false);

        ProblemLanguageEntityService problemLanguageEntityService = mock(ProblemLanguageEntityService.class);
        when(problemLanguageEntityService.list(any(Wrapper.class))).thenReturn(Collections.emptyList());
        LanguageEntityService languageEntityService = mock(LanguageEntityService.class);
        when(languageEntityService.listByIds(any())).thenReturn(Collections.emptyList());
        UserInfoEntityService userInfoEntityService = mock(UserInfoEntityService.class);
        when(userInfoEntityService.getSuperAdminUidList()).thenReturn(new java.util.ArrayList<String>());
        JudgeEntityService judgeEntityService = mock(JudgeEntityService.class);
        when(judgeEntityService.getContestProblemCount(any(), any(), any(), any(), any(), any()))
                .thenReturn(new ProblemCountVO());
        CodeTemplateEntityService codeTemplateEntityService = mock(CodeTemplateEntityService.class);
        when(codeTemplateEntityService.list(any(Wrapper.class))).thenReturn(Collections.emptyList());

        when(problemTagEntityService.list(any(Wrapper.class)))
                .thenReturn(Collections.singletonList(new ProblemTag().setPid(PROBLEM_ID).setTid(99L)));
        when(tagEntityService.listByIds(Collections.singletonList(99L)))
                .thenReturn(Collections.singletonList(new Tag().setId(99L).setName("dp")));

        ReflectionTestUtils.setField(manager, "contestEntityService", contestEntityService);
        ReflectionTestUtils.setField(manager, "contestProblemEntityService", contestProblemEntityService);
        ReflectionTestUtils.setField(manager, "problemEntityService", problemEntityService);
        ReflectionTestUtils.setField(manager, "problemTagEntityService", problemTagEntityService);
        ReflectionTestUtils.setField(manager, "tagEntityService", tagEntityService);
        ReflectionTestUtils.setField(manager, "problemLanguageEntityService", problemLanguageEntityService);
        ReflectionTestUtils.setField(manager, "languageEntityService", languageEntityService);
        ReflectionTestUtils.setField(manager, "userInfoEntityService", userInfoEntityService);
        ReflectionTestUtils.setField(manager, "judgeEntityService", judgeEntityService);
        ReflectionTestUtils.setField(manager, "codeTemplateEntityService", codeTemplateEntityService);
        ReflectionTestUtils.setField(manager, "contestValidator", contestValidator);
        ReflectionTestUtils.setField(manager, "groupValidator", mock(GroupValidator.class));
        ReflectionTestUtils.setField(manager, "aiAccessGuard", mock(AiAccessGuard.class));
    }

    @AfterEach
    void tearDown() {
        ThreadContext.unbindSubject();
    }

    @Test
    void runningContestHidesTagsAndMetaForNonAdmin() throws Exception {
        ProblemInfoVO result = manager.getContestProblemDetails(CONTEST_ID, "A", false);

        assertTrue(result.getTags().isEmpty());
        assertNull(result.getProblem().getSource());
        assertNull(result.getProblem().getAuthor());
        assertNull(result.getProblem().getDifficulty());
        verifyNoInteractions(problemTagEntityService, tagEntityService);
    }

    @Test
    void endedContestStillHidesTagsForNonAdmin() throws Exception {
        contest.setStatus(Constants.Contest.STATUS_ENDED.getCode());

        ProblemInfoVO result = manager.getContestProblemDetails(CONTEST_ID, "A", false);

        assertTrue(result.getTags().isEmpty());
        assertEquals("CF", result.getProblem().getSource());
        verifyNoInteractions(problemTagEntityService, tagEntityService);
    }

    @Test
    void runningContestStillReturnsTagsForRootAdmin() throws Exception {
        when(subject.hasRole("root")).thenReturn(true);

        ProblemInfoVO result = manager.getContestProblemDetails(CONTEST_ID, "A", false);

        assertEquals(1, result.getTags().size());
        assertEquals("dp", result.getTags().get(0).getName());
    }

    @Test
    void endedContestStillReturnsTagsForContestCreator() throws Exception {
        contest.setStatus(Constants.Contest.STATUS_ENDED.getCode());
        profile.setUid("creator-uid");

        ProblemInfoVO result = manager.getContestProblemDetails(CONTEST_ID, "A", false);

        assertEquals(1, result.getTags().size());
        assertEquals("dp", result.getTags().get(0).getName());
    }
}
