package top.hcode.hoj.manager.oj.ai;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import top.hcode.hoj.common.exception.ObjectiveException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

@Component
public class AiSharedModelService {
    public static final String SHARED_OWNER = "_shared";
    private static final ZoneId QUOTA_ZONE = ZoneId.of("Asia/Shanghai");

    @Autowired private JdbcTemplate jdbc;
    @Autowired private AiSecretStore secrets;
    @Autowired private AiEndpointPolicy endpoints;
    @Autowired private AiProviderClient provider;
    @Autowired(required = false) private PlatformTransactionManager transactions;
    @Autowired(required = false) private AiPolicyRegistry policyRegistry;

    public static class AdminConfigRequest {
        public Boolean enabled;
        public String baseUrl;
        public String model;
        public String apiKey;
        public Integer dailyLimit;
    }

    public static final class ResolvedModel {
        public final String source;
        public final String secretOwner;
        public final String baseUrl;
        public final String model;
        public final String keyCiphertext;
        public final String fingerprint;
        public final int dailyLimit;

        public ResolvedModel(String source, String secretOwner, String baseUrl, String model,
                             String keyCiphertext, String fingerprint, int dailyLimit) {
            this.source = source;
            this.secretOwner = secretOwner;
            this.baseUrl = baseUrl;
            this.model = model;
            this.keyCiphertext = keyCiphertext;
            this.fingerprint = fingerprint;
            this.dailyLimit = dailyLimit;
        }

        public boolean isShared() {
            return "SHARED".equals(source);
        }

        public Map<String, Object> asRow() {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("base_url", baseUrl);
            row.put("model", model);
            row.put("key_ciphertext", keyCiphertext);
            row.put("source", source);
            row.put("secret_owner", secretOwner);
            row.put("daily_limit", dailyLimit);
            return row;
        }
    }

