package top.hcode.hoj.controller.oj;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.shiro.authc.*;
import org.apache.shiro.authz.*;
import org.apache.shiro.mgt.DefaultSecurityManager;
import org.apache.shiro.realm.AuthorizingRealm;
import org.apache.shiro.spring.security.interceptor.AuthorizationAttributeSourceAdvisor;
import org.apache.shiro.subject.*;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.StreamUtils;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.manager.oj.LearningCompareManager;
import top.hcode.hoj.manager.oj.ai.*;
import top.hcode.hoj.pojo.dto.AiDTO;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AiCompareAuthTest {
    @TempDir Path folder;
    private DefaultSecurityManager security;
    private AiAssistantController controller;
    private AiAssistantManager mockManager;

    @BeforeEach
    void setupSecurity() {
        security = new DefaultSecurityManager(new AuthorizingRealm() {
            @Override protected AuthenticationInfo doGetAuthenticationInfo(AuthenticationToken token) {
                return new SimpleAuthenticationInfo(token.getPrincipal(), "test", getName());
            }
            @Override protected AuthorizationInfo doGetAuthorizationInfo(PrincipalCollection principals) {
                SimpleAuthorizationInfo info = new SimpleAuthorizationInfo();
                if (!"restricted".equals(principals.getPrimaryPrincipal())) {
                    info.addStringPermission("submit");
                }
                return info;
            }
        });
        ThreadContext.bind(security);
        mockManager = mock(AiAssistantManager.class);
        AiAssistantController target = new AiAssistantController();
        ReflectionTestUtils.setField(target, "manager", mockManager);
        ReflectionTestUtils.setField(target, "history", mock(AiConversationHistory.class));
        AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
        advisor.setSecurityManager(security);
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvisor(advisor);
        controller = (AiAssistantController) factory.getProxy();
    }

    @AfterEach
    void cleanupSecurity() {
        ThreadContext.remove();
        security.destroy();
    }

    private void login(String principal) {
        Subject subject = new Subject.Builder(security).buildSubject();
        subject.login(new UsernamePasswordToken(principal, "test"));
        ThreadContext.bind(subject);
    }

    @Test
    void analyzeCompareEnforcesShiroAuthenticationAndSubmitPermission() {
        assertThrows(UnauthenticatedException.class, () -> controller.analyzeCompare(null));
        login("restricted");
        assertThrows(UnauthorizedException.class, () -> controller.analyzeCompare(null));
        verifyNoInteractions(mockManager);

        login("user");
        AiDTO.CompareAnalysis dto = new AiDTO.CompareAnalysis();
        controller.analyzeCompare(dto);
        verify(mockManager).analyzeCompare(dto);
    }

    @Test
    void analyzeCompareHonorsContestBlockAndUsesServerMaterial() throws Exception {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:ai_compare_mgr;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        jdbc.execute("DROP ALL OBJECTS");
        jdbc.execute("CREATE TABLE user_info(uuid VARCHAR(32) PRIMARY KEY,status INT)");
        jdbc.execute("CREATE TABLE contest(id BIGINT PRIMARY KEY)");
        jdbc.execute("INSERT INTO user_info VALUES('alice',0)");
        String schema = StreamUtils.copyToString(new ClassPathResource("ai-assistant.sql").getInputStream(), StandardCharsets.UTF_8)
                .replace(" COLLATE=utf8mb4_unicode_ci", "");
        try (Connection c = ds.getConnection()) {
            ScriptUtils.executeSqlScript(c, new ByteArrayResource(schema.getBytes(StandardCharsets.UTF_8)));
        }

        AiEndpointPolicy endpoints = new AiEndpointPolicy();
        try {
            AiSecretStore secrets = new AiSecretStore();
            ReflectionTestUtils.setField(secrets, "directory", folder.toString());
            AiAccessGuard guard = mock(AiAccessGuard.class);
            AiProviderClient provider = mock(AiProviderClient.class);
            LearningCompareManager compareManager = mock(LearningCompareManager.class);

            AiAssistantManager realManager = new AiAssistantManager() {
                @Override protected String uid() { return "alice"; }
            };
            ReflectionTestUtils.setField(realManager, "jdbc", jdbc);
            ReflectionTestUtils.setField(realManager, "json", new ObjectMapper());
            ReflectionTestUtils.setField(realManager, "secrets", secrets);
            ReflectionTestUtils.setField(realManager, "endpoints", endpoints);
            ReflectionTestUtils.setField(realManager, "access", guard);
            ReflectionTestUtils.setField(realManager, "provider", provider);
            ReflectionTestUtils.setField(realManager, "compareManager", compareManager);

            AiDTO.Settings settingsDto = new AiDTO.Settings();
            settingsDto.setBaseUrl("https://models.example.com/v1");
            settingsDto.setApiKey("test-only-not-a-real-api-key");
            settingsDto.setModel("my-chat-model");
            String fp = (String) realManager.save(settingsDto).get("fingerprint");

            AiDTO.CompareAnalysis dto = new AiDTO.CompareAnalysis();
            dto.setUids(Arrays.asList("alice", "bob"));
            dto.setSource("ALL");
            dto.setFocus("ICPC 组队分工");
            dto.setModelFingerprint(fp);

            doThrow(new ObjectiveException(403, "比赛期间禁用 AI")).when(guard).requireChat("alice");
            ObjectiveException blocked = assertThrows(ObjectiveException.class, () -> realManager.analyzeCompare(dto));
            assertEquals(403, blocked.getStatus());
            verifyNoInteractions(provider);

            doNothing().when(guard).requireChat("alice");
            Map<String, Object> serverMaterial = new LinkedHashMap<>();
            serverMaterial.put("source", "ALL");
            serverMaterial.put("commonSolvedCount", 5);
            when(compareManager.aiMaterial(Arrays.asList("alice", "bob"), "ALL")).thenReturn(serverMaterial);
            when(provider.chat(anyString(), anyString(), anyString(), anyList())).thenReturn("对比分析结论");

            Map<String, Object> reply = realManager.analyzeCompare(dto);
            assertEquals("对比分析结论", reply.get("content"));
            assertEquals("ALL", reply.get("source"));
            verify(compareManager).aiMaterial(Arrays.asList("alice", "bob"), "ALL");
            verify(guard).acquire(eq("alice"), anyString());
            verify(guard).release(eq("alice"), anyString());
        } finally {
            endpoints.close();
        }
    }
}
