package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.pojo.dto.AiAuthorDTO;

import java.util.*;

/**
 * Admin problem-authoring AI agent manager (V1: similarity search & structured drafting).
 */
@Component
public class AiProblemAuthorManager {
    private static final int MAX_SIMILAR_RESULTS = 10;
    private static final int DRAFT_OUTPUT_TOKENS = 6144;
    private static final String DEFAULT_LANG = "C++ 17 With O2";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private AiProviderClient provider;
    @Autowired private AiSecretStore secrets;
    @Autowired private AiSharedModelService sharedModels;
    @Autowired(required = false) private AiAccessGuard access;
    @Autowired private ObjectMapper json;

    public Map<String, Object> findSimilar(AiAuthorDTO.SimilarReq req) {
        String rawKeyword = req == null ? "" : safe(req.getKeyword());
        String rawIdea = req == null ? "" : safe(req.getIdea());
        List<String> tags = req == null || req.getTags() == null ? Collections.emptyList() : req.getTags();

        Set<String> terms = new LinkedHashSet<>();
        addTokens(terms, rawKeyword);
        addTokens(terms, rawIdea);
        for (String tag : tags) {
            String t = safe(tag);
            if (!t.isEmpty()) terms.add(t);
        }

        List<Map<String, Object>> candidates = new ArrayList<>();
        Set<Long> seen = new HashSet<>();

        if (!terms.isEmpty()) {
            List<String> likeTerms = new ArrayList<>();
            for (String term : terms) {
                if (term.length() >= 2 && likeTerms.size() < 6) {
                    likeTerms.add(term);
                }
            }
            if (!likeTerms.isEmpty()) {
                StringBuilder sql = new StringBuilder(
                        "SELECT p.id, p.problem_id, p.title, p.rating, p.auth "
                                + "FROM problem p WHERE p.is_group = 0 AND (");
                List<Object> params = new ArrayList<>();
                for (int i = 0; i < likeTerms.size(); i++) {
                    if (i > 0) sql.append(" OR ");
                    sql.append("p.title LIKE ? OR p.problem_id LIKE ?");
                    String like = "%" + likeTerms.get(i) + "%";
                    params.add(like);
                    params.add(like);
                }
                sql.append(") ORDER BY p.id DESC LIMIT 20");
                for (Map<String, Object> row : jdbc.queryForList(sql.toString(), params.toArray())) {
                    Long id = ((Number) row.get("id")).longValue();
                    if (seen.add(id)) {
                        candidates.add(formatCandidate(row));
                    }
                    if (candidates.size() >= MAX_SIMILAR_RESULTS) break;
                }
            }
        }

        if (candidates.size() < MAX_SIMILAR_RESULTS && !tags.isEmpty()) {
            List<String> cleanTags = new ArrayList<>();
            for (String t : tags) {
                String v = safe(t);
                if (!v.isEmpty() && cleanTags.size() < 5) cleanTags.add(v);
            }
            if (!cleanTags.isEmpty()) {
                String placeholders = String.join(",", Collections.nCopies(cleanTags.size(), "?"));
                String sql = "SELECT DISTINCT p.id, p.problem_id, p.title, p.rating, p.auth "
                        + "FROM problem p "
                        + "INNER JOIN problem_tag pt ON pt.pid = p.id "
                        + "INNER JOIN tag t ON t.id = pt.tid "
                        + "WHERE p.is_group = 0 AND t.name IN (" + placeholders + ") "
                        + "ORDER BY p.id DESC LIMIT 20";
                for (Map<String, Object> row : jdbc.queryForList(sql, cleanTags.toArray())) {
                    Long id = ((Number) row.get("id")).longValue();
                    if (seen.add(id)) {
                        candidates.add(formatCandidate(row));
                    }
                    if (candidates.size() >= MAX_SIMILAR_RESULTS) break;
                }
            }
        }

        attachTags(candidates);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("candidates", candidates);
        return result;
    }

