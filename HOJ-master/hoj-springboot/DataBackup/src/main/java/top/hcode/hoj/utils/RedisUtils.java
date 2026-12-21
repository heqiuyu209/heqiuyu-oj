package top.hcode.hoj.utils;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;

import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * @Author: Himit_ZH
 * @Date: 2020/10/23 23:48
 * @Description:
 */

@Component
@Slf4j(topic = "hoj")
public final class RedisUtils {

    private static final RedisScript<Long> TIMED_WRITE =
            RedisScript.of(new ClassPathResource("timed-collection-write.lua"), Long.class);
    // 旧版续期可能只保存了 JSON 字符串形式的截止时间，未设置 TTL。
    private static final RedisScript<Long> ACQUIRE_SUBMIT_INTERVAL = new DefaultRedisScript<>(
            "local ttl = redis.call('PTTL', KEYS[1]) " +
            "if ttl >= 0 then return 0 end " +
            "if ttl == -1 then " +
            "  local deadline = tonumber(cjson.decode(redis.call('GET', KEYS[1]))) " +
            "  local remaining = deadline - tonumber(ARGV[1]) " +
            "  if remaining > 0 then redis.call('PEXPIRE', KEYS[1], remaining) return 0 end " +
            "end " +
            "redis.call('SET', KEYS[1], ARGV[2], 'EX', ARGV[3]) return 1", Long.class);

    private static RedisTemplate<String, Object> redisTemplate;

    @Autowired
    public void setRedisTemplate(RedisTemplate redisTemplate) {
        RedisUtils.redisTemplate = redisTemplate;
    }

    private static void logFailure(String operation, Exception failure) {
        log.error("Redis {} failed ({})", operation, failure.getClass().getSimpleName());
    }

    @SuppressWarnings("unchecked")
    private static byte[] serialize(RedisSerializer<?> serializer, Object value) {
        return ((RedisSerializer<Object>) serializer).serialize(value);
    }

    private Long writeWithExpiry(String key, long seconds, String command, Consumer<List<byte[]>> encode) {
        try {
            if (seconds > (Long.MAX_VALUE - System.currentTimeMillis()) / 1000) {
                throw new IllegalArgumentException("Redis expiry overflows milliseconds");
            }
            List<byte[]> args = new ArrayList<>();
            args.add(RedisSerializer.string().serialize(command));
            args.add(RedisSerializer.string().serialize(Long.toString(seconds)));
            encode.accept(args);
            return redisTemplate.execute(TIMED_WRITE, RedisSerializer.byteArray(), null,
                    Collections.singletonList(key), args.toArray());
        } catch (Exception e) {
            logFailure(command, e);
            return null;
        }
    }

    public boolean getLock(String lockName, int expireTime, String requestId) {
        try {
            expireTime = expireTime <= 0 ? 3600 : expireTime;

            Boolean result = redisTemplate.opsForValue().setIfAbsent(lockName, requestId, expireTime, TimeUnit.SECONDS);
            return Boolean.TRUE.equals(result);
        } catch (Exception e) {
            logFailure("getLock", e);
            return false;
        }
    }

    public boolean releaseLock(String lockName, String requestId) {
        return compareAndDelete(lockName, requestId);
    }

    public boolean compareAndDelete(String key, String expectedValue) {
        try {
            String script = "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end";

            Long result = redisTemplate.execute(
                    new DefaultRedisScript<>(script, Long.class),
                    Collections.singletonList(key),
                    expectedValue
            );

            return result != null && result > 0;
        } catch (Exception e) {
            logFailure("compareAndDelete", e);
            return false;
        }
    }

    /**
     * 指定缓存失效时间
     *
     * @param key  键
     * @param time 时间(秒)
     */
    public boolean expire(String key, long time) {
        try {
            return time <= 0 || Boolean.TRUE.equals(redisTemplate.expire(key, time, TimeUnit.SECONDS));
        } catch (Exception e) {
            logFailure("expire", e);
            return false;
        }
    }

    /**
     * 根据key 获取过期时间
     *
     * @param key 键 不能为null
     * @return 剩余秒数，-1 表示永久有效，-2 表示键不存在
     */
    public Long getExpire(String key) {
        return redisTemplate.getExpire(key, TimeUnit.SECONDS);
    }

