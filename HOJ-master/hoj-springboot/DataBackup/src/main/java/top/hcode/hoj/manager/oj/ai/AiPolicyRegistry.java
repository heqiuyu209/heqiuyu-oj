package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import top.hcode.hoj.common.exception.ObjectiveException;

import java.sql.Timestamp;
import java.util.*;
import java.util.concurrent.TimeUnit;

@Component
public class AiPolicyRegistry {
    private static final Logger LOG = LoggerFactory.getLogger(AiPolicyRegistry.class);
    static final String REDIS_CACHE_KEY = "hoj:ai:policy:rules:v1";
    private static final long REDIS_TTL_SECONDS = 60L;
    private static final long LOCAL_TTL_MS = 5_000L;

    public static final String RULE_SITE_CONTEST_MODE = "site.contest_mode";
    public static final String RULE_QUOTA_SHARED_DAILY_LIMIT = "quota.shared_daily_limit";
    public static final String RULE_QUOTA_CBM_USER_DAILY_LIMIT = "quota.cbm_user_daily_limit";
    public static final String RULE_RATE_MCP_TOKEN_RPM = "rate.mcp_token_rpm";
    public static final String RULE_CBM_MIN_FAIL_STREAK_BOUNDS = "cbm.min_fail_streak_bounds";
    public static final String RULE_CBM_COOLDOWN_SECONDS = "cbm.cooldown_seconds";
    public static final String RULE_DEGRADE_FALLBACK_L0 = "degrade.fallback_to_l0_on_quota_or_timeout";

    private static final Map<String, Map<String, Object>> DEFAULTS = createDefaults();
    private static final Map<String, String> DESCRIPTIONS = createDescriptions();
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired private JdbcTemplate jdbc;
    @Autowired(required = false) private PlatformTransactionManager transactions;
    @Autowired(required = false) private StringRedisTemplate redis;

    private volatile Map<String, RuleState> localSnapshot;
    private volatile long localExpiresAtMs;

    static final class RuleState {
        final String ruleKey;
        final Map<String, Object> value;
        final String valueJson;
        final boolean enabled;
        final String description;
        final String updatedBy;
        final Object gmtModified;

        RuleState(String ruleKey, Map<String, Object> value, String valueJson, boolean enabled,
                  String description, String updatedBy, Object gmtModified) {
            this.ruleKey = ruleKey;
            this.value = Collections.unmodifiableMap(new LinkedHashMap<>(value));
            this.valueJson = valueJson;
            this.enabled = enabled;
            this.description = description;
            this.updatedBy = updatedBy;
            this.gmtModified = gmtModified;
        }
    }

    private static Map<String, Map<String, Object>> createDefaults() {
        Map<String, Map<String, Object>> map = new LinkedHashMap<>();
        map.put(RULE_SITE_CONTEST_MODE, Collections.singletonMap("enabled", Boolean.FALSE));
        map.put(RULE_QUOTA_SHARED_DAILY_LIMIT, Collections.singletonMap("limit", 20));
        map.put(RULE_QUOTA_CBM_USER_DAILY_LIMIT, Collections.singletonMap("limit", 8));
        map.put(RULE_RATE_MCP_TOKEN_RPM, Collections.singletonMap("rpm", 60));

        Map<String, Object> streak = new LinkedHashMap<>();
        streak.put("min", 2);
        streak.put("max", 5);
        streak.put("default", 3);
        map.put(RULE_CBM_MIN_FAIL_STREAK_BOUNDS, Collections.unmodifiableMap(streak));

        Map<String, Object> cooldown = new LinkedHashMap<>();
        cooldown.put("default", 900L);
        cooldown.put("min", 600L);
        cooldown.put("max", 1800L);
        map.put(RULE_CBM_COOLDOWN_SECONDS, Collections.unmodifiableMap(cooldown));

        map.put(RULE_DEGRADE_FALLBACK_L0, Collections.singletonMap("enabled", Boolean.TRUE));
        return Collections.unmodifiableMap(map);
    }

