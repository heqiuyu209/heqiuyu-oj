package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.manager.oj.AlgorithmCatalog;

import java.io.InputStream;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class AiTutoringTopicsTest {
    @Test
    void loadsFullAlgorithmCatalogWithValidAcyclicPrerequisites() throws Exception {
        AiTutoringTopics topics = new AiTutoringTopics();
        List<AlgorithmCatalog.Topic> catalogTopics;
        try (InputStream input = new ClassPathResource("algorithm-topics.json").getInputStream()) {
            catalogTopics = new ObjectMapper().readValue(input, new TypeReference<List<AlgorithmCatalog.Topic>>() {});
        }
        assertEquals(94, catalogTopics.size());
        for (AlgorithmCatalog.Topic entry : catalogTopics) {
            AiTutoringTopics.Topic loaded = topics.get(entry.getCode());
            assertNotNull(loaded, "Missing tutoring topic for " + entry.getCode());
            assertNotNull(loaded.name);
            assertFalse(loaded.name.trim().isEmpty());
            assertNotNull(loaded.exercise);
            assertFalse(loaded.exercise.trim().isEmpty());
        }

        List<String> dpChain = topics.ordered(Collections.singletonList("dp.knapsack")).stream()
                .map(t -> t.code).collect(Collectors.toList());
        assertEquals("arrays", dpChain.get(dpChain.indexOf("dp.general") - 1));
        assertTrue(dpChain.indexOf("dp.general") < dpChain.indexOf("dp.knapsack"));

        List<String> flowChain = topics.ordered(Collections.singletonList("graph.flow")).stream()
                .map(t -> t.code).collect(Collectors.toList());
        assertTrue(flowChain.contains("graph.general"));
        assertTrue(flowChain.contains("search.bfs"));

        for (String representative : new String[]{"data-structure.segment-tree", "math.crt", "string.kmp", "geometry.convex-hull"}) {
            List<AiTutoringTopics.Topic> chain = topics.ordered(Collections.singletonList(representative));
            assertTrue(chain.size() >= 3, "Expected prerequisite chain for " + representative);
            assertEquals(representative, chain.get(chain.size() - 1).code);
        }
    }

    @Test
    void resolvesAlgorithmCatalogAndAliasFallbacks() {
        AiTutoringTopics topics = new AiTutoringTopics();
        ReflectionTestUtils.setField(topics, "catalog", new AlgorithmCatalog());
        assertEquals("dp.general", topics.forTag("dp"));
        assertEquals("graph.flow", topics.forTag("flows"));
        assertEquals("data-structure.dsu", topics.forTag("dsu"));
        assertEquals("graph.trees", topics.forTag("trees"));
        assertEquals("basics.binary-search", topics.forTag("binary search"));
        assertEquals("graph.shortest-path", topics.forTag("最短路"));
    }
}