    /**
     * 判断key是否存在
     *
     * @param key 键
     * @return true 存在 false不存在
     */
    public boolean hasKey(String key) {
        try {
            return redisTemplate.hasKey(key);
        } catch (Exception e) {
            logFailure("hasKey", e);
            return false;
        }
    }


    /**
     * 删除缓存
     *
     * @param key 可以传一个值 或多个
     */
    @SuppressWarnings("unchecked")
    public void del(String... key) {
        if (key != null && key.length > 0) {
            if (key.length == 1) {
                redisTemplate.delete(key[0]);
            } else {
                redisTemplate.delete(CollectionUtils.arrayToList(key));
            }
        }
    }

    /**
     * 删除缓存
     *
     * @param keys 需要删除的key列表
     */
    @SuppressWarnings("unchecked")
    public void del(Collection<String> keys) {
        if (keys != null && keys.size() > 0) {
            redisTemplate.delete(keys);
        }
    }


    // ============================String=============================

    /**
     * 普通缓存获取
     *
     * @param key 键
     * @return 值
     */
    public Object get(String key) {
        return key == null ? null : redisTemplate.opsForValue().get(key);
    }

    /**
     * 普通缓存放入
     *
     * @param key   键
     * @param value 值
     * @return true成功 false失败
     */

    public boolean set(String key, Object value) {
        try {
            redisTemplate.opsForValue().set(key, value);
            return true;
        } catch (Exception e) {
            logFailure("set", e);
            return false;
        }
    }


    /**
     * 普通缓存放入并设置时间
     *
     * @param key   键
     * @param value 值
     * @param time  时间(秒) time要大于0 如果time小于等于0 将设置无限期
     * @return true成功 false 失败
     */

    public boolean set(String key, Object value, long time) {
        if (time <= 0) {
            return set(key, value);
        }
        try {
            redisTemplate.opsForValue().set(key, value, time, TimeUnit.SECONDS);
            return true;
        } catch (Exception e) {
            logFailure("set", e);
            return false;
        }
    }


    /**
     * 递增
     *
     * @param key   键
     * @param delta 要增加几(大于0)
     */
    public long incr(String key, long delta) {
        if (delta < 0) {
            throw new RuntimeException("递增因子必须大于0");
        }
        return redisTemplate.opsForValue().increment(key, delta);
    }


    /**
     * 递减
     *
     * @param key   键
     * @param delta 要减少几(小于0)
     */
    public long decr(String key, long delta) {
        if (delta < 0) {
            throw new RuntimeException("递减因子必须大于0");
        }
        return redisTemplate.opsForValue().increment(key, -delta);
    }


    // ================================Map=================================

    /**
     * HashGet
     *
     * @param key  键 不能为null
     * @param item 项 不能为null
     */
    public Object hget(String key, String item) {
        return redisTemplate.opsForHash().get(key, item);
    }

    /**
     * 获取hashKey对应的所有键值
     *
     * @param key 键
     * @return 对应的多个键值
     */
    public Map<Object, Object> hmget(String key) {
        return redisTemplate.opsForHash().entries(key);
    }

    /**
     * HashSet
     *
     * @param key 键
     * @param map 对应多个键值
     */
    public boolean hmset(String key, Map<String, Object> map) {
        try {
            redisTemplate.opsForHash().putAll(key, map);
            return true;
        } catch (Exception e) {
            logFailure("hmset", e);
            return false;
        }
    }


    /**
     * HashSet 并设置时间
     *
     * @param key  键
     * @param map  对应多个键值
     * @param time 时间(秒)
     * @return true成功 false失败
     */
    public boolean hmset(String key, Map<String, Object> map, long time) {
        if (time <= 0) {
            return hmset(key, map);
        }
        return writeWithExpiry(key, time, "HSET", args -> map.forEach((field, value) -> {
            args.add(serialize(redisTemplate.getHashKeySerializer(), field));
            args.add(serialize(redisTemplate.getHashValueSerializer(), value));
        })) != null;
    }


    /**
     * 向一张hash表中放入数据,如果不存在将创建
     *
     * @param key   键
     * @param item  项
     * @param value 值
     * @return true 成功 false失败
     */
    public boolean hset(String key, String item, Object value) {
        try {
            redisTemplate.opsForHash().put(key, item, value);
            return true;
        } catch (Exception e) {
            logFailure("hset", e);
            return false;
        }
    }