    public Map<String, Object> draft(String uid, AiAuthorDTO.DraftReq req) {
        if (req == null) throw new ObjectiveException(400, "请填写出题需求");
        boolean refine = "REFINE".equalsIgnoreCase(safe(req.getMode())) && req.getExistingDraft() != null;
        String idea = safe(req.getIdea());
        String feedback = safe(req.getFeedback());
        if (!refine && idea.isEmpty()) {
            throw new ObjectiveException(400, "请先填写出题想法或知识点要求");
        }
        if (refine && feedback.isEmpty()) {
            throw new ObjectiveException(400, "请填写需要修改的意见");
        }

        if (access != null) access.requireChat(uid);
        AiSharedModelService.ResolvedModel resolved = resolveModel(uid);
        String apiKey = secrets.decrypt(resolved.secretOwner, resolved.baseUrl, resolved.model, resolved.keyCiphertext);

        List<Map<String, String>> messages = buildDraftMessages(req, refine);
        String rawReply = provider.chat(resolved.baseUrl, resolved.model, apiKey, messages, DRAFT_OUTPUT_TOKENS);
        if (access != null) access.requireChat(uid);
        AiAuthorDTO.AuthorDraft draft = parseAuthorDraft(rawReply, req);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("draft", draft);
        result.put("model", resolved.model);
        result.put("source", resolved.source);
        return result;
    }

    public Map<String, Object> repair(String uid, AiAuthorDTO.RepairReq req) {
        if (req == null || req.getDraft() == null) {
            throw new ObjectiveException(400, "缺少待修复的题目草稿");
        }
        if (access != null) access.requireChat(uid);
        AiSharedModelService.ResolvedModel resolved = resolveModel(uid);
        String apiKey = secrets.decrypt(resolved.secretOwner, resolved.baseUrl, resolved.model, resolved.keyCiphertext);

        List<Map<String, String>> messages = buildRepairMessages(req);
        String rawReply = provider.chat(resolved.baseUrl, resolved.model, apiKey, messages, DRAFT_OUTPUT_TOKENS);
        if (access != null) access.requireChat(uid);
        AiAuthorDTO.DraftReq fallback = new AiAuthorDTO.DraftReq();
        fallback.setTargetRating(req.getDraft().getRating());
        fallback.setType(req.getDraft().getType());
        fallback.setLanguage(req.getDraft().getStdLanguage());
        AiAuthorDTO.AuthorDraft repaired = parseAuthorDraft(rawReply, fallback);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("draft", repaired);
        result.put("model", resolved.model);
        result.put("source", resolved.source);
        return result;
    }

    protected AiSharedModelService.ResolvedModel resolveModel(String uid) {
        AiSharedModelService.ResolvedModel resolved = sharedModels == null ? null : sharedModels.resolveForUser(uid);
        if (resolved == null) {
            throw new ObjectiveException(400, "请先在右下角「AI 助教 → 设置」配置个人模型或启用团队公共模型池");
        }
        return resolved;
    }

