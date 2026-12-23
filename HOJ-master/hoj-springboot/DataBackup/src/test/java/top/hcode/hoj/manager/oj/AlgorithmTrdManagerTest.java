package top.hcode.hoj.manager.oj;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.manager.oj.ai.AiAccessGuard;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AlgorithmTrdManagerTest {
    private AiAccessGuard guard;
    private AlgorithmTrdManager manager;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:trd_" + System.nanoTime() + ";MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE algorithm_trd_snippet ("
                + "id BIGINT AUTO_INCREMENT PRIMARY KEY, uid VARCHAR(32) NOT NULL, author_name VARCHAR(64) DEFAULT '', "
                + "title VARCHAR(160) NOT NULL, domain_code VARCHAR(64) DEFAULT 'basics', topic_code VARCHAR(64) DEFAULT '', "
                + "visibility VARCHAR(16) DEFAULT 'PRIVATE', language VARCHAR(24) DEFAULT 'cpp', code TEXT NOT NULL, "
                + "complexity VARCHAR(120) DEFAULT '', notes_md TEXT, source_doc_id VARCHAR(64) DEFAULT '', "
                + "pinned TINYINT DEFAULT 0, gmt_create TIMESTAMP DEFAULT CURRENT_TIMESTAMP, gmt_modified TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        guard = mock(AiAccessGuard.class);
        manager = new AlgorithmTrdManager();
        ReflectionTestUtils.setField(manager, "jdbc", jdbc);
        ReflectionTestUtils.setField(manager, "aiAccessGuard", guard);
    }

    @Test
    void enforcesPrivateIsolationTeamSharingForkAndAdminOverride() {
        Map<String, Object> priv = new LinkedHashMap<>();
        priv.put("title", "我的私有线段树");
        priv.put("domainCode", "data-structure");
        priv.put("language", "cpp");
        priv.put("visibility", "PRIVATE");
        priv.put("code", "struct Seg{};");
        Map<String, Object> createdPriv = manager.create("alice", "Alice", priv);
        long privId = ((Number) createdPriv.get("id")).longValue();

        Map<String, Object> team = new LinkedHashMap<>(priv);
        team.put("title", "队内共享 Dijkstra");
        team.put("domainCode", "graph");
        team.put("visibility", "TEAM");
        team.put("complexity", "O((n+m)log n)");
        Map<String, Object> createdTeam = manager.create("alice", "Alice", team);
        long teamId = ((Number) createdTeam.get("id")).longValue();

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bobAll = (List<Map<String, Object>>) manager.list("bob", "ALL", "", "", "").get("items");
        assertEquals(1, bobAll.size());
        assertEquals("队内共享 Dijkstra", bobAll.get(0).get("title"));

        assertEquals(404, assertThrows(ObjectiveException.class, () -> manager.forkToMine("bob", "Bob", privId)).getStatus());
        assertEquals(403, assertThrows(ObjectiveException.class, () -> manager.update("bob", false, teamId, Collections.<String, Object>singletonMap("title", "bad"))).getStatus());
        assertEquals(403, assertThrows(ObjectiveException.class, () -> manager.delete("bob", false, teamId)).getStatus());

        Map<String, Object> forked = manager.forkToMine("bob", "Bob", teamId);
        assertEquals("PRIVATE", forked.get("visibility"));
        assertEquals("bob", forked.get("uid"));

        Map<String, Object> adminUpdated = manager.update("bob", true, teamId, Collections.<String, Object>singletonMap("title", "管理员修订 Dijkstra"));
        assertEquals("管理员修订 Dijkstra", adminUpdated.get("title"));
    }

    @Test
    void blocksAccessDuringContest() {
        doThrow(new ObjectiveException(403, "比赛期间已停用")).when(guard).requireNonContestSilent("alice");
        assertEquals(403, assertThrows(ObjectiveException.class, () -> manager.list("alice", "ALL", "", "", "")).getStatus());
        assertEquals(403, assertThrows(ObjectiveException.class, () -> manager.create("alice", "Alice", Collections.<String, Object>emptyMap())).getStatus());
    }
}
