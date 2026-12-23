package top.hcode.hoj.manager.oj;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.manager.oj.ai.AiAccessGuard;

import java.sql.PreparedStatement;
import java.util.*;

@Component
public class AlgorithmTrdManager {
    private static final int MAX_TITLE = 160;
    private static final int MAX_CODE = 60000;
    private static final int MAX_NOTES = 8000;
    private static final int MAX_COMPLEXITY = 120;
    private static final Set<String> VISIBILITIES = new HashSet<>(Arrays.asList("PRIVATE", "TEAM"));
    private static final Set<String> LANGUAGES = new HashSet<>(Arrays.asList("cpp", "c", "python", "java", "text"));

    @Autowired private JdbcTemplate jdbc;
    @Autowired(required = false) private SkillTreeManager skillTreeManager;
    @Autowired(required = false) private AiAccessGuard aiAccessGuard;

    public Map<String, Object> list(String uid, String scope, String domainCode, String language, String keyword) {
        requireAccess(uid);
        String normScope = safeUpper(scope);
        if (normScope.isEmpty()) normScope = "ALL";
        String normDomain = safeTrim(domainCode);
        String normLang = normalizeLangFilter(language);
        String kw = safeLower(keyword);

        List<Object> params = new ArrayList<>();
        StringBuilder sql = new StringBuilder(
                "SELECT id, uid, author_name, title, domain_code, topic_code, visibility, language, code, complexity, "
                        + "notes_md, source_doc_id, pinned, gmt_create, gmt_modified FROM algorithm_trd_snippet WHERE ");
        if ("MINE".equals(normScope)) {
            sql.append("uid=?");
            params.add(uid);
        } else if ("TEAM".equals(normScope)) {
            sql.append("visibility='TEAM'");
        } else {
            sql.append("(uid=? OR visibility='TEAM')");
            params.add(uid);
        }
        if (!normDomain.isEmpty()) {
            sql.append(" AND domain_code=?");
            params.add(normDomain);
        }
        if (!normLang.isEmpty()) {
            sql.append(" AND language=?");
            params.add(normLang);
        }
        sql.append(" ORDER BY pinned DESC, domain_code ASC, gmt_modified DESC, id DESC");

        List<Map<String, Object>> rows = jdbc.queryForList(sql.toString(), params.toArray());
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> view = toView(row, uid);
            if (!kw.isEmpty()) {
                String hay = safeLower(String.valueOf(view.get("title")))
                        + " " + safeLower(String.valueOf(view.get("topicCode")))
                        + " " + safeLower(String.valueOf(view.get("notesMd")))
                        + " " + safeLower(String.valueOf(view.get("code")));
                if (!hay.contains(kw)) continue;
            }
            items.add(view);
        }

