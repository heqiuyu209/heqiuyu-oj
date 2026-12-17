package top.hcode.hoj.manager.admin.datascreen;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.manager.oj.AlgorithmCatalog;
import top.hcode.hoj.manager.oj.LearningRankManager;
import top.hcode.hoj.mapper.JudgeMapper;
import top.hcode.hoj.pojo.dto.AiDTO;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DataScreenManagerTopicTest {

    private DataScreenManager manager;
    private JdbcTemplate jdbcTemplate;
    private JudgeMapper judgeMapper;
    private LearningRankManager learningRankManager;

    @BeforeEach
    void setup() {
        manager = new DataScreenManager();
        jdbcTemplate = mock(JdbcTemplate.class);
        judgeMapper = mock(JudgeMapper.class);
        learningRankManager = mock(LearningRankManager.class);
        AlgorithmCatalog catalog = new AlgorithmCatalog();

        ReflectionTestUtils.setField(manager, "jdbcTemplate", jdbcTemplate);
        ReflectionTestUtils.setField(manager, "judgeMapper", judgeMapper);
        ReflectionTestUtils.setField(manager, "learningRankManager", learningRankManager);
        ReflectionTestUtils.setField(manager, "catalog", catalog);
    }

    @Test
    void classifyTopicStatusHandlesNoProblemsStuckUntappedWeakAndOk() {
        assertEquals("NO_PROBLEMS", DataScreenManager.classifyTopicStatus(0, 0.0, 0.0, 0, 0.0));
        assertEquals("STUCK", DataScreenManager.classifyTopicStatus(5, 25.0, 0.4, 4, 20.0));
        assertEquals("UNTAPPED", DataScreenManager.classifyTopicStatus(5, 5.0, 0.1, 1, 50.0));
        assertEquals("WEAK", DataScreenManager.classifyTopicStatus(5, 22.0, 0.4, 2, 60.0));
        assertEquals("OK", DataScreenManager.classifyTopicStatus(5, 45.0, 1.2, 10, 55.0));
    }

    @Test
    void loadTopicAnalysisDeduplicatesAliasesExcludesNoProblemsFromWeakAndBuildsAiMaterial() throws Exception {
        when(jdbcTemplate.queryForObject(contains("SELECT COUNT(*) FROM user_info"), eq(Integer.class), eq(2024)))
                .thenReturn(20);
        when(jdbcTemplate.queryForList(contains("DISTINCT grade"), eq(Integer.class)))
                .thenReturn(Collections.singletonList(2024));
        when(judgeMapper.getDataScreenOverview(30, 2024)).thenReturn(Collections.singletonMap("totalSubmit", 50));
        when(judgeMapper.getDataScreenDailyTrend(30, 2024)).thenReturn(Collections.emptyList());
        when(judgeMapper.getDataScreenHourlyTrend(2024)).thenReturn(Collections.emptyList());
        when(judgeMapper.getDataScreenProblemRank(20, 30, 2024)).thenReturn(Collections.emptyList());
        when(judgeMapper.getDataScreenUserRank(50, 30, 2024)).thenReturn(Collections.emptyList());
        when(judgeMapper.getDataScreenRecentSubmissions(50, 2024)).thenReturn(Collections.emptyList());
        when(learningRankManager.groupLeaderboards(2024)).thenReturn(Collections.emptyList());

        Map<String, Object> avail1 = row("pid", 1001L, "tag_name", "最短路");
        Map<String, Object> avail2 = row("pid", 1001L, "tag_name", "Dijkstra");
        Map<String, Object> avail3 = row("pid", 1002L, "tag_name", "动态规划");
        when(jdbcTemplate.queryForList(contains("DISTINCT p.id AS pid")))
                .thenReturn(Arrays.asList(avail1, avail2, avail3));

        Map<String, Object> stat1 = statRow("u1", 1001L, "最短路", 10L, 1L, 1L);
        Map<String, Object> statAliasDup = statRow("u1", 1001L, "Dijkstra", 10L, 1L, 1L);
        Map<String, Object> stat2 = statRow("u2", 1001L, "最短路", 5L, 0L, 0L);
        Map<String, Object> stat3 = statRow("u3", 1001L, "最短路", 5L, 0L, 0L);
        when(jdbcTemplate.queryForList(contains("GROUP BY j.uid, j.pid, t.name"), eq(30), eq(2024)))
                .thenReturn(Arrays.asList(stat1, statAliasDup, stat2, stat3));

        Map<String, Object> info = manager.getDataScreenInfo(30, 2024);
        List<Map<String, Object>> breakdown = asMapList(info.get("topicBreakdown"));
        List<Map<String, Object>> weakTopics = asMapList(info.get("weakTopics"));
        assertNotNull(breakdown);
        assertFalse(breakdown.isEmpty());
        assertNotNull(weakTopics);
        assertTrue(weakTopics.stream().noneMatch(t -> "NO_PROBLEMS".equals(t.get("status"))));

        Map<String, Object> shortestPath = breakdown.stream()
                .filter(g -> "graph".equals(g.get("groupCode")))
                .flatMap(g -> asMapList(g.get("topics")).stream())
                .filter(t -> "graph.shortest-path".equals(t.get("code")))
                .findFirst()
                .orElse(null);
        assertNotNull(shortestPath);
        assertEquals(1, shortestPath.get("availableProblems"));
        assertEquals(20L, ((Number) shortestPath.get("totalSubmissions")).longValue());
        assertEquals(1L, ((Number) shortestPath.get("acSubmissions")).longValue());
        assertEquals("STUCK", shortestPath.get("status"));

        AiDTO.DataScreenAnalysis dto = new AiDTO.DataScreenAnalysis();
        dto.setViewMode("single");
        dto.setGrade(2024);
        dto.setDays(30);
        dto.setFocusGroupCode("graph");

        Map<String, Object> material = manager.buildAiMaterial(dto);
        assertEquals("single", material.get("viewMode"));
        assertEquals(2024, material.get("grade"));
        assertNotNull(material.get("focusGroup"));
        assertNotNull(material.get("weakTopics"));
    }

    private static List<Map<String, Object>> asMapList(Object value) {
        if (!(value instanceof List<?>)) {
            return Collections.emptyList();
        }
        List<Map<String, Object>> result = new java.util.ArrayList<>();
        for (Object item : (List<?>) value) {
            if (item instanceof Map<?, ?>) {
                Map<String, Object> map = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : ((Map<?, ?>) item).entrySet()) {
                    map.put(String.valueOf(entry.getKey()), entry.getValue());
                }
                result.add(map);
            }
        }
        return result;
    }

    private static Map<String, Object> row(String k1, Object v1, String k2, Object v2) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put(k1, v1);
        map.put(k2, v2);
        return map;
    }

    private static Map<String, Object> statRow(String uid, long pid, String tagName, long sub, long ac, long recentAc) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("uid", uid);
        map.put("pid", pid);
        map.put("tag_name", tagName);
        map.put("sub_cnt", sub);
        map.put("ac_cnt", ac);
        map.put("recent_ac", recentAc);
        return map;
    }
}
