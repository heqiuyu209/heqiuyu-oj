package top.hcode.hoj.manager.oj;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

@Component
@Slf4j
public class HonorConfigManager {

    static final int CONFIG_ID = 1;
    private static final Pattern HEX_COLOR = Pattern.compile("^#[0-9a-fA-F]{6}$");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Autowired private JdbcTemplate jdbc;

    @PostConstruct
    public void ensureSchema() {
        if (jdbc == null) {
            return;
        }
        try {
            jdbc.execute("CREATE TABLE IF NOT EXISTS honor_system_config (" +
                    "id INT PRIMARY KEY, " +
                    "config_json LONGTEXT NOT NULL, " +
                    "updated_by VARCHAR(64) DEFAULT NULL, " +
                    "gmt_modified DATETIME DEFAULT CURRENT_TIMESTAMP)");
            jdbc.execute("CREATE TABLE IF NOT EXISTS user_honor_preference (" +
                    "uid VARCHAR(32) PRIMARY KEY, " +
                    "display_mode VARCHAR(16) NOT NULL DEFAULT 'AUTO', " +
                    "selected_key VARCHAR(64) DEFAULT NULL, " +
                    "gmt_modified DATETIME DEFAULT CURRENT_TIMESTAMP)");
            ensureColumn("user_algorithm_title", "badge_type", "VARCHAR(24) DEFAULT NULL");
            ensureColumn("user_algorithm_title", "badge_color", "VARCHAR(32) DEFAULT NULL");
        } catch (Exception e) {
            log.warn("Honor system schema initialization skipped: {}", e.getMessage());
        }
    }