    private List<Map<String, String>> buildDraftMessages(AiAuthorDTO.DraftReq req, boolean refine) {
        String systemPrompt = "你是 ICPC/CCPC 算法竞赛资深出题人，专门为 HOJ 在线判题平台设计高质量、严谨、无歧义的 C++ 算法编程题。\n"
                + "请严格只返回一个合法 JSON 对象（不要使用 ```json 代码块，也不要输出任何解释文字），JSON 字段必须严格遵循以下结构：\n"
                + "{\n"
                + "  \"title\": \"简洁有辨识度的中文标题\",\n"
                + "  \"description\": \"Markdown + LaTeX 题意描述（行内公式用 $...$）\",\n"
                + "  \"input\": \"严格的输入格式、变量含义与数据范围（多测必须给出 sum N 约束）\",\n"
                + "  \"output\": \"严格的输出格式（如取模值、精度要求）\",\n"
                + "  \"hint\": \"样例解释与提示\",\n"
                + "  \"timeLimit\": 1000,\n"
                + "  \"memoryLimit\": 256,\n"
                + "  \"stackLimit\": 128,\n"
                + "  \"rating\": 1500,\n"
                + "  \"type\": 0,\n"
                + "  \"tags\": [\"二分\", \"前缀和\"],\n"
                + "  \"examples\": [{\"input\": \"...\\n\", \"output\": \"...\\n\"}],\n"
                + "  \"stdLanguage\": \"C++ 17 With O2\",\n"
                + "  \"stdCode\": \"完整可编译运行的 C++17 正解代码（使用 #include <bits/stdc++.h>）\",\n"
                + "  \"bruteCode\": \"完整可编译运行的 C++17 暴力对拍代码（在小数据下 100% 正确）\",\n"
                + "  \"genCode\": \"完整可编译运行的 C++17 数据生成器：从标准输入读取两个整数 seed 和 maxN（可选第3个整数 mode: 0随机,1边界,2极限构造），用 mt19937_64(seed) 输出一组严格合法的测试输入\",\n"
                + "  \"casePlan\": [\n"
                + "    {\"name\": \"1\", \"kind\": \"sample\", \"args\": \"101 10 0\", \"isSample\": true},\n"
                + "    {\"name\": \"2\", \"kind\": \"edge\", \"args\": \"102 1 1\", \"isSample\": false},\n"
                + "    {\"name\": \"3\", \"kind\": \"max_random\", \"args\": \"103 200000 0\", \"isSample\": false},\n"
                + "    {\"name\": \"4\", \"kind\": \"max_hack\", \"args\": \"104 200000 2\", \"isSample\": false}\n"
                + "  ]\n"
                + "}\n"
                + "硬性要求：\n"
                + "1. stdCode、bruteCode、genCode 必须使用 C++17 标准语法，不依赖 testlib.h，不读取命令行参数，genCode 统一从 cin 读取 `seed maxN mode`（无多余提示输出）。\n"
                + "2. casePlan 至少包含 8 组梯度数据（含 2 组小样例、2 组边界/极小值、2 组中等随机、2 组极限/Hack 构造）。\n"
                + "3. 确保答案不溢出 64 位整数（必要时用 long long 或取模），输入输出格式与 std/brute/gen 完全一致。";

        StringBuilder userPrompt = new StringBuilder();
        if (refine) {
            userPrompt.append("请基于以下现有题目草稿，按照修改意见进行完善并返回完整的更新后 JSON：\n");
            try {
                userPrompt.append("【现有草稿】\n").append(json.writeValueAsString(req.getExistingDraft())).append("\n");
            } catch (Exception ignored) {}
            userPrompt.append("【修改意见】\n").append(safe(req.getFeedback()));
        } else {
            userPrompt.append("请设计一道新的 C++ 算法编程题：\n");
            userPrompt.append("- 出题想法 / 主题：").append(safe(req.getIdea())).append("\n");
            if (req.getTags() != null && !req.getTags().isEmpty()) {
                userPrompt.append("- 目标知识点标签：").append(String.join("、", req.getTags())).append("\n");
            }
            if (req.getTargetRating() != null) {
                userPrompt.append("- 目标难度 Rating（参考 CF 体系）：").append(req.getTargetRating()).append("\n");
            }
            userPrompt.append("- 赛制类型：").append(Integer.valueOf(1).equals(req.getType()) ? "OI (1)" : "ACM (0)").append("\n");
            if (req.getAvoidProblemIds() != null && !req.getAvoidProblemIds().isEmpty()) {
                userPrompt.append("- 请避开以下已有题号/主题的雷同做法：").append(String.join(", ", req.getAvoidProblemIds())).append("\n");
            }
        }

        Map<String, String> sys = new LinkedHashMap<>();
        sys.put("role", "system");
        sys.put("content", systemPrompt);
        Map<String, String> usr = new LinkedHashMap<>();
        usr.put("role", "user");
        usr.put("content", userPrompt.toString());
        return Arrays.asList(sys, usr);
    }

