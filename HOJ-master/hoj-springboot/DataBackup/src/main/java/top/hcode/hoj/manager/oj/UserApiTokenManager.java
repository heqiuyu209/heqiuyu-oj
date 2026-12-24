package top.hcode.hoj.manager.oj;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.manager.oj.ai.AiAccessGuard;
import top.hcode.hoj.manager.oj.ai.AiPolicyRegistry;
import top.hcode.hoj.manager.oj.ai.AiTraceService;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.util.*;
import java.util.concurrent.TimeUnit;

@Component
public class UserApiTokenManager {
    private static final Logger LOG = LoggerFactory.getLogger(UserApiTokenManager.class);
    private static final String TOKEN_PREFIX = "hoj_pat_";
    private static final int MAX_ACTIVE_TOKENS = 10;
    private static final int MAX_NAME_LEN = 80;
    private static final int DEFAULT_EXPIRY_DAYS = 90;
    private static final int MAX_EXPIRY_DAYS = 365;
    private static final SecureRandom RANDOM = new SecureRandom();

    public static class TokenPrincipal {
        public final String uid;
        public final String username;
        public final String scope;
        public final boolean admin;

        public TokenPrincipal(String uid, String username, String scope, boolean admin) {
            this.uid = uid;
            this.username = username;
            this.scope = scope;
            this.admin = admin;
        }
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired(required = false) private AiAccessGuard aiAccessGuard;
    @Autowired(required = false) private AiTraceService traceService;
    @Autowired(required = false) private AiPolicyRegistry policyRegistry;
    @Autowired(required = false) private StringRedisTemplate redis;

    public static String sha256Hex(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b & 0xff));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("无法计算令牌摘要", e);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> createToken(String uid, boolean isAdmin, Map<String, Object> body) {
        if (uid == null || uid.trim().isEmpty()) throw new ObjectiveException(401, "请先登录");
        if (body == null) throw new ObjectiveException(400, "请求参数不能为空");
        String name = body.get("name") == null ? "" : String.valueOf(body.get("name")).trim();
        if (name.isEmpty() || name.length() > MAX_NAME_LEN) {
            throw new ObjectiveException(400, "令牌名称长度需在 1~" + MAX_NAME_LEN + " 字之间");
        }
        String scope = body.get("scope") == null ? "STUDENT" : String.valueOf(body.get("scope")).trim().toUpperCase(Locale.ROOT);
        if (!"STUDENT".equals(scope) && !"ADMIN".equals(scope)) {
            throw new ObjectiveException(400, "scope 仅支持 STUDENT 或 ADMIN");
        }
        if ("ADMIN".equals(scope) && !isAdmin) {
            throw new ObjectiveException(403, "仅管理员可创建 ADMIN 范围令牌");
        }
        Integer activeCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_api_token WHERE uid=? AND revoked_at IS NULL",
                Integer.class, uid);
        if (activeCount != null && activeCount >= MAX_ACTIVE_TOKENS) {
            throw new ObjectiveException(400, "最多同时保留 " + MAX_ACTIVE_TOKENS + " 个有效令牌，请先吊销旧令牌");
        }

