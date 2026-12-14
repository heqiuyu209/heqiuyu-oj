package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.StreamUtils;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.manager.oj.JudgeManager;
import top.hcode.hoj.manager.oj.LearningProfileManager;
import top.hcode.hoj.manager.oj.ProblemManager;
import top.hcode.hoj.pojo.dto.AiDTO;
import top.hcode.hoj.pojo.entity.problem.Problem;
import top.hcode.hoj.pojo.vo.ProblemInfoVO;
import top.hcode.hoj.pojo.vo.TestJudgeVO;
import top.hcode.hoj.utils.Constants;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AiSampleRunnerTest {
    private final ObjectMapper json = new ObjectMapper();
    private JdbcTemplate jdbc;
    private JudgeManager judge;
    private AiAccessGuard access;
    private StringRedisTemplate redis;
    private AiSampleRunner runner;
    private AiProviderClient provider;
    private AiSecretStore secrets;
    private AiIntentRouter intentRouter;
    private AiTutoringTurns turns;
    private AiAssistantManager assistant;
    private AiDTO.ProblemReference reference;
    private String configuredModel;

    @BeforeEach
    void setup() throws Exception {
        DriverManagerDataSource data = new DriverManagerDataSource(
                "jdbc:h2:mem:sample_runner;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(data);
        jdbc.execute("DROP ALL OBJECTS");
        jdbc.execute("CREATE TABLE ai_user_setting(uid VARCHAR(32),base_url VARCHAR(255),model VARCHAR(120),key_ciphertext VARCHAR(80))");
        String ddl = StreamUtils.copyToString(new ClassPathResource("ai-problem-help.sql").getInputStream(), StandardCharsets.UTF_8)
                .replace(" COLLATE=utf8mb4_unicode_ci", "");
        try (Connection connection = data.getConnection()) {
            ScriptUtils.executeSqlScript(connection, new ByteArrayResource(ddl.getBytes(StandardCharsets.UTF_8)));
        }

        judge = mock(JudgeManager.class);
        access = mock(AiAccessGuard.class);
        redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any(), any(), any(), any())).thenReturn(1L);
        when(redis.opsForZSet()).thenReturn(mock(org.springframework.data.redis.core.ZSetOperations.class));

        runner = new AiSampleRunner() {
            @Override protected long pollIntervalMs() { return 0L; }
        };
        ReflectionTestUtils.setField(runner, "judge", judge);
        ReflectionTestUtils.setField(runner, "access", access);
        ReflectionTestUtils.setField(runner, "redis", redis);

        provider = mock(AiProviderClient.class);
        secrets = mock(AiSecretStore.class);
        intentRouter = mock(AiIntentRouter.class);
        turns = mock(AiTutoringTurns.class);

        ProblemManager problems = mock(ProblemManager.class);
        Problem problem = new Problem().setId(7L).setAuth(1).setTitle("A+B")
                .setDescription("读入两个整数，输出它们的和")
                .setExamples("<input>1 2</input><output>3</output>");
        when(problems.getProblemInfo("P1000", null))
                .thenReturn(new ProblemInfoVO(problem, Collections.emptyList(), null, null, null));

        reference = new AiDTO.ProblemReference();
        reference.setKind("PROGRAMMING");
        reference.setProblemId("P1000");

        AiProblemContextManager contexts = new AiProblemContextManager();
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
        ReflectionTestUtils.setField(tutoring, "profiles", mock(LearningProfileManager.class));
        ReflectionTestUtils.setField(tutoring, "knowledge", mock(KnowledgeManager.class));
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
        ReflectionTestUtils.setField(assistant, "sampleRunner", runner);

        jdbc.update("INSERT INTO ai_user_setting VALUES('alice','https://models.example.com/v1','tutor-model','fixture')");
        configuredModel = (String) assistant.settings().get("fingerprint");
        when(secrets.decrypt("alice", "https://models.example.com/v1", "tutor-model", "fixture")).thenReturn("test-key");
    }

    @AfterEach
    void cleanup() {
        if (jdbc != null) jdbc.execute("DROP ALL OBJECTS");
    }

    @Test
    void extractsBoundedPublicExamplesAndPollsTestJudgeToCompletionWithTruncation() throws Exception {
        String xml = "<input>1 2</input><output>3</output><input>4 5</input><output>9</output>"
                + "<input>6 7</input><output>13</output><input>8 9</input><output>17</output>";
        List<AiSampleRunner.SampleCase> parsed = AiSampleRunner.extractPublicExamples(xml);
        assertEquals(3, parsed.size());
        assertEquals("1 2", parsed.get(0).input);
        assertEquals("9", parsed.get(1).expectedOutput);

        TestJudgeVO pending = new TestJudgeVO();
        pending.setStatus(Constants.Judge.STATUS_PENDING.getStatus());
        TestJudgeVO wrongAnswer = new TestJudgeVO();
        wrongAnswer.setStatus(Constants.Judge.STATUS_WRONG_ANSWER.getStatus());
        wrongAnswer.setUserOutput(String.join("", Collections.nCopies(1500, "9")));
        wrongAnswer.setTime(12L);
        wrongAnswer.setMemory(1024L);

        when(judge.submitAiTestJudge(7L, "C++", "int main(){}", "1 2", "3")).thenReturn("AI_TEST_1");
        when(judge.getTestJudgeResult("AI_TEST_1")).thenReturn(pending).thenReturn(wrongAnswer);

        Map<String, Object> result = runner.run("alice", 7L, "C++", "int main(){}", "1 2", "999", "<input>1 2</input><output>3</output>",
                System.currentTimeMillis() + 30_000L);
        assertEquals("statement", result.get("expectedSource"));
        assertEquals("3", result.get("expectedOutput"));
        assertEquals("Wrong Answer", result.get("verdict"));
        assertEquals(false, result.get("matched"));
        assertTrue(((String) result.get("actualOutput")).endsWith("...(truncated)"));
        verify(access, times(2)).requireChat("alice");
    }

    @Test
    void predictionCannotTurnExecutionIntoACorrectnessVerdict() throws Exception {
        TestJudgeVO done = new TestJudgeVO();
        done.setStatus(Constants.Judge.STATUS_ACCEPTED.getStatus());
        done.setUserOutput("5");
        when(judge.submitAiTestJudge(7L, "C++", "code", "2 3", null)).thenReturn("run");
        when(judge.getTestJudgeResult("run")).thenReturn(done);
        Map<String, Object> result = runner.run("alice", 7L, "C++", "code", "2 3", "7",
                "<input>1 2</input><output>3</output>", System.currentTimeMillis() + 20000);
        assertEquals("model", result.get("expectedSource"));
        assertEquals("7", result.get("modelPrediction"));
        assertFalse(result.containsKey("matched"));
        assertFalse(result.containsKey("expectedOutput"));
        assertTrue(result.get("verdict").toString().contains("待核验"));
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "HOJ_TEST_REDIS_PORT", matches = "[0-9]+")
    void redisRejectsQueuedCompetitionAndConcurrentSamplesAcrossStudents() throws Exception {
        org.springframework.data.redis.connection.RedisStandaloneConfiguration config =
                new org.springframework.data.redis.connection.RedisStandaloneConfiguration("127.0.0.1",
                        Integer.parseInt(System.getenv("HOJ_TEST_REDIS_PORT")));
        org.springframework.data.redis.connection.jedis.JedisConnectionFactory factory =
                new org.springframework.data.redis.connection.jedis.JedisConnectionFactory(config);
        factory.afterPropertiesSet();
        StringRedisTemplate shared = new StringRedisTemplate(factory);
        String queue = Constants.Queue.CONTEST_JUDGE_WAITING.getName();
        String marker = UUID.randomUUID().toString();
        ReflectionTestUtils.setField(runner, "redis", shared);
        long deadline = System.currentTimeMillis() + 20000;
        try {
            shared.opsForList().leftPush(queue, marker);
            assertEquals(429, assertThrows(ObjectiveException.class, () ->
                    runner.run("alice", 7L, "C++", "code", "", null, null, deadline)).getStatus());
            shared.opsForList().remove(queue, 1, marker);
            TestJudgeVO done = new TestJudgeVO();
            done.setStatus(Constants.Judge.STATUS_ACCEPTED.getStatus());
            when(judge.submitAiTestJudge(7L, "C++", "code", "", null)).thenReturn("run");
            when(judge.getTestJudgeResult("run")).thenAnswer(call -> {
                assertEquals(429, assertThrows(ObjectiveException.class, () ->
                        runner.run("bob", 7L, "C++", "code", "", null, null, deadline)).getStatus());
                return done;
            });
            runner.run("alice", 7L, "C++", "code", "", null, null, deadline);
            assertEquals(Long.valueOf(0), shared.opsForZSet().size("ai:sample-slots"));
        } finally {
            shared.opsForList().remove(queue, 1, marker);
            factory.destroy();
        }
    }

    @Test
    void enforcesRateLimitAndContestFencingDuringPoll() throws Exception {
        when(redis.execute(any(RedisScript.class), anyList(), any(), any(), any(), any())).thenReturn(-1L, -2L, 1L);
        assertEquals(429, assertThrows(ObjectiveException.class, () ->
                runner.run("alice", 7L, "C++", "int main(){}", "1 2", "3", null, System.currentTimeMillis() + 20_000L)).getStatus());

        assertEquals(429, assertThrows(ObjectiveException.class, () ->
                runner.run("alice", 7L, "C++", "int main(){}", "1 2", "3", null, System.currentTimeMillis() + 20_000L)).getStatus());
        verifyNoInteractions(judge);
        when(judge.submitAiTestJudge(7L, "C++", "int main(){}", "1 2", null)).thenReturn("AI_TEST_2");
        TestJudgeVO done = new TestJudgeVO();
        done.setStatus(Constants.Judge.STATUS_ACCEPTED.getStatus());
        done.setUserOutput("3");
        when(judge.getTestJudgeResult("AI_TEST_2")).thenReturn(done);

        doNothing()
                .doThrow(new ObjectiveException(403, "比赛已开始"))
                .when(access).requireChat("alice");
        assertEquals(403, assertThrows(ObjectiveException.class, () ->
                runner.run("alice", 7L, "C++", "int main(){}", "1 2", "3", null, System.currentTimeMillis() + 20_000L)).getStatus());
    }

    @Test
    @SuppressWarnings("unchecked")
    void tutoringTurnRunsSampleInSandboxFeedsOutputToLlmAndDegradesCleanly() throws Exception {
        when(intentRouter.classify(any())).thenReturn(new AiIntentRouter.Decision(AiTutoringIntent.EDITOR, ""));
        AiDTO.Chat req = editorRequest("帮我试跑样例找出问题", true);

        TestJudgeVO wa = new TestJudgeVO();
        wa.setStatus(Constants.Judge.STATUS_WRONG_ANSWER.getStatus());
        wa.setUserOutput("2");
        wa.setTime(4L);
        wa.setMemory(512L);
        when(judge.submitAiTestJudge(eq(7L), eq("C++"), contains("a - b"), eq("1 2"), eq("3"))).thenReturn("AI_RUN_1");
        when(judge.getTestJudgeResult("AI_RUN_1")).thenReturn(wa);

        List<String> toolPayloads = new ArrayList<>();
        when(provider.agentStep(anyString(), anyString(), anyString(), anyList(), anyList(), eq(1200), anyLong()))
                .thenReturn(new AiProviderClient.AgentTurn(null, Collections.singletonList(
                        new AiProviderClient.ToolCall("s1", "run_sample", "{\"label\":\"样例 1\",\"input\":\"1 2\",\"expectedOutput\":\"3\"}")
                ), Collections.emptyMap(), false))
                .thenAnswer(call -> {
                    List<Map<String, Object>> sent = call.getArgument(3);
                    for (Map<String, Object> msg : sent) {
                        if ("tool".equals(msg.get("role"))) toolPayloads.add((String) msg.get("content"));
                    }
                    return new AiProviderClient.AgentTurn("实跑输出为 2 而非 3，问题在于写成了 a - b。", Collections.emptyList(), Collections.emptyMap(), false);
                });

        Map<String, Object> reply = assistant.chat(req);
        assertEquals("实跑输出为 2 而非 3，问题在于写成了 a - b。", reply.get("content"));
        assertTrue(toolPayloads.get(0).contains("\"actualOutput\":\"2\""));
        List<Map<String, Object>> runs = (List<Map<String, Object>>) reply.get("sampleRuns");
        assertEquals(1, runs.size());
        assertEquals("Wrong Answer", runs.get(0).get("verdict"));

        // Judge failure degrades gracefully instead of aborting the tutoring turn
        reset(judge, provider);
        when(judge.submitAiTestJudge(anyLong(), anyString(), anyString(), any(), any())).thenThrow(new StatusFailException("评测机忙碌"));
        toolPayloads.clear();
        when(provider.agentStep(anyString(), anyString(), anyString(), anyList(), anyList(), eq(1200), anyLong()))
                .thenReturn(new AiProviderClient.AgentTurn(null, Collections.singletonList(
                        new AiProviderClient.ToolCall("s2", "run_sample", "{\"input\":\"1 2\"}")
                ), Collections.emptyMap(), false))
                .thenAnswer(call -> {
                    List<Map<String, Object>> sent = call.getArgument(3);
                    for (Map<String, Object> msg : sent) {
                        if ("tool".equals(msg.get("role"))) toolPayloads.add((String) msg.get("content"));
                    }
                    return new AiProviderClient.AgentTurn("评测机暂不可用，从代码看你写成了减法。", Collections.emptyList(), Collections.emptyMap(), false);
                });
        Map<String, Object> degraded = assistant.chat(editorRequest("再跑一次", true));
        assertTrue(toolPayloads.get(0).contains("评测机忙碌"));
        assertEquals("评测机暂不可用，从代码看你写成了减法。", degraded.get("content"));

        // allowSampleRun=false skips sandbox completely and uses standard tutor()
        reset(judge, provider);
        when(provider.tutor(anyString(), anyString(), anyString(), anyList(), eq(1200), anyLong()))
                .thenReturn(new AiProviderClient.Completion("请检查运算符号。", Collections.emptyMap()));
        Map<String, Object> disabled = assistant.chat(editorRequest("帮我看代码", false));
        assertEquals("请检查运算符号。", disabled.get("content"));
        verifyNoInteractions(judge);
    }

    private AiDTO.Chat editorRequest(String text, boolean allowSampleRun) {
        AiDTO.Message message = new AiDTO.Message();
        message.setRole("user");
        message.setContent(text);
        AiDTO.Chat req = new AiDTO.Chat();
        req.setCurrentProblem(reference);
        req.setMessages(Collections.singletonList(message));
        req.setModelFingerprint(configuredModel);
        req.setTurnId(UUID.randomUUID().toString().replace("-", ""));
        req.setEditorHasCode(true);
        req.setAllowSampleRun(allowSampleRun);

        // Pre-stub the 2-step resume directly so the test exercises generateTutoring cleanly
        AiTutoringTurns.Pending pending = new AiTutoringTurns.Pending();
        pending.intent = AiTutoringIntent.EDITOR;
        pending.lookupTopic = "";
        pending.deadline = System.currentTimeMillis() + 60_000L;
        pending.problemFingerprint = "fp";
        pending.requestHash = "ignored";

        // Compute first-turn handshake to obtain valid requestHash & problemFingerprint
        Map<String, Object> first = assistant.chat(req);
        String fp = (String) first.get("problemFingerprint");
        AiTutoringTurns.Pending captured = new AiTutoringTurns.Pending();
        org.mockito.ArgumentCaptor<AiTutoringTurns.Pending> captor = org.mockito.ArgumentCaptor.forClass(AiTutoringTurns.Pending.class);
        verify(turns, atLeastOnce()).awaitEditor(eq("alice"), eq(req.getTurnId()), captor.capture());
        captured = captor.getValue();
        when(turns.resume(eq("alice"), eq(req.getTurnId()), eq(captured.requestHash), eq(fp))).thenReturn(captured);

        AiDTO.EditorSnapshot snapshot = new AiDTO.EditorSnapshot();
        snapshot.setLanguage("C++");
        snapshot.setCode("int main(){ int a,b; cin>>a>>b; cout<<a - b; }");
        snapshot.setProblemFingerprint(fp);
        req.setEditorSnapshot(snapshot);
        return req;
    }
}
