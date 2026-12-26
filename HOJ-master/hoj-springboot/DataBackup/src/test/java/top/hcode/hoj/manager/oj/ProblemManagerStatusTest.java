package top.hcode.hoj.manager.oj;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.dao.contest.ContestEntityService;
import top.hcode.hoj.dao.judge.JudgeEntityService;
import top.hcode.hoj.pojo.dto.PidListDTO;
import top.hcode.hoj.pojo.entity.contest.Contest;
import top.hcode.hoj.pojo.entity.judge.Judge;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.utils.Constants;
import top.hcode.hoj.validator.ContestValidator;

import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ProblemManagerStatusTest {
    private static final long START = 100_000L;
    private static final long END = 200_000L;
    private static final int AC = Constants.Judge.STATUS_ACCEPTED.getStatus();
    private static final int WA = Constants.Judge.STATUS_WRONG_ANSWER.getStatus();
    private ProblemManager manager;
    private JudgeEntityService judges;
    private ContestEntityService contests;
    private ContestValidator validator;

    @BeforeEach
    void setUp() {
        Subject subject = mock(Subject.class);
        AccountProfile account = mock(AccountProfile.class);
        when(account.getUid()).thenReturn("fixture-uid");
        when(subject.getPrincipal()).thenReturn(account);
        ThreadContext.bind(subject);

        manager = new ProblemManager();
        judges = mock(JudgeEntityService.class);
        contests = mock(ContestEntityService.class);
        validator = mock(ContestValidator.class);
        ContestUpsolveManager upsolve = mock(ContestUpsolveManager.class);
        when(upsolve.personalProgress(any(), any())).thenReturn(Collections.emptyMap());
        ReflectionTestUtils.setField(manager, "judgeEntityService", judges);
        ReflectionTestUtils.setField(manager, "contestEntityService", contests);
        ReflectionTestUtils.setField(manager, "contestValidator", validator);
        ReflectionTestUtils.setField(manager, "contestUpsolveManager", upsolve);
    }

    @AfterEach
    void clearSubject() {
        ThreadContext.unbindSubject();
    }

    @Test
    void acmBadgeCountsOnlyAcceptedSubmissionsInsideTheContestWindow() throws Exception {
        when(contests.getById(10L)).thenReturn(contest(Constants.Contest.TYPE_ACM.getCode()));
        when(judges.list(any(Wrapper.class))).thenReturn(Arrays.asList(
                submission(1L, AC, END), submission(1L, WA, END - 1), submission(2L, WA, START + 1),
                submission(2L, AC, START), submission(1L, AC, START - 1)));

        Map<Long, Object> statuses = manager.getUserProblemStatus(request(true, 1L, 2L, 3L));

        assertEquals(AC, status(statuses, 1L).get("status"));
        assertEquals(false, status(statuses, 1L).get("acceptedInContest"));
        assertEquals(true, status(statuses, 2L).get("acceptedInContest"));
        assertEquals(false, status(statuses, 3L).get("acceptedInContest"));
    }

    @Test
    void sealedOiResponseHidesTheVerdictAndScore() throws Exception {
        Contest contest = contest(Constants.Contest.TYPE_OI.getCode());
        when(contests.getById(10L)).thenReturn(contest);
        when(validator.isSealRank("fixture-uid", contest, false, false)).thenReturn(true);
        when(judges.list(any(Wrapper.class))).thenReturn(Collections.singletonList(submission(1L, AC, START).setScore(100)));

        Map<?, ?> status = status(manager.getUserProblemStatus(request(true, 1L)), 1L);

        assertEquals(Constants.Judge.STATUS_SUBMITTED_UNKNOWN_RESULT.getStatus(), status.get("status"));
        assertNull(status.get("score"));
        assertFalse(status.containsKey("acceptedInContest"));
    }

    @Test
    void practiceRemainsSolvedAfterALaterWrongAnswer() throws Exception {
        when(judges.list(any(Wrapper.class))).thenReturn(Arrays.asList(submission(1L, WA, END), submission(1L, AC, START)));

        Map<?, ?> status = status(manager.getUserProblemStatus(request(false, 1L)), 1L);

        assertEquals(AC, status.get("status"));
    }

    private Contest contest(int type) {
        return new Contest().setType(type).setStartTime(new Date(START)).setEndTime(new Date(END)).setAllowEndSubmit(true);
    }

    private Judge submission(long pid, int status, long submittedAt) {
        return new Judge().setPid(pid).setStatus(status).setSubmitTime(new Date(submittedAt));
    }

    private PidListDTO request(boolean contest, Long... pids) {
        return new PidListDTO().setPidList(Arrays.asList(pids)).setIsContestProblemList(contest).setCid(10L).setContainsEnd(true);
    }

    private Map<?, ?> status(Map<Long, Object> statuses, long pid) {
        return (Map<?, ?>) statuses.get(pid);
    }
}
