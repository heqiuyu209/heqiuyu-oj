package top.hcode.hoj.manager.oj;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.shiro.mgt.DefaultSecurityManager;
import org.apache.shiro.realm.SimpleAccountRealm;
import org.apache.shiro.subject.SimplePrincipalCollection;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.exception.StatusForbiddenException;
import top.hcode.hoj.dao.judge.JudgeEntityService;
import top.hcode.hoj.dao.problem.ProblemEntityService;
import top.hcode.hoj.manager.oj.ai.AiAccessGuard;
import top.hcode.hoj.manager.oj.ai.AiProblemAuthorManager;
import top.hcode.hoj.manager.oj.ai.AiProviderClient;
import top.hcode.hoj.manager.oj.ai.AiSecretStore;
import top.hcode.hoj.manager.oj.ai.AiSharedModelService;
import top.hcode.hoj.manager.oj.external.CodeforcesTrainingImportManager;
import top.hcode.hoj.manager.oj.external.CodeforcesVirtualResults;
import top.hcode.hoj.manager.oj.external.RemoteSubmitPolicyValidator;
import top.hcode.hoj.pojo.dto.AiAuthorDTO;
import top.hcode.hoj.pojo.dto.MixedContestDTO;
import top.hcode.hoj.pojo.dto.PaperDTO;
import top.hcode.hoj.pojo.dto.SubmitJudgeDTO;
import top.hcode.hoj.pojo.entity.contest.Contest;
import top.hcode.hoj.pojo.entity.judge.Judge;
import top.hcode.hoj.pojo.entity.problem.Problem;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.validator.ContestValidator;
import top.hcode.hoj.validator.JudgeValidator;
import top.hcode.hoj.validator.TrainingValidator;

