package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import top.hcode.hoj.common.exception.ObjectiveException;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static top.hcode.hoj.manager.oj.ai.PlanningData.rows;

class AiDiagramCommandTest {
    private final ObjectMapper json = new ObjectMapper();
    private static final String SNAPSHOT = "{\"id\":\"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\",\"revision\":3,\"title\":\"最短路\","
            + "\"anchorId\":\"dijkstra\",\"nodes\":[{\"id\":\"root\",\"label\":\"最短路\"},{\"id\":\"dijkstra\",\"label\":\"Dijkstra\"},"
            + "{\"id\":\"bfs\",\"label\":\"BFS\"}],\"edges\":[{\"from\":\"root\",\"to\":\"bfs\",\"label\":\"无权图\"},"
            + "{\"from\":\"root\",\"to\":\"dijkstra\",\"label\":\"边权非负\"}]}";

    @Test void createsAConnectedDiagramAndRejectsInvalidEdges() throws Exception {
        String input = "{\"title\":\"二分\",\"nodes\":[{\"id\":\"root\",\"label\":\"二分\"},{\"id\":\"predicate\",\"label\":\"单调性\"}],"
                + "\"edges\":[{\"from\":\"root\",\"to\":\"predicate\",\"label\":\"判断条件\"}]}";
        Map<String,Object> diagram = AiDiagramCommand.parse(json.readTree(input), null, "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        assertEquals(1, diagram.get("revision"));
        assertEquals("单调性", rows(diagram, "nodes").get(1).get("label"));
        assertThrows(ObjectiveException.class, () -> AiDiagramCommand.parse(json.readTree(input.replace("\"to\":\"predicate\"", "\"to\":\"missing\"")), null, "a"));
        assertThrows(ObjectiveException.class, () -> AiDiagramCommand.parse(json.readTree(input.replace("\"from\":\"root\"", "\"from\":\"predicate\"")), null, "a"));
    }

    @Test void extensionsPreserveTheEntireSelectedGraph() throws Exception {
        Map<String,Object> existing = AiDiagramCommand.snapshot(json.readTree(SNAPSHOT));
        String input = "{\"anchorId\":\"dijkstra\",\"nodes\":[{\"id\":\"heap\",\"label\":\"优先队列\"}],"
                + "\"edges\":[{\"from\":\"dijkstra\",\"to\":\"heap\",\"label\":\"实现\"}]}";
        Map<String,Object> diagram = AiDiagramCommand.parse(json.readTree(input), existing, "ignored");
        assertEquals(existing.get("id"), diagram.get("id"));
        assertEquals(3, diagram.get("baseRevision"));
        assertEquals(4, diagram.get("revision"));
        assertEquals(rows(existing, "nodes"), rows(diagram, "nodes").subList(0, 3));
        assertEquals(rows(existing, "edges"), rows(diagram, "edges").subList(0, 2));
        assertThrows(ObjectiveException.class, () -> AiDiagramCommand.parse(json.readTree(input.replace("dijkstra", "bfs")), existing, "ignored"));
        assertThrows(ObjectiveException.class, () -> AiDiagramCommand.parse(json.readTree(input.replace("\"id\":\"heap\"", "\"id\":\"bfs\"")), existing, "ignored"));
    }

    @Test void routesDiagramRequestsWithoutChangingAdviceOrAccountCommands() {
        assertEquals(AiLearningIntent.Kind.DIAGRAM, AiLearningIntent.requested(
                "画一张图，梳理最短路", false, false, false, false, false).kind);
        assertEquals(AiDiagramCommand.EXTEND, AiLearningIntent.requested(
                "把有负边的分支展开", false, false, false, true, false).operation);
        assertNull(AiLearningIntent.requested("画板怎么用？", false, false, false, true, false));
        assertNull(AiLearningIntent.requested("用图论解释连通性", false, false, false, false, false));
        assertEquals(AiLearningIntent.Kind.TODO, AiLearningIntent.requested(
                "添加待办，练图论", false, false, false, true, false).kind);
        assertEquals(400, assertThrows(ObjectiveException.class, () -> AiLearningIntent.requested(
                "画一张知识图并启动25分钟番茄钟", false, false, false, false, false)).getStatus());
    }
}
