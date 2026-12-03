package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import top.hcode.hoj.common.exception.ObjectiveException;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static top.hcode.hoj.manager.oj.ai.PlanningData.fields;
import static top.hcode.hoj.manager.oj.ai.PlanningData.number;
import static top.hcode.hoj.manager.oj.ai.PlanningData.rows;

final class AiDiagramCommand {
    static final String PURPOSE = "DIAGRAM";
    static final String TOOL = "draw_knowledge_map";
    static final String CREATE = "CREATE";
    static final String EXTEND = "EXTEND";
    private static final int MAX_NODES = 48;
    private static final int MAX_EDGES = 96;
    private static final Pattern NODE_ID = Pattern.compile("[A-Za-z][A-Za-z0-9_-]{0,31}");

    static String requested(String text, boolean hasDiagram) {
        if (text.matches(".*(?:不要|先别|先不|不用|不必|是否|怎么画|如何画|是什么|怎么用).*")) return null;
        if (text.matches("^(?:先)?(?:(?:根据|结合|按).{1,50}?)?(?:画|绘制|生成|做|来|一张).*(?:知识图|导图|流程图|示意图|关系图|图(?=$|[,，。！!？?\\s]|梳理|解释|说明)).*")
                || text.matches("^(?:用(?:知识图|导图|流程图|图(?!论))|画图|画出来|画一下).*(?:解释|理解|梳理|整理|讲解|说明).*")) return CREATE;
        if (hasDiagram && !text.matches(".*(?:待办|训练清单|题单|番茄钟|学习计划|训练计划|复习计划).*")
                && text.matches("^(?:把|将|在|继续|续画|扩展|展开|补充|补上|补一个|加上|新增|增加|添加|再加|再补).*")
                && text.matches(".*(?:画|图|分支|节点|连线|扩展|展开|补充|补上|加上|添加|增加).*")) return EXTEND;
        return null;
    }

    static Map<String, Object> snapshot(JsonNode value) {
        requireFields(value, "id", "revision", "title", "nodes", "edges", "anchorId");
        String id = text(value.get("id"), 32, false);
        JsonNode revision = value.path("revision");
        if (!id.matches("[a-f0-9]{32}") || !revision.isIntegralNumber() || !revision.canConvertToInt()
                || revision.asInt() < 1 || revision.asInt() == Integer.MAX_VALUE) throw invalid();
        List<Map<String, Object>> nodes = nodes(value.path("nodes"), MAX_NODES);
        Set<String> ids = ids(nodes);
        String anchor = value.hasNonNull("anchorId") ? nodeId(value.get("anchorId")) : null;
        if (anchor != null && !ids.contains(anchor)) throw invalid();
        List<Map<String, Object>> edges = edges(value.path("edges"), ids, MAX_EDGES);
        requireReachable((String) nodes.get(0).get("id"), edges, ids);
        return fields("id", id, "revision", revision.asInt(), "title", text(value.get("title"), 60, false),
                "nodes", nodes, "edges", edges, "anchorId", anchor);
    }

    static Map<String, Object> parse(JsonNode value, Map<String, Object> source, String runId) {
        if (source == null) {
            requireFields(value, "title", "nodes", "edges");
            List<Map<String, Object>> nodes = nodes(value.path("nodes"), 12);
            Set<String> ids = ids(nodes);
            List<Map<String, Object>> edges = edges(value.path("edges"), ids, 24);
            String root = (String) nodes.get(0).get("id");
            requireReachable(root, edges, ids);
            return fields("id", runId, "revision", 1, "baseRevision", 0, "title", text(value.get("title"), 60, false),
                    "nodes", nodes, "edges", edges, "addedNodeIds", ids);
        }
        requireFields(value, "anchorId", "nodes", "edges");
        String anchor = nodeId(value.get("anchorId"));
        List<Map<String, Object>> existing = rows(source, "nodes");
        Set<String> existingIds = ids(existing);
        if (!existingIds.contains(anchor) || source.get("anchorId") != null && !anchor.equals(source.get("anchorId")))
            throw new ObjectiveException(422, "请在选中的节点上继续扩展。");

        List<Map<String, Object>> added = nodes(value.path("nodes"), 8);
        Set<String> newIds = ids(added);
        Set<String> branchIds = new HashSet<>(newIds);
        branchIds.add(anchor);
        List<Map<String, Object>> additions = edges(value.path("edges"), branchIds, 16);
        List<Map<String, Object>> oldEdges = rows(source, "edges");
        if (!Collections.disjoint(existingIds, newIds) || existing.size() + added.size() > MAX_NODES
                || oldEdges.size() + additions.size() > MAX_EDGES) throw invalid();
        for (Map<String, Object> edge : additions) {
            if (!newIds.contains(edge.get("to"))) throw invalid();
        }
        requireReachable(anchor, additions, branchIds);

        List<Map<String, Object>> allNodes = new ArrayList<>(existing);
        allNodes.addAll(added);
        List<Map<String, Object>> allEdges = new ArrayList<>(oldEdges);
        allEdges.addAll(additions);
        int revision = number(source.get("revision"));
        return fields("id", source.get("id"), "revision", revision + 1, "baseRevision", revision,
                "title", source.get("title"), "nodes", allNodes, "edges", allEdges, "anchorId", anchor, "addedNodeIds", newIds);
    }