    private static Map<String, String> createDescriptions() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put(RULE_SITE_CONTEST_MODE, "Global site-wide contest AI circuit breaker");
        map.put(RULE_QUOTA_SHARED_DAILY_LIMIT, "Shared model pool daily request limit per user (0 means unlimited)");
        map.put(RULE_QUOTA_CBM_USER_DAILY_LIMIT, "CBM L2 automatic verification daily limit per user");
        map.put(RULE_RATE_MCP_TOKEN_RPM, "MCP API token requests per minute limit");
        map.put(RULE_CBM_MIN_FAIL_STREAK_BOUNDS, "CBM cloud minimum fail streak bounds and default");
        map.put(RULE_CBM_COOLDOWN_SECONDS, "CBM cloud cooldown seconds bounds and default");
        map.put(RULE_DEGRADE_FALLBACK_L0, "Fallback to deterministic L0 hints when shared quota is exhausted or upstream times out");
        return Collections.unmodifiableMap(map);
    }

    protected long nowMs() {
        return System.currentTimeMillis();
    }

    public boolean isGlobalContestMode() {
        RuleState state = currentRule(RULE_SITE_CONTEST_MODE);
        return state != null && state.enabled && asBool(state.value.get("enabled"), false);
    }

    public int sharedDailyLimit(int fallback) {
        RuleState state = currentRule(RULE_QUOTA_SHARED_DAILY_LIMIT);
        if (state == null || !state.enabled) {
            return fallback;
        }
        return asInt(state.value.get("limit"), fallback);
    }

    public int cbmUserDailyLimit() {
        RuleState state = currentRule(RULE_QUOTA_CBM_USER_DAILY_LIMIT);
        if (state == null || !state.enabled) {
            return AiCbmCloudManager.DAILY_L2_LIMIT;
        }
        return asInt(state.value.get("limit"), AiCbmCloudManager.DAILY_L2_LIMIT);
    }

    public int mcpTokenRpm() {
        RuleState state = currentRule(RULE_RATE_MCP_TOKEN_RPM);
        if (state == null || !state.enabled) {
            return 60;
        }
        return Math.max(1, asInt(state.value.get("rpm"), 60));
    }

    static final class IntBounds {
        final int min;
        final int max;
        final int defaultValue;

        IntBounds(int min, int max, int defaultValue) {
            this.min = min;
            this.max = max;
            this.defaultValue = defaultValue;
        }
    }

    static final class LongBounds {
        final long min;
        final long max;
        final long defaultValue;

        LongBounds(long min, long max, long defaultValue) {
            this.min = min;
            this.max = max;
            this.defaultValue = defaultValue;
        }
    }

    public IntBounds cbmMinFailStreakBounds() {
        RuleState state = currentRule(RULE_CBM_MIN_FAIL_STREAK_BOUNDS);
        if (state == null || !state.enabled) {
            return new IntBounds(2, 5, AiCbmPolicyService.DEFAULT_MIN_FAIL_STREAK);
        }
        int min = asInt(state.value.get("min"), 2);
        int max = asInt(state.value.get("max"), 5);
        if (max < min) max = min;
        int def = asInt(state.value.get("default"), AiCbmPolicyService.DEFAULT_MIN_FAIL_STREAK);
        def = Math.max(min, Math.min(max, def));
        return new IntBounds(min, max, def);
    }

    public LongBounds cbmCooldownSecondsBounds() {
        RuleState state = currentRule(RULE_CBM_COOLDOWN_SECONDS);
        if (state == null || !state.enabled) {
            return new LongBounds(600L, 1800L, AiCbmPolicyService.DEFAULT_COOLDOWN_SECONDS);
        }
        long min = asLong(state.value.get("min"), 600L);
        long max = asLong(state.value.get("max"), 1800L);
        if (max < min) max = min;
        long def = asLong(state.value.get("default"), AiCbmPolicyService.DEFAULT_COOLDOWN_SECONDS);
        def = Math.max(min, Math.min(max, def));
        return new LongBounds(min, max, def);
    }

    public boolean isFallbackToL0Enabled() {
        RuleState state = currentRule(RULE_DEGRADE_FALLBACK_L0);
        return state != null && state.enabled && asBool(state.value.get("enabled"), true);
    }

    public List<Map<String, Object>> listRules() {
        Map<String, RuleState> snapshot = loadFreshFromDatabase();
        List<Map<String, Object>> out = new ArrayList<>();
        for (String key : DEFAULTS.keySet()) {
            RuleState state = snapshot.get(key);
            out.add(toPublicMap(state));
        }
        return out;
    }

    public Map<String, Object> updateRule(String operatorUid, String ruleKey, Map<String, Object> rawValue,
                                          Boolean enabledFlag, String reason) {
        if (operatorUid == null || operatorUid.trim().isEmpty()) {
            throw new ObjectiveException(401, "请先登录");
        }
        if (ruleKey == null || !DEFAULTS.containsKey(ruleKey)) {
            throw new ObjectiveException(400, "不支持的策略键：" + (ruleKey == null ? "" : ruleKey));
        }
        String trimmedReason = reason == null ? "" : reason.trim();
        if (trimmedReason.length() > 255) {
            throw new ObjectiveException(400, "变更原因不能超过 255 字符");
        }
        Map<String, Object> normalized = normalizeAndValidate(ruleKey, rawValue);
        String newValueJson = toJson(normalized);
        boolean enabled = enabledFlag == null ? true : enabledFlag;
        String desc = DESCRIPTIONS.get(ruleKey);
        String op = operatorUid.trim();
        if (op.length() > 64) op = op.substring(0, 64);
        final String finalOp = op;

        Runnable txAction = () -> {
            List<Map<String, Object>> existing = jdbc.queryForList(
                    "SELECT rule_value_json, enabled FROM ai_policy_rule WHERE rule_key=?", ruleKey);
            String oldValueJson = existing.isEmpty() ? null : str(existing.get(0).get("rule_value_json"));
            jdbc.update(
                    "INSERT INTO ai_policy_rule(rule_key, rule_value_json, enabled, description, updated_by) "
                            + "VALUES(?,?,?,?,?) "
                            + "ON DUPLICATE KEY UPDATE rule_value_json=VALUES(rule_value_json), "
                            + "enabled=VALUES(enabled), updated_by=VALUES(updated_by)",
                    ruleKey, newValueJson, enabled ? 1 : 0, desc, finalOp
            );
            if (RULE_SITE_CONTEST_MODE.equals(ruleKey)) {
                boolean effectiveContestMode = enabled && asBool(normalized.get("enabled"), false);
                syncLegacySiteContestMode(effectiveContestMode);
            }
            jdbc.update(
                    "INSERT INTO ai_policy_audit_log(operator_uid, rule_key, old_value_json, new_value_json, reason) "
                            + "VALUES(?,?,?,?,?)",
                    finalOp, ruleKey, oldValueJson, newValueJson, trimmedReason.isEmpty() ? null : trimmedReason
            );
        };

        if (transactions != null) {
            new TransactionTemplate(transactions).execute(status -> {
                txAction.run();
                return null;
            });
        } else {
            txAction.run();
        }
        invalidateCache();

        Map<String, Object> updated = toPublicMap(loadFreshFromDatabase().get(ruleKey));
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("rule", updated);
        response.put("rules", listRules());
        return response;
    }

    public Map<String, Object> listAuditLogs(int days) {
        int clampedDays = Math.max(1, Math.min(90, days <= 0 ? 30 : days));
        Timestamp cutoff = new Timestamp(nowMs() - clampedDays * 86_400_000L);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, operator_uid, rule_key, old_value_json, new_value_json, reason, gmt_create "
                        + "FROM ai_policy_audit_log WHERE gmt_create >= ? ORDER BY gmt_create DESC, id DESC LIMIT 200",
                cutoff
        );
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", ((Number) row.get("id")).longValue());
            item.put("operatorUid", row.get("operator_uid"));
            item.put("ruleKey", row.get("rule_key"));
            item.put("oldValueJson", row.get("old_value_json"));
            item.put("newValueJson", row.get("new_value_json"));
            item.put("reason", row.get("reason"));
            item.put("gmtCreate", row.get("gmt_create"));
            items.add(item);
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("days", clampedDays);
        res.put("items", items);
        return res;
    }

    public void invalidateCache() {
        this.localSnapshot = null;
        this.localExpiresAtMs = 0L;
        if (redis != null) {
            try {
                redis.delete(REDIS_CACHE_KEY);
            } catch (Exception e) {
                LOG.warn("Failed to delete policy rules Redis cache ({})", e.getClass().getSimpleName());
            }
        }
    }

    private RuleState currentRule(String key) {
        Map<String, RuleState> snapshot = getSnapshot();
        RuleState found = snapshot.get(key);
        if (found != null) {
            return found;
        }
        Map<String, Object> def = DEFAULTS.get(key);
        return new RuleState(key, def, toJson(def), true, DESCRIPTIONS.get(key), null, null);
    }

    private Map<String, RuleState> getSnapshot() {
        long now = nowMs();
        Map<String, RuleState> cachedLocal = this.localSnapshot;
        if (cachedLocal != null && now < this.localExpiresAtMs) {
            return cachedLocal;
        }
        if (redis != null) {
            try {
                String raw = redis.opsForValue().get(REDIS_CACHE_KEY);
                if (raw != null && !raw.trim().isEmpty()) {
                    Map<String, RuleState> decoded = decodeCacheJson(raw);
                    this.localSnapshot = decoded;
                    this.localExpiresAtMs = now + LOCAL_TTL_MS;
                    return decoded;
                }
            } catch (Exception e) {
                LOG.warn("Failed to read policy rules Redis cache ({})", e.getClass().getSimpleName());
            }
        }
        Map<String, RuleState> fresh = loadFreshFromDatabase();
        this.localSnapshot = fresh;
        this.localExpiresAtMs = now + LOCAL_TTL_MS;
        if (redis != null) {
            try {
                redis.opsForValue().set(REDIS_CACHE_KEY, encodeCacheJson(fresh), REDIS_TTL_SECONDS, TimeUnit.SECONDS);
            } catch (Exception e) {
                LOG.warn("Failed to write policy rules Redis cache ({})", e.getClass().getSimpleName());
            }
        }
        return fresh;
    }

    private Map<String, RuleState> loadFreshFromDatabase() {
        Map<String, RuleState> merged = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, Object>> def : DEFAULTS.entrySet()) {
            merged.put(def.getKey(), new RuleState(
                    def.getKey(), def.getValue(), toJson(def.getValue()), true,
                    DESCRIPTIONS.get(def.getKey()), null, null));
        }
        if (jdbc == null) {
            return merged;
        }
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT rule_key, rule_value_json, enabled, description, updated_by, gmt_modified FROM ai_policy_rule");
            for (Map<String, Object> row : rows) {
                String key = str(row.get("rule_key"));
                if (!DEFAULTS.containsKey(key)) continue;
                String valueJson = str(row.get("rule_value_json"));
                Map<String, Object> parsed;
                try {
                    parsed = JSON.readValue(valueJson, new TypeReference<Map<String, Object>>() {});
                } catch (Exception e) {
                    parsed = DEFAULTS.get(key);
                    valueJson = toJson(parsed);
                }
                boolean enabled = asBool(row.get("enabled"), true);
                String desc = row.get("description") == null ? DESCRIPTIONS.get(key) : str(row.get("description"));
                String updatedBy = row.get("updated_by") == null ? null : str(row.get("updated_by"));
                merged.put(key, new RuleState(key, parsed, valueJson, enabled, desc, updatedBy, row.get("gmt_modified")));
            }
        } catch (Exception e) {
            LOG.warn("Falling back to default AI policy rules ({})", e.getClass().getSimpleName());
        }
        return merged;
    }

    private void syncLegacySiteContestMode(boolean enabled) {
        try {
            jdbc.update("UPDATE ai_site_policy SET contest_mode=? WHERE id=1", enabled ? 1 : 0);
        } catch (Exception e) {
            LOG.warn("Failed to sync legacy ai_site_policy.contest_mode ({})", e.getClass().getSimpleName());
        }
    }

    private Map<String, Object> normalizeAndValidate(String ruleKey, Map<String, Object> raw) {
        if (raw == null || raw.isEmpty()) {
            throw new ObjectiveException(400, "策略值不能为空");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        if (RULE_SITE_CONTEST_MODE.equals(ruleKey) || RULE_DEGRADE_FALLBACK_L0.equals(ruleKey)) {
            if (!raw.containsKey("enabled") || !(raw.get("enabled") instanceof Boolean)) {
                throw new ObjectiveException(400, "enabled 必须为布尔值");
            }
            out.put("enabled", raw.get("enabled"));
            return out;
        }
        if (RULE_QUOTA_SHARED_DAILY_LIMIT.equals(ruleKey)) {
            int limit = requireInt(raw, "limit", 0, 10000);
            out.put("limit", limit);
            return out;
        }
        if (RULE_QUOTA_CBM_USER_DAILY_LIMIT.equals(ruleKey)) {
            int limit = requireInt(raw, "limit", 0, 200);
            out.put("limit", limit);
            return out;
        }
        if (RULE_RATE_MCP_TOKEN_RPM.equals(ruleKey)) {
            int rpm = requireInt(raw, "rpm", 1, 10000);
            out.put("rpm", rpm);
            return out;
        }
        if (RULE_CBM_MIN_FAIL_STREAK_BOUNDS.equals(ruleKey)) {
            int min = requireInt(raw, "min", 1, 10);
            int max = requireInt(raw, "max", min, 20);
            int def = requireInt(raw, "default", min, max);
            out.put("min", min);
            out.put("max", max);
            out.put("default", def);
            return out;
        }
        if (RULE_CBM_COOLDOWN_SECONDS.equals(ruleKey)) {
            long min = requireLong(raw, "min", 60L, 86400L);
            long max = requireLong(raw, "max", min, 86400L);
            long def = requireLong(raw, "default", min, max);
            out.put("default", def);
            out.put("min", min);
            out.put("max", max);
            return out;
        }
        throw new ObjectiveException(400, "未知策略键：" + ruleKey);
    }

    private static int requireInt(Map<String, Object> raw, String field, int min, int max) {
        Object val = raw.get(field);
        if (!(val instanceof Number) || (val instanceof Double) || (val instanceof Float)) {
            throw new ObjectiveException(400, field + " 必须为整数");
        }
        long n = ((Number) val).longValue();
        if (n < min || n > max) {
            throw new ObjectiveException(400, field + " 范围必须为 " + min + "~" + max);
        }
        return (int) n;
    }

    private static long requireLong(Map<String, Object> raw, String field, long min, long max) {
        Object val = raw.get(field);
        if (!(val instanceof Number) || (val instanceof Double) || (val instanceof Float)) {
            throw new ObjectiveException(400, field + " 必须为整数");
        }
        long n = ((Number) val).longValue();
        if (n < min || n > max) {
            throw new ObjectiveException(400, field + " 范围必须为 " + min + "~" + max);
        }
        return n;
    }

    private static Map<String, Object> toPublicMap(RuleState state) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("ruleKey", state.ruleKey);
        map.put("value", state.value);
        map.put("valueJson", state.valueJson);
        map.put("enabled", state.enabled);
        map.put("description", state.description);
        map.put("updatedBy", state.updatedBy);
        map.put("gmtModified", state.gmtModified);
        return map;
    }

    private String encodeCacheJson(Map<String, RuleState> snapshot) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (RuleState state : snapshot.values()) {
            list.add(toPublicMap(state));
        }
        return toJson(list);
    }

    private Map<String, RuleState> decodeCacheJson(String raw) throws Exception {
        JsonNode root = JSON.readTree(raw);
        if (!root.isArray()) return Collections.emptyMap();
        Map<String, RuleState> map = new LinkedHashMap<>();
        for (JsonNode item : root) {
            String key = item.hasNonNull("ruleKey") ? item.get("ruleKey").asText() : "";
            if (!DEFAULTS.containsKey(key)) continue;
            JsonNode valueNode = item.get("value");
            Map<String, Object> value = valueNode != null && valueNode.isObject()
                    ? JSON.convertValue(valueNode, new TypeReference<Map<String, Object>>() {})
                    : DEFAULTS.get(key);
            boolean enabled = item.has("enabled") ? item.get("enabled").asBoolean(true) : true;
            String description = !item.hasNonNull("description") ? DESCRIPTIONS.get(key) : item.get("description").asText();
            String updatedBy = !item.hasNonNull("updatedBy") ? null : item.get("updatedBy").asText();
            Object gmtModified = item.hasNonNull("gmtModified") ? JSON.convertValue(item.get("gmtModified"), Object.class) : null;
            map.put(key, new RuleState(key, value, toJson(value), enabled, description, updatedBy, gmtModified));
        }
        return map;
    }

    private static String toJson(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("序列化策略配置失败", e);
        }
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static boolean asBool(Object value, boolean fallback) {
        if (value == null) return fallback;
        if (value instanceof Boolean) return (Boolean) value;
        if (value instanceof Number) return ((Number) value).intValue() != 0;
        return "true".equalsIgnoreCase(String.valueOf(value)) || "1".equals(String.valueOf(value));
    }

    private static int asInt(Object value, int fallback) {
        if (value instanceof Number) return ((Number) value).intValue();
        try {
            return value == null ? fallback : Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static long asLong(Object value, long fallback) {
        if (value instanceof Number) return ((Number) value).longValue();
        try {
            return value == null ? fallback : Long.parseLong(String.valueOf(value).trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }
}
