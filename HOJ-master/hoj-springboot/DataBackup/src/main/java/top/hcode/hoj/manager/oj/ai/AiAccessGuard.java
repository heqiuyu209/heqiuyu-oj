package top.hcode.hoj.manager.oj.ai;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;
import java.sql.Timestamp;
import java.util.Collections;

@Component
public class AiAccessGuard {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private StringRedisTemplate redis;
    @Autowired(required = false) private top.hcode.hoj.manager.oj.ContestProctorManager proctorManager;
    @Autowired(required = false) private AiTraceService traceService;
    @Autowired(required = false) private AiPolicyRegistry policyRegistry;
    @Autowired(required = false) private top.hcode.hoj.manager.oj.guard.AlgoYuGuardClient algoYuGuardClient;
    protected long now() { return System.currentTimeMillis(); }
    private void deny(String uid, String ruleCode, String errorCode) {
        if (traceService != null) {
            traceService.recordGuard(uid, AiTraceContext.currentScene("CHAT"), "DENY", ruleCode, errorCode);
        }
    }
    public void requireActiveUser(String uid) {
        if (uid == null) {
            deny(null, "ACCOUNT_DISABLED", "HTTP_403");
            throw new ObjectiveException(403, "当前账号无法使用 AI 助教");
        }
        try {
            if (jdbc.queryForObject("SELECT COUNT(*) FROM user_info WHERE uuid=? AND status=0", Integer.class, uid) != 1) {
                deny(uid, "ACCOUNT_DISABLED", "HTTP_403");
                throw new ObjectiveException(403, "当前账号无法使用 AI 助教");
            }
        } catch (ObjectiveException e) {
            throw e;
        } catch (Exception e) {
            deny(uid, "ACCOUNT_CHECK_FAILED", "HTTP_403");
            throw new ObjectiveException(403, "账号状态校验异常，默认拦截");
        }
    }
    public boolean contestBlocked(String uid) {
        try {
            if (policyRegistry != null && policyRegistry.isGlobalContestMode()) return true;
            if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT contest_mode FROM ai_site_policy WHERE id=1", Boolean.class))) return true;
            Timestamp time = new Timestamp(now());
            return jdbc.queryForObject("SELECT COUNT(*) FROM contest c WHERE c.start_time<=? AND (c.end_time>? OR c.end_time IS NULL) AND ("
                    + "EXISTS (SELECT 1 FROM contest_register r WHERE r.cid=c.id AND r.uid=? AND r.status=0) OR "
                    + "EXISTS (SELECT 1 FROM ai_contest_entry e WHERE e.cid=c.id AND e.uid=?) OR "
                    + "EXISTS (SELECT 1 FROM judge j WHERE j.cid=c.id AND j.uid=? AND j.submit_time>=c.start_time) OR "
                    + "EXISTS (SELECT 1 FROM paper_run p WHERE p.contest_id=c.id AND p.uid=?))",
                    Integer.class, time, time, uid, uid, uid, uid) > 0
                    || jdbc.queryForObject("SELECT COUNT(*) FROM contest_virtual_run WHERE uid=? AND started_at<=? AND ends_at>?",
                    Integer.class, uid, time, time) > 0;
        } catch (Exception e) {
            deny(uid, "CONTEST_CHECK_FAILED", "HTTP_403");
            return true;
        }
    }
    public void recordPublicContestEntry(String uid, Long cid) {
        Timestamp time = new Timestamp(now());
        // Public contests do not require password registration. Reading an authorized statement starts participation.
        jdbc.update("INSERT INTO ai_contest_entry(uid,cid) SELECT ?,id FROM contest WHERE id=? AND auth=0 AND visible=TRUE "
                + "AND start_time<=? AND (end_time>? OR end_time IS NULL) ON DUPLICATE KEY UPDATE cid=VALUES(cid)", uid, cid, time, time);
    }
    public void requireChat(String uid) {
        requireActiveUser(uid);
        boolean contestActive = contestBlocked(uid);
        if (algoYuGuardClient != null) {
            try {
                algoYuGuardClient.checkAiChatOnce(uid, contestActive);
            } catch (ObjectiveException e) {
                if (contestActive && proctorManager != null) {
                    proctorManager.recordInternalAiAttempt(uid, "AI_CHAT");
                }
                deny(uid, contestActive ? "CONTEST_GUARD_BLOCK" : "GUARD_BLOCK", "HTTP_" + e.getStatus());
                throw e;
            }
        }
        if (contestActive) {
            if (proctorManager != null) proctorManager.recordInternalAiAttempt(uid, "AI_CHAT");
            deny(uid, "CONTEST_ACTIVE", "HTTP_403");
            throw new ObjectiveException(403, "你正在参赛，所有 AI 助教入口暂时停用，比赛结束后恢复");
        }
    }
    public void requireNonContestSilent(String uid) {
        requireActiveUser(uid);
        if (contestBlocked(uid)) {
            deny(uid, "CONTEST_ACTIVE", "HTTP_403");
            throw new ObjectiveException(403, "比赛期间主动提示已自动停用");
        }
    }
    void fenceContestMode() {
        if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT contest_mode FROM ai_site_policy WHERE id=1 FOR SHARE", Boolean.class))) {
            deny(null, "CONTEST_ACTIVE", "HTTP_403");
            throw new ObjectiveException(403,"本站当前暂停 AI 助教");
        }
    }
    @org.springframework.transaction.annotation.Transactional
    public void acquire(String uid, String requestId) {
        acquire(uid, requestId, 70_000L);
    }
    @org.springframework.transaction.annotation.Transactional
    public void acquire(String uid, String requestId, long leaseMs) {
        acquireUntil(uid, requestId, now() + leaseMs);
        providerSlot(uid, requestId, now() + leaseMs);
    }
    @org.springframework.beans.factory.annotation.Value("${hoj.ai.tutoring.concurrent:12}") private int providerLimit;
    public void providerSlot(String uid,String id,long deadline) {
        String script="redis.call('zremrangebyscore',KEYS[1],'-inf',ARGV[1]);if redis.call('zcard',KEYS[1])>=tonumber(ARGV[2]) then return 0 end;redis.call('zadd',KEYS[1],ARGV[3],ARGV[4]);redis.call('expire',KEYS[1],180);return 1";
        Long accepted=redis.execute(new DefaultRedisScript<>(script,Long.class),Collections.singletonList("ai:provider-slots"),
                Long.toString(now()),Integer.toString(providerLimit),Long.toString(deadline),uid+":"+id);
        if (!Long.valueOf(1).equals(accepted)) {
            deny(uid, "CONCURRENCY_LIMIT", "HTTP_429");
            throw new ObjectiveException(429,"模型并发已满，可改用规则表单");
        }
    }
    @org.springframework.transaction.annotation.Transactional
    public void acquireUntil(String uid, String requestId, long deadline) {
        int won = jdbc.update("INSERT IGNORE INTO ai_activity(uid,owner_token,deadline_ms) VALUES(?,?,?)", uid, requestId, deadline);
        if (won == 0) won = jdbc.update("UPDATE ai_activity SET owner_token=?,deadline_ms=? WHERE uid=? AND deadline_ms<=?", requestId, deadline, uid, now());
        if (won != 1) {
            deny(uid, "CONCURRENCY_LIMIT", "HTTP_429");
            throw new ObjectiveException(429, "请等待当前任务结束");
        }
        try {
            String script = "local n=redis.call('incr',KEYS[2]);if n==1 then redis.call('expire',KEYS[2],60) end "
                    + "if n>6 then return -1 end redis.call('psetex',KEYS[1],ARGV[2],ARGV[1]);return 1";
            Long result = redis.execute(new DefaultRedisScript<>(script, Long.class), java.util.Arrays.asList("ai:active:" + uid, "ai:minute:" + uid), requestId, Long.toString(Math.max(1,deadline-now())));
            if (result == null || result != 1L) {
                deny(uid, "RATE_LIMIT", "HTTP_429");
                throw new ObjectiveException(429, "请等待当前回复完成，每分钟最多发送 6 次");
            }
        } catch (ObjectiveException e) { throw e; }
        catch (Exception e) { throw new ObjectiveException(503, "AI 请求控制暂不可用，请稍后重试"); }
    }
    public void adjustDeadline(String uid, String token, long deadline) {
        if (jdbc.update("UPDATE ai_activity SET deadline_ms=? WHERE uid=? AND owner_token=? AND deadline_ms>?", deadline, uid, token, now()) != 1)
            throw new ObjectiveException(409, "当前任务已过期");
    }
    public void requirePlanning(String uid) {
        requireChat(uid);
        if (jdbc.queryForObject("SELECT COUNT(*) FROM user_role ur JOIN role_auth ra ON ra.role_id=ur.role_id JOIN auth a ON a.id=ra.auth_id WHERE ur.uid=? AND a.permission IN ('submit','*')", Integer.class, uid) == 0) {
            deny(uid, "PLANNING_FORBIDDEN", "HTTP_403");
            throw new ObjectiveException(403, "当前用户无法使用训练规划");
        }
    }
    public void allowRecommendationRead(String uid) {
        requireChat(uid);
        try {
            if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent("ai:recommendation-read:" + uid, "1", 5, java.util.concurrent.TimeUnit.SECONDS))) {
                deny(uid, "RATE_LIMIT", "HTTP_429");
                throw new ObjectiveException(429, "推荐条件刷新较频繁，请等待几秒后重试");
            }
        } catch (ObjectiveException e) { throw e; }
        catch (Exception e) { throw new ObjectiveException(503, "推荐请求控制暂不可用，请稍后重试"); }
    }
    public void allowKnowledgeRead(String uid) {
        requireChat(uid);
        try {
            if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent("ai:knowledge-read:" + uid, "1", 2, java.util.concurrent.TimeUnit.SECONDS))) {
                deny(uid, "RATE_LIMIT", "HTTP_429");
                throw new ObjectiveException(429, "检索较频繁，请等待两秒后重试");
            }
        } catch (ObjectiveException e) { throw e; }
        catch (Exception e) { throw new ObjectiveException(503, "知识库请求控制暂不可用，请稍后重试"); }
    }
    public void release(String uid, String requestId) {
        jdbc.update("DELETE FROM ai_activity WHERE uid=? AND owner_token=?", uid, requestId);
        try {
            redis.opsForZSet().remove("ai:provider-slots",uid+":"+requestId);
            redis.execute(new DefaultRedisScript<>("if redis.call('get',KEYS[1])==ARGV[1] then return redis.call('del',KEYS[1]) else return 0 end", Long.class), Collections.singletonList("ai:active:" + uid), requestId);
        } catch (Exception ignored) { /* The lock also expires; never log request bodies or keys. */ }
    }
}