        int days = DEFAULT_EXPIRY_DAYS;
        Object rawDays = body.get("expiresInDays");
        if (rawDays != null && !String.valueOf(rawDays).trim().isEmpty()) {
            try {
                days = Integer.parseInt(String.valueOf(rawDays).trim());
            } catch (NumberFormatException e) {
                throw new ObjectiveException(400, "有效期天数必须是整数");
            }
            if (days < 1 || days > MAX_EXPIRY_DAYS) {
                throw new ObjectiveException(400, "有效期需在 1~" + MAX_EXPIRY_DAYS + " 天之间");
            }
        }

        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String plaintext = TOKEN_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String prefix = plaintext.substring(0, Math.min(16, plaintext.length()));
        String hash = sha256Hex(plaintext);
        Timestamp expiresAt = new Timestamp(System.currentTimeMillis() + days * 24L * 3600L * 1000L);

        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO user_api_token(uid, name, scope, token_prefix, token_hash, expires_at) VALUES(?,?,?,?,?,?)",
                    new String[]{"id"});
            ps.setString(1, uid);
            ps.setString(2, name);
            ps.setString(3, scope);
            ps.setString(4, prefix);
            ps.setString(5, hash);
            ps.setTimestamp(6, expiresAt);
            return ps;
        }, keyHolder);
        Number id = keyHolder.getKey();
        if (id == null) throw new ObjectiveException(500, "创建令牌失败");

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("id", id.longValue());
        res.put("name", name);
        res.put("scope", scope);
        res.put("tokenPrefix", prefix);
        res.put("token", plaintext);
        res.put("expiresAt", expiresAt);
        return res;
    }

    public List<Map<String, Object>> listTokens(String uid) {
        if (uid == null || uid.trim().isEmpty()) throw new ObjectiveException(401, "请先登录");
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, name, scope, token_prefix, expires_at, last_used_at, gmt_create "
                        + "FROM user_api_token WHERE uid=? AND revoked_at IS NULL ORDER BY gmt_create DESC, id DESC",
                uid);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", ((Number) row.get("id")).longValue());
            item.put("name", row.get("name"));
            item.put("scope", row.get("scope"));
            item.put("tokenPrefix", row.get("token_prefix"));
            item.put("expiresAt", row.get("expires_at"));
            item.put("lastUsedAt", row.get("last_used_at"));
            item.put("gmtCreate", row.get("gmt_create"));
            out.add(item);
        }
        return out;
    }

    @Transactional(rollbackFor = Exception.class)
    public void revokeToken(String uid, long id) {
        if (uid == null || uid.trim().isEmpty()) throw new ObjectiveException(401, "请先登录");
        int updated = jdbc.update(
                "UPDATE user_api_token SET revoked_at=? WHERE id=? AND uid=? AND revoked_at IS NULL",
                new Timestamp(System.currentTimeMillis()), id, uid);
        if (updated != 1) throw new ObjectiveException(404, "令牌不存在或已吊销");
    }

    public TokenPrincipal authenticate(String rawHeader, boolean requireAdmin, boolean enforceContestFence) {
        String token = extractRawToken(rawHeader);
        if (token.isEmpty()) {
            if (traceService != null) traceService.recordGuard(null, "MCP", "DENY", "MCP_UNAUTHORIZED", "HTTP_401");
            throw new ObjectiveException(401, "缺少 HOJ MCP 访问令牌");
        }
        String hash = sha256Hex(token);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT t.id, t.uid, t.scope, t.expires_at, u.username "
                        + "FROM user_api_token t JOIN user_info u ON u.uuid=t.uid "
                        + "WHERE t.token_hash=? AND t.revoked_at IS NULL AND u.status=0",
                hash);
        if (rows.isEmpty()) {
            if (traceService != null) traceService.recordGuard(null, "MCP", "DENY", "MCP_UNAUTHORIZED", "HTTP_401");
            throw new ObjectiveException(401, "无效或已吊销的访问令牌");
        }
        Map<String, Object> row = rows.get(0);
        Object expObj = row.get("expires_at");
        if (expObj instanceof Timestamp) {
            if (((Timestamp) expObj).getTime() <= System.currentTimeMillis()) {
                if (traceService != null) traceService.recordGuard(String.valueOf(row.get("uid")), "MCP", "DENY", "MCP_UNAUTHORIZED", "HTTP_401");
                throw new ObjectiveException(401, "访问令牌已过期，请重新签发");
            }
        }
        String uid = String.valueOf(row.get("uid"));
        String username = row.get("username") == null ? uid : String.valueOf(row.get("username"));
        String scope = String.valueOf(row.get("scope"));
        boolean liveAdmin = hasAdminRole(uid);
        if (requireAdmin && (!"ADMIN".equals(scope) || !liveAdmin)) {
            if (traceService != null) traceService.recordGuard(uid, "MCP", "DENY", "MCP_FORBIDDEN", "HTTP_403");
            throw new ObjectiveException(403, "需要有效的管理员范围令牌");
        }
        if (enforceContestFence && aiAccessGuard != null) {
            aiAccessGuard.requireNonContestSilent(uid);
        }
        enforceRpmLimit(uid, hash);
        try {
            jdbc.update("UPDATE user_api_token SET last_used_at=? WHERE id=?",
                    new Timestamp(System.currentTimeMillis()), ((Number) row.get("id")).longValue());
        } catch (Exception ignored) {
        }
        return new TokenPrincipal(uid, username, scope, liveAdmin);
    }

    private void enforceRpmLimit(String uid, String tokenHash) {
        if (redis == null) {
            return;
        }
        int rpm = policyRegistry != null ? policyRegistry.mcpTokenRpm() : 60;
        long minute = System.currentTimeMillis() / 60_000L;
        String key = "ai:mcp:rpm:" + tokenHash + ":" + minute;
        try {
            Long count = redis.opsForValue().increment(key, 1L);
            if (count != null && count == 1L) {
                redis.expire(key, 65L, TimeUnit.SECONDS);
            }
            if (count != null && count > rpm) {
                if (traceService != null) traceService.recordGuard(uid, "MCP", "DENY", "MCP_RATE_LIMIT", "HTTP_429");
                throw new ObjectiveException(429, "MCP 令牌请求过于频繁，请稍后再试");
            }
        } catch (ObjectiveException e) {
            throw e;
        } catch (Exception e) {
            LOG.warn("MCP RPM Redis check failed ({})", e.getClass().getSimpleName());
        }
    }

    private boolean hasAdminRole(String uid) {
        try {
            Integer cnt = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM user_role ur JOIN role r ON r.id=ur.role_id "
                            + "WHERE ur.uid=? AND r.role IN ('root','admin')",
                    Integer.class, uid);
            return cnt != null && cnt > 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    public static String extractRawToken(String rawHeader) {
        if (rawHeader == null) return "";
        String trimmed = rawHeader.trim();
        if (trimmed.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return trimmed.substring(7).trim();
        }
        return trimmed;
    }
}
