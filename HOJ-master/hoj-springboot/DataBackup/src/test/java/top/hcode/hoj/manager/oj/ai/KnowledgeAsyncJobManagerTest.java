package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.shiro.authc.AuthenticationInfo;
import org.apache.shiro.authc.AuthenticationToken;
import org.apache.shiro.authz.AuthorizationInfo;
import org.apache.shiro.authz.SimpleAuthorizationInfo;
import org.apache.shiro.authz.UnauthenticatedException;
import org.apache.shiro.authz.UnauthorizedException;
import org.apache.shiro.mgt.DefaultSecurityManager;
import org.apache.shiro.realm.AuthorizingRealm;
import org.apache.shiro.spring.security.interceptor.AuthorizationAttributeSourceAdvisor;
import org.apache.shiro.subject.PrincipalCollection;
import org.apache.shiro.subject.SimplePrincipalCollection;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.controller.admin.KnowledgeAdminController;
import top.hcode.hoj.pojo.dto.KnowledgeDTO;
import top.hcode.hoj.pojo.dto.KnowledgeVideoDTO;
import top.hcode.hoj.shiro.AccountProfile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.util.Collections;
import java.util.Map;
import org.springframework.core.io.ByteArrayResource;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class KnowledgeAsyncJobManagerTest {
    private static final String FINGERPRINT = "cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc";
    private static final String DOC_ID = "11112222333344445555666677778888";

    private KnowledgeAsyncJobManager manager;
    private KnowledgeManager knowledge;
    private AiAccessGuard access;
    private KnowledgeVideoProofreader proofreader;
    private KnowledgeLectureManager lectures;

    @BeforeEach
    void setup() throws Exception {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:knowledge_async_" + System.nanoTime() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        Path sql = resolveMigrationSql();
        String ddl = new String(Files.readAllBytes(sql), StandardCharsets.UTF_8)
                .replaceFirst("(?i)^\\s*USE\\s+`?hoj`?;\\s*", "")
                .replace(" COLLATE=utf8mb4_bin", "");
        try (Connection c = ds.getConnection()) {
            ScriptUtils.executeSqlScript(c, new ByteArrayResource(ddl.getBytes(StandardCharsets.UTF_8)));
        }
        knowledge = mock(KnowledgeManager.class);
        access = mock(AiAccessGuard.class);
        proofreader = mock(KnowledgeVideoProofreader.class);
        lectures = mock(KnowledgeLectureManager.class);
        when(knowledge.admin()).thenReturn("admin");

        manager = new KnowledgeAsyncJobManager();
        ReflectionTestUtils.setField(manager, "jdbc", jdbc);
        ReflectionTestUtils.setField(manager, "json", new ObjectMapper());
        ReflectionTestUtils.setField(manager, "knowledge", knowledge);
        ReflectionTestUtils.setField(manager, "access", access);
        ReflectionTestUtils.setField(manager, "proofreader", proofreader);
        ReflectionTestUtils.setField(manager, "lectures", lectures);
    }

    @AfterEach
    void tearDown() {
        if (manager != null) {
            manager.close();
        }
    }

    private Path resolveMigrationSql() {
        Path[] candidates = new Path[] {
                Paths.get("..", "..", "sqlAndsetting", "knowledge-async-job.sql"),
                Paths.get("..", "sqlAndsetting", "knowledge-async-job.sql"),
                Paths.get("sqlAndsetting", "knowledge-async-job.sql"),
                Paths.get("HOJ-master", "sqlAndsetting", "knowledge-async-job.sql")
        };
        for (Path p : candidates) {
            if (p.toFile().exists()) return p;
        }
        return candidates[0];
    }

    private Map<String, Object> waitForTerminal(String jobId) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000L;
        while (System.currentTimeMillis() < deadline) {
            Map<String, Object> job = manager.getJob(jobId);
            String state = (String) job.get("state");
            if ("SUCCEEDED".equals(state) || "FAILED".equals(state)) {
                return job;
            }
            Thread.sleep(30L);
        }
        fail("Timed out waiting for async job " + jobId);
        return Collections.emptyMap();
    }

    @Test
    void submitProofreadReturnsImmediatelyIsIdempotentAndCompletes() throws Exception {
        String content = "{\"schema\":1,\"durationMs\":10000,\"segments\":[{\"startMs\":0,\"endMs\":5000,\"text\":\"你好\"}]}";
        VideoTranscript transcript = VideoTranscript.parse(content);
        when(proofreader.validateProofreadInput(eq("admin"), any())).thenReturn(transcript);
        when(proofreader.proofreadForActor(eq("admin"), any(), any())).thenAnswer(inv -> {
            KnowledgeVideoProofreader.ProgressListener listener = inv.getArgument(2);
            listener.onProgress(1, 1, "校订完成");
            return Collections.singletonMap("changedCount", 1);
        });

        KnowledgeVideoDTO.Proofread dto = new KnowledgeVideoDTO.Proofread();
        dto.setRequestId("proofread_req_01");
        dto.setTitle("Test Video");
        dto.setContent(content);
        dto.setModelFingerprint(FINGERPRINT);
        dto.setAllowModelExcerpts(true);

        long start = System.currentTimeMillis();
        Map<String, Object> submitted = manager.submitVideoProofread(dto);
        long elapsed = System.currentTimeMillis() - start;
        assertTrue(elapsed < 1000L);
        String jobId = (String) submitted.get("jobId");
        assertNotNull(jobId);
        assertEquals("VIDEO_PROOFREAD", submitted.get("jobType"));

        Map<String, Object> replayed = manager.submitVideoProofread(dto);
        assertEquals(jobId, replayed.get("jobId"));

        KnowledgeVideoDTO.Proofread conflict = new KnowledgeVideoDTO.Proofread();
        conflict.setRequestId("proofread_req_01");
        conflict.setTitle("Different Title");
        conflict.setContent(content);
        conflict.setModelFingerprint(FINGERPRINT);
        conflict.setAllowModelExcerpts(true);
        ObjectiveException ex = assertThrows(ObjectiveException.class, () -> manager.submitVideoProofread(conflict));
        assertEquals(409, ex.getStatus());

        Map<String, Object> done = waitForTerminal(jobId);
        assertEquals("SUCCEEDED", done.get("state"));
        assertEquals(1, done.get("progressDone"));
        assertEquals(1, done.get("progressTotal"));
        assertEquals(1, ((Map<?, ?>) done.get("result")).get("changedCount"));
    }

    @Test
    void submitLectureDraftRecordsFailureSafely() throws Exception {
        KnowledgeDTO.LectureDraft dto = new KnowledgeDTO.LectureDraft();
        dto.setRequestId("lecture_req_01");
        dto.setTitle("讲义");
        dto.setWholeVideo(true);
        dto.setAllowModelExcerpts(true);
        dto.setModelFingerprint(FINGERPRINT);
        when(lectures.generateForActor(eq("admin"), eq(DOC_ID), eq(1), any(), any()))
                .thenThrow(new ObjectiveException(502, "模型未返回有效讲义"));

        Map<String, Object> submitted = manager.submitLectureDraft(DOC_ID, 1, dto);
        String jobId = (String) submitted.get("jobId");
        Map<String, Object> done = waitForTerminal(jobId);
        assertEquals("FAILED", done.get("state"));
        assertEquals(502, done.get("errorStatus"));
        assertEquals("模型未返回有效讲义", done.get("errorMessage"));
    }

    @Test
    void asyncJobEndpointEnforcesMethodLevelShiroRoles() {
        DefaultSecurityManager security = new DefaultSecurityManager(new AuthorizingRealm() {
            @Override
            protected AuthenticationInfo doGetAuthenticationInfo(AuthenticationToken token) {
                return null;
            }

            @Override
            protected AuthorizationInfo doGetAuthorizationInfo(PrincipalCollection principals) {
                AccountProfile principal = (AccountProfile) principals.getPrimaryPrincipal();
                SimpleAuthorizationInfo info = new SimpleAuthorizationInfo();
                if ("admin".equals(principal.getUid())) {
                    info.addRole("admin");
                } else {
                    info.addRole("default_user");
                }
                return info;
            }
        });
        ThreadContext.bind(security);
        try {
            KnowledgeAsyncJobManager mockJobs = mock(KnowledgeAsyncJobManager.class);
            KnowledgeAdminController target = new KnowledgeAdminController();
            ReflectionTestUtils.setField(target, "asyncJobs", mockJobs);
            AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
            advisor.setSecurityManager(security);
            ProxyFactory factory = new ProxyFactory(target);
            factory.setProxyTargetClass(true);
            factory.addAdvisor(advisor);
            KnowledgeAdminController proxy = (KnowledgeAdminController) factory.getProxy();

            assertThrows(UnauthenticatedException.class, () -> proxy.asyncJob(DOC_ID));
            verifyNoInteractions(mockJobs);

            bind(security, "student");
            assertThrows(UnauthorizedException.class, () -> proxy.asyncJob(DOC_ID));
            verifyNoInteractions(mockJobs);

            bind(security, "admin");
            when(mockJobs.getJob(DOC_ID)).thenReturn(Collections.singletonMap("state", "SUCCEEDED"));
            CommonResult<Map<String, Object>> res = proxy.asyncJob(DOC_ID);
            assertEquals(200, res.getStatus());
            assertEquals("SUCCEEDED", res.getData().get("state"));
            verify(mockJobs).getJob(DOC_ID);
        } finally {
            ThreadContext.remove();
            security.destroy();
        }
    }

    private static void bind(DefaultSecurityManager security, String uid) {
        AccountProfile profile = new AccountProfile();
        profile.setUid(uid);
        Subject subject = new Subject.Builder(security)
                .principals(new SimplePrincipalCollection(profile, "test"))
                .authenticated(true)
                .buildSubject();
        ThreadContext.bind(subject);
    }
}