    private static List<Map<String, Object>> nodes(JsonNode values, int maximum) {
        if (!values.isArray() || values.size() < 1 || values.size() > maximum) throw invalid();
        List<Map<String, Object>> nodes = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        for (JsonNode value : values) {
            requireFields(value, "id", "label");
            String id = nodeId(value.get("id"));
            if (!visited.add(id)) throw invalid();
            nodes.add(fields("id", id, "label", text(value.get("label"), 40, false)));
        }
        return nodes;
    }

    private static Set<String> ids(List<Map<String, Object>> nodes) {
        Set<String> ids = new LinkedHashSet<>();
        nodes.forEach(node -> ids.add((String) node.get("id")));
        return ids;
    }

    private static List<Map<String, Object>> edges(JsonNode values, Set<String> ids, int maximum) {
        if (!values.isArray() || values.size() > maximum) throw invalid();
        List<Map<String, Object>> edges = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        for (JsonNode value : values) {
            requireFields(value, "from", "to", "label");
            String from = nodeId(value.get("from")), to = nodeId(value.get("to"));
            if (!ids.contains(from) || !ids.contains(to) || from.equals(to) || !visited.add(from + ":" + to)) throw invalid();
            String label = value.has("label") ? text(value.get("label"), 24, true) : "";
            edges.add(fields("from", from, "to", to, "label", label));
        }
        return edges;
    }

    private static void requireReachable(String root, List<Map<String, Object>> edges, Set<String> ids) {
        Map<String, List<String>> children = new HashMap<>();
        for (Map<String, Object> edge : edges) {
            children.computeIfAbsent((String) edge.get("from"), ignored -> new ArrayList<>()).add((String) edge.get("to"));
        }
        Set<String> reached = new HashSet<>();
        Deque<String> remaining = new ArrayDeque<>();
        remaining.add(root);
        while (!remaining.isEmpty()) {
            String node = remaining.removeFirst();
            if (reached.add(node)) remaining.addAll(children.getOrDefault(node, Collections.emptyList()));
        }
        if (!reached.equals(ids)) throw new ObjectiveException(422, "知识图中的新节点需要连接到起点。");
    }

    private static void requireFields(JsonNode value, String... keys) {
        if (value == null || !value.isObject()) throw invalid();
        List<String> allowed = Arrays.asList(keys);
        value.fieldNames().forEachRemaining(key -> {
            if (!allowed.contains(key)) throw invalid();
        });
    }

    private static String nodeId(JsonNode value) {
        String id = text(value, 32, false);
        if (!NODE_ID.matcher(id).matches()) throw invalid();
        return id;
    }

    private static String text(JsonNode value, int limit, boolean empty) {
        if (value == null || !value.isTextual()) throw invalid();
        String text = value.asText().trim();
        if (!empty && text.isEmpty() || text.codePointCount(0, text.length()) > limit
                || text.codePoints().anyMatch(Character::isISOControl)) throw invalid();
        return text;
    }

    private static ObjectiveException invalid() {
        return new ObjectiveException(422, "知识图包含无效节点、连线或过多内容，请试着缩小绘图范围。");
    }

    static ObjectNode tool(ObjectMapper json, boolean extending) {
        ObjectNode tool = json.createObjectNode().put("type", "function");
        ObjectNode function = tool.putObject("function").put("name", TOOL).put("description", "为 HOJ 草稿板生成可预览的知识图");
        ObjectNode parameters = function.putObject("parameters").put("type", "object").put("additionalProperties", false);
        String field = extending ? "anchorId" : "title";
        parameters.putArray("required").add(field).add("nodes").add("edges");
        ObjectNode properties = parameters.putObject("properties");
        stringProperty(properties, field, extending ? 32 : 60);
        ObjectNode node = objectArray(properties, "nodes", extending ? 8 : 12, "id", "label");
        stringProperty(node, "id", 32);
        stringProperty(node, "label", 40);
        ObjectNode edge = objectArray(properties, "edges", extending ? 16 : 24, "from", "to");
        stringProperty(edge, "from", 32);
        stringProperty(edge, "to", 32);
        stringProperty(edge, "label", 24);
        return tool;
    }

    private static void stringProperty(ObjectNode properties, String name, int maximum) {
        properties.putObject(name).put("type", "string").put("maxLength", maximum);
    }

    private static ObjectNode objectArray(ObjectNode properties, String name, int maximum, String first, String second) {
        ObjectNode item = properties.putObject(name).put("type", "array").put("maxItems", maximum)
                .putObject("items").put("type", "object").put("additionalProperties", false);
        item.putArray("required").add(first).add(second);
        return item.putObject("properties");
    }
}
