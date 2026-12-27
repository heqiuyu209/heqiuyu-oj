package top.hcode.hoj.manager.oj.ai;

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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.controller.admin.AiObservabilityAdminController;
import top.hcode.hoj.shiro.AccountProfile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.Timestamp;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class AiTraceServiceTest {
    private JdbcTemplate jdbc;
    private AiTraceService service;
    private final long fixedNow = System.currentTimeMillis();

    @BeforeEach
    void setup() throws Exception {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:ai_obs_" + System.nanoTime() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa", "");
        jdbc = new JdbcTemplate(ds);
        executeSql(ds, "ai-observability.sql");
        executeSql(ds, "ai-cbm-cloud.sql");

        service = new AiTraceService() {
            @Override
            protected long now() {
                return fixedNow;
            }
        };
        ReflectionTestUtils.setField(service, "jdbc", jdbc);
        ReflectionTestUtils.setField(service, "retentionDays", 60);
    }

    private void executeSql(DriverManagerDataSource ds, String fileName) throws Exception {
        Path[] candidates = new Path[] {
                Paths.get("..", "..", "sqlAndsetting", fileName),
                Paths.get("..", "sqlAndsetting", fileName),
                Paths.get("sqlAndsetting", fileName),
                Paths.get("HOJ-master", "sqlAndsetting", fileName)
        };
        Path resolved = candidates[0];
        for (Path p : candidates) {
            if (p.toFile().exists()) {
                resolved = p;
                break;
            }
        }
        String ddl = new String(Files.readAllBytes(resolved), StandardCharsets.UTF_8)
                .replace("USE hoj;", "")
                .replace(" COLLATE=utf8mb4_bin", "");
        try (Connection c = ds.getConnection()) {
            ScriptUtils.executeSqlScript(c, new ByteArrayResource(ddl.getBytes(StandardCharsets.UTF_8)));
        }
    }

    @Test
    void recordsAllScenesAggregatesPercentilesAndCbmAdoptionWithoutSecrets() {
        List<Map<String, Object>> cols = jdbc.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE LOWER(table_name)='ai_trace_log'");
        for (Map<String, Object> col : cols) {
            String name = String.valueOf(col.get("column_name")).toLowerCase();
            assertFalse(name.contains("prompt") && !name.equals("prompt_tokens"));
            assertFalse(name.contains("password") || name.contains("secret") || name.contains("authorization") || name.contains("key_value"));
        }

        for (int lat : new int[] {100, 200, 300, 1000}) {
            service.record(new AiTraceService.TraceRecord(
                    "t-chat-" + lat, "u1", "CHAT", "api.deepseek.com", "deepseek-chat", "SHARED",
                    120, 80, 40, lat, 50, 0, "ALLOW", null, "OK", null));
        }
        service.record(new AiTraceService.TraceRecord(
                "t-chat-err", "u1", "CHAT", "api.deepseek.com", "deepseek-chat", "SHARED",
                10, 0, 0, 500, null, 0, "ALLOW", null, "ERROR", "TIMEOUT"));
        service.record(new AiTraceService.TraceRecord(
                "t-kn", "u1", "KNOWLEDGE", "api.deepseek.com", "deepseek-chat", "USER",
                200, 100, 0, 600, null, 180, "ALLOW", null, "OK", null));
        service.recordGuard("u2", "CBM", "DENY", "CONTEST_ACTIVE", "HTTP_403");
        service.recordGuard("u3", "MCP", "DENY", "MCP_FORBIDDEN", "HTTP_403");
        service.recordNonLlmOk("u1", "MCP", 25, 10);
        service.flushNow();

        jdbc.update("INSERT INTO ai_proactive_hint_event(uid,pid,problem_fingerprint,constraint_id,category,event_type) VALUES "
                + "('u1',1,'fp','c1','MOD','SHOWN'),"
                + "('u1',2,'fp','c2','MOD','SHOWN'),"
                + "('u1',3,'fp','c3','MOD','SHOWN'),"
                + "('u1',4,'fp','c4','MOD','SHOWN'),"
                + "('u1',1,'fp','c1','MOD','CLICKED'),"
                + "('u1',2,'fp','c2','MOD','DISMISSED')");

        Map<String, Object> summary = service.summary(7);
        assertEquals(7, summary.get("days"));
        Map<?, ?> totals = (Map<?, ?>) summary.get("totals");
        assertEquals(9L, totals.get("calls"));
        assertEquals(6L, totals.get("okCalls"));
        assertEquals(1L, totals.get("errorCalls"));
        assertEquals(2L, totals.get("blockedCalls"));
        assertEquals(690L, totals.get("promptTokens"));
        assertEquals(420L, totals.get("completionTokens"));
        assertEquals(160L, totals.get("cachedInputTokens"));

        List<?> scenes = (List<?>) summary.get("scenes");
        Map<?, ?> chat = scenes.stream()
                .map(o -> (Map<?, ?>) o)
                .filter(m -> "CHAT".equals(m.get("scene")))
                .findFirst().orElseThrow(AssertionError::new);
        assertEquals(200, chat.get("p50Ms"));
        assertEquals(1000, chat.get("p95Ms"));
        assertEquals(0.2, chat.get("failureRate"));

        Map<?, ?> knowledge = scenes.stream()
                .map(o -> (Map<?, ?>) o)
                .filter(m -> "KNOWLEDGE".equals(m.get("scene")))
                .findFirst().orElseThrow(AssertionError::new);
        assertEquals(180L, knowledge.get("avgRagMs"));

        Map<?, ?> cbmCloud = (Map<?, ?>) summary.get("cbmCloud");
        assertEquals(4L, cbmCloud.get("shown"));
        assertEquals(1L, cbmCloud.get("clicked"));
        assertEquals(1L, cbmCloud.get("dismissed"));
        assertEquals(0.25, cbmCloud.get("adoptionRate"));
        assertEquals(0.25, cbmCloud.get("dismissRate"));

        List<?> guards = (List<?>) summary.get("guardDistribution");
        assertTrue(guards.stream().map(o -> (Map<?, ?>) o)
                .anyMatch(m -> "DENY".equals(m.get("guardDecision")) && "CONTEST_ACTIVE".equals(m.get("ruleCode"))));
        assertTrue(guards.stream().map(o -> (Map<?, ?>) o)
                .anyMatch(m -> "DENY".equals(m.get("guardDecision")) && "MCP_FORBIDDEN".equals(m.get("ruleCode"))));

        service.recordNonLlmOk("u1", "KNOWLEDGE", 120, 110, "RAG_HIT");
        service.recordNonLlmOk("u1", "KNOWLEDGE", 90, 80, "RAG_ZERO_HIT");
        service.flushNow();

        Map<String, Object> withRag = service.summary(7);
        Map<?, ?> rag = (Map<?, ?>) withRag.get("rag");
        assertEquals(3L, rag.get("totalSearches"));
        assertEquals(2L, rag.get("taggedSearches"));
        assertEquals(1L, rag.get("zeroHitSearches"));
        assertEquals(0.5, rag.get("zeroHitRate"));
        Map<?, ?> updatedTotals = (Map<?, ?>) withRag.get("totals");
        assertEquals(1000, updatedTotals.get("p95Ms"));
        assertTrue(((Number) updatedTotals.get("p50Ms")).intValue() > 0);
    }

    @Test
    void brokenDatabaseWriteNeverBreaksMainFlow() {
        JdbcTemplate broken = mock(JdbcTemplate.class);
        when(broken.batchUpdate(anyString(), anyList())).thenThrow(new RuntimeException("db down"));
        AiTraceService resilient = new AiTraceService();
        ReflectionTestUtils.setField(resilient, "jdbc", broken);
        assertDoesNotThrow(() -> {
            resilient.recordGuard("u1", "CHAT", "DENY", "CONTEST_ACTIVE", "HTTP_403");
            resilient.flushNow();
        });
        verify(broken).batchUpdate(anyString(), anyList());
    }

    @Test
    void purgeExpiredRemovesOnlyRowsOlderThanRetention() {
        Timestamp oldTime = new Timestamp(fixedNow - 65L * 86_400_000L);
        Timestamp recentTime = new Timestamp(fixedNow - 5L * 86_400_000L);
        jdbc.update("INSERT INTO ai_trace_log(trace_id,scene,status,gmt_create) VALUES('old1','CHAT','OK',?)", oldTime);
        jdbc.update("INSERT INTO ai_trace_log(trace_id,scene,status,gmt_create) VALUES('new1','CHAT','OK',?)", recentTime);

        int purged = service.purgeExpired();
        assertEquals(1, purged);
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM ai_trace_log", Integer.class));
        assertEquals("new1", jdbc.queryForObject("SELECT trace_id FROM ai_trace_log", String.class));
    }

    @Test
    void observabilityEndpointEnforcesMethodLevelShiroRoles() {
        DefaultSecurityManager security = new DefaultSecurityManager(new AuthorizingRealm() {
            @Override
            protected AuthenticationInfo doGetAuthenticationInfo(AuthenticationToken token) {
                return null;
            }

            @Override
            protected AuthorizationInfo doGetAuthorizationInfo(PrincipalCollection principals) {
                AccountProfile principal = (AccountProfile) principals.getPrimaryPrincipal();
                SimpleAuthorizationInfo info = new SimpleAuthorizationInfo();
                info.addRole("admin".equals(principal.getUid()) ? "admin" : "default_user");
                return info;
            }
        });
        ThreadContext.bind(security);
        try {
            AiTraceService mockService = mock(AiTraceService.class);
            AiObservabilityAdminController target = new AiObservabilityAdminController();
            ReflectionTestUtils.setField(target, "traceService", mockService);
            AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
            advisor.setSecurityManager(security);
            ProxyFactory factory = new ProxyFactory(target);
            factory.setProxyTargetClass(true);
            factory.addAdvisor(advisor);
            AiObservabilityAdminController proxy = (AiObservabilityAdminController) factory.getProxy();

            assertThrows(UnauthenticatedException.class, () -> proxy.summary(7));
            verifyNoInteractions(mockService);

            bind(security, "student");
            assertThrows(UnauthorizedException.class, () -> proxy.summary(7));
            verifyNoInteractions(mockService);

            bind(security, "admin");
            when(mockService.summary(7)).thenReturn(Collections.singletonMap("days", 7));
            CommonResult<Map<String, Object>> res = proxy.summary(7);
            assertEquals(200, res.getStatus());
            assertEquals(7, res.getData().get("days"));
            verify(mockService).summary(7);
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
