package top.hcode.hoj.manager.oj.ai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import top.hcode.hoj.utils.Constants;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class AiSubmissionTrajectoryService {

    private static final Logger LOG = LoggerFactory.getLogger(AiSubmissionTrajectoryService.class);
    static final int MAX_RECENT_SUBMISSIONS = 3;
    static final long LOOKBACK_SECONDS = 2L * 3600L;
    static final int MAX_CONTEXT_CHARS = 1200;
    private static final int MAX_DIFF_CHANGE_LINES = 25;
    private static final int MAX_LCS_LINES = 300;
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");

    private static final Map<Integer, String> FINALIZED_VERDICTS = buildVerdictMap();
    private static final String FINALIZED_STATUS_SQL = buildStatusInClause();

    private final JdbcTemplate jdbc;

    public AiSubmissionTrajectoryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static Map<Integer, String> buildVerdictMap() {
        Map<Integer, String> map = new LinkedHashMap<>();
        map.put(Constants.Judge.STATUS_ACCEPTED.getStatus(), "AC");
        map.put(Constants.Judge.STATUS_WRONG_ANSWER.getStatus(), "WA");
        map.put(Constants.Judge.STATUS_TIME_LIMIT_EXCEEDED.getStatus(), "TLE");
        map.put(Constants.Judge.STATUS_MEMORY_LIMIT_EXCEEDED.getStatus(), "MLE");
        map.put(Constants.Judge.STATUS_RUNTIME_ERROR.getStatus(), "RE");
        map.put(Constants.Judge.STATUS_COMPILE_ERROR.getStatus(), "CE");
        map.put(Constants.Judge.STATUS_PRESENTATION_ERROR.getStatus(), "PE");
        map.put(Constants.Judge.STATUS_SYSTEM_ERROR.getStatus(), "SE");
        map.put(Constants.Judge.STATUS_PARTIAL_ACCEPTED.getStatus(), "PA");
        return Collections.unmodifiableMap(map);
    }

    private static String buildStatusInClause() {
        StringBuilder sb = new StringBuilder();
        for (Integer code : FINALIZED_VERDICTS.keySet()) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(code);
        }
        return sb.toString();
    }

    public static final class Attempt {
        public final long submitId;
        public final int status;
        public final Integer timeMs;
        public final String language;
        public final String code;
        public final Instant submitTime;

        public Attempt(long submitId, int status, Integer timeMs, String language, String code, Instant submitTime) {
            this.submitId = submitId;
            this.status = status;
            this.timeMs = timeMs;
            this.language = language;
            this.code = code == null ? "" : code;
            this.submitTime = submitTime;
        }
    }

    public String buildTrajectoryContext(String uid, Long problemId, String liveEditorCode) {
        if (uid == null || uid.trim().isEmpty() || problemId == null || problemId <= 0) {
            return null;
        }
        List<Attempt> recent = loadRecentAttempts(uid, problemId, Instant.now().minusSeconds(LOOKBACK_SECONDS));
        return formatTrajectory(recent, liveEditorCode);
    }

    List<Attempt> loadRecentAttempts(String uid, long problemId, Instant since) {
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT submit_id, status, time, language, code, submit_time "
                            + "FROM judge "
                            + "WHERE uid = ? AND pid = ? AND cid = 0 AND submit_time >= ? "
                            + "AND status IN (" + FINALIZED_STATUS_SQL + ") "
                            + "ORDER BY submit_time DESC, submit_id DESC "
                            + "LIMIT " + MAX_RECENT_SUBMISSIONS,
                    uid, problemId, Timestamp.from(since));
            List<Attempt> finalized = new ArrayList<>();
            for (Map<String, Object> row : rows) {
                Integer status = intVal(row.get("status"));
                if (status == null || !FINALIZED_VERDICTS.containsKey(status)) {
                    continue;
                }
                long submitId = longVal(row.get("submit_id"));
                Integer timeMs = intVal(row.get("time"));
                String language = row.get("language") == null ? "" : String.valueOf(row.get("language"));
                String code = row.get("code") == null ? "" : String.valueOf(row.get("code"));
                Instant submitTime = toInstant(row.get("submit_time"));
                finalized.add(new Attempt(submitId, status, timeMs, language, code, submitTime));
            }
            Collections.reverse(finalized);
            return finalized;
        } catch (DataAccessException e) {
            LOG.debug("Skip submission trajectory for uid={} pid={}: {}", uid, problemId, e.getMessage());
            return Collections.emptyList();
        }
    }

    static String formatTrajectory(List<Attempt> chronological, String liveEditorCode) {
        if (chronological == null || chronological.isEmpty()) {
            return null;
        }
        String normalizedCurrent = normalizeCode(liveEditorCode);
        boolean hasLiveEditor = !normalizedCurrent.isEmpty();

        if (chronological.size() == 1 && hasLiveEditor
                && normalizeCode(chronological.get(0).code).equals(normalizedCurrent)) {
            return null;
        }

        StringBuilder timeline = new StringBuilder("判题演变：");
        for (int i = 0; i < chronological.size(); i++) {
            if (i > 0) {
                timeline.append(" -> ");
            }
            Attempt a = chronological.get(i);
            timeline.append('#').append(i + 1).append(' ').append(verdictLabel(a.status));
            if (a.timeMs != null && a.timeMs >= 0) {
                timeline.append('(').append(a.timeMs).append("ms)");
            }
            if (a.submitTime != null) {
                timeline.append('@').append(TIME_FMT.format(a.submitTime.atZone(ZoneId.systemDefault())));
            }
        }

        StringBuilder out = new StringBuilder();
        out.append(timeline);

        int remainingChanges = MAX_DIFF_CHANGE_LINES;
        boolean anyDiff = false;
        for (int i = 1; i < chronological.size() && remainingChanges > 0; i++) {
            Attempt prev = chronological.get(i - 1);
            Attempt curr = chronological.get(i);
            String prevNorm = normalizeCode(prev.code);
            String currNorm = normalizeCode(curr.code);
            if (prevNorm.equals(currNorm)) {
                continue;
            }
            String header = "\n[改动 #" + i + " " + verdictLabel(prev.status)
                    + " -> #" + (i + 1) + " " + verdictLabel(curr.status) + "]";
            DiffResult diff = compactLineDiff(prevNorm, currNorm, remainingChanges);
            if (diff.changedLines > 0) {
                anyDiff = true;
                remainingChanges -= diff.changedLines;
                if (!appendWithinLimit(out, header + "\n" + diff.text)) {
                    break;
                }
            }
        }

        if (hasLiveEditor && remainingChanges > 0) {
            Attempt latest = chronological.get(chronological.size() - 1);
            String latestNorm = normalizeCode(latest.code);
            if (!latestNorm.equals(normalizedCurrent)) {
                String header = "\n[改动 #" + chronological.size() + " " + verdictLabel(latest.status)
                        + " -> 当前编辑器]";
                DiffResult diff = compactLineDiff(latestNorm, normalizedCurrent, remainingChanges);
                if (diff.changedLines > 0) {
                    anyDiff = true;
                    appendWithinLimit(out, header + "\n" + diff.text);
                }
            }
        }

        if (!anyDiff && chronological.size() == 1) {
            return null;
        }
        return out.toString();
    }

    private static boolean appendWithinLimit(StringBuilder target, String block) {
        if (target.length() >= MAX_CONTEXT_CHARS) {
            return false;
        }
        if (target.length() + block.length() <= MAX_CONTEXT_CHARS) {
            target.append(block);
            return true;
        }
        String suffix = "\n...（其余改动已截断）";
        int allowed = MAX_CONTEXT_CHARS - target.length() - suffix.length();
        if (allowed <= 0) {
            return false;
        }
        String slice = block.substring(0, Math.min(allowed, block.length()));
        int lastNewline = slice.lastIndexOf('\n');
        if (lastNewline > 0) {
            slice = slice.substring(0, lastNewline);
        }
        target.append(slice).append(suffix);
        return false;
    }

    static final class DiffResult {
        final String text;
        final int changedLines;

        DiffResult(String text, int changedLines) {
            this.text = text;
            this.changedLines = changedLines;
        }
    }

    static DiffResult compactLineDiff(String oldCode, String newCode, int maxChangedLines) {
        List<String> oldLines = splitLines(oldCode);
        List<String> newLines = splitLines(newCode);
        int m = Math.min(oldLines.size(), MAX_LCS_LINES);
        int n = Math.min(newLines.size(), MAX_LCS_LINES);

        int[][] dp = new int[m + 1][n + 1];
        for (int i = m - 1; i >= 0; i--) {
            String a = oldLines.get(i);
            for (int j = n - 1; j >= 0; j--) {
                if (a.equals(newLines.get(j))) {
                    dp[i][j] = dp[i + 1][j + 1] + 1;
                } else {
                    dp[i][j] = Math.max(dp[i + 1][j], dp[i][j + 1]);
                }
            }
        }

        StringBuilder sb = new StringBuilder();
        int i = 0, j = 0;
        int changed = 0;
        boolean needHeader = true;
        while ((i < m || j < n) && changed < maxChangedLines) {
            if (i < m && j < n && oldLines.get(i).equals(newLines.get(j))) {
                i++;
                j++;
                needHeader = true;
                continue;
            }
            if (needHeader) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append("@@ L").append(i + 1).append(" @@");
                needHeader = false;
            }
            if (i < m && (j == n || dp[i + 1][j] >= dp[i][j + 1])) {
                sb.append('\n').append("- ").append(truncateLine(oldLines.get(i)));
                i++;
                changed++;
            } else if (j < n) {
                sb.append('\n').append("+ ").append(truncateLine(newLines.get(j)));
                j++;
                changed++;
            }
        }

        boolean tailDiffers = hasTailDifference(oldLines, newLines, m, n);
        if (tailDiffers) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append("...（第 ").append(MAX_LCS_LINES).append(" 行后仍有代码改动）");
            if (changed == 0) {
                changed = 1;
            }
        } else if (changed >= maxChangedLines && (i < m || j < n)) {
            sb.append("\n...（更多改动已省略）");
        }
        return new DiffResult(sb.toString(), changed);
    }

    private static boolean hasTailDifference(List<String> oldLines, List<String> newLines, int m, int n) {
        if (oldLines.size() <= MAX_LCS_LINES && newLines.size() <= MAX_LCS_LINES) {
            return false;
        }
        List<String> oldTail = oldLines.subList(m, oldLines.size());
        List<String> newTail = newLines.subList(n, newLines.size());
        return !oldTail.equals(newTail);
    }

    private static String truncateLine(String line) {
        return line.length() > 140 ? line.substring(0, 140) + "..." : line;
    }

    private static List<String> splitLines(String text) {
        if (text == null || text.isEmpty()) {
            return Collections.emptyList();
        }
        return Arrays.asList(text.split("\n", -1));
    }

    static String normalizeCode(String code) {
        if (code == null) {
            return "";
        }
        String unified = code.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = unified.split("\n", -1);
        StringBuilder sb = new StringBuilder(unified.length());
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                sb.append('\n');
            }
            sb.append(rtrim(lines[i]));
        }
        return sb.toString().trim();
    }

    private static String rtrim(String s) {
        int end = s.length();
        while (end > 0 && (s.charAt(end - 1) == ' ' || s.charAt(end - 1) == '\t')) {
            end--;
        }
        return s.substring(0, end);
    }

    static String verdictLabel(int status) {
        return FINALIZED_VERDICTS.getOrDefault(status, "STATUS(" + status + ")");
    }

    private static Integer intVal(Object val) {
        return val instanceof Number ? ((Number) val).intValue() : null;
    }

    private static long longVal(Object val) {
        return val instanceof Number ? ((Number) val).longValue() : 0L;
    }

    private static Instant toInstant(Object val) {
        if (val instanceof Timestamp) {
            return ((Timestamp) val).toInstant();
        }
        if (val instanceof LocalDateTime) {
            return ((LocalDateTime) val).atZone(ZoneId.systemDefault()).toInstant();
        }
        if (val instanceof Date) {
            return ((Date) val).toInstant();
        }
        return null;
    }
}
