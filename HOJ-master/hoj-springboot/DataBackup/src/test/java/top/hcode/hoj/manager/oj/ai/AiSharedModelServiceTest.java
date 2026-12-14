package top.hcode.hoj.manager.oj.ai;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.common.exception.ObjectiveException;

import java.net.URI;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AiSharedModelServiceTest {
    @TempDir Path tempDir;

    private JdbcTemplate h2(String name) {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:" + name + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE ai_user_setting ("
                + "uid VARCHAR(32) PRIMARY KEY, base_url VARCHAR(512) NOT NULL, "
                + "model VARCHAR(120) NOT NULL, key_ciphertext VARCHAR(6000) NOT NULL)");
        jdbc.execute("CREATE TABLE ai_shared_model ("
                + "id TINYINT PRIMARY KEY, enabled TINYINT(1) NOT NULL DEFAULT 0, "
                + "base_url VARCHAR(512) NOT NULL DEFAULT '', model VARCHAR(120) NOT NULL DEFAULT '', "
                + "key_ciphertext VARCHAR(6000) NOT NULL DEFAULT '', daily_limit INT NOT NULL DEFAULT 20, "
                + "updated_by VARCHAR(32), updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbc.execute("CREATE TABLE ai_shared_quota_usage ("
                + "uid VARCHAR(32) NOT NULL, usage_date DATE NOT NULL, used_count INT NOT NULL DEFAULT 0, "
                + "updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, PRIMARY KEY(uid, usage_date))");
        return jdbc;
    }

    private AiSharedModelService service(JdbcTemplate jdbc, AiProviderClient provider) {
        AiSharedModelService svc = new AiSharedModelService();
        AiSecretStore secrets = new AiSecretStore();
        ReflectionTestUtils.setField(secrets, "directory", tempDir.toString());
        AiEndpointPolicy endpoints = mock(AiEndpointPolicy.class);
        when(endpoints.endpoint(anyString())).thenAnswer(inv -> URI.create(inv.getArgument(0) + "/chat/completions"));
        ReflectionTestUtils.setField(svc, "jdbc", jdbc);
        ReflectionTestUtils.setField(svc, "secrets", secrets);
        ReflectionTestUtils.setField(svc, "endpoints", endpoints);
        ReflectionTestUtils.setField(svc, "provider", provider);
        return svc;
    }

    @Test
    void sharedPoolFallbackPersonalOverrideAndDailyQuota() {
        JdbcTemplate jdbc = h2("shared_pool_test");
        AiProviderClient provider = mock(AiProviderClient.class);
        when(provider.chat(anyString(), anyString(), anyString(), anyList())).thenReturn("OK");
        AiSharedModelService svc = service(jdbc, provider);

        AiSharedModelService.AdminConfigRequest req = new AiSharedModelService.AdminConfigRequest();
        req.enabled = true;
        req.baseUrl = "https://api.example.com/v1";
        req.model = "deepseek-chat";
        req.apiKey = "sk-shared-12345678";
        req.dailyLimit = 2;

        Map<String, Object> adminView = svc.adminSave("root-uid", req);
        assertEquals(true, adminView.get("enabled"));
        assertEquals(true, adminView.get("hasKey"));
        assertEquals(2, adminView.get("dailyLimit"));
        assertEquals("deepseek-chat", svc.adminTest().get("model"));

        AiSharedModelService.ResolvedModel resolved = svc.resolveForUser("stu-1");
        assertNotNull(resolved);
        assertTrue(resolved.isShared());
        assertEquals(AiSharedModelService.SHARED_OWNER, resolved.secretOwner);
        assertEquals("deepseek-chat", resolved.model);

        assertTrue(svc.consumeQuotaIfShared("stu-1", resolved.asRow()));
        assertTrue(svc.consumeQuotaIfShared("stu-1", resolved.asRow()));
        assertEquals(2, svc.usedToday("stu-1"));

        ObjectiveException limitHit = assertThrows(ObjectiveException.class,
                () -> svc.consumeQuotaIfShared("stu-1", resolved.asRow()));
        assertEquals(429, limitHit.getStatus());

        svc.refundQuota("stu-1", true);
        assertEquals(1, svc.usedToday("stu-1"));
        assertTrue(svc.consumeQuotaIfShared("stu-1", resolved.asRow()));

        // Personal BYOK overrides shared pool and does not consume shared quota
        jdbc.update("INSERT INTO ai_user_setting(uid,base_url,model,key_ciphertext) VALUES(?,?,?,?)",
                "stu-1", "https://personal.example.com/v1", "gpt-4o-mini", "cipher");
        AiSharedModelService.ResolvedModel personal = svc.resolveForUser("stu-1");
        assertNotNull(personal);
        assertFalse(personal.isShared());
        assertEquals("PERSONAL", personal.source);
        assertEquals("stu-1", personal.secretOwner);
        assertNotEquals(resolved.fingerprint, personal.fingerprint);
        assertFalse(svc.consumeQuotaIfShared("stu-1", personal.asRow()));

        Map<String, Object> cleared = svc.adminDelete("root-uid");
        assertEquals(false, cleared.get("enabled"));
        assertNull(svc.resolveShared());
    }
}
