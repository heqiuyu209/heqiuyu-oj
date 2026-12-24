package top.hcode.hoj.manager.oj.ai;

import org.apache.shiro.authz.AuthorizationException;
import org.apache.shiro.authz.UnauthenticatedException;
import org.apache.shiro.mgt.DefaultSecurityManager;
import org.apache.shiro.realm.AuthorizingRealm;
import org.apache.shiro.realm.SimpleAccountRealm;
import org.apache.shiro.spring.security.interceptor.AuthorizationAttributeSourceAdvisor;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.apache.shiro.authz.SimpleAuthorizationInfo;
import org.apache.shiro.subject.PrincipalCollection;
import org.apache.shiro.authc.AuthenticationInfo;
import org.apache.shiro.authc.AuthenticationToken;
import org.apache.shiro.authc.SimpleAuthenticationInfo;
import org.apache.shiro.authc.UsernamePasswordToken;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.StreamUtils;
import top.hcode.hoj.controller.admin.AiPolicyAdminController;
import top.hcode.hoj.shiro.AccountProfile;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Timestamp;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AiPolicyEngineTest {
    private JdbcTemplate jdbc;
    private DataSourceTransactionManager txManager;
    private StringRedisTemplate redis;
    private ValueOperations<String, String> valueOps;
    private Map<String, String> redisStore;
    private AiPolicyRegistry registry;
    private AiAccessGuard accessGuard;
    private AiEndpointPolicy endpointPolicy;
    private AiSharedModelService sharedModelService;
    private AiCbmPolicyService cbmPolicyService;
    private AiTraceService traceService;
    private AiPolicyEngine engine;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() throws Exception {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:ai_policy_" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa", "");
        jdbc = new JdbcTemplate(ds);
        txManager = new DataSourceTransactionManager(ds);
        jdbc.execute("CREATE TABLE user_info(uuid VARCHAR(32) PRIMARY KEY, status INT)");
        jdbc.update("INSERT INTO user_info VALUES('alice', 0), ('admin1', 0)");
        jdbc.execute("CREATE TABLE contest(id BIGINT PRIMARY KEY, start_time TIMESTAMP, end_time TIMESTAMP, visible BOOLEAN DEFAULT FALSE, auth INT DEFAULT 0)");
        jdbc.execute("CREATE TABLE contest_register(cid BIGINT, uid VARCHAR(32), status INT DEFAULT 0)");
        jdbc.execute("CREATE TABLE ai_contest_entry(cid BIGINT, uid VARCHAR(32))");
        jdbc.execute("CREATE TABLE judge(cid BIGINT, uid VARCHAR(32), submit_time TIMESTAMP)");
        jdbc.execute("CREATE TABLE paper_run(contest_id BIGINT, uid VARCHAR(32))");
        jdbc.execute("CREATE TABLE contest_virtual_run(uid VARCHAR(32), started_at TIMESTAMP, ends_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE ai_site_policy(id TINYINT PRIMARY KEY, contest_mode BOOLEAN NOT NULL)");
        jdbc.update("INSERT INTO ai_site_policy VALUES(1, FALSE)");
        jdbc.execute("CREATE TABLE ai_proactive_hint_event(id BIGINT AUTO_INCREMENT PRIMARY KEY, uid VARCHAR(32), event_type VARCHAR(32), gmt_create TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");

        String policySql = stripUse(StreamUtils.copyToString(new FileSystemResource("../../sqlAndsetting/ai-policy.sql").getInputStream(), StandardCharsets.UTF_8));
        String obsSql = stripUse(StreamUtils.copyToString(new FileSystemResource("../../sqlAndsetting/ai-observability.sql").getInputStream(), StandardCharsets.UTF_8));
        try (Connection c = ds.getConnection()) {
            ScriptUtils.executeSqlScript(c, new ByteArrayResource(policySql.getBytes(StandardCharsets.UTF_8)));
            ScriptUtils.executeSqlScript(c, new ByteArrayResource(obsSql.getBytes(StandardCharsets.UTF_8)));
        }

        redisStore = new HashMap<>();
        redis = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenAnswer(inv -> redisStore.get(inv.getArgument(0)));
        doAnswer(inv -> {
            redisStore.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(valueOps).set(anyString(), anyString(), anyLong(), any());
        when(valueOps.increment(anyString(), anyLong())).thenAnswer(inv -> {
            String k = inv.getArgument(0);
            long d = inv.getArgument(1);
            long next = Long.parseLong(redisStore.getOrDefault(k, "0")) + d;
            redisStore.put(k, Long.toString(next));
            return next;
        });
        when(redis.delete(anyString())).thenAnswer(inv -> redisStore.remove(inv.getArgument(0)) != null);

        registry = new AiPolicyRegistry();
        ReflectionTestUtils.setField(registry, "jdbc", jdbc);
        ReflectionTestUtils.setField(registry, "transactions", txManager);
        ReflectionTestUtils.setField(registry, "redis", redis);

        traceService = new AiTraceService() {
            @Override
            public void record(TraceRecord record) {
                jdbc.update(
                        "INSERT INTO ai_trace_log(trace_id,uid,scene,model_provider,model_name,key_source,"
                                + "prompt_tokens,completion_tokens,cached_input_tokens,latency_ms,ttft_ms,rag_ms,"
                                + "guard_decision,rule_code,status,error_code) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                        record.traceId, record.uid, record.scene, record.modelProvider, record.modelName,
                        record.keySource, record.promptTokens, record.completionTokens, record.cachedInputTokens,
                        record.latencyMs, record.ttftMs, record.ragMs, record.guardDecision, record.ruleCode,
                        record.status, record.errorCode);
            }
        };
        ReflectionTestUtils.setField(traceService, "jdbc", jdbc);

        accessGuard = new AiAccessGuard();
        ReflectionTestUtils.setField(accessGuard, "jdbc", jdbc);
        ReflectionTestUtils.setField(accessGuard, "redis", redis);
        ReflectionTestUtils.setField(accessGuard, "traceService", traceService);
        ReflectionTestUtils.setField(accessGuard, "policyRegistry", registry);

        endpointPolicy = new AiEndpointPolicy();
        sharedModelService = mock(AiSharedModelService.class);
        cbmPolicyService = new AiCbmPolicyService();
        ReflectionTestUtils.setField(cbmPolicyService, "jdbc", jdbc);
        ReflectionTestUtils.setField(cbmPolicyService, "redis", redis);
        ReflectionTestUtils.setField(cbmPolicyService, "policyRegistry", registry);

        engine = new AiPolicyEngine();
        ReflectionTestUtils.setField(engine, "accessGuard", accessGuard);
        ReflectionTestUtils.setField(engine, "endpointPolicy", endpointPolicy);
        ReflectionTestUtils.setField(engine, "sharedModelService", sharedModelService);
        ReflectionTestUtils.setField(engine, "cbmPolicyService", cbmPolicyService);
        ReflectionTestUtils.setField(engine, "policyRegistry", registry);
        ReflectionTestUtils.setField(engine, "traceService", traceService);
        ReflectionTestUtils.setField(engine, "redis", redis);
    }

    @AfterEach
    void tearDown() {
        endpointPolicy.close();
        ThreadContext.remove();
    }

    private static String stripUse(String sql) {
        return sql.replaceFirst("(?im)^\\s*USE\\s+\\w+;\\s*", "");
    }

    @Test
    void contestHardBoundaryBlocksEvenWithL0DegradeEnabledAndWritesTrace() {
        long now = System.currentTimeMillis();
        jdbc.update("INSERT INTO contest(id,start_time,end_time) VALUES(1,?,?)",
                new Timestamp(now - 60_000L), new Timestamp(now + 60_000L));
        jdbc.update("INSERT INTO contest_register VALUES(1,'alice',0)");

        PolicyRequest req = new PolicyRequest()
                .setScene("CHAT")
                .setUid("alice")
                .setAllowL0Degrade(true)
                .setCheckSharedQuota(true);

        PolicyDecision decision = engine.evaluate(req);
        assertTrue(decision.isDeny());
        assertEquals(403, decision.httpStatus);
        assertEquals("CONTEST_ACTIVE", decision.ruleCode);

        Integer traceCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ai_trace_log WHERE uid='alice' AND guard_decision='DENY' AND rule_code='CONTEST_ACTIVE'",
                Integer.class);
        assertEquals(Integer.valueOf(1), traceCount);
    }

    @Test
    void databaseErrorDuringContestCheckFailsClosedWith403() {
        JdbcTemplate brokenJdbc = mock(JdbcTemplate.class);
        when(brokenJdbc.queryForObject(anyString(), eq(Boolean.class)))
                .thenThrow(new DataAccessResourceFailureException("DB down"));
        AiAccessGuard failingGuard = new AiAccessGuard();
        ReflectionTestUtils.setField(failingGuard, "jdbc", brokenJdbc);
        ReflectionTestUtils.setField(failingGuard, "traceService", traceService);
        assertTrue(failingGuard.contestBlocked("alice"));

        AiAccessGuard throwingGuard = mock(AiAccessGuard.class);
        when(throwingGuard.contestBlocked("alice")).thenThrow(new DataAccessResourceFailureException("DB down"));
        AiPolicyEngine failClosedEngine = new AiPolicyEngine();
        ReflectionTestUtils.setField(failClosedEngine, "accessGuard", throwingGuard);
        ReflectionTestUtils.setField(failClosedEngine, "traceService", traceService);

        PolicyDecision decision = failClosedEngine.evaluate(new PolicyRequest().setScene("CHAT").setUid("alice"));
        assertTrue(decision.isDeny());
        assertEquals(403, decision.httpStatus);
        assertEquals("CONTEST_CHECK_FAILED", decision.ruleCode);
    }

    @Test
    void sharedQuotaExhaustionDegradesToL0OrDeniesBasedOnSwitch() {
        Map<String, Object> sharedRow = new HashMap<>();
        sharedRow.put("source", "SHARED");
        sharedRow.put("daily_limit", 20);
        when(sharedModelService.usedToday("alice")).thenReturn(20);

        PolicyRequest req = new PolicyRequest()
                .setScene("CBM")
                .setUid("alice")
                .setCheckSharedQuota(true)
                .setModelRow(sharedRow)
                .setAllowL0Degrade(true);

        PolicyDecision degraded = engine.evaluate(req);
        assertTrue(degraded.isDegrade());
        assertEquals("DEGRADE_L0_QUOTA", degraded.ruleCode);

        AiCbmCloudManager.ConstraintItem item = new AiCbmCloudManager.ConstraintItem();
        item.id = "c1";
        item.category = "MODULO";
        item.rule = "结果需要对 1000000007 取模";
        item.checkHint = "检查是否按要求对 1000000007 取模";
        AiCbmCloudManager.CloudMatch l0 = AiCbmCloudManager.buildL0FallbackMatch(Collections.singletonList(item));
        assertNotNull(l0);
        assertEquals("L0", l0.tier);
        assertTrue(l0.checkQuestion.endsWith("？"));

        registry.updateRule("admin1", AiPolicyRegistry.RULE_DEGRADE_FALLBACK_L0,
                Collections.singletonMap("enabled", Boolean.FALSE), true, "disable degrade for test");
        PolicyDecision denied = engine.evaluate(req);
        assertTrue(denied.isDeny());
        assertEquals(429, denied.httpStatus);
        assertEquals("QUOTA_EXCEEDED", denied.ruleCode);
    }

    @Test
    void policyUpdateWritesAuditLogSyncsContestModeAndInvalidatesCache() {
        registry.isGlobalContestMode();
        assertTrue(redisStore.containsKey(AiPolicyRegistry.REDIS_CACHE_KEY));

        registry.updateRule("admin1", AiPolicyRegistry.RULE_SITE_CONTEST_MODE,
                Collections.singletonMap("enabled", Boolean.TRUE), true, "school contest");

        assertFalse(redisStore.containsKey(AiPolicyRegistry.REDIS_CACHE_KEY));
        assertTrue(registry.isGlobalContestMode());
        assertEquals(Boolean.TRUE, jdbc.queryForObject("SELECT contest_mode FROM ai_site_policy WHERE id=1", Boolean.class));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> audits = (List<Map<String, Object>>) registry.listAuditLogs(30).get("items");
        assertEquals(1, audits.size());
        Map<String, Object> audit = audits.get(0);
        assertEquals("admin1", audit.get("operatorUid"));
        assertEquals(AiPolicyRegistry.RULE_SITE_CONTEST_MODE, audit.get("ruleKey"));
        assertEquals("{\"enabled\":false}", audit.get("oldValueJson"));
        assertEquals("{\"enabled\":true}", audit.get("newValueJson"));
        assertEquals("school contest", audit.get("reason"));
        assertNotNull(audit.get("gmtCreate"));
    }

    @Test
    void ssrfEndpointBlockedAndCbmPolicyReadsExternalizedBounds() {
        PolicyDecision ssrf = engine.evaluate(new PolicyRequest()
                .setScene("CHAT")
                .setUid("alice")
                .setEndpointBaseUrl("http://127.0.0.1:8080/v1"));
        assertTrue(ssrf.isDeny());
        assertEquals("SSRF_BLOCKED", ssrf.ruleCode);

        Map<String, Object> bounds = new LinkedHashMap<>();
        bounds.put("min", 4);
        bounds.put("max", 6);
        bounds.put("default", 5);
        registry.updateRule("admin1", AiPolicyRegistry.RULE_CBM_MIN_FAIL_STREAK_BOUNDS, bounds, true, "tighten");
        AiCbmPolicyService.Policy policy = cbmPolicyService.resolve("alice");
        assertEquals(5, policy.minFailStreak);

        PolicyDecision belowStreak = engine.evaluate(new PolicyRequest()
                .setScene("CBM")
                .setUid("alice")
                .setCheckCbmFrequency(true)
                .setCbmFailStreak(3));
        assertTrue(belowStreak.isDegrade());
        assertEquals("CBM_STREAK_BELOW_THRESHOLD", belowStreak.ruleCode);
    }

    @Test
    void shiroMethodAdvisorProtectsAllPolicyAdminControllerMethods() {
        AuthorizingRealm realm = new AuthorizingRealm() {
            @Override
            protected SimpleAuthorizationInfo doGetAuthorizationInfo(PrincipalCollection principals) {
                AccountProfile profile = (AccountProfile) principals.getPrimaryPrincipal();
                SimpleAuthorizationInfo info = new SimpleAuthorizationInfo();
                if ("admin1".equals(profile.getUid())) {
                    info.addRole("admin");
                }
                return info;
            }

            @Override
            protected AuthenticationInfo doGetAuthenticationInfo(AuthenticationToken token) {
                String uid = ((UsernamePasswordToken) token).getUsername();
                AccountProfile profile = new AccountProfile();
                profile.setUid(uid);
                return new SimpleAuthenticationInfo(profile, "pw", getName());
            }
        };
        DefaultSecurityManager sm = new DefaultSecurityManager(realm);
        AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
        advisor.setSecurityManager(sm);

        AiPolicyAdminController target = new AiPolicyAdminController();
        ReflectionTestUtils.setField(target, "policyRegistry", registry);
        ProxyFactory pf = new ProxyFactory(target);
        pf.setProxyTargetClass(true);
        pf.addAdvisor(advisor);
        AiPolicyAdminController proxy = (AiPolicyAdminController) pf.getProxy();

        ThreadContext.bind(sm);
        Subject anon = new Subject.Builder(sm).buildSubject();
        ThreadContext.bind(anon);
        assertThrows(UnauthenticatedException.class, proxy::listRules);

        Subject student = new Subject.Builder(sm).buildSubject();
        student.login(new UsernamePasswordToken("alice", "pw"));
        ThreadContext.bind(student);
        assertThrows(AuthorizationException.class, proxy::listRules);
        assertThrows(AuthorizationException.class, () -> proxy.audit(30));

        Subject admin = new Subject.Builder(sm).buildSubject();
        admin.login(new UsernamePasswordToken("admin1", "pw"));
        ThreadContext.bind(admin);
        assertEquals(200, proxy.listRules().getStatus());
        assertEquals(200, proxy.audit(30).getStatus());
    }
}