    private void ensureColumn(String table, String column, String definition) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.COLUMNS " +
                        "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND COLUMN_NAME = ?",
                Integer.class, table, column);
        if (count != null && count == 0) {
            jdbc.execute("ALTER TABLE " + table + " ADD COLUMN " + column + " " + definition);
        }
    }

    public Map<String, Object> defaultConfig() {
        Map<String, Object> cfg = new LinkedHashMap<>();

        List<Map<String, Object>> schools = new ArrayList<>();
        schools.add(schoolItem("成都理工大学工程技术学院", "理工", Arrays.asList("成都理工大学工程技术学院", "工程技术学院")));
        schools.add(schoolItem("乐山师范学院", "师院", Arrays.asList("乐山师范学院", "师范学院")));
        cfg.put("schools", schools);
        cfg.put("defaultSchoolAlias", "本站");

        List<Map<String, Object>> tiers = new ArrayList<>();
        tiers.add(tierItem("king", "王者", "#d93025", 2200));
        tiers.add(tierItem("star", "星耀", "#e67e22", 1600));
        tiers.add(tierItem("diamond", "钻石", "#7c3aed", 1100));
        tiers.add(tierItem("platinum", "铂金", "#2563eb", 650));
        tiers.add(tierItem("gold", "黄金", "#d97706", 300));
        tiers.add(tierItem("silver", "白银", "#059669", 100));
        tiers.add(tierItem("bronze", "青铜", "#64748b", 0));
        cfg.put("tiers", tiers);

        cfg.put("scorePerSolved", 15);
        cfg.put("scorePerGroup", 25);
        cfg.put("ratingBase", 1400);
        cfg.put("championColor", "#d93025");
        cfg.put("weeklyBadgesEnabled", Boolean.TRUE);
        cfg.put("streakDaysThreshold", 7);

        Map<String, String> shortNames = new LinkedHashMap<>();
        shortNames.put("basics", "基础");
        shortNames.put("search", "搜索");
        shortNames.put("dp", "DP");
        shortNames.put("data-structure", "数构");
        shortNames.put("graph", "图论");
        shortNames.put("math", "数学");
        shortNames.put("string", "字符");
        shortNames.put("geometry", "几何");
        cfg.put("shortGroupNames", shortNames);
        return cfg;
    }

    private Map<String, Object> schoolItem(String name, String alias, List<String> keywords) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("name", name);
        item.put("alias", alias);
        item.put("keywords", new ArrayList<>(keywords));
        return item;
    }

    private Map<String, Object> tierItem(String code, String name, String color, int minScore) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("code", code);
        item.put("name", name);
        item.put("color", color);
        item.put("minScore", minScore);
        return item;
    }

    public Map<String, Object> getConfig() {
        Map<String, Object> merged = defaultConfig();
        if (jdbc == null) {
            return merged;
        }
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT config_json, updated_by, gmt_modified FROM honor_system_config WHERE id = ?", CONFIG_ID);
            if (!rows.isEmpty()) {
                String json = (String) rows.get(0).get("config_json");
                if (json != null && !json.trim().isEmpty()) {
                    Map<String, Object> stored = MAPPER.readValue(json, new TypeReference<Map<String, Object>>() {});
                    merged = normalizeConfig(stored);
                }
                merged.put("updatedBy", rows.get(0).get("updated_by"));
                merged.put("updatedAt", rows.get(0).get("gmt_modified"));
            }
        } catch (Exception e) {
            log.warn("Failed to load honor_system_config, falling back to defaults: {}", e.getMessage());
        }
        return merged;
    }

    public Map<String, Object> saveConfig(Map<String, Object> input, String updatedBy) {
        Map<String, Object> normalized = normalizeConfig(input);
        try {
            String json = MAPPER.writeValueAsString(normalized);
            jdbc.update("DELETE FROM honor_system_config WHERE id = ?", CONFIG_ID);
            jdbc.update("INSERT INTO honor_system_config (id, config_json, updated_by) VALUES (?, ?, ?)",
                    CONFIG_ID, json, updatedBy);
        } catch (Exception e) {
            throw new IllegalStateException("保存荣誉配置失败: " + e.getMessage(), e);
        }
        return getConfig();
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> normalizeConfig(Map<String, Object> raw) {
        Map<String, Object> defaults = defaultConfig();
        Map<String, Object> result = new LinkedHashMap<>();

        List<Map<String, Object>> rawSchools = raw != null && raw.get("schools") instanceof List
                ? (List<Map<String, Object>>) raw.get("schools")
                : (List<Map<String, Object>>) defaults.get("schools");
        List<Map<String, Object>> schools = new ArrayList<>();
        for (Map<String, Object> item : rawSchools) {
            if (item == null) {
                continue;
            }
            String name = trimToEmpty(item.get("name"));
            String alias = trimToEmpty(item.get("alias"));
            if (name.isEmpty() || alias.isEmpty()) {
                throw new IllegalArgumentException("学校名称与简称不能为空");
            }
            if (alias.length() > 12) {
                throw new IllegalArgumentException("学校简称过长（最多 12 个字符）: " + alias);
            }
            List<String> keywords = new ArrayList<>();
            Object rawKw = item.get("keywords");
            if (rawKw instanceof List) {
                for (Object kw : (List<?>) rawKw) {
                    String s = trimToEmpty(kw);
                    if (!s.isEmpty() && !keywords.contains(s)) {
                        keywords.add(s);
                    }
                }
            } else if (rawKw instanceof String) {
                for (String s : ((String) rawKw).split("[,，]")) {
                    String t = s.trim();
                    if (!t.isEmpty() && !keywords.contains(t)) {
                        keywords.add(t);
                    }
                }
            }
            if (!keywords.contains(name)) {
                keywords.add(0, name);
            }
            schools.add(schoolItem(name, alias, keywords));
        }
        result.put("schools", schools);

        String defaultAlias = raw != null ? trimToEmpty(raw.get("defaultSchoolAlias")) : "";
        result.put("defaultSchoolAlias", defaultAlias.isEmpty() ? "本站" : defaultAlias);

        List<Map<String, Object>> rawTiers = raw != null && raw.get("tiers") instanceof List
                ? (List<Map<String, Object>>) raw.get("tiers")
                : (List<Map<String, Object>>) defaults.get("tiers");
        List<Map<String, Object>> tiers = new ArrayList<>();
        for (Map<String, Object> item : rawTiers) {
            if (item == null) {
                continue;
            }
            String code = trimToEmpty(item.get("code"));
            String name = trimToEmpty(item.get("name"));
            String color = trimToEmpty(item.get("color"));
            int minScore = parseNonNegativeInt(item.get("minScore"), 0);
            if (code.isEmpty() || name.isEmpty()) {
                throw new IllegalArgumentException("段位编码与名称不能为空");
            }
            if (!HEX_COLOR.matcher(color).matches()) {
                throw new IllegalArgumentException("段位颜色需为 6 位十六进制色值（如 #d93025）: " + color);
            }
            tiers.add(tierItem(code, name, color.toLowerCase(Locale.ROOT), minScore));
        }
        if (tiers.isEmpty()) {
            throw new IllegalArgumentException("至少保留一个段位");
        }
        tiers.sort(Comparator.comparingInt((Map<String, Object> t) -> ((Number) t.get("minScore")).intValue()).reversed());
        result.put("tiers", tiers);

        result.put("scorePerSolved", parseNonNegativeInt(raw != null ? raw.get("scorePerSolved") : null, 15));
        result.put("scorePerGroup", parseNonNegativeInt(raw != null ? raw.get("scorePerGroup") : null, 25));
        result.put("ratingBase", parseNonNegativeInt(raw != null ? raw.get("ratingBase") : null, 1400));

        String championColor = raw != null ? trimToEmpty(raw.get("championColor")) : "";
        if (championColor.isEmpty()) {
            championColor = "#d93025";
        }
        if (!HEX_COLOR.matcher(championColor).matches()) {
            throw new IllegalArgumentException("榜首颜色需为 6 位十六进制色值: " + championColor);
        }
        result.put("championColor", championColor.toLowerCase(Locale.ROOT));

        Object weeklyEnabled = raw != null ? raw.get("weeklyBadgesEnabled") : defaults.get("weeklyBadgesEnabled");
        result.put("weeklyBadgesEnabled", weeklyEnabled == null ? Boolean.TRUE : Boolean.valueOf(String.valueOf(weeklyEnabled)));
        int streak = parseNonNegativeInt(raw != null ? raw.get("streakDaysThreshold") : null, 7);
        result.put("streakDaysThreshold", Math.max(2, streak));

        Map<String, String> shortNames = new LinkedHashMap<>((Map<String, String>) defaults.get("shortGroupNames"));
        if (raw != null && raw.get("shortGroupNames") instanceof Map) {
            Map<?, ?> incoming = (Map<?, ?>) raw.get("shortGroupNames");
            for (Map.Entry<?, ?> entry : incoming.entrySet()) {
                String k = trimToEmpty(entry.getKey());
                String v = trimToEmpty(entry.getValue());
                if (!k.isEmpty() && !v.isEmpty()) {
                    shortNames.put(k, v);
                }
            }
        }
        result.put("shortGroupNames", shortNames);
        return result;
    }

    public String resolveSchoolAlias(String school) {
        return resolveSchoolAlias(school, getConfig());
    }

    @SuppressWarnings("unchecked")
    public String resolveSchoolAlias(String school, Map<String, Object> config) {
        String defaultAlias = trimToEmpty(config.get("defaultSchoolAlias"));
        if (defaultAlias.isEmpty()) {
            defaultAlias = "本站";
        }
        String text = trimToEmpty(school);
        if (text.isEmpty()) {
            return defaultAlias;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        List<Map<String, Object>> schools = config.get("schools") instanceof List
                ? (List<Map<String, Object>>) config.get("schools")
                : Collections.emptyList();
        for (Map<String, Object> item : schools) {
            String name = trimToEmpty(item.get("name"));
            if (!name.isEmpty() && lower.equals(name.toLowerCase(Locale.ROOT))) {
                return trimToEmpty(item.get("alias"));
            }
        }
        for (Map<String, Object> item : schools) {
            String name = trimToEmpty(item.get("name"));
            if (!name.isEmpty() && lower.contains(name.toLowerCase(Locale.ROOT))) {
                return trimToEmpty(item.get("alias"));
            }
            Object kwObj = item.get("keywords");
            if (kwObj instanceof List) {
                for (Object kw : (List<?>) kwObj) {
                    String k = trimToEmpty(kw).toLowerCase(Locale.ROOT);
                    if (!k.isEmpty() && lower.contains(k)) {
                        return trimToEmpty(item.get("alias"));
                    }
                }
            }
        }
        return defaultAlias;
    }

    @SuppressWarnings("unchecked")
    public String resolveSchoolName(String school, Map<String, Object> config) {
        String alias = resolveSchoolAlias(school, config);
        List<Map<String, Object>> schools = config.get("schools") instanceof List
                ? (List<Map<String, Object>>) config.get("schools")
                : Collections.emptyList();
        for (Map<String, Object> item : schools) {
            if (alias.equals(trimToEmpty(item.get("alias")))) {
                return trimToEmpty(item.get("name"));
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public String shortGroupName(String groupCode, String groupName, Map<String, Object> config) {
        Map<String, String> shortNames = config.get("shortGroupNames") instanceof Map
                ? (Map<String, String>) config.get("shortGroupNames")
                : Collections.emptyMap();
        String custom = shortNames.get(groupCode);
        if (custom != null && !custom.trim().isEmpty()) {
            return custom.trim();
        }
        if (groupName == null || groupName.trim().isEmpty()) {
            return groupCode;
        }
        String trimmed = groupName.trim();
        return trimmed.length() > 2 ? trimmed.substring(0, 2) : trimmed;
    }

    public int computeScore(int totalSolved, int rating, int activeGroups, Map<String, Object> config) {
        int perSolved = intOf(config.get("scorePerSolved"), 15);
        int perGroup = intOf(config.get("scorePerGroup"), 25);
        int ratingBase = intOf(config.get("ratingBase"), 1400);
        int ratingBonus = Math.max(0, rating - ratingBase);
        return Math.max(0, totalSolved) * perSolved + ratingBonus + Math.max(0, activeGroups) * perGroup;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> resolveTier(int score, Map<String, Object> config) {
        List<Map<String, Object>> tiers = (List<Map<String, Object>>) config.get("tiers");
        Map<String, Object> matched = tiers.get(tiers.size() - 1);
        int orderIndex = tiers.size();
        for (int i = 0; i < tiers.size(); i++) {
            Map<String, Object> tier = tiers.get(i);
            int minScore = intOf(tier.get("minScore"), 0);
            if (score >= minScore) {
                matched = tier;
                orderIndex = i + 1;
                break;
            }
        }
        Map<String, Object> copy = new LinkedHashMap<>(matched);
        copy.put("order", orderIndex);
        return copy;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> nextTierProgress(int score, Map<String, Object> config) {
        List<Map<String, Object>> tiers = (List<Map<String, Object>>) config.get("tiers");
        int currentIndex = tiers.size() - 1;
        for (int i = 0; i < tiers.size(); i++) {
            if (score >= intOf(tiers.get(i).get("minScore"), 0)) {
                currentIndex = i;
                break;
            }
        }
        if (currentIndex <= 0) {
            return null;
        }
        Map<String, Object> current = tiers.get(currentIndex);
        Map<String, Object> next = tiers.get(currentIndex - 1);
        int floor = intOf(current.get("minScore"), 0);
        int target = intOf(next.get("minScore"), floor);
        int span = Math.max(1, target - floor);
        int gap = Math.max(0, target - score);
        int percent = Math.min(100, Math.max(0, (int) Math.round((score - floor) * 100.0 / span)));
        Map<String, Object> progress = new LinkedHashMap<>();
        progress.put("currentTierName", current.get("name"));
        progress.put("nextTierCode", next.get("code"));
        progress.put("nextTierName", next.get("name"));
        progress.put("nextTierColor", next.get("color"));
        progress.put("currentScore", score);
        progress.put("targetScore", target);
        progress.put("gap", gap);
        progress.put("percent", percent);
        return progress;
    }

    public Map<String, Object> rulesSummary() {
        Map<String, Object> config = getConfig();
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("schools", config.get("schools"));
        summary.put("defaultSchoolAlias", config.get("defaultSchoolAlias"));
        summary.put("tiers", config.get("tiers"));
        summary.put("scorePerSolved", config.get("scorePerSolved"));
        summary.put("scorePerGroup", config.get("scorePerGroup"));
        summary.put("ratingBase", config.get("ratingBase"));
        summary.put("championColor", config.get("championColor"));
        summary.put("weeklyBadgesEnabled", config.get("weeklyBadgesEnabled"));
        summary.put("streakDaysThreshold", config.get("streakDaysThreshold"));
        summary.put("shortGroupNames", config.get("shortGroupNames"));
        summary.put("formula", "综合分 = 独立过题数 × " + config.get("scorePerSolved")
                + " + max(0, 比赛 Rating - " + config.get("ratingBase") + ")"
                + " + 覆盖方向数 × " + config.get("scorePerGroup"));
        summary.put("rebuildCycle", "每周一 02:00（Asia/Shanghai）全量重算，管理员可在后台随时触发重算");
        summary.put("tieBreak", "同方向按：独立过题数降序 → 达成时间升序 → 比赛 Rating 降序 → 用户 ID 升序");
        summary.put("convergence", Arrays.asList(
                "1 个方向第一：{校简称}第一{方向}手",
                "2 个方向第一：{校简称}{方向1}{方向2}双冠王",
                "3~5 个方向第一：{校简称}六边形战士",
                "6 个及以上方向第一：{校简称}全能王"
        ));
        List<Map<String, Object>> weeklyBadges = new ArrayList<>();
        weeklyBadges.add(weeklyBadgeMeta("WEEKLY:GRINDER", "本周卷王", "#0891b2", "近 7 天独立 AC 题数全站第 1"));
        weeklyBadges.add(weeklyBadgeMeta("WEEKLY:RISER", "本周涨分王", "#16a34a", "近 7 天比赛 Rating 净增长全站第 1"));
        weeklyBadges.add(weeklyBadgeMeta("WEEKLY:STREAK", "连胜达人", "#ea580c", "连续 AC 天数达到 " + config.get("streakDaysThreshold") + " 天"));
        summary.put("weeklyBadges", weeklyBadges);
        return summary;
    }

    private Map<String, Object> weeklyBadgeMeta(String key, String name, String color, String rule) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("name", name);
        m.put("color", color);
        m.put("rule", rule);
        return m;
    }

    public static int intOf(Object value, int fallback) {
        if (value == null) {
            return fallback;
        }
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        try {
            return Integer.parseInt(value.toString().trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private int parseNonNegativeInt(Object value, int fallback) {
        int parsed = intOf(value, fallback);
        if (parsed < 0) {
            throw new IllegalArgumentException("数值不能为负数: " + parsed);
        }
        return parsed;
    }

    private String trimToEmpty(Object value) {
        return value == null ? "" : value.toString().trim();
    }
}
