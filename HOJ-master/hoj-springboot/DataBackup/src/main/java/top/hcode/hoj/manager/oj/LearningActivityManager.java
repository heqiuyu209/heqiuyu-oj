package top.hcode.hoj.manager.oj;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Component
@Slf4j
public class LearningActivityManager {

    public static final String EVENT_DOC_VIEW = "DOC_VIEW";
    public static final String EVENT_DOC_DOWNLOAD = "DOC_DOWNLOAD";
    public static final String EVENT_DOC_READ_TIME = "DOC_READ_TIME";
    public static final String EVENT_TRD_COPY = "TRD_COPY";
    public static final String EVENT_TRD_VIEW = "TRD_VIEW";
    public static final String EVENT_PATH_OPEN = "PATH_OPEN";
    public static final String EVENT_PATH_READ = "PATH_READ";

    private static final Set<String> ALLOWED_EVENTS = new HashSet<>(Arrays.asList(
            EVENT_DOC_VIEW, EVENT_DOC_DOWNLOAD, EVENT_DOC_READ_TIME,
            EVENT_TRD_COPY, EVENT_TRD_VIEW,
            EVENT_PATH_OPEN, EVENT_PATH_READ
    ));
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final int MAX_DURATION_SEC = 3600;
    private static final int LIST_LIMIT = 10;

    @Autowired private JdbcTemplate jdbc;

    @PostConstruct
    public void ensureSchema() {
        if (jdbc == null) {
            return;
        }
        try {
            jdbc.execute("CREATE TABLE IF NOT EXISTS learning_activity_event (" +
                    "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                    "uid VARCHAR(32) NOT NULL, " +
                    "event_type VARCHAR(32) NOT NULL, " +
                    "target_id VARCHAR(64) NOT NULL, " +
                    "target_title VARCHAR(255) DEFAULT NULL, " +
                    "format VARCHAR(32) DEFAULT NULL, " +
                    "duration_sec INT NOT NULL DEFAULT 0, " +
                    "gmt_create DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP)");
        } catch (Exception e) {
            log.warn("Learning activity schema initialization skipped: {}", e.getMessage());
        }
    }

    public boolean record(String uid,
                          String eventType,
                          String targetId,
                          String targetTitle,
                          String format,
                          int durationSec) {
        String cleanUid = trimToNull(uid, 32);
        String cleanType = eventType == null ? "" : eventType.trim().toUpperCase(Locale.ROOT);
        String cleanTarget = trimToNull(targetId, 64);
        if (cleanUid == null || cleanTarget == null || !ALLOWED_EVENTS.contains(cleanType)) {
            return false;
        }
        int clampedDuration = Math.max(0, Math.min(MAX_DURATION_SEC, durationSec));
        String cleanTitle = trimToNull(targetTitle, 255);
        String cleanFormat = trimToNull(format, 32);
        jdbc.update("INSERT INTO learning_activity_event (uid, event_type, target_id, target_title, format, duration_sec) " +
                        "VALUES (?, ?, ?, ?, ?, ?)",
                cleanUid, cleanType, cleanTarget, cleanTitle, cleanFormat, clampedDuration);
        return true;
    }

