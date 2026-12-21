package top.hcode.hoj.judge.learning;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.dao.problem.ProblemEntityService;
import top.hcode.hoj.pojo.entity.problem.Problem;
import top.hcode.hoj.utils.RedisUtils;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DiagnosticReplayTest {
    private JdbcTemplate jdbc;
    private LearningClaims claims;
    private ProblemEntityService problems;
    private RedisTemplate<String, Object> redisTemplate;
    private ValueOperations<String, Object> valueOps;
    private ListOperations<String, Object> listOps;
    private Object previousTemplate;
    private DiagnosticReplay replay;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setup() {
        previousTemplate = ReflectionTestUtils.getField(RedisUtils.class, "redisTemplate");
        redisTemplate = mock(RedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        listOps = mock(ListOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(redisTemplate.opsForList()).thenReturn(listOps);
        when(listOps.size(anyString())).thenReturn(0L);
        ReflectionTestUtils.setField(RedisUtils.class, "redisTemplate", redisTemplate);

        jdbc = mock(JdbcTemplate.class);
        claims = mock(LearningClaims.class);
        problems = mock(ProblemEntityService.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        replay = new DiagnosticReplay(
                jdbc, claims, problems, new RedisUtils(), new ObjectMapper(), txManager,
                "http://127.0.0.1:1", "test-token"
        );

        Problem p = new Problem();
        p.setId(1001L);
        p.setOpenCaseResult(true);
        p.setJudgeMode("default");
        p.setAuth(1);
        p.setGid(null);
        p.setIsGroup(false);
        p.setIsRemote(false);
        p.setCaseVersion("1");
        when(problems.getById(1001L)).thenReturn(p);
        when(claims.submission("stu1", 77L, false)).thenReturn(new LearningClaims.Submission(1001L, -1, null));
        when(claims.submission("stu1", 77L, true)).thenReturn(new LearningClaims.Submission(1001L, -1, null));
    }

    @AfterEach
    void tearDown() {
        ReflectionTestUtils.setField(RedisUtils.class, "redisTemplate", previousTemplate);
    }

    @SuppressWarnings("unchecked")
    @Test
    void replayUsesRedisLeaseLocksWithoutHoldingDbConnection() {
        when(jdbc.queryForList(startsWith("SELECT * FROM diag_replay"), eq("stu1"), eq(77L)))
                .thenReturn(Collections.emptyList())
                .thenReturn(Collections.emptyList())
                .thenReturn(Collections.singletonList(failedRow()));
        when(jdbc.queryForObject(startsWith("SELECT EXISTS"), eq(Boolean.class))).thenReturn(false);
        when(valueOps.setIfAbsent(eq("hoj:learning:replay:submit:77"), anyString(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(true);
        when(valueOps.setIfAbsent(eq("hoj:learning:replay:slot:0"), anyString(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(true);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any())).thenReturn(1L);

        Map<String, Object> source = new LinkedHashMap<>();
        source.put("code", "int main(){}");
        source.put("language", "C++");
        when(jdbc.queryForMap(startsWith("SELECT code,language FROM judge"), eq("stu1"), eq(1001L), eq(77L)))
                .thenReturn(source);

        Map<String, Object> res = replay.replay("stu1", 77L, 1001L);
        assertEquals(4, ((Number) res.get("evidence_state")).intValue());

        verify(jdbc, never()).execute(any(ConnectionCallback.class));
        ArgumentCaptor<String> tokenCaptor = ArgumentCaptor.forClass(String.class);
        verify(valueOps).setIfAbsent(eq("hoj:learning:replay:submit:77"), tokenCaptor.capture(), eq(30L), eq(TimeUnit.SECONDS));
        String owner = tokenCaptor.getValue();
        verify(redisTemplate).execute(any(RedisScript.class), eq(Collections.singletonList("hoj:learning:replay:slot:0")), eq(owner));
        verify(redisTemplate).execute(any(RedisScript.class), eq(Collections.singletonList("hoj:learning:replay:submit:77")), eq(owner));
    }

    @SuppressWarnings("unchecked")
    @Test
    void busySubmitLockReturns409AndBusySlotsReturn429WhileReleasingSubmitLock() {
        when(jdbc.queryForList(startsWith("SELECT * FROM diag_replay"), eq("stu1"), eq(77L)))
                .thenReturn(Collections.emptyList());
        when(valueOps.setIfAbsent(eq("hoj:learning:replay:submit:77"), anyString(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(false);

        ObjectiveException conflict = assertThrows(ObjectiveException.class, () -> replay.replay("stu1", 77L, 1001L));
        assertEquals(409, conflict.getStatus());
        verify(redisTemplate, never()).execute(any(RedisScript.class), anyList(), any());

        when(valueOps.setIfAbsent(eq("hoj:learning:replay:submit:77"), anyString(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(true);
        when(valueOps.setIfAbsent(eq("hoj:learning:replay:slot:0"), anyString(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(false);
        when(valueOps.setIfAbsent(eq("hoj:learning:replay:slot:1"), anyString(), eq(30L), eq(TimeUnit.SECONDS)))
                .thenReturn(false);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any())).thenReturn(1L);
        when(jdbc.queryForObject(startsWith("SELECT EXISTS"), eq(Boolean.class))).thenReturn(false);

        ObjectiveException busy = assertThrows(ObjectiveException.class, () -> replay.replay("stu1", 77L, 1001L));
        assertEquals(429, busy.getStatus());
        verify(redisTemplate).execute(any(RedisScript.class), eq(Collections.singletonList("hoj:learning:replay:submit:77")), any());
    }

    private static Map<String, Object> failedRow() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("submit_id", 77L);
        row.put("uid", "stu1");
        row.put("pid", 1001L);
        row.put("evidence_state", 4);
        row.put("detail_json", "{\"attempts\":1}");
        return row;
    }
}