import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class WaveCSecurityHardeningTest {

    @Test
    void vpSaveLocalRejectsRemoteProblemWhenPublicPoolDisabled() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:vp_policy_" + System.nanoTime() + ";MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE user_info (uuid VARCHAR(32) PRIMARY KEY, status INT)");
        jdbc.execute("CREATE TABLE contest (id BIGINT PRIMARY KEY, gid BIGINT, title VARCHAR(100), type INT, oi_rank_score_type VARCHAR(16), start_time TIMESTAMP, end_time TIMESTAMP, status INT)");
        jdbc.execute("CREATE TABLE contest_paper (contest_id BIGINT PRIMARY KEY)");
        jdbc.execute("CREATE TABLE contest_problem (id BIGINT PRIMARY KEY, cid BIGINT, pid BIGINT, display_id VARCHAR(32))");
        jdbc.execute("CREATE TABLE problem (id BIGINT PRIMARY KEY, problem_id VARCHAR(32), title VARCHAR(100), is_remote BOOLEAN, io_score INT, auth INT)");
        jdbc.execute("CREATE TABLE contest_virtual_run (id BIGINT PRIMARY KEY, uid VARCHAR(32), cid BIGINT, tid BIGINT, program_kind TINYINT, cf_round_id INT, started_at TIMESTAMP, ends_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE virtual_run_problem (run_id BIGINT, slot_id INT, display_id VARCHAR(32), pid BIGINT)");
        jdbc.execute("CREATE TABLE virtual_run_submission (run_id BIGINT, slot_id INT, submit_id BIGINT, submitted_at TIMESTAMP)");
        long now = System.currentTimeMillis();
        jdbc.update("INSERT INTO user_info VALUES ('alice', 0)");
        jdbc.update("INSERT INTO contest VALUES (99, NULL, 'CF Mirror', 0, 'Recent', ?, ?, 0)",
                new Date(now - 7200_000), new Date(now + 3600_000));
        jdbc.update("INSERT INTO problem VALUES (500, 'CF-1A', 'Theatre', TRUE, 100, 1)");
        jdbc.update("INSERT INTO contest_problem VALUES (1, 99, 500, 'A')");
        jdbc.update("INSERT INTO contest_virtual_run VALUES (10, 'alice', 99, NULL, 0, NULL, ?, ?)",
                new Date(now - 60_000), new Date(now + 3600_000));
        jdbc.update("INSERT INTO virtual_run_problem VALUES (10, 1, 'A', 500)");

        ProblemEntityService problems = mock(ProblemEntityService.class);
        Problem remoteProblem = new Problem().setId(500L).setProblemId("CF-1A").setAuth(1).setIsRemote(true);
        when(problems.getById(500L)).thenReturn(remoteProblem);

        ContestValidator contestValidator = mock(ContestValidator.class);
        PlatformTransactionManager tx = new PlatformTransactionManager() {
            @Override public TransactionStatus getTransaction(org.springframework.transaction.TransactionDefinition def) { return new SimpleTransactionStatus(); }
            @Override public void commit(TransactionStatus status) {}
            @Override public void rollback(TransactionStatus status) {}
        };
        ProgrammingVirtualManager manager = new ProgrammingVirtualManager(
                jdbc, tx, contestValidator, mock(TrainingValidator.class),
                mock(CodeforcesTrainingImportManager.class), mock(CodeforcesVirtualResults.class),
                mock(JudgeValidator.class), mock(JudgeEntityService.class), problems);
        RemoteSubmitPolicyValidator validator = mock(RemoteSubmitPolicyValidator.class);
        doThrow(new ObjectiveException(403, "公共池已关闭")).when(validator)
                .requireAllowed(eq(RemoteSubmitPolicyValidator.PUBLIC), eq(99L), eq(null));
        ReflectionTestUtils.setField(manager, "remoteSubmitPolicyValidator", validator);

        SimpleAccountRealm realm = new SimpleAccountRealm();
        realm.addAccount("alice", "pw", "default");
        DefaultSecurityManager sm = new DefaultSecurityManager(realm);
        ThreadContext.bind(sm);
        try {
            bindUser(sm, "alice");
            SubmitJudgeDTO req = new SubmitJudgeDTO().setVirtualRunId(10L).setPid("A").setIsRemote(true).setCode("int main(){}").setLanguage("C++");
            Judge judge = new Judge().setSubmitTime(new Date(now));
            assertThrows(StatusForbiddenException.class, () -> manager.saveLocal(req, judge));
            verify(validator).requireAllowed(RemoteSubmitPolicyValidator.PUBLIC, 99L, null);
        } finally {
            ThreadContext.remove();
            sm.destroy();
        }
    }

    @Test
    void mixedContestEnforcesL2ProctorHeartbeatOnStartAndEditWhileVirtualIsExempt() throws Exception {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:mixed_l2_" + System.nanoTime() + ";MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE paper_run (id BIGINT PRIMARY KEY, paper_id BIGINT, paper_version INT, contest_id BIGINT, virtual_run_id BIGINT, uid VARCHAR(32), request_id VARCHAR(64), state VARCHAR(16), snapshot_json TEXT, answers_json TEXT, gmt_create TIMESTAMP, gmt_modified TIMESTAMP)");
        jdbc.execute("CREATE TABLE contest_virtual_run (id BIGINT PRIMARY KEY, cid BIGINT, uid VARCHAR(32), ends_at TIMESTAMP)");
        PaperDTO.Paper paper = new PaperDTO.Paper();
        paper.setId(1L); paper.setVersion(1); paper.setTitle("Mixed"); paper.setProgramMode("LIVE");
        PaperDTO.Snapshot snapshot = new PaperDTO.Snapshot();
        snapshot.setPaper(paper); snapshot.setItems(Collections.emptyList());
        ObjectMapper om = new ObjectMapper();
        String snapJson = om.writeValueAsString(snapshot);
        long now = System.currentTimeMillis();
        jdbc.update("INSERT INTO paper_run VALUES (1,1,1,77,NULL,'alice','r1','IN_PROGRESS',?,'{}',?,?)", snapJson, new Date(now), new Date(now));
        jdbc.update("INSERT INTO paper_run VALUES (2,1,1,NULL,88,'alice','r2','IN_PROGRESS',?,'{}',?,?)", snapJson, new Date(now), new Date(now));
        jdbc.update("INSERT INTO contest_virtual_run VALUES (88,77,'alice',?)", new Date(now + 3600_000));

        MixedContestManager mixed = mock(MixedContestManager.class);
        Contest contest = new Contest().setId(77L).setProctorMode(2).setEndTime(new Date(now + 3600_000));
        when(mixed.contest(eq(77L), any(Boolean.class))).thenReturn(contest);
        when(mixed.access(eq(77L), any(Boolean.class))).thenReturn(contest);
        when(mixed.virtualAccess(77L)).thenReturn(contest);
        when(mixed.config(77L)).thenReturn(new MixedContestDTO.Config());

        ContestProctorManager proctor = mock(ContestProctorManager.class);
        doThrow(new StatusForbiddenException("缺少 L2 心跳")).when(proctor)
                .requireL2HeartbeatIfNeeded(eq(contest), anyString(), anyString());

        PaperManager paperManager = new PaperManager();
        ReflectionTestUtils.setField(paperManager, "jdbc", jdbc);
        ReflectionTestUtils.setField(paperManager, "json", om);
        ReflectionTestUtils.setField(paperManager, "mixed", mixed);
        ReflectionTestUtils.setField(paperManager, "proctorManager", proctor);
        ReflectionTestUtils.setField(paperManager, "objectives", mock(ObjectiveManager.class));
        ReflectionTestUtils.setField(paperManager, "programs", mock(PaperProgramManager.class));

        SimpleAccountRealm realm = new SimpleAccountRealm();
        realm.addAccount("alice", "pw", "default");
        DefaultSecurityManager sm = new DefaultSecurityManager(realm);
        ThreadContext.bind(sm);
        try {
            bindUser(sm, "alice");
            ObjectiveException finishDenied = assertThrows(ObjectiveException.class, () -> paperManager.finish(1L));
            assertEquals(403, finishDenied.getStatus());

            Map<String, Object> virtualFinished = paperManager.finish(2L);
            assertEquals("FINISHED", virtualFinished.get("state"));

            bindUser(sm, "bob");
            ObjectiveException startDenied = assertThrows(ObjectiveException.class, () -> paperManager.startContest(77L));
            assertEquals(403, startDenied.getStatus());
        } finally {
            ThreadContext.remove();
            sm.destroy();
        }
    }

    @Test
    void aiProblemAuthorChecksContestGuardBeforeAndAfterModelCall() {
        AiAccessGuard guard = mock(AiAccessGuard.class);
        AiSharedModelService shared = mock(AiSharedModelService.class);
        AiSecretStore secrets = mock(AiSecretStore.class);
        AiProviderClient provider = mock(AiProviderClient.class);

        AiProblemAuthorManager manager = new AiProblemAuthorManager();
        ReflectionTestUtils.setField(manager, "access", guard);
        ReflectionTestUtils.setField(manager, "sharedModels", shared);
        ReflectionTestUtils.setField(manager, "secrets", secrets);
        ReflectionTestUtils.setField(manager, "provider", provider);
        ReflectionTestUtils.setField(manager, "json", new ObjectMapper());

        AiAuthorDTO.DraftReq req = new AiAuthorDTO.DraftReq();
        req.setIdea("设计一道二分答案题目");
        doThrow(new ObjectiveException(403, "参赛期间禁用 AI")).when(guard).requireChat("alice");
        assertEquals(403, assertThrows(ObjectiveException.class, () -> manager.draft("alice", req)).getStatus());
        verifyNoInteractions(provider, secrets);

        doNothing().doThrow(new ObjectiveException(403, "开赛后禁用")).when(guard).requireChat("bob");
        AiSharedModelService.ResolvedModel resolved = new AiSharedModelService.ResolvedModel(
                "PERSONAL", "bob", "https://models.example.com/v1", "test-model", "cipher", "fp", 0);
        when(shared.resolveForUser("bob")).thenReturn(resolved);
        when(secrets.decrypt(anyString(), anyString(), anyString(), anyString())).thenReturn("test-key");
        when(provider.chat(anyString(), anyString(), anyString(), anyList(), anyInt())).thenReturn("{}");

        AiAuthorDTO.RepairReq repairReq = new AiAuthorDTO.RepairReq();
        AiAuthorDTO.AuthorDraft draft = new AiAuthorDTO.AuthorDraft();
        draft.setTitle("t");
        repairReq.setDraft(draft);
        assertEquals(403, assertThrows(ObjectiveException.class, () -> manager.repair("bob", repairReq)).getStatus());
        verify(guard, times(2)).requireChat("bob");
    }

    private static void bindUser(DefaultSecurityManager sm, String uid) {
        AccountProfile profile = new AccountProfile();
        profile.setUid(uid);
        profile.setUsername(uid);
        Subject subject = new Subject.Builder(sm)
                .principals(new SimplePrincipalCollection(profile, "test"))
                .authenticated(true)
                .buildSubject();
        ThreadContext.bind(subject);
    }
}
