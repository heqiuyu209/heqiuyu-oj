package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.pojo.dto.AiDTO;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class AiIntentRouterTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test void theSiteModelGetsOnlyABoundedQuestionAndEditorMetadata() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<JsonNode> sent = new AtomicReference<>();
        server.createContext("/api/chat", exchange -> {
            sent.set(json.readTree(exchange.getRequestBody()));
            byte[] body = json.writeValueAsBytes(json.createObjectNode().put("done", true).set("message",
                    json.createObjectNode().put("content", "{\"intent\":\"诊断当前代码\",\"lookupTopic\":\"\"}")));
            exchange.sendResponseHeaders(200, body.length);
            try (java.io.OutputStream output = exchange.getResponseBody()) { output.write(body); }
        });
        server.start();
        AiIntentRouter router = new AiIntentRouter(json, "http://127.0.0.1:" + server.getAddress().getPort(), "fixture");
        try {
            AiDTO.Chat dto = question("跑出来的数跟样例差了一点。\n```cpp\nINLINE_CODE\n```", true);
            AiDTO.EditorSnapshot editor = new AiDTO.EditorSnapshot();
            editor.setCode("RAW_EDITOR_CODE");
            dto.setEditorSnapshot(editor);
            dto.setMessages(Arrays.asList(message("user", String.join("", Collections.nCopies(400, "x"))),
                    message("assistant", "继续用公开样例验证"), dto.getMessages().get(0)));
            assertEquals(AiTutoringIntent.EDITOR, router.classify(dto).intent);
            JsonNode messages = sent.get().path("messages");
            String input = messages.path(messages.size() - 1).path("content").asText();
            assertTrue(input.contains("编辑器：有现成代码"));
            assertTrue(input.contains("消息内有粘贴的代码"));
            JsonNode recent = json.readTree(input.split("\n", 2)[0].substring("近期对话：".length()));
            assertEquals(180, recent.path(0).path("text").asText().length());
            assertFalse(sent.get().toString().contains("RAW_EDITOR_CODE"));
            assertFalse(sent.get().toString().contains("INLINE_CODE"));
        } finally {
            router.close();
            server.stop(0);
        }
    }

    @Test void invalidModelOutputCannotSelectUnrecognizedOperations() throws Exception {
        AiIntentRouter router = new AiIntentRouter(json, "", "fixture");
        try {
            assertThrows(ObjectiveException.class, () -> router.decision("{\"intent\":\"LOAD_ANY_CODE\",\"lookupTopic\":\"\"}"));
            assertThrows(ObjectiveException.class, () -> router.decision("{\"intent\":\"诊断当前代码\",\"lookupTopic\":\"\",\"path\":\"secret\"}"));
            assertEquals("", router.decision("{\"intent\":\"查找讲义\",\"lookupTopic\":\"https://example.org\"}").lookupTopic);
            assertEquals("", router.decision("{\"intent\":\"理解题意\",\"lookupTopic\":\"题面\"}").lookupTopic);
        } finally { router.close(); }
    }

    @Test void unconfiguredAndUnavailableRouterFallsBackToDeterministicRules() throws Exception {
        AiIntentRouter unconfigured = new AiIntentRouter(json, "", "fixture");
        try {
            AiIntentRouter.Decision statement = unconfigured.classify(question("解释题意", false));
            assertEquals(AiTutoringIntent.STATEMENT, statement.intent);
            assertTrue(statement.fallback);

            AiDTO.Chat editorPrompt = question("为什么不对", true);
            AiDTO.EditorSnapshot editor = new AiDTO.EditorSnapshot();
            editor.setCode("RAW_EDITOR_CODE");
            editorPrompt.setEditorSnapshot(editor);
            assertEquals(AiTutoringIntent.EDITOR, unconfigured.classify(editorPrompt).intent);
            assertEquals(AiTutoringIntent.EDITOR, unconfigured.classify(question("我照着题面写完了，算出来的数和样例对不上，能帮我看看吗？", true)).intent);
            assertEquals(AiTutoringIntent.STATEMENT, unconfigured.classify(question("先不看我的代码，能告诉我本题应该输出什么吗？", true)).intent);
            assertEquals(AiTutoringIntent.SUBMISSION, unconfigured.classify(question("刚才交上去的那次为什么超时了？", true)).intent);
            assertEquals(AiTutoringIntent.LEARNING, unconfigured.classify(question("我才学完 for 循环，想知道要按什么顺序补知识", false)).intent);
            AiIntentRouter.Decision knowledge = unconfigured.classify(question("站内讲义有没有讲过树状数组？", false));
            assertEquals(AiTutoringIntent.KNOWLEDGE, knowledge.intent);
            assertEquals("树状数组", knowledge.lookupTopic);
            assertEquals(AiTutoringIntent.GENERAL, unconfigured.classify(question("你好，陪我聊聊", false)).intent);
        } finally { unconfigured.close(); }

        HttpServer failingServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        failingServer.createContext("/api/chat", exchange -> {
            byte[] body = "upstream error".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(500, body.length);
            try (java.io.OutputStream output = exchange.getResponseBody()) { output.write(body); }
        });
        failingServer.start();
        AiIntentRouter remote = new AiIntentRouter(json, "http://127.0.0.1:" + failingServer.getAddress().getPort(), "fixture");
        try {
            AiIntentRouter.Decision recovered = remote.classify(question("帮我理解题意", true));
            assertEquals(AiTutoringIntent.STATEMENT, recovered.intent);
            assertTrue(recovered.fallback);
        } finally {
            remote.close();
            failingServer.stop(0);
        }
    }

    @Test void installedModelRoutesDifferentPhasesOfProblemTutoring() throws Exception {
        String endpoint = System.getenv("HOJ_TEST_INTENT_URL");
        assumeTrue(endpoint != null && !endpoint.isEmpty(), "The optional Ollama end-to-end test requires HOJ_TEST_INTENT_URL");
        AiIntentRouter router = new AiIntentRouter(json, endpoint, "qwen2.5:1.5b");
        try {
            assertRoute(router, "为什么不对", true, AiTutoringIntent.EDITOR);
            assertRoute(router, "我照着题面写完了，算出来的数和样例对不上，能帮我看看吗？", true, AiTutoringIntent.EDITOR);
            assertRoute(router, "帮我理解题意", true, AiTutoringIntent.STATEMENT);
            assertRoute(router, "刚才交上去的那次为什么超时了？", true, AiTutoringIntent.SUBMISSION);
            assertRoute(router, "我才学完 for 循环，想知道要按什么顺序补知识", true, AiTutoringIntent.LEARNING);
            assertRoute(router, "站内讲义有没有讲过树状数组？", false, AiTutoringIntent.KNOWLEDGE);
            assertRoute(router, "先不看我的代码，能告诉我本题应该输出什么吗？", true, AiTutoringIntent.STATEMENT);
        } finally { router.close(); }
    }

    private static void assertRoute(AiIntentRouter router, String text, boolean code, AiTutoringIntent expected) {
        long start = System.nanoTime();
        AiIntentRouter.Decision result = router.classify(question(text, code));
        System.out.println(expected + " -> " + result.intent + " in " + (System.nanoTime() - start) / 1_000_000 + " ms");
        assertEquals(expected, result.intent, text);
    }

    private static AiDTO.Chat question(String text, boolean editorHasCode) {
        AiDTO.Chat dto = new AiDTO.Chat();
        dto.setEditorHasCode(editorHasCode);
        dto.setMessages(Collections.singletonList(message("user", text)));
        return dto;
    }

    private static AiDTO.Message message(String role, String text) {
        AiDTO.Message message = new AiDTO.Message();
        message.setRole(role);
        message.setContent(text);
        return message;
    }
}
