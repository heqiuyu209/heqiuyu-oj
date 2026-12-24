package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.manager.oj.LearningEvidenceManager;
import top.hcode.hoj.manager.oj.LearningProfileManager;
import top.hcode.hoj.manager.oj.LearningRecommendationManager;
import top.hcode.hoj.pojo.dto.AiDTO;
import top.hcode.hoj.pojo.dto.KnowledgeDTO;

import java.util.*;
import java.util.regex.Pattern;

@Component
public class AiAgentTools {
    private static final Pattern WRITE_GUARD = Pattern.compile("(?:不要保存|先不要|别保存|先别|不要|不用|不必|怎么|如何|是什么|为什么|依据是什么)");
    private static final Map<String, Set<String>> ALLOWED_ACTIONS = allowedActions();

    @Autowired(required = false) private LearningAccountTasks tasks;
    @Autowired(required = false) private LearningProfileManager profiles;
    @Autowired(required = false) private LearningEvidenceManager evidence;
    @Autowired(required = false) private LearningRecommendationManager recommendations;
    @Autowired(required = false) private KnowledgeManager knowledge;
    @Autowired private ObjectMapper json;

    static final class Session {
        final String uid;
        final AiDTO.Chat request;
        final String latestQuestion;
        final List<Map<String, String>> trace = new ArrayList<>();
        final List<Map<String, Object>> sourceItems = new ArrayList<>();
        final List<KnowledgeManager.Context> sources = new ArrayList<>();
        boolean knowledgeRequested;
        AiLearningIntent handoff;

        Session(String uid, AiDTO.Chat request, String latestQuestion) {
            this.uid = uid;
            this.request = request;
            this.latestQuestion = latestQuestion == null ? "" : latestQuestion;
        }
    }

    static final class Execution {
        final String content;
        final boolean handoffTriggered;

        Execution(String content, boolean handoffTriggered) {
            this.content = content;
            this.handoffTriggered = handoffTriggered;
        }
    }

    private static Map<String, Set<String>> allowedActions() {
        Map<String, Set<String>> map = new LinkedHashMap<>();
        map.put("TODO", new HashSet<>(Arrays.asList("ADD", "UPDATE")));
        map.put("POMODORO", new HashSet<>(Arrays.asList("START", "PAUSE", "RESUME", "RESET", "SET")));
        map.put("STUDY_PLAN", new HashSet<>(Arrays.asList("PROPOSE", "EDIT")));
        map.put("TRAINING_LIST", Collections.singleton("CREATE"));
        map.put("DIAGRAM", new HashSet<>(Arrays.asList("CREATE", "EXTEND")));
        return Collections.unmodifiableMap(map);
    }

    List<ObjectNode> schemas() {
        List<ObjectNode> tools = new ArrayList<>();
        tools.add(tool("list_todos", "查看当前学生自己的个人学习待办（只读）", props ->
                props.putObject("day").put("type", "string").put("description", "可选，YYYY-MM-DD 格式的日期筛选")));
        tools.add(tool("get_learning_profile", "读取当前学生已授权附带的站内或外部训练能力画像（只读）", props -> {}));
        tools.add(tool("search_recommendations", "检索 HOJ 真实可访问的推荐练习题候选（只读）", props ->
                props.putObject("groupCode").put("type", "string").put("description", "可选算法方向分组代码，如 dp、graph、data-structure、math、string")));
        tools.add(tool("lookup_knowledge", "检索 HOJ 站内课程讲义与知识库材料（只读）", props ->
                props.putObject("query").put("type", "string").put("description", "要检索的算法或知识点关键词"), "query"));
        tools.add(tool("propose_learning_action", "仅当学生明确提出新建/修改学习计划、待办、番茄钟、训练清单或知识导图请求时转交站内受控工作流", props -> {
            ArrayNode kinds = props.putObject("kind").put("type", "string").putArray("enum");
            ALLOWED_ACTIONS.keySet().forEach(kinds::add);
            ArrayNode ops = props.putObject("operation").put("type", "string").putArray("enum");
            for (String op : Arrays.asList("ADD", "UPDATE", "START", "PAUSE", "RESUME", "RESET", "SET", "PROPOSE", "EDIT", "CREATE", "EXTEND")) {
                ops.add(op);
            }
        }, "kind", "operation"));
        return tools;
    }

