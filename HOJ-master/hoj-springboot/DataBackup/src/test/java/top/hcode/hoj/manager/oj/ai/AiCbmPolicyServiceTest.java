package top.hcode.hoj.manager.oj.ai;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AiCbmPolicyServiceTest {
    private AiCbmPolicyService service;
    private JdbcTemplate jdbc;
    private StringRedisTemplate redis;
    private ValueOperations<String, String> valueOps;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setup() {
        jdbc = mock(JdbcTemplate.class);
        redis = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);

        service = new AiCbmPolicyService();
        ReflectionTestUtils.setField(service, "jdbc", jdbc);
        ReflectionTestUtils.setField(service, "redis", redis);
    }

    private static Map<String, Object> row(String eventType, int cnt) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("event_type", eventType);
        m.put("cnt", cnt);
        return m;
    }

    @Test
    void defaultAndAdaptiveStreakThresholds() {
        when(jdbc.queryForList(anyString(), eq("stu1"))).thenReturn(Collections.emptyList());
        AiCbmPolicyService.Policy def = service.resolve("stu1");
        assertEquals(3, def.minFailStreak);
        assertEquals(900L, def.cooldownSeconds);
        assertFalse(def.mutedToday);

        when(jdbc.queryForList(anyString(), eq("stu1")))
                .thenReturn(Arrays.asList(row("SHOWN", 5), row("DISMISSED", 4), row("CLICKED", 0)));
        AiCbmPolicyService.Policy quiet = service.resolve("stu1");
        assertEquals(5, quiet.minFailStreak);
        assertEquals(1800L, quiet.cooldownSeconds);

        when(jdbc.queryForList(anyString(), eq("stu1")))
                .thenReturn(Arrays.asList(row("SHOWN", 4), row("DISMISSED", 3), row("CLICKED", 1)));
        AiCbmPolicyService.Policy cautious = service.resolve("stu1");
        assertEquals(4, cautious.minFailStreak);
        assertEquals(1200L, cautious.cooldownSeconds);

        when(jdbc.queryForList(anyString(), eq("stu1")))
                .thenReturn(Arrays.asList(row("SHOWN", 6), row("CLICKED", 4), row("DISMISSED", 1)));
        AiCbmPolicyService.Policy engaged = service.resolve("stu1");
        assertEquals(2, engaged.minFailStreak);
        assertEquals(600L, engaged.cooldownSeconds);
    }

    @Test
    void muteTodayPersistsUntilMidnightAndReflectsInResolve() {
        when(jdbc.queryForList(anyString(), eq("stu1"))).thenReturn(Collections.emptyList());
        service.muteToday("stu1");
        verify(valueOps).set(startsWith("ai:cbm:mute:stu1:"), eq("1"), longThat(ttl -> ttl >= 60L && ttl <= 86400L), eq(TimeUnit.SECONDS));

        when(valueOps.get(startsWith("ai:cbm:mute:stu1:"))).thenReturn("1");
        AiCbmPolicyService.Policy muted = service.resolve("stu1");
        assertTrue(muted.mutedToday);
    }
}