    private List<Map<String, String>> buildRepairMessages(AiAuthorDTO.RepairReq req) {
        String systemPrompt = "你是算法竞赛验题专家。出题草稿在受控沙箱编译或对拍中发现了真实错误。"
                + "请定位根本原因（可能是 stdCode 写假、bruteCode 写错、genCode 造出非法数据或题面约束漏写），"
                + "修复后严格只返回完整的修正版 AuthorDraft JSON（不要 markdown 代码块，不要多余解释）。";
        StringBuilder userPrompt = new StringBuilder();
        try {
            userPrompt.append("【当前草稿】\n").append(json.writeValueAsString(req.getDraft())).append("\n");
        } catch (Exception ignored) {}
        if (!safe(req.getCompileErrors()).isEmpty()) {
            userPrompt.append("【编译/运行报错】\n").append(truncate(req.getCompileErrors(), 3000)).append("\n");
        }
        if (!safe(req.getMismatchInput()).isEmpty()) {
            userPrompt.append("【对拍发现反例】\n");
            userPrompt.append("Seed/Args: ").append(safe(req.getMismatchSeed())).append("\n");
            userPrompt.append("Input:\n").append(truncate(req.getMismatchInput(), 2000)).append("\n");
            userPrompt.append("Brute Output:\n").append(truncate(req.getBruteOutput(), 1500)).append("\n");
            userPrompt.append("Std Output:\n").append(truncate(req.getStdOutput(), 1500)).append("\n");
        }
        if (!safe(req.getFeedback()).isEmpty()) {
            userPrompt.append("【补充说明】\n").append(safe(req.getFeedback())).append("\n");
        }

        Map<String, String> sys = new LinkedHashMap<>();
        sys.put("role", "system");
        sys.put("content", systemPrompt);
        Map<String, String> usr = new LinkedHashMap<>();
        usr.put("role", "user");
        usr.put("content", userPrompt.toString());
        return Arrays.asList(sys, usr);
    }

    private AiAuthorDTO.AuthorDraft parseAuthorDraft(String rawReply, AiAuthorDTO.DraftReq req) {
        String cleaned = extractJsonObject(rawReply);
        JsonNode root;
        try {
            root = json.readTree(cleaned);
        } catch (Exception e) {
            throw new ObjectiveException(502, "模型返回内容不是合法 JSON，请重试或切换更强模型");
        }
        if (root == null || !root.isObject()) {
            throw new ObjectiveException(502, "模型未返回有效的题目草稿结构，请重试");
        }
        AiAuthorDTO.AuthorDraft draft = new AiAuthorDTO.AuthorDraft();
        draft.setTitle(nonBlank(root.path("title").asText(""), "未命名新题"));
        draft.setDescription(root.path("description").asText(""));
        draft.setInput(root.path("input").asText(""));
        draft.setOutput(root.path("output").asText(""));
        draft.setHint(root.path("hint").asText(""));
        draft.setTimeLimit(clampInt(root.path("timeLimit").asInt(1000), 200, 5000));
        draft.setMemoryLimit(clampInt(root.path("memoryLimit").asInt(256), 64, 512));
        draft.setStackLimit(clampInt(root.path("stackLimit").asInt(128), 32, 256));
        int defaultRating = req != null && req.getTargetRating() != null ? req.getTargetRating() : 1500;
        draft.setRating(clampInt(root.path("rating").asInt(defaultRating), 800, 3500));
        int defaultType = req != null && Integer.valueOf(1).equals(req.getType()) ? 1 : 0;
        draft.setType(root.path("type").asInt(defaultType) == 1 ? 1 : 0);

        List<String> tags = new ArrayList<>();
        if (root.path("tags").isArray()) {
            for (JsonNode n : root.path("tags")) {
                String t = n.asText("").trim();
                if (!t.isEmpty() && !tags.contains(t) && tags.size() < 8) tags.add(t);
            }
        }
        draft.setTags(tags);

        List<AiAuthorDTO.ExamplePair> examples = new ArrayList<>();
        if (root.path("examples").isArray()) {
            for (JsonNode n : root.path("examples")) {
                AiAuthorDTO.ExamplePair pair = new AiAuthorDTO.ExamplePair();
                pair.setInput(n.path("input").asText(""));
                pair.setOutput(n.path("output").asText(""));
                if (!pair.getInput().isEmpty() || !pair.getOutput().isEmpty()) {
                    examples.add(pair);
                }
                if (examples.size() >= 5) break;
            }
        }
        draft.setExamples(examples);

        draft.setStdLanguage(DEFAULT_LANG);
        draft.setStdCode(root.path("stdCode").asText(""));
        draft.setBruteCode(root.path("bruteCode").asText(""));
        draft.setGenCode(root.path("genCode").asText(""));

        List<AiAuthorDTO.CaseSpec> plan = new ArrayList<>();
        if (root.path("casePlan").isArray()) {
            int idx = 1;
            for (JsonNode n : root.path("casePlan")) {
                AiAuthorDTO.CaseSpec spec = new AiAuthorDTO.CaseSpec();
                spec.setName(nonBlank(n.path("name").asText(""), String.valueOf(idx)));
                spec.setKind(nonBlank(n.path("kind").asText(""), "random"));
                spec.setArgs(nonBlank(n.path("args").asText(""), (100 + idx) + " 100 0"));
                spec.setIsSample(n.path("isSample").asBoolean(idx <= 2));
                if (n.has("score") && n.get("score").isInt()) spec.setScore(n.get("score").asInt());
                if (n.has("groupNum") && n.get("groupNum").isInt()) spec.setGroupNum(n.get("groupNum").asInt());
                plan.add(spec);
                idx++;
                if (plan.size() >= 20) break;
            }
        }
        draft.setCasePlan(plan);
        return draft;
    }