        List<Object> domains = Collections.emptyList();
        if (skillTreeManager != null) {
            try {
                Object rawDomains = skillTreeManager.getConfig().get("domains");
                if (rawDomains instanceof List) {
                    List<Object> copied = new ArrayList<>();
                    for (Object entry : (List<?>) rawDomains) {
                        copied.add(entry);
                    }
                    domains = copied;
                }
            } catch (Exception ignored) {
                domains = Collections.emptyList();
            }
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("items", items);
        res.put("domains", domains);
        return res;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> create(String uid, String authorName, Map<String, Object> body) {
        requireAccess(uid);
        if (body == null) throw new ObjectiveException(400, "模板内容不能为空");
        String title = safeTrim(asString(body.get("title")));
        String code = asString(body.get("code"));
        if (title.isEmpty() || title.length() > MAX_TITLE) {
            throw new ObjectiveException(400, "模板标题长度需在 1~" + MAX_TITLE + " 字之间");
        }
        if (code == null || code.trim().isEmpty() || code.length() > MAX_CODE) {
            throw new ObjectiveException(400, "模板代码长度需在 1~" + MAX_CODE + " 字符之间");
        }
        String domainCode = clamp(safeTrim(asString(body.get("domainCode"))), 64);
        if (domainCode.isEmpty()) domainCode = "basics";
        String topicCode = clamp(safeTrim(asString(body.get("topicCode"))), 64);
        String visibility = safeUpper(asString(body.get("visibility")));
        if (!VISIBILITIES.contains(visibility)) visibility = "PRIVATE";
        String language = normalizeLang(asString(body.get("language")));
        String complexity = clamp(safeTrim(asString(body.get("complexity"))), MAX_COMPLEXITY);
        String notesMd = clamp(asString(body.get("notesMd")), MAX_NOTES);
        String sourceDocId = clamp(safeTrim(asString(body.get("sourceDocId"))), 64);
        boolean pinned = Boolean.TRUE.equals(body.get("pinned"));
        String safeAuthor = clamp(safeTrim(authorName), 64);

        final String fDomain = domainCode;
        final String fTopic = topicCode;
        final String fVis = visibility;
        final String fLang = language;
        final String fComp = complexity;
        final String fNotes = notesMd;
        final String fDoc = sourceDocId;
        final String fAuthor = safeAuthor;

        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO algorithm_trd_snippet("
                            + "uid, author_name, title, domain_code, topic_code, visibility, language, code, complexity, notes_md, source_doc_id, pinned"
                            + ") VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
                    new String[]{"id"});
            ps.setString(1, uid);
            ps.setString(2, fAuthor);
            ps.setString(3, title);
            ps.setString(4, fDomain);
            ps.setString(5, fTopic);
            ps.setString(6, fVis);
            ps.setString(7, fLang);
            ps.setString(8, code);
            ps.setString(9, fComp);
            ps.setString(10, fNotes);
            ps.setString(11, fDoc);
            ps.setInt(12, pinned ? 1 : 0);
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) throw new ObjectiveException(500, "创建算法模板失败");
        return getById(key.longValue(), uid);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> update(String uid, boolean isAdmin, long id, Map<String, Object> body) {
        requireAccess(uid);
        if (body == null) throw new ObjectiveException(400, "更新内容不能为空");
        Map<String, Object> row = fetchRaw(id);
        String owner = String.valueOf(row.get("uid"));
        if (!uid.equals(owner) && !isAdmin) {
            throw new ObjectiveException(403, "无权修改他人的算法模板");
        }
        String title = body.containsKey("title") ? safeTrim(asString(body.get("title"))) : String.valueOf(row.get("title"));
        String code = body.containsKey("code") ? asString(body.get("code")) : String.valueOf(row.get("code"));
        if (title.isEmpty() || title.length() > MAX_TITLE) {
            throw new ObjectiveException(400, "模板标题长度需在 1~" + MAX_TITLE + " 字之间");
        }
        if (code == null || code.trim().isEmpty() || code.length() > MAX_CODE) {
            throw new ObjectiveException(400, "模板代码长度需在 1~" + MAX_CODE + " 字符之间");
        }
        String domainCode = body.containsKey("domainCode") ? clamp(safeTrim(asString(body.get("domainCode"))), 64) : asString(row.get("domain_code"));
        if (domainCode.isEmpty()) domainCode = "basics";
        String topicCode = body.containsKey("topicCode") ? clamp(safeTrim(asString(body.get("topicCode"))), 64) : asString(row.get("topic_code"));
        String visibility = body.containsKey("visibility") ? safeUpper(asString(body.get("visibility"))) : asString(row.get("visibility"));
        if (!VISIBILITIES.contains(visibility)) visibility = "PRIVATE";
        String language = body.containsKey("language") ? normalizeLang(asString(body.get("language"))) : asString(row.get("language"));
        String complexity = body.containsKey("complexity") ? clamp(safeTrim(asString(body.get("complexity"))), MAX_COMPLEXITY) : asString(row.get("complexity"));
        String notesMd = body.containsKey("notesMd") ? clamp(asString(body.get("notesMd")), MAX_NOTES) : asString(row.get("notes_md"));
        boolean pinned = body.containsKey("pinned")
                ? Boolean.TRUE.equals(body.get("pinned"))
                : isFlagTrue(row.get("pinned"));

        jdbc.update(
                "UPDATE algorithm_trd_snippet SET title=?, domain_code=?, topic_code=?, visibility=?, language=?, code=?, complexity=?, notes_md=?, pinned=? WHERE id=?",
                title, domainCode, topicCode, visibility, language, code, complexity, notesMd, pinned ? 1 : 0, id);
        return getById(id, uid);
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(String uid, boolean isAdmin, long id) {
        requireAccess(uid);
        Map<String, Object> row = fetchRaw(id);
        String owner = String.valueOf(row.get("uid"));
        if (!uid.equals(owner) && !isAdmin) {
            throw new ObjectiveException(403, "无权删除他人的算法模板");
        }
        jdbc.update("DELETE FROM algorithm_trd_snippet WHERE id=?", id);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> forkToMine(String uid, String authorName, long id) {
        requireAccess(uid);
        Map<String, Object> row = fetchRaw(id);
        String owner = String.valueOf(row.get("uid"));
        String visibility = String.valueOf(row.get("visibility"));
        if (!"TEAM".equals(visibility) && !uid.equals(owner)) {
            throw new ObjectiveException(404, "算法模板不存在或不可访问");
        }
        Map<String, Object> copy = new LinkedHashMap<>();
        copy.put("title", row.get("title"));
        copy.put("domainCode", row.get("domain_code"));
        copy.put("topicCode", row.get("topic_code"));
        copy.put("visibility", "PRIVATE");
        copy.put("language", row.get("language"));
        copy.put("code", row.get("code"));
        copy.put("complexity", row.get("complexity"));
        copy.put("notesMd", row.get("notes_md"));
        copy.put("sourceDocId", row.get("source_doc_id"));
        copy.put("pinned", false);
        return create(uid, authorName, copy);
    }

    private void requireAccess(String uid) {
        if (uid == null || uid.trim().isEmpty()) throw new ObjectiveException(401, "请先登录");
        if (aiAccessGuard != null) {
            aiAccessGuard.requireNonContestSilent(uid);
        }
    }

    private Map<String, Object> fetchRaw(long id) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, uid, author_name, title, domain_code, topic_code, visibility, language, code, complexity, "
                        + "notes_md, source_doc_id, pinned, gmt_create, gmt_modified FROM algorithm_trd_snippet WHERE id=?",
                id);
        if (rows.isEmpty()) throw new ObjectiveException(404, "算法模板不存在");
        return rows.get(0);
    }

    private Map<String, Object> getById(long id, String currentUid) {
        return toView(fetchRaw(id), currentUid);
    }

    private Map<String, Object> toView(Map<String, Object> row, String currentUid) {
        String owner = String.valueOf(row.get("uid"));
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", ((Number) row.get("id")).longValue());
        v.put("uid", owner);
        v.put("mine", currentUid.equals(owner));
        v.put("authorName", asString(row.get("author_name")));
        v.put("title", asString(row.get("title")));
        v.put("domainCode", asString(row.get("domain_code")));
        v.put("topicCode", asString(row.get("topic_code")));
        v.put("visibility", asString(row.get("visibility")));
        v.put("language", asString(row.get("language")));
        v.put("code", asString(row.get("code")));
        v.put("complexity", asString(row.get("complexity")));
        v.put("notesMd", asString(row.get("notes_md")));
        v.put("sourceDocId", asString(row.get("source_doc_id")));
        v.put("pinned", isFlagTrue(row.get("pinned")));
        v.put("gmtCreate", row.get("gmt_create"));
        v.put("gmtModified", row.get("gmt_modified"));
        return v;
    }

    private static String normalizeLang(String raw) {
        String token = safeLower(raw);
        if ("c++".equals(token) || "cc".equals(token) || "cxx".equals(token) || "cpp".equals(token)) return "cpp";
        if ("py".equals(token) || "python3".equals(token) || "python".equals(token)) return "python";
        if ("c".equals(token)) return "c";
        if ("java".equals(token)) return "java";
        return LANGUAGES.contains(token) ? token : "cpp";
    }

    private static String normalizeLangFilter(String raw) {
        String token = safeLower(raw);
        if (token.isEmpty()) return "";
        return normalizeLang(token);
    }

    private static boolean isFlagTrue(Object obj) {
        return Boolean.TRUE.equals(obj) || (obj instanceof Number && ((Number) obj).intValue() != 0);
    }

    private static String clamp(String s, int max) {
        if (s == null) return "";
        return s.length() > max ? s.substring(0, max) : s;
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
