package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.StreamUtils;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.manager.oj.JudgeManager;
import top.hcode.hoj.manager.oj.LearningProfileManager;
import top.hcode.hoj.manager.oj.ProblemManager;
import top.hcode.hoj.pojo.dto.AiDTO;
import top.hcode.hoj.pojo.dto.KnowledgeDTO;
import top.hcode.hoj.pojo.entity.judge.Judge;
import top.hcode.hoj.pojo.entity.problem.Problem;
import top.hcode.hoj.pojo.vo.ProblemInfoVO;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiTutoringManagerTest {
    private final ObjectMapper json = new ObjectMapper();
    private final List<JsonNode> upstream = new ArrayList<>();
    private final AiDTO.ProblemReference reference = new AiDTO.ProblemReference();
    private JdbcTemplate jdbc;
    private AiAssistantManager assistant;
    private AiProblemContextManager contexts;
    private AiAccessGuard access;
    private AiProviderClient provider;
    private AiSecretStore secrets;
    private LearningProfileManager profiles;
    private JudgeManager judge;
    private KnowledgeManager knowledge;
    private AiIntentRouter intentRouter;
    private AiTutoringTurns turns;
    private Problem problem;
    private String configuredModel;

    @BeforeEach void setup() throws Exception {
        DriverManagerDataSource data = new DriverManagerDataSource(
                "jdbc:h2:mem:tutoring;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(data);
        jdbc.execute("CREATE TABLE ai_user_setting(uid VARCHAR(32),base_url VARCHAR(255),model VARCHAR(120),key_ciphertext VARCHAR(80))");
        String ddl = StreamUtils.copyToString(new ClassPathResource("ai-problem-help.sql").getInputStream(), StandardCharsets.UTF_8)
                .replace(" COLLATE=utf8mb4_unicode_ci", "");
        try (Connection connection = data.getConnection()) {
            ScriptUtils.executeSqlScript(connection, new ByteArrayResource(ddl.getBytes(StandardCharsets.UTF_8)));
            ScriptUtils.executeSqlScript(connection, new ByteArrayResource(ddl.getBytes(StandardCharsets.UTF_8)));
        }
        access = mock(AiAccessGuard.class);
        provider = mock(AiProviderClient.class);
        secrets = mock(AiSecretStore.class);
        profiles = mock(LearningProfileManager.class);
        judge = mock(JudgeManager.class);
        knowledge = mock(KnowledgeManager.class);
        intentRouter = mock(AiIntentRouter.class);
        turns = mock(AiTutoringTurns.class);
        ProblemManager problems = mock(ProblemManager.class);
        problem = new Problem().setId(7L).setAuth(1).setTitle("A+B").setDescription("读入两个整数，输出它们的和")
                .setExamples("<input>1 1</input><output>2</output>").setHint("PRIVATE_EDITORIAL");
        when(problems.getProblemInfo("P1000", null))
                .thenReturn(new ProblemInfoVO(problem, Collections.emptyList(), null, null, null));
        reference.setKind("PROGRAMMING");
        reference.setProblemId("P1000");
        contexts = new AiProblemContextManager();
        ReflectionTestUtils.setField(contexts, "access", access);
        ReflectionTestUtils.setField(contexts, "problems", problems);
        ReflectionTestUtils.setField(contexts, "json", json);
        AiTutoringTopics topics = new AiTutoringTopics();
        AiProblemHelpStore store = new AiProblemHelpStore();
        ReflectionTestUtils.setField(store, "jdbc", jdbc);
        ReflectionTestUtils.setField(store, "topics", topics);
        ReflectionTestUtils.setField(store, "json", json);
        AiTutoringManager tutoring = new AiTutoringManager();
        ReflectionTestUtils.setField(tutoring, "contexts", contexts);
        ReflectionTestUtils.setField(tutoring, "help", store);
        ReflectionTestUtils.setField(tutoring, "topics", topics);
        ReflectionTestUtils.setField(tutoring, "judge", judge);
        ReflectionTestUtils.setField(tutoring, "profiles", profiles);
        ReflectionTestUtils.setField(tutoring, "knowledge", knowledge);
        ReflectionTestUtils.setField(tutoring, "access", access);
        assistant = new AiAssistantManager() { @Override protected String uid() { return "alice"; } };
        ReflectionTestUtils.setField(assistant, "jdbc", jdbc);
        ReflectionTestUtils.setField(assistant, "json", json);
        ReflectionTestUtils.setField(assistant, "access", access);
        ReflectionTestUtils.setField(assistant, "provider", provider);
        ReflectionTestUtils.setField(assistant, "secrets", secrets);
        ReflectionTestUtils.setField(assistant, "tutoring", tutoring);
        ReflectionTestUtils.setField(assistant, "intentRouter", intentRouter);
        ReflectionTestUtils.setField(assistant, "tutoringTurns", turns);
        when(provider.tutor(anyString(), anyString(), anyString(), anyList(), anyInt(), anyLong())).thenAnswer(call -> {
            List<Map<String, String>> messages = call.getArgument(3);
            upstream.add(json.readTree(messages.get(2).get("content")));
            return new AiProviderClient.Completion("先做这个小练习。", Collections.singletonMap("inputTokens", 120L));
        });
    }

    @AfterEach void cleanup() { if (jdbc != null) jdbc.execute("DROP ALL OBJECTS"); }

    private void configureModel() {
        jdbc.update("INSERT INTO ai_user_setting VALUES('alice','https://models.example.com/v1','tutor-model','fixture')");
        configuredModel = (String) assistant.settings().get("fingerprint");
        when(secrets.decrypt("alice", "https://models.example.com/v1", "tutor-model", "fixture")).thenReturn("test-key");
    }

    private void publish(String summary, String topic) throws Exception {
        AiDTO.Approach approach = new AiDTO.Approach();
        approach.setName("已核验解法");
        approach.setExplanation("以题目的公开约束为准。");
        approach.setTopics(Collections.singletonList(topic));
        AiDTO.ProblemHelp help = new AiDTO.ProblemHelp();
        help.setSummary(summary);
        help.setHints(Arrays.asList("先确认两个数都已读入。", "想一想两个变量怎么参与计算。"));
        help.setApproaches(Collections.singletonList(approach));
        jdbc.update("INSERT INTO ai_problem_help(pid,statement_hash,material_json) VALUES(?,?,?)",
                7L, contexts.teaching("alice", reference).fingerprint, json.writeValueAsString(help));
    }

    private AiDTO.Chat ask(String text) {
        AiDTO.Message message = new AiDTO.Message();
        message.setRole("user");
        message.setContent(text);
        AiDTO.Chat request = new AiDTO.Chat();
        request.setCurrentProblem(reference);
        request.setMessages(Collections.singletonList(message));
        request.setModelFingerprint(configuredModel);
        request.setTurnId(UUID.randomUUID().toString().replace("-", ""));
        return request;
    }

    private void route(AiTutoringIntent intent) {
        when(intentRouter.classify(any())).thenReturn(new AiIntentRouter.Decision(intent, ""));
    }

    @Test void aPlusBUsesPublishedHintsWithoutAConfiguredModelAndDropsThemAfterEdit() throws Exception {
        publish("读入两个整数，输出它们的和。", "addition");
        route(AiTutoringIntent.STATEMENT);
        assertEquals(false, assistant.chat(ask("输入输出是什么意思？")).get("modelUsed"));
        AiDTO.Chat hint = ask("再给一个提示");
        hint.setHintLevel(2);
        route(AiTutoringIntent.HINT);
        assertEquals("想一想两个变量怎么参与计算。", assistant.chat(hint).get("content"));
        problem.setDescription("把原题改为输出两个整数的乘积");
        assertEquals(400, assertThrows(ObjectiveException.class, () -> assistant.chat(hint)).getStatus());
        verifyNoInteractions(provider, secrets);
    }

    @Test void busyIntentModelStillAllowsPublishedHints() throws Exception {
        publish("读入两个整数，输出它们的和。", "addition");
        doThrow(new ObjectiveException(429, "busy")).when(turns).enter(eq("intent"), anyString(), anyLong());
        when(intentRouter.classifyByRule(any())).thenReturn(new AiIntentRouter.Decision(AiTutoringIntent.HINT, ""));
        AiDTO.Chat hint = ask("再给一个提示");
        hint.setHintLevel(2);
        assertEquals("想一想两个变量怎么参与计算。", assistant.chat(hint).get("content"));
        verify(intentRouter, never()).classify(any());
        verifyNoInteractions(provider);
    }

    @Test void theSameDijkstraProblemStartsAtDifferentPrerequisites() throws Exception {
        configureModel();
        problem.setTitle("非负权最短路");
        problem.setDescription("这是很长的原始题面 " + String.join("", Collections.nCopies(25000, "x")));
        publish("求非负边权图中从源点到各点的最短距离。", "dijkstra");
        route(AiTutoringIntent.LEARNING);
        Map<String, Object> beginner = assistant.chat(ask("我才学到 for，这题要先学什么？"));
        assertEquals("LEARNING", beginner.get("intent"));
        assertEquals("数组", upstream.get(0).path("learningOrder").path(0).asText());
        assertTrue(upstream.get(0).path("firstExercise").asText().contains("for"));
        assertEquals("自述正在学习", upstream.get(0).path("learningEvidence").path("for 循环").asText());
        assertFalse(upstream.get(0).toString().contains("很长的原始题面"));
        assertEquals(120L, ((Map<?, ?>) beginner.get("usage")).get("inputTokens"));
        AiDTO.Chat practiced = ask("我会邻接表，只是不懂怎么更新距离，这题应先学什么？");
        assistant.chat(practiced);
        assertEquals("带权路径与距离更新", upstream.get(1).path("learningOrder").path(0).asText());
        verify(provider, times(2)).tutor(anyString(), anyString(), anyString(), anyList(), anyInt(), anyLong());
        verifyNoInteractions(profiles, judge);
        verify(knowledge, times(2)).retrieve(eq("alice"), any());
    }

    @Test void profileConsentAddsOnlyRelevantPracticeEvidence() throws Exception {
        configureModel();
        publish("最短路", "dijkstra");
        route(AiTutoringIntent.LEARNING);
        when(profiles.solvedPracticeTags("alice")).thenReturn(new HashSet<>(Arrays.asList("邻接表", "二分")));
        AiDTO.Chat request = ask("这题需要先学什么？");
        request.setIncludeProfile(true);
        assertEquals(true, assistant.chat(request).get("profileIncluded"));
        JsonNode evidence = upstream.get(0).path("learningEvidence");
        assertEquals("有相关练习通过记录", evidence.path("图的表示与邻接表").asText());
        assertFalse(evidence.has("二分查找"));
        assertFalse(upstream.get(0).toString().contains("alice"));
    }

    @Test void editorHandshakeRequiresTheCurrentStatementAndOnlyGeneratesOnce() throws Exception {
        configureModel();
        publish("读两个数并输出和", "addition");
        route(AiTutoringIntent.EDITOR);
        AiDTO.Chat request = ask("怎么跑出这样的结果？");
        request.setEditorHasCode(true);
        org.mockito.ArgumentCaptor<AiTutoringTurns.Pending> pending = org.mockito.ArgumentCaptor.forClass(AiTutoringTurns.Pending.class);
        Map<String, Object> first = assistant.chat(request);
        assertEquals(true, first.get("needsEditorSnapshot"));
        assertEquals(false, first.get("modelUsed"));
        assertEquals(request.getTurnId(), first.get("turnId"));
        verifyNoInteractions(provider, secrets, judge);
        verify(turns).awaitEditor(eq("alice"), eq(request.getTurnId()), pending.capture());
        when(turns.resume(eq("alice"), eq(request.getTurnId()), eq(pending.getValue().requestHash), eq((String) first.get("problemFingerprint"))))
                .thenReturn(pending.getValue());
        AiDTO.EditorSnapshot snapshot = new AiDTO.EditorSnapshot();
        snapshot.setLanguage("C++");
        snapshot.setCode("int main() { std::cout << \"A + B\"; }");
        snapshot.setProblemFingerprint((String) first.get("problemFingerprint"));
        request.setEditorSnapshot(snapshot);
        Map<String, Object> result = assistant.chat(request);
        assertEquals("EDITOR", result.get("codeSource"));
        assertEquals(1, result.get("codeLines"));
        assertEquals(snapshot.getCode(), upstream.get(0).path("code").asText());
        assertTrue(upstream.get(0).path("problem").path("publicExamples").asText().contains("1 1"));
        assertFalse(upstream.get(0).toString().contains("PRIVATE_EDITORIAL"));
        problem.setDescription("新的题面");
        assertEquals(409, assertThrows(ObjectiveException.class, () -> assistant.chat(request)).getStatus());
        verify(intentRouter, times(1)).classify(any());
        verify(provider, times(1)).tutor(anyString(), anyString(), anyString(), anyList(), anyInt(), anyLong());
    }

    @Test void generalConversationOnProblemPageReceivesCurrentPublicStatementByDefault() {
        configureModel();
        route(AiTutoringIntent.GENERAL);
        Map<String, Object> result = assistant.chat(ask("从基础开始聊"));
        assertEquals("GENERAL", result.get("intent"));
        assertEquals(true, result.get("problemContextIncluded"));
        assertTrue(upstream.get(0).path("problem").path("publicExamples").asText().contains("1 1"));
        assertEquals("P1000", upstream.get(0).path("problem").path("number").asText());
        assertFalse(upstream.get(0).has("code"));
        verifyNoInteractions(knowledge);
    }

    @Test void submissionsUseOnlyTheRequestedStudentsCodeAndVisibleFeedback() {
        configureModel();
        route(AiTutoringIntent.SUBMISSION);
        Judge submission = new Judge().setSubmitId(22L).setCode("int sum = a;").setLanguage("C++")
                .setStatus(-1).setErrorMessage("HIDDEN_CASE");
        when(judge.ownPracticeSubmissionForAi("alice", 7L, null)).thenReturn(submission);
        when(judge.ownPracticeSubmissionForAi("alice", 7L, 22L)).thenReturn(submission);
        assertEquals("SUBMISSION", assistant.chat(ask("我刚提交的代码为什么 WA？")).get("codeSource"));
        assertEquals("Wrong Answer", upstream.get(0).path("verdict").asText());
        assertFalse(upstream.get(0).toString().contains("HIDDEN_CASE"));
        assertEquals(404, assertThrows(ObjectiveException.class, () -> assistant.chat(ask("分析提交 #99 的代码"))).getStatus());
        verify(judge).ownPracticeSubmissionForAi("alice", 7L, 99L);
        verify(provider, times(1)).tutor(anyString(), anyString(), anyString(), anyList(), anyInt(), anyLong());
    }

    @Test void explicitStudyMaterialSearchKeepsTheRetrievedTextInHoj() throws Exception {
        configureModel();
        publish("最短路", "dijkstra");
        route(AiTutoringIntent.LEARNING);
        java.lang.reflect.Constructor<KnowledgeManager.Context> factory = KnowledgeManager.Context.class
                .getDeclaredConstructor(String.class, String.class, List.class, Map.class);
        factory.setAccessible(true);
        KnowledgeManager.Context found = factory.newInstance("alice", "数组 入门", Collections.emptyList(), Collections.emptyMap());
        when(knowledge.retrieve(eq("alice"), any())).thenReturn(found);
        Map<String, Object> source = Collections.singletonMap("excerpt", "PRIVATE_TO_SITE");
        when(knowledge.view(found)).thenReturn(Collections.singletonMap("items", Collections.singletonList(source)));
        Map<String, Object> reply = assistant.chat(ask("我才学到 for，这题要先学什么，帮我找讲义"));
        assertEquals(Collections.singletonList(source), reply.get("sourceItems"));
        verify(knowledge).retrieve(eq("alice"), argThat((KnowledgeDTO.Search query) -> "数组 入门".equals(query.getQuery())));
        assertFalse(upstream.get(0).toString().contains("PRIVATE_TO_SITE"));
        assertEquals(false, reply.get("excerptsSent"));
    }

    @Test void authorizedIntroductoryPracticeCanChangeAnOrdinaryGettingStartedQuestion() throws Exception {
        configureModel();
        publish("最短路", "dijkstra");
        route(AiTutoringIntent.START);
        when(profiles.solvedPracticeTags("alice")).thenReturn(Collections.singleton("for循环"));
        AiDTO.Chat request = ask("这题怎么做？");
        request.setIncludeProfile(true);
        assertEquals("LEARNING", assistant.chat(request).get("intent"));
        assertEquals("数组", upstream.get(0).path("learningOrder").path(0).asText());
        assertEquals("EXPLANATION", assistant.chat(ask("这题怎么做？")).get("intent"));
        assertFalse(upstream.get(1).has("learningEvidence"));
    }

    @Test void anOrdinaryQuestionCanFindSiteSourcesBeforeChoosingWhetherToSendTheirText() throws Exception {
        when(intentRouter.classify(any())).thenReturn(new AiIntentRouter.Decision(AiTutoringIntent.KNOWLEDGE, "二分查找"));
        java.lang.reflect.Constructor<KnowledgeManager.Context> factory = KnowledgeManager.Context.class
                .getDeclaredConstructor(String.class, String.class, List.class, Map.class);
        factory.setAccessible(true);
        KnowledgeManager.Context found = factory.newInstance("alice", "二分查找", Collections.emptyList(), Collections.emptyMap());
        when(knowledge.retrieve(eq("alice"), any())).thenReturn(found);
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("citationId", "K1");
        source.put("title", "算法讲义");
        source.put("excerpt", "每轮将查找范围缩小一半。");
        source.put("documentId", "private-metadata");
        when(knowledge.view(found)).thenReturn(Collections.singletonMap("items", Collections.singletonList(source)));
        Map<String, Object> direct = assistant.chat(ask("我们站上对二分查找怎么讲的？"));
        assertEquals(Collections.singletonList(source), direct.get("sourceItems"));
        assertEquals(false, direct.get("excerptsSent"));
        assertEquals(false, direct.get("modelUsed"));
        verifyNoInteractions(provider, secrets);

        configureModel();
        doAnswer(call -> {
            List<Map<String, String>> messages = call.getArgument(3);
            upstream.add(json.readTree(messages.get(2).get("content")));
            String completion = "{\"answerable\":true,\"claims\":[{\"content\":\"二分查找每次缩小区间。\","
                    + "\"evidence\":[{\"citationId\":\"K1\",\"quote\":\"每轮将查找范围缩小一半。\"}]}],\"unansweredQuestions\":[]}";
            return new AiProviderClient.Completion(completion, Collections.emptyMap());
        }).when(provider).tutor(anyString(), anyString(), anyString(), anyList(), anyInt(), anyLong());
        AiDTO.Chat optedIn = ask("我们站上对二分查找怎么讲的？");
        optedIn.setAllowModelExcerpts(true);
        Map<String, Object> grounded = assistant.chat(optedIn);
        assertEquals(true, grounded.get("excerptsSent"));
        assertEquals(true, grounded.get("answerable"));
        assertEquals("每轮将查找范围缩小一半。", upstream.get(0).path("excerpts").path(0).path("excerpt").asText());
        assertFalse(upstream.get(0).toString().contains("private-metadata"));
        verify(knowledge, atLeastOnce()).verify(found);
    }

    @Test void contestDenialPrecedesHintDisplayAndSourceSelection() {
        doThrow(new ObjectiveException(403, "比赛进行中")).when(access).requireChat("alice");
        assertEquals(403, assertThrows(ObjectiveException.class, () -> assistant.chat(ask("提示下一步思路"))).getStatus());
        verifyNoInteractions(provider, secrets, judge, knowledge, intentRouter, turns);
    }

    @Test void anExplicitRequestToAvoidCodePreventsEditorAndSubmissionReads() {
        configureModel();
        route(AiTutoringIntent.EXPLANATION);
        assistant.chat(ask("先不要分析我的代码，解释这题为什么能二分"));
        assertFalse(upstream.get(0).has("code"));
        verifyNoInteractions(judge);
    }
}
