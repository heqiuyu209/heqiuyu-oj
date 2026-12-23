package top.hcode.hoj.manager.oj;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.manager.oj.ai.AiAccessGuard;

import java.sql.Timestamp;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UserApiTokenManagerTest {
    private JdbcTemplate jdbc;
    private AiAccessGuard guard;
    private UserApiTokenManager manager;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:pat_" + System.nanoTime() + ";MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE user_info (uuid VARCHAR(32) PRIMARY KEY, username VARCHAR(64), status INT)");
        jdbc.execute("CREATE TABLE role (id BIGINT PRIMARY KEY, role VARCHAR(32))");
        jdbc.execute("CREATE TABLE user_role (uid VARCHAR(32), role_id BIGINT)");
        jdbc.execute("CREATE TABLE user_api_token ("
                + "id BIGINT AUTO_INCREMENT PRIMARY KEY, uid VARCHAR(32) NOT NULL, name VARCHAR(80) NOT NULL, "
                + "scope VARCHAR(16) NOT NULL, token_prefix VARCHAR(24) NOT NULL, token_hash CHAR(64) NOT NULL UNIQUE, "
                + "expires_at TIMESTAMP NULL, last_used_at TIMESTAMP NULL, revoked_at TIMESTAMP NULL, "
                + "gmt_create TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO user_info VALUES ('alice', 'Alice', 0)");
        jdbc.update("INSERT INTO user_info VALUES ('root', 'root', 0)");
        jdbc.update("INSERT INTO role VALUES (1, 'root')");
        jdbc.update("INSERT INTO user_role VALUES ('root', 1)");

        guard = mock(AiAccessGuard.class);
        manager = new UserApiTokenManager();
        ReflectionTestUtils.setField(manager, "jdbc", jdbc);
        ReflectionTestUtils.setField(manager, "aiAccessGuard", guard);
    }

    @Test
    void storesOnlyHashEnforcesContestFuseAndSupportsRevocation() {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("name", "Codex CLI");
        req.put("scope", "STUDENT");
        req.put("expiresInDays", 30);

        Map<String, Object> issued = manager.createToken("alice", false, req);
        String plaintext = String.valueOf(issued.get("token"));
        long id = ((Number) issued.get("id")).longValue();
        assertTrue(plaintext.startsWith("hoj_pat_"));

        String storedHash = jdbc.queryForObject("SELECT token_hash FROM user_api_token WHERE id=?", String.class, id);
        assertNotEquals(plaintext, storedHash);
        assertEquals(UserApiTokenManager.sha256Hex(plaintext), storedHash);

        UserApiTokenManager.TokenPrincipal p = manager.authenticate("Bearer " + plaintext, false, true);
        assertEquals("alice", p.uid);
        assertEquals("STUDENT", p.scope);

        doThrow(new ObjectiveException(403, "比赛期间已停用")).when(guard).requireNonContestSilent("alice");
        assertEquals(403, assertThrows(ObjectiveException.class,
                () -> manager.authenticate(plaintext, false, true)).getStatus());

        doNothing().when(guard).requireNonContestSilent("alice");
        manager.revokeToken("alice", id);
        assertEquals(401, assertThrows(ObjectiveException.class,
                () -> manager.authenticate(plaintext, false, true)).getStatus());
    }

    @Test
    void enforcesAdminScopeAndLiveDbRoleAndExpiry() {
        assertEquals(403, assertThrows(ObjectiveException.class,
                () -> manager.createToken("alice", false, adminReq("no"))).getStatus());

        Map<String, Object> adminToken = manager.createToken("root", true, adminReq("ops"));
        String plaintext = String.valueOf(adminToken.get("token"));
        long id = ((Number) adminToken.get("id")).longValue();

        UserApiTokenManager.TokenPrincipal p = manager.authenticate(plaintext, true, false);
        assertTrue(p.admin);

        jdbc.update("DELETE FROM user_role WHERE uid='root'");
        assertEquals(403, assertThrows(ObjectiveException.class,
                () -> manager.authenticate(plaintext, true, false)).getStatus());

        jdbc.update("UPDATE user_api_token SET expires_at=? WHERE id=?",
                new Timestamp(System.currentTimeMillis() - 1000L), id);
        assertEquals(401, assertThrows(ObjectiveException.class,
                () -> manager.authenticate(plaintext, false, false)).getStatus());
    }

    private Map<String, Object> adminReq(String name) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("scope", "ADMIN");
        return m;
    }
}