    public static String sharedFingerprint(String baseUrl, String model, String keyCiphertext) {
        try {
            String material = "SHARED\n" + baseUrl + "\n" + model + "\n" + keyCiphertext;
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(material.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte value : bytes) hex.append(String.format("%02x", value & 255));
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    protected LocalDate today() {
        return LocalDate.now(QUOTA_ZONE);
    }

    public Map<String, Object> loadEnabledSharedRow() {
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT enabled,base_url,model,key_ciphertext,daily_limit,updated_by,updated_at FROM ai_shared_model WHERE id=1");
            if (rows.isEmpty()) return null;
            Map<String, Object> row = rows.get(0);
            if (!asBool(row.get("enabled"))) return null;
            String base = str(row.get("base_url")), model = str(row.get("model")), cipher = str(row.get("key_ciphertext"));
            if (base.isEmpty() || model.isEmpty() || cipher.isEmpty()) return null;
            return row;
        } catch (DataAccessException ignored) {
            return null;
        }
    }

    public ResolvedModel resolveShared() {
        Map<String, Object> row = loadEnabledSharedRow();
        if (row == null) return null;
        String base = str(row.get("base_url")), model = str(row.get("model")), cipher = str(row.get("key_ciphertext"));
        int dbLimit = row.get("daily_limit") == null ? 20 : ((Number) row.get("daily_limit")).intValue();
        int limit = policyRegistry != null ? policyRegistry.sharedDailyLimit(dbLimit) : dbLimit;
        return new ResolvedModel("SHARED", SHARED_OWNER, base, model, cipher, sharedFingerprint(base, model, cipher), limit);
    }

    public ResolvedModel resolveForUser(String uid) {
        List<Map<String, Object>> personal = jdbc.queryForList(
                "SELECT base_url,model,key_ciphertext FROM ai_user_setting WHERE uid=?", uid);
        if (!personal.isEmpty()) {
            Map<String, Object> row = personal.get(0);
            String base = str(row.get("base_url")), model = str(row.get("model")), cipher = str(row.get("key_ciphertext"));
            return new ResolvedModel("PERSONAL", uid, base, model, cipher, AiAssistantManager.settingsFingerprint(row), 0);
        }
        return resolveShared();
    }

    public int usedToday(String uid) {
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT used_count FROM ai_shared_quota_usage WHERE uid=? AND usage_date=?",
                    uid, java.sql.Date.valueOf(today()));
            if (rows.isEmpty() || rows.get(0).get("used_count") == null) return 0;
            return ((Number) rows.get(0).get("used_count")).intValue();
        } catch (DataAccessException ignored) {
            return 0;
        }
    }

    public boolean consumeQuotaIfShared(String uid, Map<String, Object> row) {
        if (row == null || !"SHARED".equals(row.get("source"))) return false;
        int dbLimit = row.get("daily_limit") == null ? 20 : ((Number) row.get("daily_limit")).intValue();
        int limit = policyRegistry != null ? policyRegistry.sharedDailyLimit(dbLimit) : dbLimit;
        if (limit <= 0) return false;
        java.sql.Date date = java.sql.Date.valueOf(today());
        Runnable action = () -> {
            List<Map<String, Object>> existing = jdbc.queryForList(
                    "SELECT used_count FROM ai_shared_quota_usage WHERE uid=? AND usage_date=?", uid, date);
            if (existing.isEmpty()) {
                try {
                    jdbc.update("INSERT INTO ai_shared_quota_usage(uid,usage_date,used_count) VALUES(?,?,1)", uid, date);
                    return;
                } catch (DuplicateKeyException ignored) {
                }
            }
            int updated = jdbc.update(
                    "UPDATE ai_shared_quota_usage SET used_count=used_count+1 WHERE uid=? AND usage_date=? AND used_count<?",
                    uid, date, limit);
            if (updated != 1) {
                throw new ObjectiveException(429,
                        "配置问题：今日团队公共模型额度已用完（" + limit + "/" + limit + "），请明天再试或在「模型设置」中配置个人 API Key");
            }
        };
        if (transactions != null) {
            new TransactionTemplate(transactions).execute(status -> { action.run(); return null; });
        } else {
            action.run();
        }
        return true;
    }

    public void refundQuota(String uid, boolean consumed) {
        if (!consumed) return;
        try {
            java.sql.Date date = java.sql.Date.valueOf(today());
            jdbc.update("UPDATE ai_shared_quota_usage SET used_count=CASE WHEN used_count>0 THEN used_count-1 ELSE 0 END WHERE uid=? AND usage_date=?",
                    uid, date);
        } catch (DataAccessException ignored) {
        }
    }

    public Map<String, Object> adminView() {
        Map<String, Object> result = new LinkedHashMap<>();
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT enabled,base_url,model,key_ciphertext,daily_limit,updated_by,updated_at FROM ai_shared_model WHERE id=1");
        if (rows.isEmpty()) {
            result.put("enabled", false);
            result.put("baseUrl", "");
            result.put("model", "");
            result.put("hasKey", false);
            result.put("dailyLimit", 20);
            result.put("updatedBy", null);
            result.put("updatedAt", null);
        } else {
            Map<String, Object> row = rows.get(0);
            String cipher = str(row.get("key_ciphertext"));
            result.put("enabled", asBool(row.get("enabled")));
            result.put("baseUrl", str(row.get("base_url")));
            result.put("model", str(row.get("model")));
            result.put("hasKey", !cipher.isEmpty());
            result.put("dailyLimit", row.get("daily_limit") == null ? 20 : ((Number) row.get("daily_limit")).intValue());
            result.put("updatedBy", row.get("updated_by"));
            result.put("updatedAt", row.get("updated_at"));
        }
        java.sql.Date date = java.sql.Date.valueOf(today());
        Map<String, Object> stats = jdbc.queryForMap(
                "SELECT COALESCE(SUM(used_count),0) AS total_used, COUNT(*) AS active_users FROM ai_shared_quota_usage WHERE usage_date=? AND used_count>0",
                date);
        result.put("todayTotalUsed", ((Number) stats.get("total_used")).intValue());
        result.put("todayActiveUsers", ((Number) stats.get("active_users")).intValue());
        return result;
    }

    public Map<String, Object> adminSave(String adminUid, AdminConfigRequest dto) {
        if (dto == null) throw new ObjectiveException(400, "请填写公共模型配置");
        boolean enabled = Boolean.TRUE.equals(dto.enabled);
        int dailyLimit = dto.dailyLimit == null ? 20 : dto.dailyLimit;
        if (dailyLimit < 0 || dailyLimit > 10000) {
            throw new ObjectiveException(400, "每人每日额度范围为 0 至 10000（0 表示不限）");
        }
        List<Map<String, Object>> oldRows = jdbc.queryForList(
                "SELECT base_url,model,key_ciphertext FROM ai_shared_model WHERE id=1");
        Map<String, Object> old = oldRows.isEmpty() ? null : oldRows.get(0);
        String oldBase = old == null ? "" : str(old.get("base_url"));
        String oldModel = old == null ? "" : str(old.get("model"));
        String oldCipher = old == null ? "" : str(old.get("key_ciphertext"));

        String rawBase = dto.baseUrl == null ? "" : dto.baseUrl.trim();
        String rawModel = dto.model == null ? "" : dto.model.trim();
        String rawKey = dto.apiKey == null ? "" : dto.apiKey;

        if (!enabled && rawBase.isEmpty() && rawModel.isEmpty() && rawKey.isEmpty()) {
            jdbc.update("INSERT INTO ai_shared_model(id,enabled,base_url,model,key_ciphertext,daily_limit,updated_by) "
                    + "VALUES(1,0,?,?,?,?,?) ON DUPLICATE KEY UPDATE enabled=0,daily_limit=VALUES(daily_limit),updated_by=VALUES(updated_by)",
                    oldBase, oldModel, oldCipher, dailyLimit, adminUid);
            return adminView();
        }

        String endpoint = endpoints.endpoint(rawBase).toString();
        String base = endpoint.substring(0, endpoint.length() - "/chat/completions".length());
        if (!rawModel.matches("[A-Za-z0-9][A-Za-z0-9._:/@-]{0,119}")) {
            throw new ObjectiveException(400, "请填写服务商提供的模型名称，最长 120 字符");
        }
        String key = rawKey;
        if (key.isEmpty()) {
            if (oldCipher.isEmpty() || !base.equals(oldBase)) {
                throw new ObjectiveException(400, "首次配置或更换 API 地址时必须重新填写 API Key");
            }
            key = secrets.decrypt(SHARED_OWNER, oldBase, oldModel, oldCipher);
        }
        if (key.length() < 8 || key.length() > 4096 || !key.matches("[\\x21-\\x7e]+")) {
            throw new ObjectiveException(400, "API Key 格式无效，请检查是否包含空格或换行");
        }
        String ciphertext = secrets.encrypt(SHARED_OWNER, base, rawModel, key, true);
        jdbc.update("INSERT INTO ai_shared_model(id,enabled,base_url,model,key_ciphertext,daily_limit,updated_by) "
                + "VALUES(1,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE enabled=VALUES(enabled),base_url=VALUES(base_url),"
                + "model=VALUES(model),key_ciphertext=VALUES(key_ciphertext),daily_limit=VALUES(daily_limit),updated_by=VALUES(updated_by)",
                enabled ? 1 : 0, base, rawModel, ciphertext, dailyLimit, adminUid);
        return adminView();
    }

    public Map<String, Object> adminTest() {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT base_url,model,key_ciphertext FROM ai_shared_model WHERE id=1");
        if (rows.isEmpty()) throw new ObjectiveException(400, "请先保存团队公共模型配置");
        Map<String, Object> row = rows.get(0);
        String base = str(row.get("base_url")), model = str(row.get("model")), cipher = str(row.get("key_ciphertext"));
        if (base.isEmpty() || model.isEmpty() || cipher.isEmpty()) {
            throw new ObjectiveException(400, "请先保存团队公共模型配置");
        }
        String key = secrets.decrypt(SHARED_OWNER, base, model, cipher);
        Map<String, String> ping = new LinkedHashMap<>();
        ping.put("role", "user");
        ping.put("content", "Reply OK");
        provider.chat(base, model, key, Collections.singletonList(ping));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ok", true);
        result.put("model", model);
        return result;
    }

    public Map<String, Object> adminListModels(AdminConfigRequest dto) {
        if (dto == null || dto.baseUrl == null || dto.baseUrl.trim().isEmpty()) {
            throw new ObjectiveException(400, "请先填写 API 基础地址");
        }
        String endpoint = endpoints.endpoint(dto.baseUrl.trim()).toString();
        String base = endpoint.substring(0, endpoint.length() - "/chat/completions".length());
        String key = dto.apiKey == null ? "" : dto.apiKey.trim();
        if (key.isEmpty()) {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT base_url,model,key_ciphertext FROM ai_shared_model WHERE id=1");
            Map<String, Object> old = rows.isEmpty() ? null : rows.get(0);
            String oldBase = old == null ? "" : str(old.get("base_url"));
            String oldModel = old == null ? "" : str(old.get("model"));
            String oldCipher = old == null ? "" : str(old.get("key_ciphertext"));
            if (oldCipher.isEmpty() || !base.equals(oldBase)) {
                throw new ObjectiveException(400, "请先填写 API Key 以获取上游模型列表");
            }
            key = secrets.decrypt(SHARED_OWNER, oldBase, oldModel, oldCipher);
        }
        if (key.length() < 8 || key.length() > 4096 || !key.matches("[\\x21-\\x7e]+")) {
            throw new ObjectiveException(400, "API Key 格式无效，请检查是否包含空格或换行");
        }
        List<String> models = provider.listModels(base, key);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("models", models);
        return result;
    }

    public Map<String, Object> adminDelete(String adminUid) {
        jdbc.update("INSERT INTO ai_shared_model(id,enabled,base_url,model,key_ciphertext,daily_limit,updated_by) "
                + "VALUES(1,0,'','','',20,?) ON DUPLICATE KEY UPDATE enabled=0,base_url='',model='',key_ciphertext='',updated_by=VALUES(updated_by)",
                adminUid);
        return adminView();
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static boolean asBool(Object value) {
        if (value instanceof Boolean) return (Boolean) value;
        if (value instanceof Number) return ((Number) value).intValue() != 0;
        return "true".equalsIgnoreCase(String.valueOf(value)) || "1".equals(String.valueOf(value));
    }
}