    /**
     * 向一张hash表中放入数据,如果不存在将创建
     *
     * @param key   键
     * @param item  项
     * @param value 值
     * @param time  时间(秒)，正数会替换原有的过期时间
     * @return true 成功 false失败
     */
    public boolean hset(String key, String item, Object value, long time) {
        return time <= 0 ? hset(key, item, value) : hmset(key, Collections.singletonMap(item, value), time);
    }


    /**
     * 删除hash表中的值
     *
     * @param key  键 不能为null
     * @param item 项 可以使多个 不能为null
     */
    public void hdel(String key, Object... item) {
        redisTemplate.opsForHash().delete(key, item);
    }


    /**
     * 判断hash表中是否有该项的值
     *
     * @param key  键 不能为null
     * @param item 项 不能为null
     * @return true 存在 false不存在
     */
    public boolean hHasKey(String key, String item) {
        return redisTemplate.opsForHash().hasKey(key, item);
    }


    /**
     * hash递增 如果不存在,就会创建一个 并把新增后的值返回
     *
     * @param key  键
     * @param item 项
     * @param by   要增加几(大于0)
     */
    public double hincr(String key, String item, double by) {
        return redisTemplate.opsForHash().increment(key, item, by);
    }


    /**
     * hash递减
     *
     * @param key  键
     * @param item 项
     * @param by   要减少记(小于0)
     */
    public double hdecr(String key, String item, double by) {
        return redisTemplate.opsForHash().increment(key, item, -by);
    }


    // ============================set=============================

    /**
     * 根据key获取Set中的所有值
     *
     * @param key 键
     */
    public Set<Object> sGet(String key) {
        try {
            return redisTemplate.opsForSet().members(key);
        } catch (Exception e) {
            logFailure("sGet", e);
            return null;
        }
    }


    /**
     * 根据value从一个set中查询,是否存在
     *
     * @param key   键
     * @param value 值
     * @return true 存在 false不存在
     */
    public boolean sHasKey(String key, Object value) {
        try {
            return redisTemplate.opsForSet().isMember(key, value);
        } catch (Exception e) {
            logFailure("sHasKey", e);
            return false;
        }
    }


    /**
     * 将数据放入set缓存
     *
     * @param key    键
     * @param values 值 可以是多个
     * @return 成功个数
     */
    public long sSet(String key, Object... values) {
        try {
            return redisTemplate.opsForSet().add(key, values);
        } catch (Exception e) {
            logFailure("sSet", e);
            return 0;
        }
    }


    /**
     * 将set数据放入缓存
     *
     * @param key    键
     * @param time   时间(秒)
     * @param values 值 可以是多个
     * @return 新增成员数，重复写入仍刷新正数有效期
     */
    public long sSetAndTime(String key, long time, Object... values) {
        if (time <= 0) {
            return sSet(key, values);
        }
        Long count = writeWithExpiry(key, time, "SADD", args -> {
            for (Object value : values) {
                args.add(serialize(redisTemplate.getValueSerializer(), value));
            }
        });
        return count == null ? 0 : count;
    }


    /**
     * 获取set缓存的长度
     *
     * @param key 键
     */
    public long sGetSetSize(String key) {
        try {
            return redisTemplate.opsForSet().size(key);
        } catch (Exception e) {
            logFailure("sGetSetSize", e);
            return 0;
        }
    }


    /**
     * 移除值为value的
     *
     * @param key    键
     * @param values 值 可以是多个
     * @return 移除的个数
     */

    public long setRemove(String key, Object... values) {
        try {
            return redisTemplate.opsForSet().remove(key, values);
        } catch (Exception e) {
            logFailure("setRemove", e);
            return 0;
        }
    }

    // ===============================list=================================

    /**
     * 获取list缓存的内容
     *
     * @param key   键
     * @param start 开始
     * @param end   结束 0 到 -1代表所有值
     */
    public List<Object> lGet(String key, long start, long end) {
        try {
            return redisTemplate.opsForList().range(key, start, end);
        } catch (Exception e) {
            logFailure("lGet", e);
            return null;
        }
    }


    /**
     * 获取list缓存的长度
     *
     * @param key 键
     */
    public long lGetListSize(String key) {
        try {
            return redisTemplate.opsForList().size(key);
        } catch (Exception e) {
            logFailure("lGetListSize", e);
            return 0;
        }
    }


