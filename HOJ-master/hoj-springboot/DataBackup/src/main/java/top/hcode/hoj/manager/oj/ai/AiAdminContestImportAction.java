package top.hcode.hoj.manager.oj.ai;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.manager.oj.external.RemoteContestImportManager;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class AiAdminContestImportAction {
    private static final Pattern ACTION_WORDS = Pattern.compile("(导入|拉取|拉进|搬运|同步)");
    private static final Pattern OBJECT_WORDS = Pattern.compile("(比赛|区域赛|省赛|邀请赛|训练|icpc|ccpc|atcoder|codeforces|\\bcf\\b|qoj|abc\\d+|arc\\d+|agc\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern ATCODER_ID = Pattern.compile("\\b(abc|arc|agc|ahc)\\s*(\\d{3,4})\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern CF_ID = Pattern.compile("(?:codeforces|cf)\\s*#?\\s*(\\d{3,5})", Pattern.CASE_INSENSITIVE);
    private static final Pattern QOJ_ID = Pattern.compile("qoj\\s*#?\\s*(\\d{2,6})", Pattern.CASE_INSENSITIVE);
    private static final Pattern NOISE_PHRASES = Pattern.compile(
            "(请|帮我|麻烦|把|将|给|导入到|导入为|导入成|拉取到|拉取为|拉进|搬运到|同步到|导入|拉取|搬运|同步"
                    + "|比赛里面|比赛里|比赛中|训练里面|训练里|训练中|到比赛|为比赛|成比赛|到训练|为训练|成训练"
                    + "|我自己设置.*?时间|自己设置.*?时间|开始时间和结束时间|设置开始时间|设置结束时间|谢谢|一下|吧|啊|呀|，|,|。|\\.|！|!|：|:)");

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired(required = false)
    private RemoteContestImportManager importer;

    public boolean isProblemAdmin(String uid) {
        if (uid == null || uid.trim().isEmpty()) return false;
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_role ur JOIN role r ON r.id=ur.role_id "
                        + "WHERE ur.uid=? AND r.role IN ('root','admin','problem_admin')",
                Integer.class, uid);
        return count != null && count > 0;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> tryHandle(String uid, String text, String historyToken) {
        if (importer == null || text == null || text.trim().isEmpty()) return null;
        if (!isProblemAdmin(uid)) return null;
        Intent intent = parseIntent(text);
        if (intent == null) return null;

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("historyToken", historyToken);
        response.put("modelUsed", false);

        try {
            Map<String, Object> searchRes = importer.search(intent.source, intent.keyword);
            List<Map<String, Object>> rawItems = (List<Map<String, Object>>) searchRes.get("items");
            List<Map<String, Object>> candidates = new ArrayList<>();
            if (rawItems != null) {
                for (int i = 0; i < Math.min(10, rawItems.size()); i++) {
                    candidates.add(rawItems.get(i));
                }
            }
            if (candidates.isEmpty()) {
                response.put("content", "已识别为管理员导入请求（来源：" + intent.source
                        + "，关键词：「" + intent.keyword + "」），但暂未找到匹配场次。你可以换用英文赛站名、年份或比赛编号重试，或在后台「一键导入比赛 / 训练」弹窗中手动检索。");
                return response;
            }
            Map<String, Object> first = candidates.get(0);
            Map<String, Object> previewReq = new LinkedHashMap<>();
            previewReq.put("source", intent.source);
            previewReq.put("contestKey", first.get("contestKey"));
            Map<String, Object> preview = importer.preview(previewReq);

            Map<String, Object> draft = new LinkedHashMap<>();
            draft.put("source", intent.source);
            draft.put("contestKey", preview.get("contestKey"));
            draft.put("targetType", intent.targetType);
            draft.put("title", preview.get("title"));
            draft.put("durationSeconds", preview.get("durationSeconds"));
            draft.put("problemCount", preview.get("problemCount"));
            draft.put("hasGhostBoard", Boolean.TRUE.equals(preview.get("hasGhostBoard")));
            draft.put("directFetchSupported", Boolean.TRUE.equals(preview.get("directFetchSupported")));
            draft.put("includeGhostBoard", Boolean.TRUE.equals(preview.get("hasGhostBoard")));
            draft.put("candidates", candidates);

            response.put("contestImportDraft", draft);
            response.put("content", "已找到匹配的场次「" + preview.get("title") + "」（"
                    + preview.get("problemCount") + " 题"
                    + (Boolean.TRUE.equals(preview.get("hasGhostBoard")) ? "，支持同步正式赛 Ghost 榜单" : "")
                    + "）。为避免误建，尚未写入数据库。请在下方确认卡片中设置"
                    + ("CONTEST".equals(intent.targetType) ? "开始/结束时间" : "训练名称")
                    + "后点击「确认导入」。");
            return response;
        } catch (ObjectiveException e) {
            response.put("content", "检索比赛失败：" + e.getMessage());
            return response;
        }
    }

    static Intent parseIntent(String text) {
        if (text == null) return null;
        String trimmed = text.trim();
        if (!ACTION_WORDS.matcher(trimmed).find() || !OBJECT_WORDS.matcher(trimmed).find()) {
            return null;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        boolean wantsTraining = trimmed.contains("训练") && !trimmed.contains("比赛");
        String targetType = wantsTraining ? "TRAINING" : "CONTEST";

        Matcher ac = ATCODER_ID.matcher(trimmed);
        if (ac.find()) {
            return new Intent("ATCODER", (ac.group(1) + ac.group(2)).toLowerCase(Locale.ROOT), targetType);
        }
        if (lower.contains("atcoder")) {
            return new Intent("ATCODER", cleanKeyword(trimmed), targetType);
        }
        Matcher cf = CF_ID.matcher(trimmed);
        if (cf.find()) {
            return new Intent("CODEFORCES", cf.group(1), targetType);
        }
        if (lower.contains("codeforces") || Pattern.compile("\\bcf\\b", Pattern.CASE_INSENSITIVE).matcher(trimmed).find()) {
            return new Intent("CODEFORCES", cleanKeyword(trimmed), targetType);
        }
        Matcher qoj = QOJ_ID.matcher(trimmed);
        if (qoj.find()) {
            return new Intent("QOJ", qoj.group(1), targetType);
        }
        if (lower.contains("qoj")) {
            return new Intent("QOJ", cleanKeyword(trimmed), targetType);
        }
        String kw = cleanKeyword(trimmed);
        if (kw.isEmpty()) return null;
        return new Intent("XCPCIO", kw, targetType);
    }

    private static String cleanKeyword(String text) {
        String cleaned = NOISE_PHRASES.matcher(text).replaceAll(" ");
        cleaned = cleaned.replaceAll("\\s+", " ").trim();
        return cleaned;
    }

    static final class Intent {
        final String source;
        final String keyword;
        final String targetType;

        Intent(String source, String keyword, String targetType) {
            this.source = source;
            this.keyword = keyword;
            this.targetType = targetType;
        }
    }
}
