package top.hcode.hoj.manager.oj;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.common.exception.ObjectiveException;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SkillTreeManagerTest {
    private JdbcTemplate jdbc;
    private AlgorithmCatalog catalog;
    private LearningEvidenceManager evidenceManager;
    private SkillTreeManager manager;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:skill_tree_" + System.nanoTime() + ";MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE user_info (uuid VARCHAR(32) PRIMARY KEY, status INT)");
        jdbc.execute("CREATE TABLE skill_tree_config (id INT PRIMARY KEY, content_json TEXT, updated_by VARCHAR(64), gmt_modified TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbc.execute("INSERT INTO user_info VALUES ('alice', 0)");

        catalog = new AlgorithmCatalog();
        evidenceManager = mock(LearningEvidenceManager.class);
        when(evidenceManager.topicEvidence("alice")).thenReturn(Collections.<String, LearningEvidenceManager.TopicEvidence>emptyMap());

        manager = new SkillTreeManager();
        ReflectionTestUtils.setField(manager, "jdbc", jdbc);
        ReflectionTestUtils.setField(manager, "json", new ObjectMapper());
        ReflectionTestUtils.setField(manager, "catalog", catalog);
        ReflectionTestUtils.setField(manager, "evidenceManager", evidenceManager);
    }

    @Test
    void defaultConfigMatchesCatalogWithEightDomainsAndNinetyFourNodes() {
        Map<String, Object> tree = manager.skillTree("alice");
        assertEquals(Boolean.FALSE, tree.get("isCustom"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> domains = (List<Map<String, Object>>) tree.get("domains");
        assertEquals(8, domains.size());

        @SuppressWarnings("unchecked")
        Map<String, Object> summary = (Map<String, Object>) tree.get("summary");
        assertEquals(94, summary.get("totalNodes"));
        assertEquals(0, summary.get("masteredNodes"));

        Set<String> nodeCodes = new HashSet<>();
        for (Map<String, Object> domain : domains) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> nodes = (List<Map<String, Object>>) domain.get("nodes");
            for (Map<String, Object> node : nodes) {
                nodeCodes.add(String.valueOf(node.get("code")));
            }
        }
        Set<String> expected = new HashSet<>();
        for (AlgorithmCatalog.Topic t : catalog.topics()) expected.add(t.getCode());
        assertEquals(expected, nodeCodes);
    }

    @Test
    void computesMasteryAndTransitionsAcrossAllFourStates() {
        LearningEvidenceManager.TopicEvidence segBase = new LearningEvidenceManager.TopicEvidence();
        segBase.solved = 4;
        segBase.attempted = 5;
        segBase.representativeRating = 1600;
        segBase.objectiveSolved = 1;

        LearningEvidenceManager.TopicEvidence fenwick = new LearningEvidenceManager.TopicEvidence();
        fenwick.solved = 4;
        fenwick.attempted = 4;
        fenwick.representativeRating = 1500;

        LearningEvidenceManager.TopicEvidence heap = new LearningEvidenceManager.TopicEvidence();
        heap.solved = 3;
        heap.attempted = 3;
        heap.representativeRating = 1500;

        LearningEvidenceManager.TopicEvidence sparseTable = new LearningEvidenceManager.TopicEvidence();
        sparseTable.solved = 3;
        sparseTable.attempted = 4;
        sparseTable.representativeRating = 1500;

        LearningEvidenceManager.TopicEvidence block = new LearningEvidenceManager.TopicEvidence();
        block.solved = 1;
        block.attempted = 2;

        Map<String, LearningEvidenceManager.TopicEvidence> map = new HashMap<>();
        map.put("data-structure.fenwick", fenwick);
        map.put("data-structure.heap", heap);
        map.put("data-structure.sparse-table", sparseTable);
        map.put("data-structure.block", block);
        map.put("data-structure.general", segBase);
        when(evidenceManager.topicEvidence("alice")).thenReturn(map);

        Map<String, Object> tree = manager.skillTree("alice");
        Map<String, Map<String, Object>> byCode = indexNodes(tree);

        assertEquals("MASTERED", byCode.get("data-structure.fenwick").get("status"));
        assertTrue(((Integer) byCode.get("data-structure.general").get("mastery")) >= 70);
        assertEquals("IN_PROGRESS", byCode.get("data-structure.block").get("status"));
        assertEquals("RECOMMENDED", byCode.get("data-structure.segment-tree").get("status"));
        assertEquals("LOCKED", byCode.get("data-structure.hld").get("status"));
    }

    @Test
    void supportsDynamicCustomDomainAndRejectsCycles() {
        Map<String, Object> custom = new LinkedHashMap<>();
        custom.put("version", "custom-v2");

        Map<String, Object> dom = new LinkedHashMap<>();
        dom.put("code", "misc-new");
        dom.put("name", "扩展领域");
        dom.put("color", "#217e9d");
        dom.put("sortOrder", 0);
        custom.put("domains", Collections.singletonList(dom));

        Map<String, Object> n1 = new LinkedHashMap<>();
        n1.put("code", "misc-new.a");
        n1.put("name", "扩展节点A");
        n1.put("domainCode", "misc-new");
        n1.put("layer", 0);
        n1.put("order", 0);
        n1.put("targetSolved", 2);
        n1.put("prerequisites", Collections.emptyList());
        custom.put("nodes", Collections.singletonList(n1));

        // H2 doesn't support MySQL ON DUPLICATE KEY UPDATE in default mode unless MERGE is used; swap via validation test + direct insert
        SkillTreeManager.SkillTreeConfig parsed = new ObjectMapper().convertValue(custom, SkillTreeManager.SkillTreeConfig.class);
        manager.validateConfig(parsed);
        jdbc.update("INSERT INTO skill_tree_config(id, content_json, updated_by) VALUES(1, ?, 'root')",
                writeJson(custom));

        Map<String, Object> loaded = manager.skillTree("alice");
        assertEquals(Boolean.TRUE, loaded.get("isCustom"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> domains = (List<Map<String, Object>>) loaded.get("domains");
        assertTrue(domains.stream().anyMatch(d -> "misc-new".equals(d.get("code"))));
        assertTrue(domains.size() == 9);

        manager.resetConfig();
        assertEquals(Boolean.FALSE, manager.skillTree("alice").get("isCustom"));

        Map<String, Object> c1 = new LinkedHashMap<>(n1);
        c1.put("prerequisites", Collections.singletonList("misc-new.b"));
        Map<String, Object> c2 = new LinkedHashMap<>(n1);
        c2.put("code", "misc-new.b");
        c2.put("prerequisites", Collections.singletonList("misc-new.a"));
        custom.put("nodes", Arrays.asList(c1, c2));
        ObjectiveException ex = assertThrows(ObjectiveException.class, () -> manager.saveConfig(custom, "root"));
        assertEquals(400, ex.getStatus());
    }

    private String writeJson(Object value) {
        try {
            return new ObjectMapper().writeValueAsString(value);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Map<String, Object>> indexNodes(Map<String, Object> tree) {
        Map<String, Map<String, Object>> map = new HashMap<>();
        for (Map<String, Object> domain : (List<Map<String, Object>>) tree.get("domains")) {
            for (Map<String, Object> node : (List<Map<String, Object>>) domain.get("nodes")) {
                map.put(String.valueOf(node.get("code")), node);
            }
        }
        return map;
    }
}