    String statusLabel(String toolName) {
        switch (toolName) {
            case "list_todos": return "正在查看个人待办...";
            case "get_learning_profile": return "正在读取学习画像...";
            case "search_recommendations": return "正在检索站内推荐题...";
            case "lookup_knowledge": return "正在检索站内讲义...";
            case "propose_learning_action": return "正在准备学习操作...";
            default: return "正在调用站内工具...";
        }
    }

    Execution execute(Session session, AiProviderClient.ToolCall call) {
        JsonNode args;
        try { args = json.readTree(call.arguments == null ? "{}" : call.arguments); }
        catch (Exception e) { args = json.createObjectNode(); }
        try {
            switch (call.name) {
                case "list_todos": return listTodos(session, args);
                case "get_learning_profile": return profile(session);
                case "search_recommendations": return searchRecommendations(session, args);
                case "lookup_knowledge": return lookupKnowledge(session, args);
                case "propose_learning_action": return proposeAction(session, args);
                default: return new Execution(encode(PlanningData.fields("error", "未知工具: " + call.name)), false);
            }
        } catch (ObjectiveException e) {
            if (e.getStatus() == 401 || e.getStatus() == 403) throw e;
            recordTrace(session, call.name, labelFor(call.name), e.getMessage());
            return new Execution(encode(PlanningData.fields("error", e.getMessage())), false);
        }
    }

    @SuppressWarnings("unchecked")
    private Execution listTodos(Session session, JsonNode args) {
        if (tasks == null) return new Execution(encode(PlanningData.fields("items", Collections.emptyList())), false);
        String day = args.path("day").isTextual() ? args.path("day").asText().trim() : null;
        if (day != null && day.isEmpty()) day = null;
        Map<String, Object> list = tasks.list(session.uid, null, 1, day);
        List<Map<String, Object>> raw = (List<Map<String, Object>>) list.get("items");
        List<Map<String, Object>> compact = new ArrayList<>();
        if (raw != null) {
            for (int i = 0; i < Math.min(15, raw.size()); i++) {
                Map<String, Object> item = raw.get(i);
                compact.add(PlanningData.fields("title", item.get("title"), "dueDate", item.get("dueDate"),
                        "minutes", item.get("minutes"), "status", item.get("status"), "kind", item.get("kind")));
            }
        }
        recordTrace(session, "list_todos", "已查看个人待办", compact.size() + " 条");
        return new Execution(encode(PlanningData.fields("count", compact.size(), "items", compact)), false);
    }

    private Execution profile(Session session) {
        if (!session.request.isIncludeProfile()) {
            recordTrace(session, "get_learning_profile", "读取学习画像", "未授权附带");
            return new Execution(encode(PlanningData.fields("permitted", false, "hint", "用户尚未勾选附带站内能力画像，请先提醒勾选后再读取。")), false);
        }
        boolean ext = session.request.isIncludeExternalProfile();
        Object data = ext && evidence != null ? evidence.profile(session.uid)
                : profiles != null ? profiles.profile(session.uid) : Collections.emptyMap();
        recordTrace(session, "get_learning_profile", "已读取能力画像", ext ? "含外部平台" : "站内记录");
        return new Execution(encode(PlanningData.fields("permitted", true, "profile", data)), false);
    }

    @SuppressWarnings("unchecked")
    private Execution searchRecommendations(Session session, JsonNode args) {
        if (recommendations == null) return new Execution(encode(PlanningData.fields("items", Collections.emptyList())), false);
        AiDTO.RecommendationFilter filter = new AiDTO.RecommendationFilter();
        filter.setSource("HOJ");
        String group = args.path("groupCode").isTextual() ? args.path("groupCode").asText().trim() : "";
        if (!group.isEmpty()) filter.setGroupCode(group);
        Map<String, Object> plan = recommendations.plan(session.uid, filter);
        List<Map<String, Object>> raw = (List<Map<String, Object>>) plan.get("items");
        List<Map<String, Object>> compact = new ArrayList<>();
        if (raw != null) {
            for (int i = 0; i < Math.min(6, raw.size()); i++) {
                Map<String, Object> item = raw.get(i);
                compact.add(PlanningData.fields("id", item.get("id"), "title", item.get("title"),
                        "rating", item.get("rating"), "groups", item.get("groups")));
            }
        }
        recordTrace(session, "search_recommendations", "已检索推荐题", compact.size() + " 道");
        return new Execution(encode(PlanningData.fields("count", compact.size(), "items", compact)), false);
    }

