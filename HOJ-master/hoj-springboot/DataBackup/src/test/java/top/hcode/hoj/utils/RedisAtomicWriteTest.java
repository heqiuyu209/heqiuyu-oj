package top.hcode.hoj.utils;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.jedis.JedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.config.RedisConfig;
import top.hcode.hoj.manager.oj.ai.AiCbmCloudManager;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 使用三个隔离的本机 Redis 实例。HOJ_REGISTRATION_TEST_REDIS_PORT 使用正常配置，
 * HOJ_TEST_REDIS_NO_EXPIRE_PORT 禁用 EXPIRE 和 PEXPIRE，HOJ_TEST_REDIS_NO_RPUSH_PORT 禁用 RPUSH。
 */
class RedisAtomicWriteTest {
    private static final int WORKERS = 12;
    private final RedisUtils redis = new RedisUtils();
    private final String prefix = "hoj:test:" + UUID.randomUUID() + ":";
    private final String set = prefix + "set";
    private final String list = prefix + "list";
    private final String hash = prefix + "hash";
    private final String interval = prefix + "interval";
    private final Object previous = ReflectionTestUtils.getField(RedisUtils.class, "redisTemplate");
    private JedisConnectionFactory factory;
    private RedisTemplate<String, Object> template;

    private void connect(String variable) {
        String port = System.getenv(variable);
        assumeTrue(port != null && !port.isEmpty(), variable);
        factory = new JedisConnectionFactory(new RedisStandaloneConfiguration("127.0.0.1", Integer.parseInt(port)));
        factory.afterPropertiesSet();
        template = new RedisConfig().redisTemplate(factory);
        redis.setRedisTemplate(template);
    }

    @AfterEach
    void restore() {
        try {
            if (template != null) {
                template.delete(Arrays.asList(set, list, hash, interval));
            }
        } finally {
            ReflectionTestUtils.setField(RedisUtils.class, "redisTemplate", previous);
            if (factory != null) {
                factory.destroy();
            }
        }
    }

    @Test
    void unexpiredLegacyRateLimitIsHonoredAndRepaired() {
        connect("HOJ_REGISTRATION_TEST_REDIS_PORT");
        String deadline = Long.toString(System.currentTimeMillis() + 120000L);
        assertTrue(redis.set(interval, deadline));
        assertFalse(redis.isWithinRateLimit(interval, 10));
        assertEquals(deadline, redis.get(interval));
        assertTrue(redis.getExpire(interval) > 60);
    }

    @Test
    void rejectedPushRestoresOriginalExpiry() {
        connect("HOJ_TEST_REDIS_NO_RPUSH_PORT");
        assertTrue(redis.llPush(list, "old"));
        assertFalse(redis.lrPush(list, "failed", 10));
        assertEquals(-1L, redis.getExpire(list));
        assertTrue(redis.expire(list, 120));
        assertFalse(redis.lrPush(list, "failed", 10));
        assertTrue(redis.getExpire(list) > 60);
        assertEquals(Collections.singletonList("old"), redis.lGet(list, 0, -1));
    }

    @Test
    void expiredLegacyRateLimitIsReplacedOnceWithTtl() throws Exception {
        connect("HOJ_REGISTRATION_TEST_REDIS_PORT");
        assertTrue(redis.set(interval, "1"));
        assertEquals(1, concurrentSuccesses(() -> redis.isWithinRateLimit(interval, 60)));
        assertTrue(redis.getExpire(interval) > 0, "renewed limit TTL");
        assertFalse(redis.isWithinRateLimit(interval, 60));
    }

    @Test
    void concurrentAppendsPreserveEachBatchAndExpiry() throws Exception {
        connect("HOJ_REGISTRATION_TEST_REDIS_PORT");
        assertEquals(WORKERS, concurrentSuccesses(() -> {
            String id = UUID.randomUUID().toString();
            return redis.llPush(list, Arrays.asList(id, id), 60) && redis.getExpire(list) > 0;
        }));
        List<Object> items = redis.lGet(list, 0, -1);
        assertEquals(2 * WORKERS, items.size());
        for (int i = 0; i < items.size(); i += 2) {
            assertEquals(items.get(i), items.get(i + 1));
        }
    }

