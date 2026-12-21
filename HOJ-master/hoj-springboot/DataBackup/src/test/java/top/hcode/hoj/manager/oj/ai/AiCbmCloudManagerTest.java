package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.judge.learning.SemanticClaimStore;
import top.hcode.hoj.manager.oj.ContestProctorManager;
import top.hcode.hoj.pojo.dto.AiDTO;

import java.lang.reflect.Constructor;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AiCbmCloudManagerTest {
    private AiCbmCloudManager manager;
    private JdbcTemplate jdbc;
    private StringRedisTemplate redis;
    private ValueOperations<String, String> valueOps;
    private AiAccessGuard access;
    private AiProblemContextManager problemContexts;
    private AiAssistantManager assistantManager;
    private AiSecretStore secrets;
    private AiProviderClient provider;
    private SemanticClaimStore claimStore;
    private AiCbmPolicyService cbmPolicyService;
    private ObjectMapper json;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setup() {
        jdbc = mock(JdbcTemplate.class);
        redis = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        access = mock(AiAccessGuard.class);
        problemContexts = mock(AiProblemContextManager.class);
        assistantManager = mock(AiAssistantManager.class);
        secrets = mock(AiSecretStore.class);
        provider = mock(AiProviderClient.class);
        claimStore = mock(SemanticClaimStore.class);
        cbmPolicyService = mock(AiCbmPolicyService.class);
        when(cbmPolicyService.resolve(anyString())).thenReturn(AiCbmPolicyService.defaultPolicy());
        json = new ObjectMapper();

        manager = new AiCbmCloudManager() {
            @Override
            protected String uid() {
                return "stu1";
            }
        };
        ReflectionTestUtils.setField(manager, "jdbc", jdbc);
        ReflectionTestUtils.setField(manager, "redis", redis);
        ReflectionTestUtils.setField(manager, "access", access);
        ReflectionTestUtils.setField(manager, "problemContexts", problemContexts);
        ReflectionTestUtils.setField(manager, "assistantManager", assistantManager);
        ReflectionTestUtils.setField(manager, "secrets", secrets);
        ReflectionTestUtils.setField(manager, "provider", provider);
        ReflectionTestUtils.setField(manager, "claimStore", claimStore);
        ReflectionTestUtils.setField(manager, "cbmPolicyService", cbmPolicyService);
        ReflectionTestUtils.setField(manager, "json", json);
    }

    private static AiProblemContextManager.Context makeContext(long pid, String stem, String hint) throws Exception {
        AiDTO.ProblemReference ref = new AiDTO.ProblemReference();
        ref.setKind("PROGRAMMING");
        ref.setProblemId("P" + pid);
        Map<String, Object> material = new LinkedHashMap<>();
        material.put("stem", stem);
        material.put("input", "");
        material.put("output", "");
        material.put("hint", hint == null ? "" : hint);
        Constructor<AiProblemContextManager.Context> ctor = AiProblemContextManager.Context.class.getDeclaredConstructor(
                AiDTO.ProblemReference.class, Map.class, String.class, Long.class, List.class, boolean.class
        );
        ctor.setAccessible(true);
        String fp = String.join("", Collections.nCopies(64, "a"));
        return ctor.newInstance(ref, material, fp, pid, Collections.<String>emptyList(), true);
    }

    private static String fifteenLines(String body) {
        StringBuilder sb = new StringBuilder();
        sb.append("#include <bits/stdc++.h>\nusing namespace std;\n");
        sb.append(body).append('\n');
        for (int i = 0; i < 15; i++) {
            sb.append("int helper_").append(i).append(" = ").append(i).append(";\n");
        }
        return sb.toString();
    }

    private static AiDTO.CbmCheck makeCheck(String pid, String code) {
        AiDTO.ProblemReference ref = new AiDTO.ProblemReference();
        ref.setKind("PROGRAMMING");
        ref.setProblemId(pid);
        AiDTO.CbmCheck dto = new AiDTO.CbmCheck();
        dto.setReference(ref);
        dto.setLanguage("C++ 17");
        dto.setCode(code);
        dto.setTriggerSource("SUBMISSION");
        dto.setVerdict("-1");
        return dto;
    }

    @Test
    void silentContestGuardBlocksWithoutProctorAlert() {
        JdbcTemplate realJdbc = mock(JdbcTemplate.class);
        ContestProctorManager proctor = mock(ContestProctorManager.class);
        AiAccessGuard guard = new AiAccessGuard();
        ReflectionTestUtils.setField(guard, "jdbc", realJdbc);
        ReflectionTestUtils.setField(guard, "proctorManager", proctor);

        when(realJdbc.queryForObject(startsWith("SELECT COUNT(*) FROM user_info"), eq(Integer.class), eq("stu1"))).thenReturn(1);
        when(realJdbc.queryForObject(startsWith("SELECT contest_mode FROM ai_site_policy"), eq(Boolean.class))).thenReturn(true);

        ObjectiveException ex = assertThrows(ObjectiveException.class, () -> guard.requireNonContestSilent("stu1"));
        assertEquals(403, ex.getStatus());
        verifyNoInteractions(proctor);
    }

    @Test
    void preContestBlockAndContestIdAreRejectedCleanly() {
        when(access.contestBlocked("stu1")).thenReturn(true);
        Map<String, Object> blocked = manager.check(makeCheck("P1001", fifteenLines("int main(){return 0;}")));
        assertEquals(Boolean.TRUE, blocked.get("blocked"));
        assertEquals(Collections.emptyList(), blocked.get("clouds"));
        verifyNoInteractions(problemContexts, provider);

        when(access.contestBlocked("stu1")).thenReturn(false);
        AiDTO.CbmCheck withContest = makeCheck("P1001", fifteenLines("int main(){return 0;}"));
        withContest.getReference().setContestId(42L);
        ObjectiveException ex = assertThrows(ObjectiveException.class, () -> manager.check(withContest));
        assertEquals(403, ex.getStatus());
    }

    @Test
    void postLlmContestRaceDiscardsResultWithoutReturningClouds() throws Exception {
        when(redis.execute(any(RedisScript.class), anyList(), eq(String.valueOf(AiCbmCloudManager.DAILY_L2_LIMIT))))
                .thenReturn(1L);
        AiProblemContextManager.Context ctx = makeContext(1001L, "输入整数 a 和 b，若成立输出 1，否则输出 0。", "");
        when(access.contestBlocked("stu1")).thenReturn(false, false, false, false, true);
        when(problemContexts.publicCbm(eq("stu1"), any())).thenReturn(ctx);

        List<AiCbmCloudManager.ConstraintItem> cached = new ArrayList<>();
        AiCbmCloudManager.ConstraintItem item = new AiCbmCloudManager.ConstraintItem();
        item.id = "c1";
        item.category = "STATEMENT";
        item.rule = "下标从 1 开始";
        item.exact = "输入整数";
        cached.add(item);
        when(jdbc.queryForList(anyString(), eq(1001L), anyString(), eq("v2")))
                .thenReturn(Collections.singletonList(Collections.singletonMap("constraints_json", json.writeValueAsString(cached))));

        Map<String, Object> modelRow = new LinkedHashMap<>();
        modelRow.put("base_url", "https://api.example.com/v1");
        modelRow.put("model", "gpt-4o-mini");
        modelRow.put("key_ciphertext", "enc");
        when(assistantManager.setting("stu1")).thenReturn(modelRow);
        when(secrets.decrypt(eq("stu1"), anyString(), anyString(), anyString())).thenReturn("sk-test-key");
        when(provider.tutor(anyString(), anyString(), anyString(), anyList(), anyInt(), anyLong()))
                .thenReturn(new AiProviderClient.Completion("{\"matched\":true,\"constraintId\":\"c1\",\"confidence\":0.95,\"evidenceLine\":3,\"checkQuestion\":\"题面下标是从 1 开始还是从 0 开始？\"}", Collections.emptyMap()));

        Map<String, Object> res = manager.check(makeCheck("P1001", fifteenLines("int main(){ int x = 1; return 0; }")));
        verify(provider).tutor(anyString(), anyString(), anyString(), anyList(), anyInt(), anyLong());
        assertEquals(Boolean.TRUE, res.get("blocked"));
        assertEquals(Collections.emptyList(), res.get("clouds"));
    }

    @Test
    void l0DeterministicRulesMatchErrorsAndAvoidFalsePositives() throws Exception {
        AiProblemContextManager.Context modCtx = makeContext(1002L, "计算答案对 $998244353$ 取模后的值。", "");
        when(access.contestBlocked("stu1")).thenReturn(false);
        when(problemContexts.publicCbm(eq("stu1"), any())).thenReturn(modCtx);
        when(jdbc.queryForList(anyString(), eq(1002L), anyString(), eq("v2"))).thenReturn(Collections.emptyList());

        String wrongModCode = fifteenLines("const int MOD = 1000000007;\nint main(){ cout << 10 % MOD; return 0; }");
        Map<String, Object> res = manager.check(makeCheck("P1002", wrongModCode));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> clouds = (List<Map<String, Object>>) res.get("clouds");
        assertEquals(1, clouds.size());
        assertEquals("MODULO", clouds.get(0).get("category"));
        assertEquals("L0", clouds.get(0).get("tier"));
        verifyNoInteractions(provider);

        List<AiCbmCloudManager.ConstraintItem> precisionItems = AiCbmCloudManager.extractDeterministicConstraints(
                Collections.singletonMap("stem", "结果保留 6 位小数输出。")
        );
        String goodPrintfCode = fifteenLines("int main(){ double ans = 1.5; printf(\"%.6f\\n\", ans); return 0; }");
        assertNull(AiCbmCloudManager.verifyDeterministic("C++ 17", goodPrintfCode, precisionItems));

        String badCoutCode = fifteenLines("int main(){ double ans = 1.5; cout << ans << '\\n'; return 0; }");
        AiCbmCloudManager.CloudMatch precisionHit = AiCbmCloudManager.verifyDeterministic("C++ 17", badCoutCode, precisionItems);
        assertNotNull(precisionHit);
        assertEquals("PRECISION", precisionHit.category);
    }

    @Test
    void sanitizerRejectsSpoilersAndTooLongQuestions() {
        assertNull(AiCbmCloudManager.sanitizeQuestion("把 int 改成 long long 就行了？"));
        assertNull(AiCbmCloudManager.sanitizeQuestion("这题需要用线段树维护区间和？"));
        assertNull(AiCbmCloudManager.sanitizeQuestion("```int x;``` 是不是错了？"));
        assertNull(AiCbmCloudManager.sanitizeQuestion(String.join("", Collections.nCopies(50, "字"))));
        assertEquals("题面要求输出 Yes/No，大小写一致吗？", AiCbmCloudManager.sanitizeQuestion("题面要求输出 Yes/No，大小写一致吗"));
    }

    @Test
    void shortCodeCooldownAndDailyCapRespectLimits() throws Exception {
        when(access.contestBlocked("stu1")).thenReturn(false);
        AiProblemContextManager.Context ctx = makeContext(1003L, "给定正整数数组，求满足条件的方案。", "");
        when(problemContexts.publicCbm(eq("stu1"), any())).thenReturn(ctx);

        Map<String, Object> shortCheck = manager.check(makeCheck("P1003", "int main(){ return 0; }"));
        assertEquals("SHORT_CODE", shortCheck.get("reason"));

        AiCbmCloudManager.ConstraintItem item = new AiCbmCloudManager.ConstraintItem();
        item.id = "c1";
        item.category = "STATEMENT";
        item.rule = "下标从 1 开始";
        item.exact = "给定正整数数组";
        when(jdbc.queryForList(anyString(), eq(1003L), anyString(), eq("v2")))
                .thenReturn(Collections.singletonList(Collections.singletonMap("constraints_json", json.writeValueAsString(Collections.singletonList(item)))));
        Map<String, Object> modelRow = new LinkedHashMap<>();
        modelRow.put("base_url", "https://api.example.com/v1");
        modelRow.put("model", "gpt-4o-mini");
        modelRow.put("key_ciphertext", "enc");
        when(assistantManager.setting("stu1")).thenReturn(modelRow);
        when(valueOps.get(startsWith("ai:cbm:daily:"))).thenReturn(String.valueOf(AiCbmCloudManager.DAILY_L2_LIMIT));

        Map<String, Object> capped = manager.check(makeCheck("P1003", fifteenLines("int main(){ return 0; }")));
        assertEquals(Collections.emptyList(), capped.get("clouds"));
        verifyNoInteractions(provider);

        when(valueOps.get(startsWith("ai:cbm:cooldown:"))).thenReturn("existing-hash");
        Map<String, Object> cooled = manager.check(makeCheck("P1003", fifteenLines("int main(){ return 0; }")));
        assertEquals("COOLDOWN", cooled.get("reason"));
    }

    @Test
    void complexityRiskAndRecurringMistakeSignalsAndMuteToday() throws Exception {
        AiProblemContextManager.Context ctx = makeContext(1004L, "给定 $n \\le 10^5$ 的序列，请统计满足条件的二元组。", "");
        when(access.contestBlocked("stu1")).thenReturn(false);
        when(problemContexts.publicCbm(eq("stu1"), any())).thenReturn(ctx);
        when(jdbc.queryForList(anyString(), eq(1004L), anyString(), eq("v2"))).thenReturn(Collections.emptyList());

        String nestedTleCode = fifteenLines(
                "int main() {\n"
                        + "  int n = 100000, ans = 0;\n"
                        + "  for (int i = 0; i < n; i++) {\n"
                        + "    for (int j = i + 1; j < n; j++) {\n"
                        + "      ans++;\n"
                        + "    }\n"
                        + "  }\n"
                        + "  return 0;\n"
                        + "}"
        );
        AiDTO.CbmCheck tleDto = makeCheck("P1004", nestedTleCode);
        tleDto.setVerdict("1");
        Map<String, Object> tleRes = manager.check(tleDto);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> tleClouds = (List<Map<String, Object>>) tleRes.get("clouds");
        assertEquals(1, tleClouds.size());
        assertEquals("COMPLEXITY_RISK", tleClouds.get(0).get("category"));

        String singleLoopCode = fifteenLines(
                "int main() {\n"
                        + "  int n = 100000, ans = 0;\n"
                        + "  while (T--) {\n"
                        + "    for (int i = 0; i < n; i++) { ans++; }\n"
                        + "  }\n"
                        + "  return 0;\n"
                        + "}"
        );
        List<AiCbmCloudManager.ConstraintItem> compConstraints = AiCbmCloudManager.extractDeterministicConstraints(
                Collections.singletonMap("stem", "给定 $n \\le 10^5$。")
        );
        assertNull(AiCbmCloudManager.verifyDeterministic("C++ 17", singleLoopCode, "1", compConstraints, Collections.<String>emptyList()));

        AiProblemContextManager.Context multiCtx = makeContext(1005L, "输入包含多组测试数据，共 $T$ 组。", "");
        when(problemContexts.publicCbm(eq("stu1"), any())).thenReturn(multiCtx);
        when(jdbc.queryForList(anyString(), eq(1005L), anyString(), eq("v2"))).thenReturn(Collections.emptyList());
        when(claimStore.recentActiveSummary("stu1", 5)).thenReturn(Collections.singletonList(
                Collections.singletonMap("title", "多测未清空全局数组")
        ));
        String badMultiCode = fifteenLines(
                "vector<int> adj[1005];\n"
                        + "int main() {\n"
                        + "  int T = 2;\n"
                        + "  while (T--) { adj[1].push_back(2); }\n"
                        + "  return 0;\n"
                        + "}"
        );
        Map<String, Object> recurRes = manager.check(makeCheck("P1005", badMultiCode));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> recurClouds = (List<Map<String, Object>>) recurRes.get("clouds");
        assertEquals(1, recurClouds.size());
        assertEquals("RECURRING_MISTAKE", recurClouds.get(0).get("category"));

        AiDTO.ProactiveFeedback muteDto = new AiDTO.ProactiveFeedback();
        muteDto.setPid(1005L);
        muteDto.setProblemFingerprint(String.join("", Collections.nCopies(64, "a")));
        muteDto.setConstraintId("c1");
        muteDto.setCategory("RECURRING_MISTAKE");
        muteDto.setEventType("MUTE_TODAY");
        manager.recordFeedback(muteDto);
        verify(cbmPolicyService).muteToday("stu1");

        when(cbmPolicyService.resolve("stu1")).thenReturn(new AiCbmPolicyService.Policy(3, 900L, true, 1, 0, 0));
        Map<String, Object> mutedRes = manager.check(makeCheck("P1005", badMultiCode));
        assertEquals("MUTED_TODAY", mutedRes.get("reason"));
        assertEquals(Collections.emptyList(), mutedRes.get("clouds"));
    }
}
