package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.jedis.JedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.common.exception.ObjectiveException;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class AiTutoringTurnsTest {
    @Test void redisAdmitsOnlyOneResumeAndLimitsDifferentUsersAcrossInstances() throws Exception {
        String port = System.getenv("HOJ_TEST_REDIS_PORT");
        assumeTrue(port != null && !port.isEmpty(), "Use an isolated Redis on HOJ_TEST_REDIS_PORT");
        JedisConnectionFactory connections = new JedisConnectionFactory(new RedisStandaloneConfiguration("127.0.0.1", Integer.parseInt(port)));
        connections.afterPropertiesSet();
        ExecutorService threads = Executors.newFixedThreadPool(8);
        String uid = UUID.randomUUID().toString();
        String id = UUID.randomUUID().toString();
        String token = uid + ":" + id;
        StringRedisTemplate redis = new StringRedisTemplate(connections);
        try {
            AiTutoringTurns first = service(redis);
            AiTutoringTurns second = service(redis);
            AiAccessGuard access = new AiAccessGuard();
            org.springframework.jdbc.core.JdbcTemplate slots = new org.springframework.jdbc.core.JdbcTemplate(
                    new org.springframework.jdbc.datasource.DriverManagerDataSource("jdbc:h2:mem:turns;MODE=MySQL;DB_CLOSE_DELAY=-1","sa",""));
            slots.execute("CREATE TABLE IF NOT EXISTS ai_activity(uid VARCHAR(64) PRIMARY KEY,owner_token VARCHAR(64),deadline_ms BIGINT)");
            ReflectionTestUtils.setField(access, "jdbc", slots);
            ReflectionTestUtils.setField(access, "providerLimit", 12);
            ReflectionTestUtils.setField(access, "redis", redis);
            access.acquire(uid, id);
            first.begin(uid, id);
            assertEquals(409, assertThrows(ObjectiveException.class, () -> second.begin(uid, id)).getStatus());
            AiTutoringTurns.Pending pending = new AiTutoringTurns.Pending();
            pending.requestHash = "fixture-hash";
            pending.problemFingerprint = "fixture-problem";
            pending.intent = AiTutoringIntent.EDITOR;
            pending.lookupTopic = "";
            pending.deadline = System.currentTimeMillis() + 60_000;
            first.awaitEditor(uid, id, pending);
            assertEquals(409, assertThrows(ObjectiveException.class,
                    () -> second.resume(uid, id, "changed-question", pending.problemFingerprint)).getStatus());
            assertEquals(409, assertThrows(ObjectiveException.class,
                    () -> second.resume("different-user", id, pending.requestHash, pending.problemFingerprint)).getStatus());
            assertEquals(409, assertThrows(ObjectiveException.class,
                    () -> second.resume(uid, id, pending.requestHash, "changed-statement")).getStatus());

            List<Callable<Boolean>> attempts = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                AiTutoringTurns service = i % 2 == 0 ? first : second;
                attempts.add(() -> {
                    try { return service.resume(uid, id, pending.requestHash, pending.problemFingerprint).intent == AiTutoringIntent.EDITOR; }
                    catch (ObjectiveException e) { assertEquals(409, e.getStatus()); return false; }
                });
            }
            int accepted = 0;
            for (Future<Boolean> attempt : threads.invokeAll(attempts)) if (attempt.get()) accepted++;
            assertEquals(1, accepted);
            assertEquals(429, assertThrows(ObjectiveException.class, () -> access.acquire(uid, "new-turn")).getStatus());

            first.enter("intent", token, pending.deadline);
            assertEquals(429, assertThrows(ObjectiveException.class,
                    () -> second.enter("intent", "another-user", pending.deadline)).getStatus());
            second.enter("generation", "another-user", pending.deadline);
            first.leave("intent", token);
            second.enter("intent", "another-user", pending.deadline);
            second.leave("generation", "another-user");
            second.leave("intent", "another-user");
            access.release(uid, id);
            access.acquire(uid, "new-turn");
            access.release(uid, "new-turn");
        } finally {
            threads.shutdownNow();
            connections.destroy();
        }
    }

    private AiTutoringTurns service(StringRedisTemplate redis) {
        AiTutoringTurns service = new AiTutoringTurns();
        ReflectionTestUtils.setField(service, "redis", redis);
        ReflectionTestUtils.setField(service, "json", new ObjectMapper());
        ReflectionTestUtils.setField(service, "intentLimit", 1);
        ReflectionTestUtils.setField(service, "generationLimit", 1);
        return service;
    }
}