    private String extractJsonObject(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.startsWith("```")) {
            int nl = trimmed.indexOf('\n');
            if (nl >= 0) trimmed = trimmed.substring(nl + 1);
            int fence = trimmed.lastIndexOf("```");
            if (fence >= 0) trimmed = trimmed.substring(0, fence);
            trimmed = trimmed.trim();
        }
        int start = trimmed.indexOf('{');
        int end = trimmed.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return trimmed.substring(start, end + 1);
        }
        return trimmed;
    }

    private Map<String, Object> formatCandidate(Map<String, Object> row) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", ((Number) row.get("id")).longValue());
        item.put("problemId", row.get("problem_id"));
        item.put("title", row.get("title"));
        item.put("rating", row.get("rating"));
        item.put("auth", row.get("auth"));
        item.put("tags", new ArrayList<String>());
        return item;
    }

    @SuppressWarnings("unchecked")
    private void attachTags(List<Map<String, Object>> candidates) {
        if (candidates.isEmpty()) return;
        Map<Long, List<String>> byPid = new HashMap<>();
        List<Object> ids = new ArrayList<>();
        for (Map<String, Object> c : candidates) {
            Long id = (Long) c.get("id");
            ids.add(id);
            byPid.put(id, (List<String>) c.get("tags"));
        }
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        String sql = "SELECT pt.pid, t.name FROM problem_tag pt INNER JOIN tag t ON t.id = pt.tid WHERE pt.pid IN (" + placeholders + ")";
        for (Map<String, Object> row : jdbc.queryForList(sql, ids.toArray())) {
            Long pid = ((Number) row.get("pid")).longValue();
            List<String> list = byPid.get(pid);
            if (list != null) {
                String name = String.valueOf(row.get("name"));
                if (!list.contains(name)) list.add(name);
            }
        }
    }

    private static void addTokens(Set<String> out, String text) {
        if (text == null || text.isEmpty()) return;
        String[] parts = text.split("[\\s,，、。;；:：/|+()（）\\[\\]]+");
        for (String p : parts) {
            String s = p.trim();
            if (s.length() >= 2 && s.length() <= 32) {
                out.add(s);
            }
        }
    }

    private static String safe(String s) { return s == null ? "" : s.trim(); }
    private static String nonBlank(String s, String fallback) { return s == null || s.trim().isEmpty() ? fallback : s.trim(); }
    private static int clampInt(int v, int min, int max) { return Math.max(min, Math.min(max, v)); }
    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "\n...(truncated)";
    }
}
