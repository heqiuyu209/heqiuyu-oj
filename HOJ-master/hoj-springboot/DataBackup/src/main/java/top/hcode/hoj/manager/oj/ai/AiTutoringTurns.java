package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;

import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.TimeUnit;

@Component
public class AiTutoringTurns {
    static final long TURN_MS = 70_000L;
    private static final long RECORD_SECONDS = 180L;
    private static final String RUNNING = "received";
    private static final DefaultRedisScript<Long> WAIT = new DefaultRedisScript<>(
            "if redis.call('get',KEYS[1])~=ARGV[1] or redis.call('get',KEYS[2])~=ARGV[2] then return 0 end "
                    + "redis.call('set',KEYS[2],ARGV[3],'EX',ARGV[4]);redis.call('expire',KEYS[1],ARGV[5]);return 1", Long.class);
    private static final DefaultRedisScript<Long> STAGE = new DefaultRedisScript<>(
            "redis.call('zremrangebyscore',KEYS[1],'-inf',ARGV[1]);"
                    + "if redis.call('zcard',KEYS[1])>=tonumber(ARGV[2]) then return 0 end "
                    + "redis.call('zadd',KEYS[1],ARGV[3],ARGV[4]);redis.call('expire',KEYS[1],180);return 1", Long.class);

    @Autowired private StringRedisTemplate redis;
    @Autowired private ObjectMapper json;
    @Value("${hoj.ai.intent.concurrent:2}") private int intentLimit;
    @Value("${hoj.ai.tutoring.concurrent:12}") private int generationLimit;

    public static final class Pending {
        public String requestHash;
        public String problemFingerprint;
        public AiTutoringIntent intent;
        public String lookupTopic;
        public long deadline;
    }

    void begin(String uid, String id) {
        try {
            if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key(uid, id), RUNNING, RECORD_SECONDS, TimeUnit.SECONDS)))
                throw new ObjectiveException(409, "本轮提问已受理，请勿重复发送");
        } catch (ObjectiveException e) { throw e; }
        catch (Exception e) { throw unavailable(); }
    }

    void awaitEditor(String uid, String id, Pending turn) {
        checkDeadline(turn.deadline);
        try {
            if (!Long.valueOf(1L).equals(redis.execute(WAIT, Arrays.asList(active(uid), key(uid, id)), id,
                    RUNNING, json.writeValueAsString(turn), Long.toString(RECORD_SECONDS), "15")))
                throw expired();
        } catch (ObjectiveException e) { throw e; }
        catch (Exception e) { throw unavailable(); }
    }

    Pending resume(String uid, String id, String hash, String problemFingerprint) {
        try {
            String encoded = redis.opsForValue().get(key(uid, id));
            if (encoded == null || RUNNING.equals(encoded)) throw expired();
            Pending turn = json.readValue(encoded, Pending.class);
            checkDeadline(turn.deadline);
            if (turn.intent != AiTutoringIntent.EDITOR || !hash.equals(turn.requestHash)
                    || !turn.problemFingerprint.equals(problemFingerprint)) throw expired();
            long seconds = Math.max(1, (turn.deadline - System.currentTimeMillis() + 999) / 1000);
            if (!Long.valueOf(1L).equals(redis.execute(WAIT, Arrays.asList(active(uid), key(uid, id)), id,
                    encoded, RUNNING, Long.toString(RECORD_SECONDS), Long.toString(seconds))))
                throw expired();
            return turn;
        } catch (ObjectiveException e) { throw e; }
        catch (Exception e) { throw unavailable(); }
    }

    void enter(String stage, String token, long expiry) {
        long now = System.currentTimeMillis();
        checkDeadline(expiry);
        int limit = "intent".equals(stage) ? intentLimit : generationLimit;
        try {
            if (limit < 1 || !Long.valueOf(1L).equals(redis.execute(STAGE, Collections.singletonList(stageKey(stage)),
                    Long.toString(now), Integer.toString(limit), Long.toString(expiry), token)))
                throw new ObjectiveException(429, "助教当前繁忙，请稍后重试");
        } catch (ObjectiveException e) { throw e; }
        catch (Exception e) { throw unavailable(); }
    }

    void leave(String stage, String token) {
        try { redis.opsForZSet().remove(stageKey(stage), token); }
        catch (Exception ignored) { /* The lease expires even when the Redis connection is lost. */ }
    }

    static void checkDeadline(long expiry) {
        if (System.currentTimeMillis() >= expiry) throw new ObjectiveException(504, "本轮助教请求已超时，请重新提问");
    }

    private String key(String uid, String id) { return "ai:tutor-turn:" + uid + ":" + id; }
    private String active(String uid) { return "ai:active:" + uid; }
    private String stageKey(String stage) { return "ai:tutor-capacity:" + stage; }
    private ObjectiveException expired() { return new ObjectiveException(409, "本轮代码读取已过期或已提交，请重新提问"); }
    private ObjectiveException unavailable() { return new ObjectiveException(503, "助教请求状态暂不可用，请稍后重试"); }
}
