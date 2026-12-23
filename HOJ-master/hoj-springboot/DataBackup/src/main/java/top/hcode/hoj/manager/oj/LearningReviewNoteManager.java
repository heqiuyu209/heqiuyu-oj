package top.hcode.hoj.manager.oj;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.manager.oj.ai.AiAccessGuard;

import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j(topic = "hoj")
@Component
public class LearningReviewNoteManager {
    private static final int MAX_TITLE = 160;
    private static final int MAX_CONTENT = 50000;
    private static final int MAX_TAGS = 12;
    private static final int MAX_LINKS = 24;
    private static final long SEVEN_DAYS_MS = 7L * 24L * 3600L * 1000L;

    private static final Set<String> SOURCE_KINDS = new HashSet<>(Arrays.asList(
            "MANUAL", "PROBLEM", "VP", "CONTEST", "MCP"
    ));
    private static final Set<String> LINK_TYPES = new HashSet<>(Arrays.asList(
            "problem", "doc", "vp", "topic"
    ));
    private static final Pattern FENCE_PATTERN = Pattern.compile("```[\\s\\S]*?```");
    private static final Pattern INLINE_CODE_PATTERN = Pattern.compile("`[^`\\n]*`");
    private static final Pattern TAG_PATTERN = Pattern.compile("(?<![\\w\\u4e00-\\u9fa5/])#([\\w\\u4e00-\\u9fa5-]{1,32})");
    private static final Pattern LINK_PATTERN = Pattern.compile("@(problem|doc|vp|topic):([A-Za-z0-9_.-]{1,64})");

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    @Autowired(required = false) private AiAccessGuard aiAccessGuard;

