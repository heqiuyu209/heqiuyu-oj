package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.common.exception.ObjectiveException;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

/** A loopback-only controlled provider; production policy is not relaxed. No external requests. */
class AiProviderClientTest {
    HttpServer server; AiProviderClient client; AiEndpointPolicy policy; ObjectMapper json=new ObjectMapper();
    AtomicInteger status=new AtomicInteger(200), requests=new AtomicInteger(), redirected=new AtomicInteger();
    AtomicReference<String> errorBody = new AtomicReference<>();
    AtomicBoolean rejectLegacy=new AtomicBoolean();
    AtomicReference<String> authorization=new AtomicReference<>(), body=new AtomicReference<>();
    AtomicReference<String> finishReason=new AtomicReference<>(), replyContent=new AtomicReference<>("先检查边界条件。");
    @BeforeEach void setup() throws Exception {
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/v1/chat/completions",exchange->{
            requests.incrementAndGet();authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            ByteArrayOutputStream buffer=new ByteArrayOutputStream();byte[] chunk=new byte[1024];int n;while((n=exchange.getRequestBody().read(chunk))!=-1)buffer.write(chunk,0,n);body.set(new String(buffer.toByteArray(),StandardCharsets.UTF_8));
            exchange.getResponseHeaders().add("Location","/capture");boolean unsupported=rejectLegacy.getAndSet(false);
            com.fasterxml.jackson.databind.node.ObjectNode completion=json.createObjectNode();completion.putArray("choices").addObject().put("finish_reason",finishReason.get()).putObject("message").put("content",replyContent.get());
            byte[] output=unsupported?"{\"error\":{\"code\":\"unsupported_parameter\",\"param\":\"max_tokens\"}}".getBytes(StandardCharsets.UTF_8):json.writeValueAsBytes(completion);
            if (!unsupported && errorBody.get() != null) output = errorBody.get().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(unsupported?400:status.get(),output.length);exchange.getResponseBody().write(output);exchange.close();
        });
        server.createContext("/capture",exchange->{redirected.incrementAndGet();exchange.sendResponseHeaders(204,-1);exchange.close();});server.start();
        policy=new AiEndpointPolicy(){
            @Override public URI endpoint(String base){return URI.create("http://controlled-provider.test:"+server.getAddress().getPort()+"/v1/chat/completions");}
            @Override public InetAddress[] resolve(String host)throws UnknownHostException{return new InetAddress[]{InetAddress.getByName("127.0.0.1")};}
        };
        client=new AiProviderClient();ReflectionTestUtils.setField(client,"endpoints",policy);ReflectionTestUtils.setField(client,"json",json);
    }
    @AfterEach void cleanup(){client.close();policy.close();server.stop(0);}
    String call(){Map<String,String> message=new LinkedHashMap<>();message.put("role","user");message.put("content","如何检查循环边界？");return client.chat("unused","controlled-model","test-only-key",Collections.singletonList(message));}
    @Test void explainsFakeIpRejectionBeforeAnyModelRequest() {
        AiEndpointPolicy fakeIp = new AiEndpointPolicy() {
            @Override protected InetAddress[] lookup(String host) throws UnknownHostException {
                return new InetAddress[]{InetAddress.getByName("198.18.0.39")};
            }
        };
        try {
            ReflectionTestUtils.setField(client, "endpoints", fakeIp);
            ObjectiveException error = assertThrows(ObjectiveException.class, () ->
                    client.chat("https://provider.example/v1", "fixture-model", "not-a-key", Collections.emptyList()));
            assertEquals(502, error.getStatus());
            assertTrue(error.getMessage().contains("非公网地址"));
            assertTrue(error.getMessage().contains("Fake-IP"));
            assertEquals(0, requests.get());
        } finally {
            fakeIp.close();
        }
    }
    @Test void serializesCompatibleRequestAndSendsCredentialOnlyInHeader()throws Exception{
        assertEquals("先检查边界条件。",call());assertEquals("Bearer test-only-key",authorization.get());assertFalse(body.get().contains("test-only-key"));assertEquals("controlled-model",json.readTree(body.get()).path("model").asText());assertFalse(json.readTree(body.get()).path("stream").asBoolean());assertEquals(1,requests.get());
    }
    @Test void planningSendsOnlyConstraintsAndAcceptsExactlyOneNamedTool() throws Exception {
        String args="{\"operation\":\"MOVE\",\"fromDate\":\"2027-01-12\",\"toDate\":\"2027-01-16\"}";
        com.fasterxml.jackson.databind.node.ObjectNode root=json.createObjectNode();
        com.fasterxml.jackson.databind.node.ObjectNode message=root.putArray("choices").addObject().put("finish_reason","tool_calls").putObject("message");
        message.putNull("content");
        message.putArray("tool_calls").addObject().put("id","one").put("type","function").putObject("function").put("name","draft_training_plan").put("arguments",args);
        errorBody.set(json.writeValueAsString(root));
        AtomicInteger sent=new AtomicInteger();
        assertEquals(args,client.planning("unused","controlled-model","test-only-key","周三移到周六",System.currentTimeMillis()+5000,abort->sent.incrementAndGet()).content);
        com.fasterxml.jackson.databind.JsonNode request=json.readTree(body.get());
        assertEquals(2,request.path("messages").size()); assertEquals("周三移到周六",request.path("messages").get(1).path("content").asText());
        assertEquals(1,request.path("tools").size()); assertFalse(body.get().contains("selectionBasis")); assertFalse(body.get().contains("profile"));
        message.withArray("tool_calls").addObject(); errorBody.set(json.writeValueAsString(root));
        assertThrows(ObjectiveException.class,()->client.planning("unused","controlled-model","test-only-key","修改计划",System.currentTimeMillis()+5000,abort->sent.incrementAndGet()));
        assertEquals(2,sent.get()); assertEquals(2,requests.get());
    }
    @Test void todoUsesOneSupportedToolAndDoesNotTreatProseAsAWrite() throws Exception {
        List<Map<String,String>> turns=Collections.singletonList(new HashMap<>());
        turns.get(0).put("role","user");
        turns.get(0).put("content","帮我加个待办，复习二分");
        assertThrows(AiProviderClient.PlanningReplyException.class,()->client.todo("unused","controlled-model",
                "test-only-key",turns,"ADD",false,System.currentTimeMillis()+5000,abort->{}));
        com.fasterxml.jackson.databind.JsonNode sent=json.readTree(body.get());
        assertEquals("manage_todos",sent.path("tools").path(0).path("function").path("name").asText());
        assertEquals(1,sent.path("tools").size());
        assertEquals(2,sent.path("messages").size());
        assertFalse(body.get().contains("draft_training_plan"));
        assertFalse(body.get().contains("test-only-key"));
        assertEquals(1,requests.get());
    }
    @Test void newLearningToolsSendOnlyArgumentsAndAllowedCandidateMetadata() throws Exception {
        Map<String,Object> offer=PlanningData.fields("count",1,"fingerprint","stay-server-side","choices",Collections.singletonList(
                PlanningData.fields("id","PROGRAMMING:8","title","图的遍历","rating",1100)));
        List<Map<String,String>> turns=Collections.singletonList(new HashMap<>());
        turns.get(0).put("role","user"); turns.get(0).put("content","创建图论训练清单");
        String arguments="{\"name\":\"练习\",\"candidateIds\":[\"PROGRAMMING:8\"]}";
        com.fasterxml.jackson.databind.node.ObjectNode root=json.createObjectNode();
        com.fasterxml.jackson.databind.node.ObjectNode function=root.putArray("choices").addObject().put("finish_reason","tool_calls")
                .putObject("message").putArray("tool_calls").addObject().put("type","function")
                .putObject("function").put("name","create_training_list").put("arguments",arguments);
        errorBody.set(root.toString());
        assertEquals(arguments,client.trainingList("unused","controlled-model","test-only-key",turns,offer,System.currentTimeMillis()+5000,abort->{}).content);
        com.fasterxml.jackson.databind.JsonNode request=json.readTree(body.get());
        assertEquals("create_training_list",request.at("/tools/0/function/name").asText());
        assertEquals("PROGRAMMING:8",request.at("/tools/0/function/parameters/properties/candidateIds/items/enum/0").asText());
        assertEquals("PROGRAMMING:8",json.readTree(request.at("/messages/1/content").asText()).path(0).path("id").asText());
        assertFalse(body.get().contains("stay-server-side"));

        function.put("name","adjust_pomodoro").put("arguments","{\"action\":\"PAUSE\"}");
        errorBody.set(root.toString());
        assertEquals("{\"action\":\"PAUSE\"}",client.pomodoro("unused","controlled-model","test-only-key",
                turns,"PAUSE",System.currentTimeMillis()+5000,abort->{}).content);
        assertEquals("PAUSE",json.readTree(body.get()).at("/tools/0/function/parameters/properties/action/enum/0").asText());
        assertFalse(body.get().contains("PROGRAMMING:8"));
    }
    @Test void diagramSendsOnlyOneToolAndUsesTheSelectedGraph() throws Exception {
        String arguments="{\"anchorId\":\"dijkstra\",\"nodes\":[{\"id\":\"heap\",\"label\":\"优先队列\"}],"
                +"\"edges\":[{\"from\":\"dijkstra\",\"to\":\"heap\",\"label\":\"实现\"}]}";
        com.fasterxml.jackson.databind.node.ObjectNode root=json.createObjectNode();
        root.putArray("choices").addObject().put("finish_reason","tool_calls")
                .putObject("message").putArray("tool_calls").addObject().put("type","function")
                .putObject("function").put("name","draw_knowledge_map").put("arguments",arguments);
        errorBody.set(root.toString());
        com.fasterxml.jackson.databind.JsonNode graph=json.readTree("{\"id\":\"stay-in-hoj\",\"revision\":3,"
                +"\"title\":\"最短路\",\"anchorId\":\"dijkstra\",\"nodes\":[{\"id\":\"dijkstra\",\"label\":\"Dijkstra\"}],\"edges\":[]}");
        Map<String,String> user=new HashMap<>();
        user.put("role","user"); user.put("content","补上优先队列");
        assertEquals(arguments,client.diagram("unused","controlled-model","test-only-key",Collections.singletonList(user),
                graph,System.currentTimeMillis()+5000,abort->{}).content);
        com.fasterxml.jackson.databind.JsonNode request=json.readTree(body.get());
        assertEquals(1,request.path("tools").size());
        assertEquals("draw_knowledge_map",request.at("/tools/0/function/name").asText());
        assertEquals("补上优先队列",request.at("/messages/2/content").asText());
        com.fasterxml.jackson.databind.JsonNode sent=json.readTree(request.at("/messages/1/content").asText());
        assertEquals("dijkstra",sent.path("anchorId").asText());
        assertEquals("Dijkstra",sent.at("/nodes/0/label").asText());
        assertFalse(sent.has("revision"));
        assertFalse(body.get().contains("stay-in-hoj"));
        assertEquals(1,requests.get());
    }
    @Test void doesNotFollowRedirectsOrAutomaticallyRetryFailures(){
        status.set(307);assertThrows(ObjectiveException.class,this::call);assertEquals(0,redirected.get());assertEquals(1,requests.get());
        status.set(500);assertThrows(ObjectiveException.class,this::call);assertEquals(2,requests.get());
    }
    @Test void diagnosticsSeparateAccountQuotaConfigurationAndProviderFailure() {
        for (int statusCode : new int[]{401,403,404,429,503}) {
            status.set(statusCode); errorBody.set("<html>private-provider-trace</html>");
            String msg = assertThrows(ObjectiveException.class, this::call).getMessage();
            assertTrue(msg.contains("HTTP " + statusCode)); assertFalse(msg.contains("private-provider-trace"));
        }
        errorBody.set("{\"error\":{\"code\":\"insufficient_quota\"}}"); status.set(429);
        assertTrue(assertThrows(ObjectiveException.class, this::call).getMessage().contains("额度"));
        errorBody.set("{\"error\":{\"code\":\"model_not_found\"}}"); status.set(400);
        assertTrue(assertThrows(ObjectiveException.class, this::call).getMessage().contains("模型不存在"));
        assertEquals(7,requests.get());
    }
    @Test void retriesOnlyAnExplicitUnsupportedTokenParameterRejection()throws Exception{
        rejectLegacy.set(true);assertEquals("先检查边界条件。",call());assertEquals(2,requests.get());
        assertFalse(json.readTree(body.get()).has("max_tokens"));assertEquals(2048,json.readTree(body.get()).path("max_completion_tokens").asInt());
    }
    @Test void structuredOutputKeepsItsBudgetOnCompatibilityRetry()throws Exception{
        rejectLegacy.set(true);assertEquals("先检查边界条件。",client.chat("unused","controlled-model","test-only-key",Collections.emptyList(),8192));
        assertEquals(2,requests.get());assertEquals(8192,json.readTree(body.get()).path("max_completion_tokens").asInt());
        assertThrows(IllegalArgumentException.class,()->client.chat("unused","controlled-model","test-only-key",Collections.emptyList(),8193));assertEquals(2,requests.get());
    }
    @Test void validKnowledgeJsonDoesNotOverrideAnExplicitIncompleteFinishReason() throws Exception {
        Map<String,Object> citation=new LinkedHashMap<>();citation.put("citationId","K1");citation.put("excerpt","区间和是两个前缀和之差");
        replyContent.set("{\"answerable\":true,\"unansweredQuestions\":[],\"claims\":[{\"content\":\"先作差。\",\"evidence\":[{\"citationId\":\"K1\",\"quote\":\"两个前缀和之差\"}]}]}");
        for(String reason:Arrays.asList("length","content_filter","tool_calls")){
            finishReason.set(reason);assertThrows(ObjectiveException.class,()->client.chat("unused","controlled-model","test-only-key",Collections.emptyList(),2048));
        }
        finishReason.set("stop");String reply=client.chat("unused","controlled-model","test-only-key",Collections.emptyList(),2048);
        assertEquals(true,KnowledgeAnswer.parse(reply,Collections.singletonList(citation),json).get("answerable"));
        assertEquals(4,requests.get());assertEquals(2048,json.readTree(body.get()).path("max_tokens").asInt());
    }
    @Test void explicitlyTruncatedFilteredOrToolResponsesCannotBecomeStructuredDrafts(){
        for(String reason:Arrays.asList("length","content_filter","tool_calls")){
            finishReason.set(reason);assertThrows(ObjectiveException.class,()->client.chat("unused","controlled-model","test-only-key",Collections.emptyList(),8192));
        }
        assertEquals(3,requests.get());finishReason.set("stop");assertEquals("先检查边界条件。",client.chat("unused","controlled-model","test-only-key",Collections.emptyList(),8192));
    }

    @Test void streamChatEmitsSseDeltasAndFallsBackToJson() throws Exception {
        HttpServer sseServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        sseServer.createContext("/v1/chat/completions", exchange -> {
            ByteArrayOutputStream reqBuf = new ByteArrayOutputStream();
            byte[] tmp = new byte[1024]; int n;
            while ((n = exchange.getRequestBody().read(tmp)) != -1) reqBuf.write(tmp, 0, n);
            body.set(new String(reqBuf.toByteArray(), StandardCharsets.UTF_8));
            String sse = "data: {\"choices\":[{\"delta\":{\"content\":\"你好\"}}]}\n\n"
                    + "data: {\"choices\":[{\"delta\":{\"content\":\"，世界\"},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5}}\n\n"
                    + "data: [DONE]\n\n";
            byte[] out = sse.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
            exchange.sendResponseHeaders(200, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        sseServer.start();
        AiEndpointPolicy ssePolicy = new AiEndpointPolicy() {
            @Override public URI endpoint(String base) { return URI.create("http://sse.test:" + sseServer.getAddress().getPort() + "/v1/chat/completions"); }
            @Override public InetAddress[] resolve(String host) throws UnknownHostException { return new InetAddress[]{InetAddress.getByName("127.0.0.1")}; }
        };
        try {
            ReflectionTestUtils.setField(client, "endpoints", ssePolicy);
            List<String> deltas = new ArrayList<>();
            Map<String, String> message = new LinkedHashMap<>();
            message.put("role", "user"); message.put("content", "流式测试");
            AiProviderClient.Completion streamed = client.streamChat("unused", "controlled-model", "test-only-key",
                    Collections.singletonList(message), 1200, System.currentTimeMillis() + 5000, deltas::add);
            assertEquals("你好，世界", streamed.content);
            assertEquals(Arrays.asList("你好", "，世界"), deltas);
            assertEquals(10L, streamed.usage.get("inputTokens"));
            assertTrue(json.readTree(body.get()).path("stream").asBoolean());

            ReflectionTestUtils.setField(client, "endpoints", policy);
            List<String> jsonFallback = new ArrayList<>();
            finishReason.set("stop");
            AiProviderClient.Completion plain = client.streamTutor("unused", "controlled-model", "test-only-key",
                    Collections.singletonList(message), 1200, System.currentTimeMillis() + 5000, jsonFallback::add);
            assertEquals("先检查边界条件。", plain.content);
            assertEquals(Collections.singletonList("先检查边界条件。"), jsonFallback);
        } finally {
            ssePolicy.close();
            sseServer.stop(0);
        }
    }

    @Test void lengthTruncationRecordsDistinctErrorCodeAndUsage() throws Exception {
        AiTraceService trace = org.mockito.Mockito.mock(AiTraceService.class);
        ReflectionTestUtils.setField(client, "traceService", trace);
        com.fasterxml.jackson.databind.node.ObjectNode root = json.createObjectNode();
        root.putArray("choices").addObject().put("finish_reason", "length").putObject("message").put("content", "partial");
        com.fasterxml.jackson.databind.node.ObjectNode usage = root.putObject("usage");
        usage.put("prompt_tokens", 123);
        usage.put("completion_tokens", 1536);
        errorBody.set(json.writeValueAsString(root));

        Map<String, String> message = new LinkedHashMap<>();
        message.put("role", "user");
        message.put("content", "如何检查循环边界？");
        assertThrows(AiProviderClient.TruncatedReplyException.class, () ->
                client.chat("unused", "controlled-model", "test-only-key", Collections.singletonList(message), 2048));

        org.mockito.ArgumentCaptor<AiTraceService.TraceRecord> captor =
                org.mockito.ArgumentCaptor.forClass(AiTraceService.TraceRecord.class);
        org.mockito.Mockito.verify(trace).record(captor.capture());
        AiTraceService.TraceRecord rec = captor.getValue();
        assertEquals("ERROR", rec.status);
        assertEquals("LENGTH_TRUNCATED", rec.errorCode);
        assertEquals(123, rec.promptTokens);
        assertEquals(1536, rec.completionTokens);
    }
}