    public Map<String, Object> summary(int days, Integer grade) {
        int windowDays = Math.max(1, Math.min(365, days));
        Timestamp windowStart = Timestamp.valueOf(LocalDateTime.now(SHANGHAI).minusDays(windowDays));

        String gradeClause = grade != null ? " AND u.grade = ?" : "";
        Object[] params = grade != null ? new Object[]{windowStart, grade} : new Object[]{windowStart};

        Map<String, Object> agg = jdbc.queryForMap(
                "SELECT " +
                        "SUM(CASE WHEN e.event_type = 'DOC_VIEW' THEN 1 ELSE 0 END) AS doc_views, " +
                        "COUNT(DISTINCT CASE WHEN e.event_type = 'DOC_VIEW' THEN e.uid END) AS doc_view_users, " +
                        "SUM(CASE WHEN e.event_type = 'DOC_DOWNLOAD' THEN 1 ELSE 0 END) AS doc_downloads, " +
                        "COUNT(DISTINCT CASE WHEN e.event_type = 'DOC_DOWNLOAD' THEN e.uid END) AS doc_download_users, " +
                        "SUM(CASE WHEN e.event_type = 'TRD_COPY' THEN 1 ELSE 0 END) AS trd_copies, " +
                        "COUNT(DISTINCT CASE WHEN e.event_type = 'TRD_COPY' THEN e.uid END) AS trd_copy_users, " +
                        "AVG(CASE WHEN e.event_type = 'DOC_READ_TIME' AND e.duration_sec > 0 THEN e.duration_sec END) AS avg_read_sec " +
                        "FROM learning_activity_event e " +
                        "JOIN user_info u ON u.uuid = e.uid AND u.status = 0 " +
                        "WHERE e.gmt_create >= ?" + gradeClause,
                params);

        long trdTotalSnippets = number(jdbc.queryForObject(
                "SELECT COUNT(*) FROM algorithm_trd_snippet", Long.class));

        Map<String, Object> pathAgg = jdbc.queryForMap(
                "SELECT " +
                        "COUNT(DISTINCT CASE WHEN p.opened_at >= ? THEN p.uid END) AS active_users, " +
                        "SUM(CASE WHEN p.read_at IS NOT NULL AND p.read_at >= ? THEN 1 ELSE 0 END) AS completed_lessons " +
                        "FROM knowledge_learning_progress p " +
                        "JOIN user_info u ON u.uuid = p.uid AND u.status = 0 " +
                        "WHERE 1=1" + gradeClause,
                grade != null ? new Object[]{windowStart, windowStart, grade} : new Object[]{windowStart, windowStart});

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("docViewCount", number(agg.get("doc_views")));
        summary.put("docViewUsers", number(agg.get("doc_view_users")));
        summary.put("docDownloadCount", number(agg.get("doc_downloads")));
        summary.put("docDownloadUsers", number(agg.get("doc_download_users")));
        summary.put("trdCopyCount", number(agg.get("trd_copies")));
        summary.put("trdCopyUsers", number(agg.get("trd_copy_users")));
        summary.put("trdTotalSnippets", trdTotalSnippets);
        summary.put("pathActiveUsers", number(pathAgg.get("active_users")));
        summary.put("pathCompletedLessons", number(pathAgg.get("completed_lessons")));
        Object avgRead = agg.get("avg_read_sec");
        summary.put("avgReadSeconds", avgRead == null ? 0 : Math.round(((Number) avgRead).doubleValue()));

        List<Map<String, Object>> topDocuments = loadTopDocuments(windowStart, grade, gradeClause, params);
        List<Map<String, Object>> topTemplates = loadTopTemplates(gradeClause, params);
        List<Map<String, Object>> topLessons = loadTopLessons(windowStart, grade, gradeClause);
        List<Map<String, Object>> recentLearners = loadRecentLearners(windowStart, grade, gradeClause, params);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("days", windowDays);
        result.put("summary", summary);
        result.put("topDocuments", topDocuments);
        result.put("topTemplates", topTemplates);
        result.put("topLessons", topLessons);
        result.put("recentLearners", recentLearners);
        return result;
    }

