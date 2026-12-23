package top.hcode.hoj.manager.oj;

import com.fasterxml.jackson.databind.ObjectMapper;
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

class LearningReviewNoteManagerTest {
    private JdbcTemplate jdbc;
    private AiAccessGuard guard;
    private LearningReviewNoteManager manager;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:review_note_" + System.nanoTime() + ";MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE learning_review_note ("
                + "id BIGINT AUTO_INCREMENT PRIMARY KEY, uid VARCHAR(32) NOT NULL, title VARCHAR(160) NOT NULL, "
                + "content_md TEXT NOT NULL, source_kind VARCHAR(32) NOT NULL, source_ref VARCHAR(128) DEFAULT '', "
                + "tags_json TEXT, links_json TEXT, pinned TINYINT NOT NULL DEFAULT 0, "
                + "gmt_create TIMESTAMP DEFAULT CURRENT_TIMESTAMP, gmt_modified TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbc.execute("CREATE TABLE contest (id BIGINT PRIMARY KEY, title VARCHAR(100))");
        jdbc.execute("CREATE TABLE contest_virtual_run (id BIGINT PRIMARY KEY, cid BIGINT, tid BIGINT, uid VARCHAR(32), ends_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE problem (id BIGINT PRIMARY KEY, problem_id VARCHAR(32), title VARCHAR(100), auth INT)");
        jdbc.execute("CREATE TABLE judge (submit_id BIGINT AUTO_INCREMENT PRIMARY KEY, uid VARCHAR(32), cid BIGINT, pid BIGINT, status INT, submit_time TIMESTAMP)");

        guard = mock(AiAccessGuard.class);
        manager = new LearningReviewNoteManager();
        ReflectionTestUtils.setField(manager, "jdbc", jdbc);
        ReflectionTestUtils.setField(manager, "json", new ObjectMapper());
        ReflectionTestUtils.setField(manager, "aiAccessGuard", guard);
    }

    @Test
    void extractsTagsAndLinksWhileIgnoringCodeBlocksAndHeadings() {
        String md = "# 标题不算标签\n\n"
                + "卡在了 @problem:P1000 和 @doc:doc-123，参考 @topic:graph.shortest-path @vp:42。\n"
                + "#图论 #最短路\n"
                + "```cpp\n#include <iostream>\n// @problem:FAKE\n```\n"
                + "行内 `@doc:fake-doc` 和 `#fake` 忽略";

        List<String> tags = LearningReviewNoteManager.extractTags(md, Collections.<String>emptyList());
        assertEquals(Arrays.asList("图论", "最短路"), tags);

        List<Map<String, String>> links = LearningReviewNoteManager.extractLinks(md, Collections.<Map<String, String>>emptyList());
        assertEquals(4, links.size());
        assertEquals("problem", links.get(0).get("type"));
        assertEquals("P1000", links.get(0).get("ref"));
        assertEquals("doc", links.get(1).get("type"));
        assertEquals("topic", links.get(2).get("type"));
        assertEquals("vp", links.get(3).get("type"));
    }

    @Test
    void supportsCrudFilteringBacklinksAndOwnershipIsolation() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", "Dijkstra 忘判重");
        body.put("contentMd", "排查 @problem:P1000 后发现漏了 `vis[u]` #图论 #最短路");
        body.put("sourceKind", "PROBLEM");
        body.put("sourceRef", "P1000");

        Map<String, Object> created = manager.create("alice", body);
        long id = ((Number) created.get("id")).longValue();
        assertEquals("alice".equals("alice"), id > 0);

        Map<String, Object> listed = manager.list("alice", "Dijkstra", "图论", "problem", "P1000", 1, 20);
        assertEquals(1, listed.get("total"));

        List<Map<String, Object>> backlinks = manager.backlinks("alice", "problem", "P1000");
        assertEquals(1, backlinks.size());
        assertTrue(manager.backlinks("bob", "problem", "P1000").isEmpty());

        ObjectiveException updateDenied = assertThrows(ObjectiveException.class,
                () -> manager.update("bob", id, Collections.<String, Object>singletonMap("title", "hack")));
        assertEquals(404, updateDenied.getStatus());

        ObjectiveException deleteDenied = assertThrows(ObjectiveException.class, () -> manager.delete("bob", id));
        assertEquals(404, deleteDenied.getStatus());

        Map<String, Object> updated = manager.update("alice", id, Collections.<String, Object>singletonMap("pinned", true));
        assertEquals(Boolean.TRUE, updated.get("pinned"));

        manager.delete("alice", id);
        assertEquals(0, manager.list("alice", "", "", "", "", 1, 20).get("total"));
    }

    @Test
    void proactiveSuggestionsRespectContestFenceAndReturnVpAndStuckProblems() {
        long now = System.currentTimeMillis();
        jdbc.update("INSERT INTO contest VALUES (7, '新生训练赛')");
        jdbc.update("INSERT INTO contest_virtual_run VALUES (99, 7, NULL, 'alice', ?)", new Timestamp(now - 3600_000L));
        jdbc.update("INSERT INTO problem VALUES (1, 'P1001', '二分答案', 1)");
        for (int i = 0; i < 3; i++) {
            jdbc.update("INSERT INTO judge(uid, cid, pid, status, submit_time) VALUES('alice', 0, 1, -1, ?)", new Timestamp(now - 1000_000L));
        }

        doThrow(new ObjectiveException(403, "比赛期间主动提示已自动停用")).when(guard).requireNonContestSilent("alice");
        Map<String, Object> blocked = manager.proactiveSuggestions("alice");
        assertEquals(Boolean.TRUE, blocked.get("contestBlocked"));
        assertTrue(((List<?>) blocked.get("suggestions")).isEmpty());

        doNothing().when(guard).requireNonContestSilent("alice");
        Map<String, Object> active = manager.proactiveSuggestions("alice");
        assertEquals(Boolean.FALSE, active.get("contestBlocked"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> suggestions = (List<Map<String, Object>>) active.get("suggestions");
        assertEquals(2, suggestions.size());
        assertEquals("VP", suggestions.get(0).get("kind"));
        assertEquals("PROBLEM", suggestions.get(1).get("kind"));
    }
}
