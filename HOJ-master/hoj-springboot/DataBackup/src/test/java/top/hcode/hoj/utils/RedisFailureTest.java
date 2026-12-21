package top.hcode.hoj.utils;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RedisFailureTest {
    private final RedisUtils redis = new RedisUtils();
    private final RedisTemplate<String, Object> template = mock(RedisTemplate.class, RETURNS_DEEP_STUBS);
    private final Logger logger = (Logger) LoggerFactory.getLogger("hoj");
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Object previous;

    @BeforeEach
    void setup() {
        previous = ReflectionTestUtils.getField(RedisUtils.class, "redisTemplate");
        redis.setRedisTemplate(template);
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void restore() {
        logger.detachAppender(logs);
        logs.stop();
        ReflectionTestUtils.setField(RedisUtils.class, "redisTemplate", previous);
    }

    @Test
    void writeFailureIsNotSuccessWithoutTtl() {
        ValueOperations<String, Object> values = template.opsForValue();
        doThrow(new IllegalStateException("synthetic-value")).when(values)
                .set("synthetic-key", "synthetic-value");
        assertFalse(redis.set("synthetic-key", "synthetic-value", 0), "failed SET returned success");
        assertEquals(1, logs.list.size());
        assertTrue(logs.list.get(0).getFormattedMessage().contains("IllegalStateException"));
        assertFalse(logs.list.get(0).getFormattedMessage().contains("synthetic-"));
        assertNull(logs.list.get(0).getThrowableProxy());
    }

    @Test
    void missingExpiryIsNotSuccess() {
        when(template.expire("k", 10, TimeUnit.SECONDS)).thenReturn(false, null);
        assertFalse(redis.expire("k", 10), "failed EXPIRE returned success");
        assertFalse(redis.expire("k", 10));
        assertTrue(redis.expire("k", 0));
    }

    @Test
    void timedWritesReportScriptFailureWithoutPayloads() {
        doThrow(new IllegalStateException("synthetic-value")).when(template)
                .execute(any(RedisScript.class), any(RedisSerializer.class), isNull(), anyList(), any());
        assertAll(
                () -> assertFalse(redis.hset("k", "field", "v", 10)),
                () -> assertFalse(redis.hmset("k", Collections.singletonMap("field", "v"), 10)),
                () -> assertFalse(redis.lrPush("k", "v", 10)),
                () -> assertFalse(redis.llPush("k", Collections.singletonList("v"), 10)),
                () -> assertEquals(0, redis.sSetAndTime("k", 10, "member")));
        assertEquals(5, logs.list.size());
        for (ILoggingEvent event : logs.list) {
            assertTrue(event.getFormattedMessage().contains("IllegalStateException"));
            assertFalse(event.getFormattedMessage().contains("synthetic-"));
            assertNull(event.getThrowableProxy());
        }
    }

    @Test
    void queueErrorsPreserveFallbacksAndDoNotExposePayloads() {
        when(template.opsForList()).thenThrow(new IllegalStateException("synthetic-error"));
        assertFalse(redis.llPush("synthetic-key", "synthetic-value"));
        assertNull(redis.lrPop("synthetic-key"));
        assertEquals(0, redis.lGetListSize("synthetic-key"));
        assertEquals(3, logs.list.size(), "missing Redis queue diagnostics");
        for (ILoggingEvent event : logs.list) {
            assertFalse(event.getFormattedMessage().contains("synthetic-"));
            assertNull(event.getThrowableProxy());
        }
    }

    @Test
    void readsThatPropagateErrorsStillThrow() {
        IllegalStateException failure = new IllegalStateException();
        when(template.opsForValue()).thenThrow(failure);
        assertSame(failure, assertThrows(IllegalStateException.class, () -> redis.get("k")));
    }
}
