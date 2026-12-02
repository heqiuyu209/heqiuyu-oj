package top.hcode.hoj.judge;

import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.dao.contest.ContestRecordEntityService;
import top.hcode.hoj.dao.judge.JudgeCaseEntityService;
import top.hcode.hoj.dao.judge.JudgeEntityService;
import top.hcode.hoj.dao.problem.ProblemEntityService;
import top.hcode.hoj.dao.user.UserAcproblemEntityService;
import top.hcode.hoj.judge.remote.PersonalRemoteSubmissionGuard;
import top.hcode.hoj.judge.remote.RemoteJudgeDispatcher;
import top.hcode.hoj.judge.self.JudgeDispatcher;
import top.hcode.hoj.manager.admin.rejudge.RejudgeManager;
import top.hcode.hoj.manager.oj.JudgeManager;
import top.hcode.hoj.pojo.entity.judge.Judge;
import top.hcode.hoj.pojo.entity.problem.Problem;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.utils.Constants;

import java.sql.Connection;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RejudgeDispatchTest {
    private static final int ACCEPTED = Constants.Judge.STATUS_ACCEPTED.getStatus();
    private static final int WRONG_ANSWER = Constants.Judge.STATUS_WRONG_ANSWER.getStatus();
    private static final int TIME_LIMIT = Constants.Judge.STATUS_TIME_LIMIT_EXCEEDED.getStatus();
    private static final int PENDING = Constants.Judge.STATUS_PENDING.getStatus();
    private static final int FAILED = Constants.Judge.STATUS_SUBMITTED_FAILED.getStatus();

    private final JudgeDispatcher local = mock(JudgeDispatcher.class);
    private final RemoteJudgeDispatcher remote = mock(RemoteJudgeDispatcher.class);
    private final JudgeEntityService judges = mock(JudgeEntityService.class);
    private final ContestRecordEntityService records = mock(ContestRecordEntityService.class);
    private final Problem problem = new Problem().setIsRemote(false).setProblemId("source-101");
    private Connection database;
    private JdbcTemplate jdbc;
    private TransactionTemplate transactions;
    private JudgeManager user;
    private RejudgeManager admin;

    @BeforeEach
    void setUp() throws Exception {
        DriverManagerDataSource source = new DriverManagerDataSource("jdbc:h2:mem:rejudge-" + UUID.randomUUID(), "sa", "");
        database = source.getConnection();
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE judge_state (id BIGINT PRIMARY KEY, cid BIGINT, verdict INT, version INT, remote_id BIGINT)");
        DataSourceTransactionManager txManager = new DataSourceTransactionManager(source);
        transactions = new TransactionTemplate(txManager);

        ProblemEntityService problems = mock(ProblemEntityService.class);
        when(problems.getOne(any())).thenReturn(problem);
        when(judges.getById(anyLong())).thenAnswer(call -> load(call.getArgument(0)));
        when(judges.list(any())).thenAnswer(call ->
                jdbc.queryForList("SELECT id FROM judge_state ORDER BY id", Long.class).stream()
                        .map(this::load).collect(Collectors.toList()));
        when(judges.updateById(any(Judge.class))).thenAnswer(call -> update(call.getArgument(0)));
        when(judges.updateBatchById(anyList())).thenAnswer(call -> {
            List<Judge> entries = call.getArgument(0);
            return entries.stream().allMatch(this::update);
        });
        when(records.update(any())).thenReturn(true);
        RejudgeDispatcher dispatcher = new RejudgeDispatcher(local, remote, txManager);

        JudgeManager userTarget = new JudgeManager();
        RejudgeManager adminTarget = new RejudgeManager();
        for (Object manager : new Object[]{userTarget, adminTarget}) {
            ReflectionTestUtils.setField(manager, "judgeEntityService", judges);
            ReflectionTestUtils.setField(manager, "problemEntityService", problems);
            ReflectionTestUtils.setField(manager, "contestRecordEntityService", records);
            ReflectionTestUtils.setField(manager, "rejudgeDispatcher", dispatcher);
            ReflectionTestUtils.setField(manager, "personalRemoteSubmissionGuard", mock(PersonalRemoteSubmissionGuard.class));
            ReflectionTestUtils.setField(manager, "userAcproblemEntityService", mock(UserAcproblemEntityService.class));
        }
        ReflectionTestUtils.setField(adminTarget, "judgeCaseEntityService", mock(JudgeCaseEntityService.class));
        user = transactional(userTarget, txManager);
        admin = transactional(adminTarget, txManager);

        AccountProfile student = new AccountProfile();
        student.setUid("student");
        Subject subject = mock(Subject.class);
        when(subject.getPrincipal()).thenReturn(student);
        ThreadContext.bind(subject);
    }

    @AfterEach
    void tearDown() throws Exception {
        ThreadContext.unbindSubject();
        if (database != null) {
            database.close();
        }
    }

    @Test
    void userResubmissionPresentsCommittedStateAndPersistsDispatcherFailure() throws Exception {
        seed(1L, 0L, ACCEPTED, null);
        doAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            assertEquals(Integer.valueOf(PENDING), load(1L).getStatus());
            assertEquals(Integer.valueOf(2), load(1L).getVersion());
            jdbc.update("UPDATE judge_state SET verdict=? WHERE id=1", FAILED);
            return null;
        }).when(local).sendTask(1L, 9L, false);

        user.resubmit(1L);

        verify(local).sendTask(1L, 9L, false);
        assertEquals(Integer.valueOf(FAILED), load(1L).getStatus());
        verifyNoInteractions(remote);
    }

    @Test
    void contestBatchMakesAllPreviousVerdictsPendingBeforeDispatch() throws Exception {
        seed(1L, 7L, ACCEPTED, null);
        seed(2L, 7L, WRONG_ANSWER, null);
        seed(3L, 7L, TIME_LIMIT, null);
        doAnswer(call -> {
            for (long id = 1; id <= 3; id++) {
                assertEquals(Integer.valueOf(PENDING), load(id).getStatus());
            }
            return null;
        }).when(local).sendTask(anyLong(), anyLong(), any());

        admin.rejudgeContestProblem(7L, 9L);

        verify(local).sendTask(1L, 9L, true);
        verify(local).sendTask(2L, 9L, true);
        verify(local).sendTask(3L, 9L, true);
        verifyNoInteractions(remote);
    }

    @Test
    void rollingBackTheOuterTransactionDiscardsTheBatchAndItsDispatch() {
        seed(1L, 7L, WRONG_ANSWER, null);

        transactions.executeWithoutResult(status -> {
            try {
                admin.rejudgeContestProblem(7L, 9L);
            } catch (StatusFailException e) {
                throw new IllegalStateException(e);
            }
            verifyNoInteractions(local, remote);
            status.setRollbackOnly();
        });

        assertEquals(Integer.valueOf(WRONG_ANSWER), load(1L).getStatus());
        verifyNoInteractions(local, remote);
    }

    @Test
    void singleAdministrativeRejudgeRollsBackOnResetFailure() {
        seed(1L, 7L, WRONG_ANSWER, null);
        when(records.update(any())).thenReturn(false);

        assertThrows(StatusFailException.class, () -> admin.rejudge(1L));

        assertEquals(Integer.valueOf(WRONG_ANSWER), load(1L).getStatus());
        assertEquals(Integer.valueOf(1), load(1L).getVersion());
        verifyNoInteractions(local, remote);
    }

    @Test
    void remoteRejudgeKeepsTheOriginalReuseMode() throws Exception {
        problem.setIsRemote(true);
        seed(1L, 7L, FAILED, 300L);
        seed(2L, 7L, TIME_LIMIT, 400L);

        admin.rejudgeContestProblem(7L, 9L);

        verify(remote).sendTask(1L, 9L, "source-101", true, true);
        verify(remote).sendTask(2L, 9L, "source-101", true, false);
        verifyNoInteractions(local);
    }

    private void seed(long id, long cid, int verdict, Long remoteId) {
        jdbc.update("INSERT INTO judge_state VALUES (?,?,?,1,?)", id, cid, verdict, remoteId);
    }

    private Judge load(long id) {
        return jdbc.queryForObject("SELECT * FROM judge_state WHERE id=?", (row, index) -> new Judge()
                .setSubmitId(row.getLong("id")).setPid(9L).setCid(row.getLong("cid")).setUid("student")
                .setStatus(row.getInt("verdict")).setVersion(row.getInt("version"))
                .setVjudgeSubmitId((Long) row.getObject("remote_id")), id);
    }

    private boolean update(Judge judge) {
        return jdbc.update("UPDATE judge_state SET verdict=?,version=? WHERE id=?",
                judge.getStatus(), judge.getVersion(), judge.getSubmitId()) == 1;
    }

    @SuppressWarnings("unchecked")
    private <T> T transactional(T target, DataSourceTransactionManager manager) {
        ProxyFactory proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        return (T) proxy.getProxy();
    }
}