    static List<String> extractTags(String contentMd, List<String> explicitTags) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        if (explicitTags != null) {
            for (String raw : explicitTags) {
                if (raw == null) continue;
                String cleaned = raw.trim().replaceFirst("^#+", "").trim();
                if (!cleaned.isEmpty() && cleaned.length() <= 32) {
                    result.add(cleaned);
                    if (result.size() >= MAX_TAGS) return new ArrayList<>(result);
                }
            }
        }
        String text = stripCode(contentMd);
        Matcher matcher = TAG_PATTERN.matcher(text);
        while (matcher.find()) {
            String tag = matcher.group(1).trim();
            if (!tag.isEmpty()) {
                result.add(tag);
                if (result.size() >= MAX_TAGS) break;
            }
        }
        return new ArrayList<>(result);
    }

    static List<Map<String, String>> extractLinks(String contentMd, List<Map<String, String>> explicitLinks) {
        Map<String, Map<String, String>> dedup = new LinkedHashMap<>();
        if (explicitLinks != null) {
            for (Map<String, String> item : explicitLinks) {
                if (item == null) continue;
                String type = safeLower(item.get("type"));
                String ref = safeTrim(item.get("ref"));
                if (!LINK_TYPES.contains(type) || ref.isEmpty() || ref.length() > 64) continue;
                String label = safeTrim(item.get("label"));
                addLink(dedup, type, ref, label.isEmpty() ? ref : label);
                if (dedup.size() >= MAX_LINKS) return new ArrayList<>(dedup.values());
            }
        }
        String text = stripCode(contentMd);
        Matcher matcher = LINK_PATTERN.matcher(text);
        while (matcher.find()) {
            String type = matcher.group(1).toLowerCase(Locale.ROOT);
            String ref = matcher.group(2);
            addLink(dedup, type, ref, ref);
            if (dedup.size() >= MAX_LINKS) break;
        }
        return new ArrayList<>(dedup.values());
    }

    private static void addLink(Map<String, Map<String, String>> target, String type, String ref, String label) {
        String key = type + ":" + ref;
        if (target.containsKey(key)) return;
        Map<String, String> entry = new LinkedHashMap<>();
        entry.put("type", type);
        entry.put("ref", ref);
        entry.put("label", label.length() > 80 ? label.substring(0, 80) : label);
        target.put(key, entry);
    }

    private static String stripCode(String contentMd) {
        if (contentMd == null || contentMd.isEmpty()) return "";
        String stripped = FENCE_PATTERN.matcher(contentMd).replaceAll(" ");
        return INLINE_CODE_PATTERN.matcher(stripped).replaceAll(" ");
    }

    public Map<String, Object> list(String uid, String keyword, String tag, String linkType, String linkRef, int page, int limit) {
        return queryList(uid, keyword, tag, linkType, linkRef, page, limit).response;
    }

    private ListResult queryList(String uid, String keyword, String tag, String linkType, String linkRef, int page, int limit) {
        requireUid(uid);
        int safePage = Math.max(1, page);
        int safeLimit = Math.min(100, Math.max(1, limit <= 0 ? 20 : limit));
        String kw = safeLower(keyword);
        String tagFilter = safeTrim(tag).replaceFirst("^#+", "");
        String lType = safeLower(linkType);
        String lRef = safeTrim(linkRef);

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, uid, title, content_md, source_kind, source_ref, tags_json, links_json, pinned, gmt_create, gmt_modified "
                        + "FROM learning_review_note WHERE uid=? ORDER BY pinned DESC, gmt_modified DESC, id DESC",
                uid);

        LinkedHashSet<String> allTags = new LinkedHashSet<>();
        List<Map<String, Object>> matched = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            NoteRecord record = toRecord(row);
            allTags.addAll(record.tags);

            if (!kw.isEmpty()) {
                String haystack = (safeLower(String.valueOf(record.view.get("title"))) + " " + safeLower(String.valueOf(record.view.get("contentMd"))));
                if (!haystack.contains(kw)) continue;
            }
            if (!tagFilter.isEmpty() && !record.tags.contains(tagFilter)) continue;
            if (!lType.isEmpty() && LINK_TYPES.contains(lType)) {
                boolean hit = false;
                for (Map<String, String> link : record.links) {
                    if (lType.equals(link.get("type")) && (lRef.isEmpty() || lRef.equalsIgnoreCase(link.get("ref")))) {
                        hit = true;
                        break;
                    }
                }
                if (!hit) continue;
            }
            matched.add(record.view);
        }

        int from = Math.min(matched.size(), (safePage - 1) * safeLimit);
        int to = Math.min(matched.size(), from + safeLimit);
        List<Map<String, Object>> pageItems = new ArrayList<>(matched.subList(from, to));
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("items", pageItems);
        res.put("total", matched.size());
        res.put("allTags", new ArrayList<>(allTags));
        return new ListResult(pageItems, res);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> create(String uid, Map<String, Object> body) {
        requireUid(uid);
        if (body == null) throw new ObjectiveException(400, "笔记内容不能为空");
        String title = safeTrim(asString(body.get("title")));
        String contentMd = asString(body.get("contentMd"));
        if (title.isEmpty() || title.length() > MAX_TITLE) {
            throw new ObjectiveException(400, "标题长度需在 1~" + MAX_TITLE + " 字之间");
        }
        if (contentMd == null || contentMd.trim().isEmpty() || contentMd.length() > MAX_CONTENT) {
            throw new ObjectiveException(400, "正文长度需在 1~" + MAX_CONTENT + " 字之间");
        }
        String sourceKind = safeUpper(asString(body.get("sourceKind")));
        if (sourceKind.isEmpty() || !SOURCE_KINDS.contains(sourceKind)) sourceKind = "MANUAL";
        String sourceRef = safeTrim(asString(body.get("sourceRef")));
        if (sourceRef.length() > 128) sourceRef = sourceRef.substring(0, 128);
        boolean pinned = Boolean.TRUE.equals(body.get("pinned"));

        List<String> tags = extractTags(contentMd, readStringList(body.get("tags")));
        List<Map<String, String>> links = extractLinks(contentMd, readLinkList(body.get("links")));
        String tagsJson = writeJson(tags);
        String linksJson = writeJson(links);
        final String fSourceKind = sourceKind;
        final String fSourceRef = sourceRef;

        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO learning_review_note(uid, title, content_md, source_kind, source_ref, tags_json, links_json, pinned) "
                            + "VALUES(?,?,?,?,?,?,?,?)",
                    new String[]{"id"});
            ps.setString(1, uid);
            ps.setString(2, title);
            ps.setString(3, contentMd);
            ps.setString(4, fSourceKind);
            ps.setString(5, fSourceRef);
            ps.setString(6, tagsJson);
            ps.setString(7, linksJson);
            ps.setInt(8, pinned ? 1 : 0);
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) throw new ObjectiveException(500, "创建复盘笔记失败");
        return getByIdOwned(uid, key.longValue());
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> update(String uid, long id, Map<String, Object> body) {
        requireUid(uid);
        if (body == null) throw new ObjectiveException(400, "更新内容不能为空");
        NoteRecord existingRecord = getRecordOwned(uid, id);
        Map<String, Object> existing = existingRecord.view;
        String title = body.containsKey("title") ? safeTrim(asString(body.get("title"))) : String.valueOf(existing.get("title"));
        String contentMd = body.containsKey("contentMd") ? asString(body.get("contentMd")) : String.valueOf(existing.get("contentMd"));
        if (title.isEmpty() || title.length() > MAX_TITLE) {
            throw new ObjectiveException(400, "标题长度需在 1~" + MAX_TITLE + " 字之间");
        }
        if (contentMd == null || contentMd.trim().isEmpty() || contentMd.length() > MAX_CONTENT) {
            throw new ObjectiveException(400, "正文长度需在 1~" + MAX_CONTENT + " 字之间");
        }
        boolean pinned = body.containsKey("pinned")
                ? Boolean.TRUE.equals(body.get("pinned"))
                : Boolean.TRUE.equals(existing.get("pinned"));

        List<String> explicitTags = body.containsKey("tags") ? readStringList(body.get("tags")) : Collections.<String>emptyList();
        List<Map<String, String>> explicitLinks = body.containsKey("links") ? readLinkList(body.get("links")) : existingRecord.links;
        List<String> tags = extractTags(contentMd, explicitTags);
        List<Map<String, String>> links = extractLinks(contentMd, explicitLinks);

        int updated = jdbc.update(
                "UPDATE learning_review_note SET title=?, content_md=?, tags_json=?, links_json=?, pinned=? WHERE id=? AND uid=?",
                title, contentMd, writeJson(tags), writeJson(links), pinned ? 1 : 0, id, uid);
        if (updated != 1) throw new ObjectiveException(404, "复盘笔记不存在");
        return getByIdOwned(uid, id);
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(String uid, long id) {
        requireUid(uid);
        int deleted = jdbc.update("DELETE FROM learning_review_note WHERE id=? AND uid=?", id, uid);
        if (deleted != 1) throw new ObjectiveException(404, "复盘笔记不存在");
    }

    public List<Map<String, Object>> backlinks(String uid, String linkType, String linkRef) {
        requireUid(uid);
        String type = safeLower(linkType);
        String ref = safeTrim(linkRef);
        if (!LINK_TYPES.contains(type) || ref.isEmpty()) {
            throw new ObjectiveException(400, "无效的引用类型或目标编号");
        }
        return queryList(uid, "", "", type, ref, 1, 50).items;
    }

    public Map<String, Object> proactiveSuggestions(String uid) {
        requireUid(uid);
        if (aiAccessGuard != null) {
            try {
                aiAccessGuard.requireNonContestSilent(uid);
            } catch (ObjectiveException e) {
                Map<String, Object> blocked = new LinkedHashMap<>();
                blocked.put("contestBlocked", true);
                blocked.put("suggestions", Collections.emptyList());
                return blocked;
            }
        }
        long nowMs = System.currentTimeMillis();
        Timestamp since = new Timestamp(nowMs - SEVEN_DAYS_MS);
        Timestamp nowTs = new Timestamp(nowMs);
        List<Map<String, Object>> suggestions = new ArrayList<>();

        Set<String> reviewedVps = reviewedRefs(uid, "VP");
        Set<String> reviewedProblems = reviewedRefs(uid, "PROBLEM");

        try {
            List<Map<String, Object>> vps = jdbc.queryForList(
                    "SELECT r.id, r.cid, r.tid, r.ends_at, c.title AS contest_title "
                            + "FROM contest_virtual_run r "
                            + "LEFT JOIN contest c ON c.id=r.cid "
                            + "WHERE r.uid=? AND r.ends_at>=? AND r.ends_at<? "
                            + "ORDER BY r.ends_at DESC LIMIT 6",
                    uid, since, nowTs);
            int addedVp = 0;
            for (Map<String, Object> vp : vps) {
                if (addedVp >= 2) break;
                String ref = String.valueOf(vp.get("id"));
                if (reviewedVps.contains(ref)) continue;
                String title = vp.get("contest_title") == null ? ("VP #" + ref) : String.valueOf(vp.get("contest_title"));
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("kind", "VP");
                item.put("ref", ref);
                item.put("title", title);
                item.put("reason", "近期已结束虚拟赛，尚未生成复盘笔记");
                item.put("draftTitle", title + " 赛后复盘");
                item.put("draftContent", "## 赛后复盘 @vp:" + ref + "\n\n#VP复盘\n\n### 卡住的题目与原因\n- \n\n### 下一步补题计划\n- ");
                item.put("tags", Collections.singletonList("VP复盘"));
                item.put("links", Collections.singletonList(linkMap("vp", ref, title)));
                suggestions.add(item);
                addedVp++;
            }
        } catch (Exception e) {
            log.debug("Skip VP proactive suggestions: {}", e.getMessage());
        }

        try {
            List<Map<String, Object>> stuck = jdbc.queryForList(
                    "SELECT p.problem_id, p.title, COUNT(*) AS fail_cnt "
                            + "FROM judge j JOIN problem p ON p.id=j.pid "
                            + "WHERE j.uid=? AND j.cid=0 AND j.submit_time>=? AND j.status<>0 AND p.auth=1 "
                            + "GROUP BY p.problem_id, p.title "
                            + "HAVING COUNT(*)>=3 "
                            + "ORDER BY fail_cnt DESC LIMIT 6",
                    uid, since);
            int addedProb = 0;
            for (Map<String, Object> row : stuck) {
                if (addedProb >= 2) break;
                String pid = String.valueOf(row.get("problem_id"));
                if (reviewedProblems.contains(pid)) continue;
                String title = String.valueOf(row.get("title"));
                long failCnt = ((Number) row.get("fail_cnt")).longValue();
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("kind", "PROBLEM");
                item.put("ref", pid);
                item.put("title", pid + " · " + title);
                item.put("reason", "近 7 天累计未通过 " + failCnt + " 次，建议记录卡点");
                item.put("draftTitle", pid + " " + title + " 踩坑复盘");
                item.put("draftContent", "## 踩坑复盘 @problem:" + pid + "\n\n#错题复盘\n\n### 我的错误思路 / Bug\n- \n\n### 关键性质与正确做法\n- ");
                item.put("tags", Collections.singletonList("错题复盘"));
                item.put("links", Collections.singletonList(linkMap("problem", pid, pid)));
                suggestions.add(item);
                addedProb++;
            }
        } catch (Exception e) {
            log.debug("Skip problem proactive suggestions: {}", e.getMessage());
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("contestBlocked", false);
        res.put("suggestions", suggestions);
        return res;
    }

    private Set<String> reviewedRefs(String uid, String sourceKind) {
        try {
            List<String> refs = jdbc.queryForList(
                    "SELECT source_ref FROM learning_review_note WHERE uid=? AND source_kind=? AND source_ref<>''",
                    String.class, uid, sourceKind);
            return new HashSet<>(refs);
        } catch (Exception e) {
            return Collections.emptySet();
        }
    }

    private Map<String, Object> getByIdOwned(String uid, long id) {
        return getRecordOwned(uid, id).view;
    }

    private NoteRecord getRecordOwned(String uid, long id) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, uid, title, content_md, source_kind, source_ref, tags_json, links_json, pinned, gmt_create, gmt_modified "
                        + "FROM learning_review_note WHERE id=? AND uid=?",
                id, uid);
        if (rows.isEmpty()) throw new ObjectiveException(404, "复盘笔记不存在");
        return toRecord(rows.get(0));
    }

    private NoteRecord toRecord(Map<String, Object> row) {
        List<String> tags = readJsonList(row.get("tags_json"), new TypeReference<List<String>>() {});
        List<Map<String, String>> links = readJsonList(row.get("links_json"), new TypeReference<List<Map<String, String>>>() {});
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", ((Number) row.get("id")).longValue());
        view.put("title", row.get("title"));
        view.put("contentMd", row.get("content_md"));
        view.put("sourceKind", row.get("source_kind"));
        view.put("sourceRef", row.get("source_ref") == null ? "" : row.get("source_ref"));
        view.put("tags", tags);
        view.put("links", links);
        Object pinnedObj = row.get("pinned");
        view.put("pinned", Boolean.TRUE.equals(pinnedObj) || (pinnedObj instanceof Number && ((Number) pinnedObj).intValue() != 0));
        view.put("gmtCreate", row.get("gmt_create"));
        view.put("gmtModified", row.get("gmt_modified"));
        return new NoteRecord(view, tags, links);
    }

    private static final class NoteRecord {
        final Map<String, Object> view;
        final List<String> tags;
        final List<Map<String, String>> links;

        NoteRecord(Map<String, Object> view, List<String> tags, List<Map<String, String>> links) {
            this.view = view;
            this.tags = tags;
            this.links = links;
        }
    }

    private static final class ListResult {
        final List<Map<String, Object>> items;
        final Map<String, Object> response;

        ListResult(List<Map<String, Object>> items, Map<String, Object> response) {
            this.items = items;
            this.response = response;
        }
    }

    private Map<String, String> linkMap(String type, String ref, String label) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("type", type);
        m.put("ref", ref);
        m.put("label", label);
        return m;
    }

    private void requireUid(String uid) {
        if (uid == null || uid.trim().isEmpty()) throw new ObjectiveException(401, "请先登录");
    }

    private String writeJson(Object obj) {
        try {
            return json.writeValueAsString(obj);
        } catch (Exception e) {
            throw new ObjectiveException(500, "序列化笔记元数据失败");
        }
    }

    private <T> List<T> readJsonList(Object raw, TypeReference<List<T>> type) {
        if (raw == null) return Collections.emptyList();
        String s = String.valueOf(raw).trim();
        if (s.isEmpty()) return Collections.emptyList();
        try {
            List<T> parsed = json.readValue(s, type);
            return parsed == null ? Collections.<T>emptyList() : parsed;
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    private List<String> readStringList(Object raw) {
        if (!(raw instanceof List)) return Collections.emptyList();
        List<String> out = new ArrayList<>();
        for (Object o : (List<?>) raw) {
            if (o != null) out.add(String.valueOf(o));
        }
        return out;
    }

    private List<Map<String, String>> readLinkList(Object raw) {
        if (!(raw instanceof List)) return Collections.emptyList();
        List<Map<String, String>> out = new ArrayList<>();
        for (Object o : (List<?>) raw) {
            if (o instanceof Map) {
                Map<?, ?> src = (Map<?, ?>) o;
                Map<String, String> entry = new LinkedHashMap<>();
                entry.put("type", asString(src.get("type")));
                entry.put("ref", asString(src.get("ref")));
                entry.put("label", asString(src.get("label")));
                out.add(entry);
            }
        }
        return out;
    }

    private static String asString(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    private static String safeTrim(String s) {
        return s == null ? "" : s.trim();
    }

    private static String safeLower(String s) {
        return safeTrim(s).toLowerCase(Locale.ROOT);
    }

    private static String safeUpper(String s) {
        return safeTrim(s).toUpperCase(Locale.ROOT);
    }
}
