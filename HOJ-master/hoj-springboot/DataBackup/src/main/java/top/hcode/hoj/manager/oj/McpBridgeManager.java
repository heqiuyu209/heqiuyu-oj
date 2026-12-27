package top.hcode.hoj.manager.oj;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.manager.admin.datascreen.DataScreenManager;
import top.hcode.hoj.manager.oj.UserApiTokenManager.TokenPrincipal;
import top.hcode.hoj.manager.oj.ai.KnowledgeManager;
import top.hcode.hoj.pojo.dto.KnowledgeDTO;

import java.util.*;

@Component
@Slf4j(topic = "hoj")
public class McpBridgeManager {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private SkillTreeManager skillTreeManager;
    @Autowired private LearningReviewNoteManager reviewNoteManager;
    @Autowired private AlgorithmTrdManager trdManager;
    @Autowired(required = false) private KnowledgeManager knowledgeManager;
    @Autowired(required = false) private DataScreenManager dataScreenManager;

    public Map<String, Object> whoami(TokenPrincipal principal) {
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("uid", principal.uid);
        res.put("username", principal.username);
        res.put("scope", principal.scope);
        res.put("admin", principal.admin);
        return res;
    }

    public Map<String, Object> getProblem(TokenPrincipal principal, String problemId) {
        if (problemId == null || problemId.trim().isEmpty()) {
            throw new ObjectiveException(400, "缺少题号 problemId");
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, problem_id, title, time_limit, memory_limit, description, input, output, examples, hint, difficulty, rating "
                        + "FROM problem WHERE problem_id=? AND auth=1 AND (is_group=0 OR is_group IS NULL) LIMIT 1",
                problemId.trim());
        if (rows.isEmpty()) throw new ObjectiveException(404, "未找到该公开题目");
        Map<String, Object> row = rows.get(0);
        long pid = ((Number) row.get("id")).longValue();
        List<String> tags = jdbc.queryForList(
                "SELECT t.name FROM problem_tag pt JOIN tag t ON t.id=pt.tid WHERE pt.pid=? AND t.gid IS NULL",
                String.class, pid);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", pid);
        out.put("problemId", row.get("problem_id"));
        out.put("title", row.get("title"));
        out.put("timeLimitMs", row.get("time_limit"));
        out.put("memoryLimitMb", row.get("memory_limit"));
        out.put("description", row.get("description"));
        out.put("input", row.get("input"));
        out.put("output", row.get("output"));
        out.put("examples", row.get("examples"));
        out.put("hint", row.get("hint"));
        out.put("difficulty", row.get("difficulty"));
        out.put("rating", row.get("rating"));
        out.put("tags", tags);
        return out;
    }

    public List<Map<String, Object>> listMySubmissions(TokenPrincipal principal, String problemId, int limit) {
        int safeLimit = Math.min(30, Math.max(1, limit <= 0 ? 10 : limit));
        String pid = problemId == null ? "" : problemId.trim();
        String sql = "SELECT j.submit_id, p.problem_id, p.title, j.status, j.language, j.time, j.memory, j.submit_time "
                + "FROM judge j JOIN problem p ON p.id=j.pid "
                + "WHERE j.uid=? AND j.cid=0 AND p.auth=1 "
                + (pid.isEmpty() ? "" : "AND p.problem_id=? ")
                + "ORDER BY j.submit_time DESC LIMIT ?";
        Object[] args = pid.isEmpty()
                ? new Object[]{principal.uid, safeLimit}
                : new Object[]{principal.uid, pid, safeLimit};
        return jdbc.queryForList(sql, args);
    }

    public Map<String, Object> getSkillTree(TokenPrincipal principal) {
        return skillTreeManager.skillTree(principal.uid);
    }

    public Map<String, Object> searchKnowledge(TokenPrincipal principal, String query, int topK) {
        String q = query == null ? "" : query.trim();
        if (q.isEmpty()) throw new ObjectiveException(400, "查询词 query 不能为空");
        int k = Math.min(10, Math.max(1, topK <= 0 ? 5 : topK));
        if (knowledgeManager != null) {
            try {
                KnowledgeDTO.Search dto = new KnowledgeDTO.Search();
                dto.setQuery(q);
                dto.setTopK(k);
                return knowledgeManager.viewForTrustedPrincipal(
                        knowledgeManager.retrieveForTrustedPrincipal(principal.uid, principal.admin, dto),
                        principal.admin);
            } catch (ObjectiveException e) {
                if (e.getStatus() == 403 || e.getStatus() == 401) throw e;
            } catch (Exception e) {
                log.warn("MCP knowledge search fell back to title lookup ({})", e.getClass().getSimpleName());
            }
        }
        String like = "%" + q + "%";
        List<Map<String, Object>> docs = jdbc.queryForList(
                "SELECT d.id AS documentId, d.title, d.published_version AS version, v.format "
                        + "FROM knowledge_document d "
                        + "JOIN knowledge_version v ON v.document_id=d.id AND v.version=d.published_version "
                        + "WHERE d.visibility='PUBLIC' AND d.published_version IS NOT NULL AND d.state='ACTIVE' "
                        + "AND d.title LIKE ? ORDER BY d.updated_at DESC LIMIT ?",
                like, k);
        Map<String, Object> fallback = new LinkedHashMap<>();
        fallback.put("mode", "TITLE_FALLBACK");
        fallback.put("items", docs);
        return fallback;
    }

    public Map<String, Object> listReviewNotes(TokenPrincipal principal, String keyword, String tag, String linkType, int limit) {
        return reviewNoteManager.list(principal.uid, keyword, tag, linkType, "", 1, Math.min(50, Math.max(1, limit <= 0 ? 20 : limit)));
    }

    public Map<String, Object> createReviewNote(TokenPrincipal principal, Map<String, Object> body) {
        Map<String, Object> payload = body == null ? new LinkedHashMap<String, Object>() : new LinkedHashMap<String, Object>(body);
        payload.put("sourceKind", "MCP");
        return reviewNoteManager.create(principal.uid, payload);
    }

    public Map<String, Object> listTrd(TokenPrincipal principal, String scope, String domainCode, String language, String keyword) {
        return trdManager.list(principal.uid, scope, domainCode, language, keyword);
    }

    public Map<String, Object> createTrd(TokenPrincipal principal, Map<String, Object> body) {
        return trdManager.create(principal.uid, principal.username, body);
    }

    public Map<String, Object> adminCohortWeakness(TokenPrincipal principal, Integer days, Integer grade) {
        if (dataScreenManager == null) throw new ObjectiveException(503, "数据大屏服务不可用");
        return dataScreenManager.getDataScreenInfo(days, grade);
    }
}
