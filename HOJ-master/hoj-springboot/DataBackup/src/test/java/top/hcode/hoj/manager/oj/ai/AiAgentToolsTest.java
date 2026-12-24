package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.StreamUtils;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.manager.oj.AlgorithmCatalog;
import top.hcode.hoj.manager.oj.LearningEvidenceManager;
import top.hcode.hoj.manager.oj.LearningProfileManager;
import top.hcode.hoj.manager.oj.LearningRecommendationManager;
import top.hcode.hoj.pojo.dto.AiDTO;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Timestamp;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AiAgentToolsTest {
    @TempDir Path folder;
    private JdbcTemplate jdbc;
    private ObjectMapper json;
    private AiAssistantManager assistant;
    private AiConversationHistory history;
    private AiAccessGuard guard;
    private AiProviderClient provider;
    private LearningAccountTasks tasks;
    private LearningProfileManager profiles;
    private LearningRecommendationManager recommendations;
    private KnowledgeManager knowledge;
    private PlanningRunStore runs;
    private String confirmedModel;
    private long time = 100000L;
    private int acquired = 0;
    private int released = 0;

    @BeforeEach
    void setup() throws Exception {
        DriverManagerDataSource source = new DriverManagerDataSource(
                "jdbc:h2:mem:agent_tools;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("DROP ALL OBJECTS");
        json = new ObjectMapper();
        jdbc.execute("CREATE TABLE user_info(uuid VARCHAR(32) PRIMARY KEY,status INT)");
        jdbc.execute("INSERT INTO user_info VALUES('alice',0)");
        jdbc.execute("CREATE TABLE contest(id BIGINT PRIMARY KEY,start_time TIMESTAMP,end_time TIMESTAMP,visible BOOLEAN DEFAULT FALSE,auth INT DEFAULT 0)");
        jdbc.execute("CREATE TABLE contest_register(cid BIGINT,uid VARCHAR(32),status INT DEFAULT 0)");
        jdbc.execute("CREATE TABLE judge(cid BIGINT,uid VARCHAR(32),submit_time TIMESTAMP)");
        jdbc.execute("CREATE TABLE paper_run(contest_id BIGINT,uid VARCHAR(32))");
        jdbc.execute("CREATE TABLE ai_site_policy(id TINYINT PRIMARY KEY,contest_mode BOOLEAN NOT NULL)");
        jdbc.execute("INSERT INTO ai_site_policy VALUES(1,FALSE)");
        jdbc.execute("CREATE TABLE ai_chat_history(id CHAR(32) PRIMARY KEY,uid VARCHAR(32),scope_hash CHAR(64),history_json TEXT,expires_ms BIGINT)");
        String schema = StreamUtils.copyToString(new ClassPathResource("ai-assistant.sql").getInputStream(), StandardCharsets.UTF_8)
                .replace(" COLLATE=utf8mb4_unicode_ci", "");
        String virtualSchema = StreamUtils.copyToString(new ClassPathResource("virtual-contests.sql").getInputStream(), StandardCharsets.UTF_8)
                .replace(" COLLATE=utf8mb4_unicode_ci", "");
        try (Connection c = source.getConnection()) {
            ScriptUtils.executeSqlScript(c, new ByteArrayResource(schema.getBytes(StandardCharsets.UTF_8)));
            ScriptUtils.executeSqlScript(c, new ByteArrayResource(virtualSchema.getBytes(StandardCharsets.UTF_8)));
        }
        guard = new AiAccessGuard() {
            @Override protected long now() { return time; }
            @Override public void acquire(String uid, String requestId) { acquired++; }
            @Override public void acquire(String uid, String requestId, long leaseMs) { acquire(uid, requestId); }
            @Override public void release(String uid, String requestId) { released++; }
        };
        ReflectionTestUtils.setField(guard, "jdbc", jdbc);

        AiEndpointPolicy endpoints = new AiEndpointPolicy();
        AiSecretStore secrets = new AiSecretStore();
        ReflectionTestUtils.setField(secrets, "directory", folder.toString());
        provider = mock(AiProviderClient.class);
        tasks = mock(LearningAccountTasks.class);
        profiles = mock(LearningProfileManager.class);
        recommendations = mock(LearningRecommendationManager.class);
        knowledge = mock(KnowledgeManager.class);
        runs = mock(PlanningRunStore.class);

        AiAgentTools agentTools = new AiAgentTools();
        ReflectionTestUtils.setField(agentTools, "tasks", tasks);
        ReflectionTestUtils.setField(agentTools, "profiles", profiles);
        ReflectionTestUtils.setField(agentTools, "evidence", mock(LearningEvidenceManager.class));
        ReflectionTestUtils.setField(agentTools, "recommendations", recommendations);
        ReflectionTestUtils.setField(agentTools, "knowledge", knowledge);
        ReflectionTestUtils.setField(agentTools, "json", json);

        assistant = new AiAssistantManager() { @Override protected String uid() { return "alice"; } };
        ReflectionTestUtils.setField(assistant, "jdbc", jdbc);
        ReflectionTestUtils.setField(assistant, "json", json);
        ReflectionTestUtils.setField(assistant, "secrets", secrets);
        ReflectionTestUtils.setField(assistant, "endpoints", endpoints);
        ReflectionTestUtils.setField(assistant, "access", guard);
        ReflectionTestUtils.setField(assistant, "provider", provider);
        ReflectionTestUtils.setField(assistant, "profiles", profiles);
        ReflectionTestUtils.setField(assistant, "recommendations", recommendations);
        ReflectionTestUtils.setField(assistant, "knowledge", knowledge);
        ReflectionTestUtils.setField(assistant, "agentTools", agentTools);

        PlanningData data = new PlanningData();
        data.json = json;
        history = new AiConversationHistory() { @Override protected String uid() { return "alice"; } };
        ReflectionTestUtils.setField(history, "jdbc", jdbc);
        ReflectionTestUtils.setField(history, "data", data);
        ReflectionTestUtils.setField(history, "access", guard);
        ReflectionTestUtils.setField(history, "assistant", assistant);
        ReflectionTestUtils.setField(history, "runs", runs);
        ReflectionTestUtils.setField(history, "recommendations", recommendations);
        ReflectionTestUtils.setField(history, "catalog", new AlgorithmCatalog());

        AiDTO.Settings settings = new AiDTO.Settings();
        settings.setBaseUrl("https://models.example.com/v1");
        settings.setModel("agent-model");
        settings.setApiKey("test-only-not-a-real-api-key");
        confirmedModel = (String) assistant.save(settings).get("fingerprint");
    }

    @AfterEach
    void cleanup() {
        if (jdbc != null) jdbc.execute("DROP ALL OBJECTS");
    }

    private AiDTO.Chat req(String text) {
        AiDTO.Chat dto = new AiDTO.Chat();
        dto.setModelFingerprint(confirmedModel);
        dto.setTodoRequestId(PlanningData.id());
        AiDTO.Message m = new AiDTO.Message();
        m.setRole("user");
        m.setContent(text);
        dto.setMessages(Collections.singletonList(m));
        return dto;
    }

    @Test
    @SuppressWarnings("unchecked")
    void multiStepReadOnlyToolsAssembleTraceAndSynthesis() {
        when(tasks.list("alice", null, 1, null)).thenReturn(PlanningData.fields("items", Collections.singletonList(
                PlanningData.fields("title", "区间 DP 复盘", "dueDate", "2026-12-10", "minutes", 30, "status", "OPEN", "kind", "READING"))));
        when(recommendations.plan(eq("alice"), any())).thenReturn(PlanningData.fields("items", Collections.singletonList(
                PlanningData.fields("id", "PROGRAMMING:12", "title", "背包九讲练习", "rating", 1300, "groups", Collections.singletonList("dp")))));

        when(provider.agentStep(anyString(), anyString(), anyString(), anyList(), anyList(), eq(2048), anyLong()))
                .thenReturn(new AiProviderClient.AgentTurn(null, Arrays.asList(
                        new AiProviderClient.ToolCall("c1", "list_todos", "{}"),
                        new AiProviderClient.ToolCall("c2", "search_recommendations", "{\"groupCode\":\"dp\"}")
                ), Collections.emptyMap(), false))
                .thenReturn(new AiProviderClient.AgentTurn("建议先完成「区间 DP 复盘」，再做「背包九讲练习」。", Collections.emptyList(), Collections.emptyMap(), false));

        Map<String, Object> reply = assistant.chat(req("我今天还有什么要练的，顺便找道 DP 题"));
        assertEquals("建议先完成「区间 DP 复盘」，再做「背包九讲练习」。", reply.get("content"));
        List<Map<String, String>> trace = (List<Map<String, String>>) reply.get("toolTrace");
        assertNotNull(trace);
        assertEquals(2, trace.size());
        assertEquals("list_todos", trace.get(0).get("tool"));
        assertEquals("search_recommendations", trace.get(1).get("tool"));
        assertEquals(acquired, released);
    }

    @Test
    @SuppressWarnings("unchecked")
    void profileAndKnowledgePrivacyFlagsAreEnforcedInsideToolCalls() throws Exception {
        java.lang.reflect.Constructor<KnowledgeManager.Context> ctor = KnowledgeManager.Context.class
                .getDeclaredConstructor(String.class, String.class, List.class, Map.class);
        ctor.setAccessible(true);
        KnowledgeManager.Context ctx = ctor.newInstance("alice", "背包", Collections.emptyList(), Collections.emptyMap());
        when(knowledge.retrieve(eq("alice"), any())).thenReturn(ctx);
        when(knowledge.view(ctx)).thenReturn(PlanningData.fields("items", Collections.singletonList(
                PlanningData.fields("citationId", "K1", "title", "动态规划讲义", "headingPath", "01背包", "excerpt", "SECRET_EXCERPT"))));

        List<String> toolPayloads = new ArrayList<>();
        when(provider.agentStep(anyString(), anyString(), anyString(), anyList(), anyList(), eq(2048), anyLong()))
                .thenReturn(new AiProviderClient.AgentTurn(null, Arrays.asList(
                        new AiProviderClient.ToolCall("c1", "get_learning_profile", "{}"),
                        new AiProviderClient.ToolCall("c2", "lookup_knowledge", "{\"query\":\"背包\"}")
                ), Collections.emptyMap(), false))
                .thenAnswer(call -> {
                    List<Map<String, Object>> sent = call.getArgument(3);
                    for (Map<String, Object> msg : sent) {
                        if ("tool".equals(msg.get("role"))) toolPayloads.add((String) msg.get("content"));
                    }
                    return new AiProviderClient.AgentTurn("已帮你查到讲义目录。", Collections.emptyList(), Collections.emptyMap(), false);
                });

        AiDTO.Chat request = req("查一下我的画像和背包讲义");
        request.setIncludeProfile(false);
        request.setAllowModelExcerpts(true);
        Map<String, Object> reply = assistant.chat(request);
        assertEquals(2, toolPayloads.size());
        assertTrue(toolPayloads.get(0).contains("\"permitted\":false"));
        assertTrue(toolPayloads.get(1).contains("SECRET_EXCERPT"));
        assertFalse(Boolean.TRUE.equals(reply.get("generationFailed")));
        assertEquals("已帮你查到讲义目录。", reply.get("content"));
        verifyNoInteractions(profiles);
        assertEquals(1, ((List<?>) reply.get("sourceItems")).size());
        org.mockito.ArgumentCaptor<top.hcode.hoj.pojo.dto.KnowledgeDTO.Search> searchCap = org.mockito.ArgumentCaptor.forClass(top.hcode.hoj.pojo.dto.KnowledgeDTO.Search.class);
        verify(knowledge).retrieve(eq("alice"), searchCap.capture());
        assertEquals(Collections.singletonList("code_template"), searchCap.getValue().getExcludeChunkTypes());

        reset(provider);
        when(provider.agentStep(anyString(), anyString(), anyString(), anyList(), anyList(), eq(2048), anyLong()))
                .thenReturn(new AiProviderClient.AgentTurn(null, Collections.singletonList(
                        new AiProviderClient.ToolCall("c3", "lookup_knowledge", "{\"query\":\"背包\"}")
                ), Collections.emptyMap(), false));
        AiDTO.Chat directory = req("只看背包讲义目录");
        directory.setAllowModelExcerpts(false);
        assertTrue(assistant.chat(directory).get("content").toString().contains("查看原文"));
        verify(provider, times(1)).agentStep(anyString(), anyString(), anyString(), anyList(), anyList(), eq(2048), anyLong());
    }

    @Test
    void proposeActionHandsOffNaturalCommandWhileBlockingNegatedAdvice() {
        when(runs.submitAction(eq("alice"), any(), eq(AiPomodoroCommand.PURPOSE), eq("START"), isNull()))
                .thenReturn(PlanningData.fields("runId", "run-1", "state", "QUEUED", "purpose", "POMODORO"));

        when(provider.agentStep(anyString(), anyString(), anyString(), anyList(), anyList(), eq(2048), anyLong()))
                .thenReturn(new AiProviderClient.AgentTurn(null, Collections.singletonList(
                        new AiProviderClient.ToolCall("c1", "propose_learning_action", "{\"kind\":\"POMODORO\",\"operation\":\"START\"}")
                ), Collections.emptyMap(), false));

        Map<String, Object> handoff = history.chat(req("我想马上专注 25 分钟，开始吧"));
        assertTrue(handoff.containsKey("learningRun"));
        verify(runs).submitAction(eq("alice"), any(), eq(AiPomodoroCommand.PURPOSE), eq("START"), isNull());

        reset(runs, provider);
        when(provider.agentStep(anyString(), anyString(), anyString(), anyList(), anyList(), eq(2048), anyLong()))
                .thenReturn(new AiProviderClient.AgentTurn(null, Collections.singletonList(
                        new AiProviderClient.ToolCall("c1", "propose_learning_action", "{\"kind\":\"POMODORO\",\"operation\":\"START\"}")
                ), Collections.emptyMap(), false))
                .thenReturn(new AiProviderClient.AgentTurn("仅提供建议，不会为你开启。", Collections.emptyList(), Collections.emptyMap(), false));

        Map<String, Object> blocked = history.chat(req("先不要开启，告诉我番茄钟怎么设置"));
        assertFalse(blocked.containsKey("learningRun"));
        verifyNoInteractions(runs);
    }

    @Test
    void streamingChecksTheContestBeforeReleasingAnyNewText() {
        AiDTO.Chat request = req("解释前缀和");
        request.setTodoRequestId(null);
        List<String> delivered = new ArrayList<>();
        AiStreamSink sink = new AiStreamSink() {
            public void onStatus(String text) { }
            public void onDelta(String text) { delivered.add(text); }
        };
        when(provider.streamChat(anyString(), anyString(), anyString(), anyList(), eq(2048), anyLong(), any()))
                .thenAnswer(call -> {
                    java.util.function.Consumer<String> send = call.getArgument(6);
                    send.accept("开赛前");
                    jdbc.update("INSERT INTO contest(id,start_time,end_time) VALUES(1,?,?)",
                            new Timestamp(time - 1000), new Timestamp(time + 60_000));
                    jdbc.update("INSERT INTO contest_register VALUES(1,'alice',0)");
                    send.accept("开赛后");
                    return new AiProviderClient.Completion("开赛前开赛后", Collections.emptyMap());
                });
        assertEquals(403, assertThrows(ObjectiveException.class, () -> assistant.chat(request, sink)).getStatus());
        assertEquals(Collections.singletonList("开赛前"), delivered);
        assertEquals(acquired, released);
    }

    @Test
    void fallsBackToStandardChatWhenProviderRejectsToolsAndFencesContestsMidLoop() {
        when(provider.agentStep(anyString(), anyString(), anyString(), anyList(), anyList(), eq(2048), anyLong()))
                .thenReturn(AiProviderClient.AgentTurn.unsupported());
        when(provider.chat(anyString(), anyString(), anyString(), anyList())).thenReturn("降级直出回答");

        Map<String, Object> fallback = assistant.chat(req("解释下学习顺序"));
        assertEquals("降级直出回答", fallback.get("content"));

        when(tasks.list("alice", null, 1, null)).thenReturn(PlanningData.fields("items", Collections.emptyList()));
        when(provider.agentStep(anyString(), anyString(), anyString(), anyList(), anyList(), eq(2048), anyLong()))
                .thenAnswer(call -> {
                    jdbc.update("INSERT INTO contest(id,start_time,end_time) VALUES(1,?,?)",
                            new Timestamp(time - 1000), new Timestamp(time + 60_000));
                    jdbc.update("INSERT INTO contest_register VALUES(1,'alice',0)");
                    return new AiProviderClient.AgentTurn(null, Collections.singletonList(
                            new AiProviderClient.ToolCall("c1", "list_todos", "{}")
                    ), Collections.emptyMap(), false);
                });
        assertEquals(403, assertThrows(ObjectiveException.class, () -> assistant.chat(req("看看我今天待办"))).getStatus());
        assertEquals(acquired, released);
    }
}