    private int concurrentSuccesses(Callable<Boolean> action) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(WORKERS);
        CyclicBarrier barrier = new CyclicBarrier(WORKERS);
        try {
            Callable<Boolean> startTogether = () -> {
                barrier.await(5, TimeUnit.SECONDS);
                return action.call();
            };
            int successes = 0;
            for (Future<Boolean> result : pool.invokeAll(Collections.nCopies(WORKERS, startTogether), 15, TimeUnit.SECONDS)) {
                if (result.get()) {
                    successes++;
                }
            }
            return successes;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void dailyCounterCannotLeakOrOverbook() throws Exception {
        connect("HOJ_TEST_REDIS_NO_EXPIRE_PORT");
        StringRedisTemplate strings = new StringRedisTemplate(factory);
        AiCbmCloudManager manager = new AiCbmCloudManager();
        ReflectionTestUtils.setField(manager, "redis", strings);
        String key = ReflectionTestUtils.invokeMethod(manager, "dailyKey", prefix);
        try {
            int accepted = concurrentSuccesses(() -> ReflectionTestUtils.invokeMethod(manager, "incrementDailyL2Count", key));
            assertAll(
                    () -> assertEquals(AiCbmCloudManager.DAILY_L2_LIMIT, accepted),
                    () -> assertEquals(String.valueOf(accepted), strings.opsForValue().get(key)),
                    () -> assertTrue(strings.getExpire(key) > 0, "counter TTL"));
            ReflectionTestUtils.invokeMethod(manager, "decrementDailyL2Count", key);
            assertEquals(String.valueOf(accepted - 1), strings.opsForValue().get(key));
            strings.delete(key);
            ReflectionTestUtils.invokeMethod(manager, "decrementDailyL2Count", key);
            assertFalse(strings.hasKey(key), "refund recreated expired quota");
        } finally {
            strings.delete(key);
        }
    }

    @Test
    void largeBatchesAndOverflowDoNotLeavePartialData() {
        connect("HOJ_REGISTRATION_TEST_REDIS_PORT");
        Object[] items = IntStream.range(0, 8200).boxed().toArray();
        assertEquals(items.length, redis.sSetAndTime(set, 60, items));
        assertEquals(0, redis.sSetAndTime(set, 60, items));
        Map<String, Object> fields = new LinkedHashMap<>();
        for (Object item : items) {
            fields.put("f" + item, item);
        }
        assertTrue(redis.hmset(hash, fields, 60));
        assertEquals(fields, redis.hmget(hash));
        assertTrue(redis.getExpire(hash) > 0);
        assertTrue(redis.llPush(list, Arrays.asList(items), 60));
        assertEquals(Arrays.asList(items), redis.lGet(list, 0, -1));
        assertFalse(redis.lrPush(list, "extra", Long.MAX_VALUE));
        assertEquals(items.length, redis.lGetListSize(list));
        assertTrue(redis.getExpire(list) > 0);
    }

    @Test
    void rejectedExpiryLeavesNoNewKeys() {
        connect("HOJ_TEST_REDIS_NO_EXPIRE_PORT");
        assertEquals(0, redis.sSetAndTime(set, 60, "a"));
        assertFalse(redis.lrPush(list, "first", 60));
        assertFalse(redis.hset(hash, "field", "v", 60));
        assertAll(
                () -> assertEquals(-2L, redis.getExpire(set), "set TTL"),
                () -> assertEquals(-2L, redis.getExpire(list), "list TTL"),
                () -> assertEquals(-2L, redis.getExpire(hash), "hash TTL"));
    }

    @Test
    void rejectedExpiryPreservesExistingValues() {
        connect("HOJ_TEST_REDIS_NO_EXPIRE_PORT");
        assertEquals(1, redis.sSet(set, "old"));
        assertTrue(redis.lrPush(list, "old"));
        assertTrue(redis.hset(hash, "field", "old"));
        assertEquals(0, redis.sSetAndTime(set, 60, "new"));
        assertFalse(redis.llPush(list, Arrays.asList("a", "b"), 60));
        assertFalse(redis.hmset(hash, Collections.singletonMap("field", "new"), 60));
        assertAll(
                () -> assertEquals(Collections.singleton("old"), redis.sGet(set)),
                () -> assertEquals(Collections.singletonList("old"), redis.lGet(list, 0, -1)),
                () -> assertEquals("old", redis.hget(hash, "field")));
    }

    @Test
    void nonPositiveTtlPreservesExpiryAndEmptyMapOnlyRefreshesExistingHash() {
        connect("HOJ_REGISTRATION_TEST_REDIS_PORT");
        assertFalse(redis.hmset(hash, Collections.emptyMap(), 60));
        assertFalse(redis.hasKey(hash));
        assertTrue(redis.hset(hash, "field", "v", 0));
        assertEquals(-1L, redis.getExpire(hash));
        assertTrue(redis.hmset(hash, Collections.emptyMap(), 60));
        assertTrue(redis.hmset(hash, Collections.singletonMap("field", "new"), -1));
        assertTrue(redis.getExpire(hash) > 0);
        assertEquals(1, redis.sSetAndTime(set, -1, 1));
        assertEquals(-1L, redis.getExpire(set));
    }

    @Test
    void timedWritesPreserveOrderCountsAndSerialization() {
        connect("HOJ_REGISTRATION_TEST_REDIS_PORT");
        assertEquals(2, redis.sSetAndTime(set, 30, "a", "a", 42));
        assertEquals(0, redis.sSetAndTime(set, 120, 42));
        assertTrue(redis.sHasKey(set, 42));
        assertTrue(redis.getExpire(set) > 30);
        assertTrue(redis.lrPush(list, "first", 30));
        assertTrue(redis.llPush(list, Arrays.asList("second", 3), 120));
        assertEquals(Arrays.asList("first", "second", 3), redis.lGet(list, 0, -1));
        assertTrue(redis.getExpire(list) > 30);
        assertTrue(redis.hset(hash, "字段", "first", 30));
        assertTrue(redis.hmset(hash, Collections.singletonMap("字段", 2), 120));
        assertEquals(2, redis.hget(hash, "字段"));
        assertTrue(redis.getExpire(hash) > 30);
    }

    @Test
    void wrongTypeAndUntimedWritesKeepExistingExpiry() {
        connect("HOJ_REGISTRATION_TEST_REDIS_PORT");
        assertTrue(redis.lrPush(list, "first", 120));
        assertFalse(redis.hset(list, "field", 1, 10));
        assertEquals(0, redis.sSetAndTime(list, 10, "second"));
        assertTrue(redis.lrPush(list, "second", 0));
        assertTrue(redis.llPush(list, Collections.singletonList("third"), -1));
        assertEquals(Arrays.asList("first", "second", "third"), redis.lGet(list, 0, -1));
        assertTrue(redis.getExpire(list) > 30);
    }
}