    /**
     * 通过索引 获取list中的值
     *
     * @param key   键
     * @param index 索引 index>=0时， 0 表头，1 第二个元素，依次类推；index<0时，-1，表尾，-2倒数第二个元素，依次类推
     */
    public Object lGetIndex(String key, long index) {
        try {
            return redisTemplate.opsForList().index(key, index);
        } catch (Exception e) {
            logFailure("lGetIndex", e);
            return null;
        }
    }


    /**
     * 将list右边放入缓存
     *
     * @param key   键
     * @param value 值
     */
    public boolean lrPush(String key, Object value) {
        try {
            redisTemplate.opsForList().rightPush(key, value);
            return true;
        } catch (Exception e) {
            logFailure("lrPush", e);
            return false;
        }
    }

    /**
     * 将list左边放入缓存
     *
     * @param key   键
     * @param value 值
     */
    public boolean llPush(String key, Object value) {
        try {
            redisTemplate.opsForList().leftPush(key, value);
            return true;
        } catch (Exception e) {
            logFailure("llPush", e);
            return false;
        }
    }

    /**
     * 将list右边放入缓存
     *
     * @param key   键
     * @param value 值
     * @param time  时间(秒)
     */
    public boolean lrPush(String key, Object value, long time) {
        return time <= 0 ? lrPush(key, value) : llPush(key, Collections.singletonList(value), time);
    }


    /**
     * 将list放入缓存
     *
     * @param key   键
     * @param value 值
     * @return
     */
    public boolean lrPush(String key, List<Object> value) {
        try {
            redisTemplate.opsForList().rightPushAll(key, value);
            return true;
        } catch (Exception e) {
            logFailure("lrPush", e);
            return false;
        }

    }


    public boolean llPushList(String key, List<Object> value) {
        try {
            redisTemplate.opsForList().leftPushAll(key, value);
            return true;
        } catch (Exception e) {
            logFailure("llPushList", e);
            return false;
        }

    }


    public Object lrPop(String key) {
        try {
            return redisTemplate.opsForList().rightPop(key, 10, TimeUnit.SECONDS);
        } catch (Exception e) {
            logFailure("lrPop", e);
            return null;
        }
    }

    /**
     * 将list放入缓存
     *
     * @param key   键
     * @param value 值
     * @param time  时间(秒)
     * @return 右侧批量追加及过期设置均成功时返回 true
     */
    public boolean llPush(String key, List<Object> value, long time) {
        if (time <= 0) {
            return lrPush(key, value);
        }
        return writeWithExpiry(key, time, "RPUSH", args ->
                value.forEach(item -> args.add(serialize(redisTemplate.getValueSerializer(), item)))) != null;
    }

    /**
     * 根据索引修改list中的某条数据
     *
     * @param key   键
     * @param index 索引
     * @param value 值
     * @return
     */

    public boolean lUpdateIndex(String key, long index, Object value) {
        try {
            redisTemplate.opsForList().set(key, index, value);
            return true;
        } catch (Exception e) {
            logFailure("lUpdateIndex", e);
            return false;
        }
    }

    /**
     * 移除N个值为value
     *
     * @param key   键
     * @param count 移除多少个
     * @param value 值
     * @return 移除的个数
     */

    public long lRemove(String key, long count, Object value) {
        try {
            return redisTemplate.opsForList().remove(key, count, value);
        } catch (Exception e) {
            logFailure("lRemove", e);
            return 0;
        }

    }


    /**
     * 给特定频道发布消息
     *
     * @param channel 管道主题
     * @param message 消息
     * @return
     */
    public void sendMessage(String channel, Object message) throws Exception {
        redisTemplate.convertAndSend(channel, message);
    }

    /**
     * 获取指定的key集合
     *
     * @param key
     * @return
     */
    public Set<String> keys(String key) {
        return redisTemplate.keys(key + "*");
    }

    public boolean isWithinRateLimit(String key, long limitPeriod) {
        long now = System.currentTimeMillis();
        long deadline = Math.addExact(now, Math.multiplyExact(limitPeriod, 1000L));
        return Long.valueOf(1).equals(redisTemplate.execute(ACQUIRE_SUBMIT_INTERVAL,
                Collections.singletonList(key), now, Long.toString(deadline), limitPeriod));
    }
}