    @SuppressWarnings("unchecked")
    static List<String> preferredDifficultyTiers(LearningProfileManager profiles, String uid) {
        if (profiles == null || uid == null || uid.trim().isEmpty()) {
            return Collections.emptyList();
        }
        try {
            Map<String, Object> profile = profiles.profile(uid);
            Object overallObj = profile == null ? null : profile.get("overall");
            if (!(overallObj instanceof Map)) {
                return Collections.singletonList("L1_COURSE");
            }
            Object ratingObj = ((Map<String, Object>) overallObj).get("representativeRating");
            if (!(ratingObj instanceof Number)) {
                return Collections.singletonList("L1_COURSE");
            }
            int rating = ((Number) ratingObj).intValue();
            if (rating < 1200) {
                return Collections.singletonList("L1_COURSE");
            }
            if (rating < 1700) {
                return Arrays.asList("L1_COURSE", "L2_CONTEST_BASIC");
            }
            return Arrays.asList("L2_CONTEST_BASIC", "L3_ADVANCED");
        } catch (RuntimeException ignored) {
            return Collections.emptyList();
        }
    }

    static String formatTimestampLabel(long startMs) {
        long totalSeconds = Math.max(0L, startMs / 1000L);
        long hours = totalSeconds / 3600L;
        long minutes = (totalSeconds % 3600L) / 60L;
        long seconds = totalSeconds % 60L;
        if (hours > 0) {
            return String.format(Locale.ROOT, "%02d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(Locale.ROOT, "%02d:%02d", minutes, seconds);
    }

    @SuppressWarnings("unchecked")
    private Execution lookupKnowledge(Session session, JsonNode args) {
        session.knowledgeRequested = true;
        if (session.sources.size() >= 2) throw new ObjectiveException(429, "本轮已检索两次，请使用已有资料");
        if (knowledge == null) return new Execution(encode(PlanningData.fields("items", Collections.emptyList())), false);
        String query = args.path("query").asText("").trim();
        if (query.isEmpty()) query = session.latestQuestion;
        if (query.length() > 120) query = query.substring(0, 120);
        List<String> excludeTemplates = Collections.singletonList("code_template");
        List<String> preferredTiers = session.request.isIncludeProfile()
                ? preferredDifficultyTiers(profiles, session.uid)
                : Collections.emptyList();

        KnowledgeDTO.Search search = new KnowledgeDTO.Search();
        search.setQuery(query);
        search.setTopK(5);
        search.setExcludeChunkTypes(excludeTemplates);
        if (!preferredTiers.isEmpty()) {
            search.setDifficultyTiers(preferredTiers);
        }
        KnowledgeManager.Context ctx = knowledge.retrieve(session.uid, search);
        Map<String, Object> view = knowledge.view(ctx);
        List<Map<String, Object>> items = view == null ? Collections.emptyList()
                : (List<Map<String, Object>>) view.getOrDefault("items", Collections.emptyList());

        if (!preferredTiers.isEmpty() && items.size() < 2 && session.sources.isEmpty()) {
            KnowledgeDTO.Search fallbackSearch = new KnowledgeDTO.Search();
            fallbackSearch.setQuery(query);
            fallbackSearch.setTopK(5);
            fallbackSearch.setExcludeChunkTypes(excludeTemplates);
            KnowledgeManager.Context fallbackCtx = knowledge.retrieve(session.uid, fallbackSearch);
            Map<String, Object> fallbackView = knowledge.view(fallbackCtx);
            List<Map<String, Object>> fallbackItems = fallbackView == null ? Collections.emptyList()
                    : (List<Map<String, Object>>) fallbackView.getOrDefault("items", Collections.emptyList());
            if (fallbackItems.size() > items.size()) {
                ctx = fallbackCtx;
                items = fallbackItems;
            }
        }
        session.sources.add(ctx);
        List<Map<String, Object>> returned = new ArrayList<>();
        boolean includeExcerpts = session.request.isAllowModelExcerpts();
        if (items != null) {
            for (Map<String, Object> item : items) {
                Map<String, Object> source = new LinkedHashMap<>(item);
                source.put("citationId", "K" + (session.sourceItems.size() + 1));
                Object startMsObj = item.get("startMs");
                if (startMsObj instanceof Number) {
                    String ts = formatTimestampLabel(((Number) startMsObj).longValue());
                    source.put("timestampLabel", ts);
                    source.put("jumpLabel", "[" + item.get("title") + " " + ts + "]");
                }
                session.sourceItems.add(source);
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("citationId", source.get("citationId"));
                entry.put("title", item.get("title"));
                entry.put("headingPath", item.get("headingPath"));
                if (source.containsKey("timestampLabel")) {
                    entry.put("timestampLabel", source.get("timestampLabel"));
                    entry.put("jumpLabel", source.get("jumpLabel"));
                }
                if (source.containsKey("url")) {
                    entry.put("url", source.get("url"));
                }
                if (includeExcerpts) entry.put("excerpt", item.get("excerpt"));
                returned.add(entry);
            }
        }
        recordTrace(session, "lookup_knowledge", "已检索站内讲义", returned.size() + (includeExcerpts ? " 条（含片段）" : " 条（仅目录）"));
        return new Execution(encode(PlanningData.fields("excerptsIncluded", includeExcerpts, "items", returned)), false);
    }

    private Execution proposeAction(Session session, JsonNode args) {
        if (WRITE_GUARD.matcher(session.latestQuestion).find()) {
            recordTrace(session, "propose_learning_action", "动作拦截", "仅咨询或未要求保存");
            return new Execution(encode(PlanningData.fields("allowed", false, "reason", "学生本次仅在咨询或明确拒绝写入，请只给出文字建议。")), false);
        }
        String kindName = args.path("kind").asText("").trim();
        String operation = args.path("operation").asText("").trim();
        Set<String> validOps = ALLOWED_ACTIONS.get(kindName);
        if (validOps == null || !validOps.contains(operation)) {
            return new Execution(encode(PlanningData.fields("allowed", false, "reason", "不支持的操作类型")), false);
        }
        if ("TRAINING_LIST".equals(kindName) && !session.request.isIncludeProfile()) {
            throw new ObjectiveException(400, "请在「发送范围」勾选站内能力画像，助教会按画像筛选候选题。");
        }
        AiLearningIntent.Kind kind = "STUDY_PLAN".equals(kindName)
                ? ("EDIT".equals(operation) ? AiLearningIntent.Kind.EDIT : AiLearningIntent.Kind.PROPOSE)
                : AiLearningIntent.Kind.valueOf(kindName);
        session.handoff = AiLearningIntent.of(kind, operation);
        recordTrace(session, "propose_learning_action", "转交站内工作流", kindName + ":" + operation);
        return new Execution(encode(PlanningData.fields("handoff", true)), true);
    }

    private static void recordTrace(Session session, String tool, String label, String summary) {
        Map<String, String> item = new LinkedHashMap<>();
        item.put("tool", tool);
        item.put("label", label);
        item.put("summary", summary);
        session.trace.add(item);
    }

    private static String labelFor(String tool) {
        switch (tool) {
            case "list_todos": return "查看个人待办";
            case "get_learning_profile": return "读取能力画像";
            case "search_recommendations": return "检索推荐题";
            case "lookup_knowledge": return "检索站内讲义";
            case "propose_learning_action": return "学习操作";
            default: return tool;
        }
    }

    private ObjectNode tool(String name, String description, java.util.function.Consumer<ObjectNode> propsBuilder, String... required) {
        ObjectNode wrapper = json.createObjectNode().put("type", "function");
        ObjectNode fn = wrapper.putObject("function").put("name", name).put("description", description);
        ObjectNode schema = fn.putObject("parameters").put("type", "object").put("additionalProperties", false);
        ObjectNode props = schema.putObject("properties");
        propsBuilder.accept(props);
        if (required.length > 0) {
            ArrayNode req = schema.putArray("required");
            for (String field : required) req.add(field);
        }
        return wrapper;
    }

    private String encode(Object value) {
        try { return json.writeValueAsString(value); }
        catch (Exception e) { return "{}"; }
    }
}