    private List<Map<String, Object>> loadTopDocuments(Timestamp windowStart, Integer grade, String gradeClause, Object[] params) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT e.target_id, MAX(e.target_title) AS target_title, MAX(e.format) AS format, " +
                        "SUM(CASE WHEN e.event_type = 'DOC_VIEW' THEN 1 ELSE 0 END) AS views, " +
                        "SUM(CASE WHEN e.event_type = 'DOC_DOWNLOAD' THEN 1 ELSE 0 END) AS downloads, " +
                        "COUNT(DISTINCT CASE WHEN e.event_type IN ('DOC_VIEW', 'DOC_DOWNLOAD') THEN e.uid END) AS unique_users, " +
                        "AVG(CASE WHEN e.event_type = 'DOC_READ_TIME' AND e.duration_sec > 0 THEN e.duration_sec END) AS avg_sec " +
                        "FROM learning_activity_event e " +
                        "JOIN user_info u ON u.uuid = e.uid AND u.status = 0 " +
                        "WHERE e.event_type IN ('DOC_VIEW', 'DOC_DOWNLOAD', 'DOC_READ_TIME') " +
                        "AND e.gmt_create >= ?" + gradeClause + " " +
                        "GROUP BY e.target_id " +
                        "ORDER BY (SUM(CASE WHEN e.event_type IN ('DOC_VIEW', 'DOC_DOWNLOAD') THEN 1 ELSE 0 END)) DESC, e.target_id ASC " +
                        "LIMIT " + LIST_LIMIT,
                params);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            String targetId = String.valueOf(r.get("target_id"));
            String title = r.get("target_title") == null ? null : String.valueOf(r.get("target_title"));
            item.put("targetId", targetId);
            item.put("title", title == null || title.isEmpty() ? targetId : title);
            item.put("format", r.get("format"));
            item.put("views", number(r.get("views")));
            item.put("downloads", number(r.get("downloads")));
            item.put("uniqueUsers", number(r.get("unique_users")));
            Object avgSec = r.get("avg_sec");
            item.put("avgDurationSec", avgSec == null ? 0 : Math.round(((Number) avgSec).doubleValue()));
            out.add(item);
        }
        return out;
    }

    private List<Map<String, Object>> loadTopTemplates(String gradeClause, Object[] params) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT e.target_id, MAX(e.target_title) AS target_title, " +
                        "COUNT(*) AS uses, COUNT(DISTINCT e.uid) AS unique_users " +
                        "FROM learning_activity_event e " +
                        "JOIN user_info u ON u.uuid = e.uid AND u.status = 0 " +
                        "WHERE e.event_type IN ('TRD_COPY', 'TRD_VIEW') " +
                        "AND e.gmt_create >= ?" + gradeClause + " " +
                        "GROUP BY e.target_id " +
                        "ORDER BY uses DESC, e.target_id ASC " +
                        "LIMIT " + LIST_LIMIT,
                params);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            String targetId = String.valueOf(r.get("target_id"));
            String title = r.get("target_title") == null ? null : String.valueOf(r.get("target_title"));
            item.put("targetId", targetId);
            item.put("title", title == null || title.isEmpty() ? targetId : title);
            item.put("uses", number(r.get("uses")));
            item.put("uniqueUsers", number(r.get("unique_users")));
            out.add(item);
        }
        return out;
    }

    private List<Map<String, Object>> loadTopLessons(Timestamp windowStart, Integer grade, String gradeClause) {
        Object[] lessonParams = grade != null
                ? new Object[]{windowStart, windowStart, grade}
                : new Object[]{windowStart, windowStart};
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT p.lesson_id, " +
                        "COUNT(DISTINCT p.uid) AS opened_users, " +
                        "COUNT(DISTINCT CASE WHEN p.read_at IS NOT NULL THEN p.uid END) AS completed_users " +
                        "FROM knowledge_learning_progress p " +
                        "JOIN user_info u ON u.uuid = p.uid AND u.status = 0 " +
                        "WHERE (p.opened_at >= ? OR (p.read_at IS NOT NULL AND p.read_at >= ?))" + gradeClause + " " +
                        "GROUP BY p.lesson_id " +
                        "ORDER BY completed_users DESC, opened_users DESC, p.lesson_id ASC " +
                        "LIMIT " + LIST_LIMIT,
                lessonParams);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("lessonId", String.valueOf(r.get("lesson_id")));
            item.put("openedUsers", number(r.get("opened_users")));
            item.put("completedUsers", number(r.get("completed_users")));
            out.add(item);
        }
        return out;
    }

    private List<Map<String, Object>> loadRecentLearners(Timestamp windowStart, Integer grade, String gradeClause, Object[] params) {
        Map<String, Map<String, Object>> byUid = new LinkedHashMap<>();
        List<Map<String, Object>> eventRows = jdbc.queryForList(
                "SELECT e.uid, u.username, u.nickname, " +
                        "SUM(CASE WHEN e.event_type = 'DOC_VIEW' THEN 1 ELSE 0 END) AS doc_views, " +
                        "SUM(CASE WHEN e.event_type = 'DOC_DOWNLOAD' THEN 1 ELSE 0 END) AS downloads, " +
                        "SUM(CASE WHEN e.event_type IN ('TRD_COPY', 'TRD_VIEW') THEN 1 ELSE 0 END) AS trd_uses, " +
                        "MAX(e.gmt_create) AS last_at " +
                        "FROM learning_activity_event e " +
                        "JOIN user_info u ON u.uuid = e.uid AND u.status = 0 " +
                        "WHERE e.gmt_create >= ?" + gradeClause + " " +
                        "GROUP BY e.uid, u.username, u.nickname",
                params);
        for (Map<String, Object> r : eventRows) {
            String uid = String.valueOf(r.get("uid"));
            Map<String, Object> item = byUid.computeIfAbsent(uid, k -> baseLearner(uid, r));
            item.put("docViews", number(r.get("doc_views")));
            item.put("downloads", number(r.get("downloads")));
            item.put("trdUses", number(r.get("trd_uses")));
            item.put("lastActiveAt", r.get("last_at"));
        }

        Object[] lessonParams = grade != null
                ? new Object[]{windowStart, windowStart, grade}
                : new Object[]{windowStart, windowStart};
        List<Map<String, Object>> lessonRows = jdbc.queryForList(
                "SELECT p.uid, u.username, u.nickname, " +
                        "SUM(CASE WHEN p.read_at IS NOT NULL THEN 1 ELSE 0 END) AS completed, " +
                        "MAX(COALESCE(p.read_at, p.opened_at)) AS last_at " +
                        "FROM knowledge_learning_progress p " +
                        "JOIN user_info u ON u.uuid = p.uid AND u.status = 0 " +
                        "WHERE (p.opened_at >= ? OR (p.read_at IS NOT NULL AND p.read_at >= ?))" + gradeClause + " " +
                        "GROUP BY p.uid, u.username, u.nickname",
                lessonParams);
        for (Map<String, Object> r : lessonRows) {
            String uid = String.valueOf(r.get("uid"));
            Map<String, Object> item = byUid.computeIfAbsent(uid, k -> baseLearner(uid, r));
            item.put("lessonsCompleted", number(r.get("completed")));
            Object existingLast = item.get("lastActiveAt");
            Object lessonLast = r.get("last_at");
            if (existingLast == null || (lessonLast != null && String.valueOf(lessonLast).compareTo(String.valueOf(existingLast)) > 0)) {
                item.put("lastActiveAt", lessonLast);
            }
        }

        List<Map<String, Object>> list = new ArrayList<>(byUid.values());
        list.sort(Comparator.comparingLong((Map<String, Object> m) ->
                number(m.get("docViews")) + number(m.get("downloads")) + number(m.get("trdUses")) + number(m.get("lessonsCompleted"))).reversed()
                .thenComparing(m -> String.valueOf(m.get("uid"))));
        return list.size() > LIST_LIMIT ? list.subList(0, LIST_LIMIT) : list;
    }

    private Map<String, Object> baseLearner(String uid, Map<String, Object> row) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("uid", uid);
        item.put("username", row.get("username"));
        item.put("nickname", row.get("nickname"));
        item.put("docViews", 0L);
        item.put("downloads", 0L);
        item.put("trdUses", 0L);
        item.put("lessonsCompleted", 0L);
        item.put("lastActiveAt", null);
        return item;
    }

    private String trimToNull(String value, int maxLen) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() > maxLen ? trimmed.substring(0, maxLen) : trimmed;
    }

    private long number(Object value) {
        return value == null ? 0L : ((Number) value).longValue();
    }
}
