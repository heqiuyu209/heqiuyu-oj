package top.hcode.hoj.manager.oj;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.manager.oj.ai.KnowledgeLearningManager;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;

@Slf4j(topic = "hoj")
@Component
public class SkillTreeManager {
    private static final int CONFIG_ROW_ID = 1;
    private static final int MAX_NODE_PROBLEMS = 6;
    private static final int MAX_DOMAIN_RECOMMENDED = 6;
    private static final int MAX_NODE_DOCUMENTS = 4;

    @Data
    public static class DomainConfig {
        private String code;
        private String name;
        private String color;
        private int sortOrder;
    }

    @Data
    public static class NodeConfig {
        private String code;
        private String name;
        private String domainCode;
        private int layer;
        private int order;
        private List<String> prerequisites = new ArrayList<>();
        private List<String> lessonIds = new ArrayList<>();
        private int targetSolved = 3;
    }

    @Data
    public static class SkillTreeConfig {
        private String version = "skill-tree-v1";
        private List<DomainConfig> domains = new ArrayList<>();
        private List<NodeConfig> nodes = new ArrayList<>();
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    @Autowired private AlgorithmCatalog catalog;
    @Autowired private LearningEvidenceManager evidenceManager;
    @Autowired(required = false) private KnowledgeLearningManager learningManager;

    private volatile SkillTreeConfig defaultConfig;

    private SkillTreeConfig getDefaultConfig() {
        SkillTreeConfig cached = this.defaultConfig;
        if (cached != null) return cached;
        try (InputStream input = new ClassPathResource("skill-tree-default.json").getInputStream()) {
            SkillTreeConfig parsed = json.readValue(input, SkillTreeConfig.class);
            validateConfig(parsed);
            this.defaultConfig = parsed;
            return parsed;
        } catch (IOException e) {
            throw new IllegalStateException("无法加载默认技能树配置", e);
        }
    }

    public Map<String, Object> getConfig() {
        LoadedConfig loaded = loadConfig();
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("version", loaded.config.getVersion());
        res.put("isCustom", loaded.isCustom);
        res.put("updatedBy", loaded.updatedBy);
        res.put("gmtModified", loaded.gmtModified);
        res.put("domains", loaded.config.getDomains());
        res.put("nodes", loaded.config.getNodes());
        return res;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> saveConfig(Map<String, Object> raw, String operator) {
        if (raw == null) throw new ObjectiveException(400, "技能树配置不能为空");
        SkillTreeConfig parsed;
        try {
            parsed = json.convertValue(raw, SkillTreeConfig.class);
        } catch (IllegalArgumentException e) {
            throw new ObjectiveException(400, "技能树配置格式无效: " + e.getMessage());
        }
        validateConfig(parsed);
        String serialized;
        try {
            serialized = json.writeValueAsString(parsed);
        } catch (Exception e) {
            throw new ObjectiveException(500, "序列化技能树配置失败");
        }
        jdbc.update(
                "INSERT INTO skill_tree_config(id, content_json, updated_by) VALUES(?, ?, ?) "
                        + "ON DUPLICATE KEY UPDATE content_json=VALUES(content_json), updated_by=VALUES(updated_by)",
                CONFIG_ROW_ID, serialized, operator == null ? "" : operator);
        return getConfig();
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> resetConfig() {
        jdbc.update("DELETE FROM skill_tree_config WHERE id=?", CONFIG_ROW_ID);
        return getConfig();
    }

    public void validateConfig(SkillTreeConfig config) {
        if (config == null) throw new ObjectiveException(400, "技能树配置不能为空");
        if (config.getVersion() == null || config.getVersion().trim().isEmpty()) {
            config.setVersion("skill-tree-custom");
        }
        if (config.getDomains() == null || config.getDomains().isEmpty()) {
            throw new ObjectiveException(400, "至少需要一个技能领域");
        }
        if (config.getNodes() == null || config.getNodes().isEmpty()) {
            throw new ObjectiveException(400, "至少需要一个技能节点");
        }
        Set<String> domainCodes = new LinkedHashSet<>();
        for (DomainConfig domain : config.getDomains()) {
            String code = trim(domain.getCode());
            String name = trim(domain.getName());
            if (code.isEmpty() || name.isEmpty()) {
                throw new ObjectiveException(400, "技能领域的 code 与 name 不能为空");
            }
            if (!domainCodes.add(code)) {
                throw new ObjectiveException(400, "技能领域 code 重复: " + code);
            }
            domain.setCode(code);
            domain.setName(name);
            if (domain.getColor() == null || domain.getColor().trim().isEmpty()) {
                domain.setColor("#217e9d");
            }
        }
        Set<String> nodeCodes = new LinkedHashSet<>();
        Map<String, List<String>> prerequisitesMap = new HashMap<>();
        for (NodeConfig node : config.getNodes()) {
            String code = trim(node.getCode());
            String name = trim(node.getName());
            String domainCode = trim(node.getDomainCode());
            if (code.isEmpty() || name.isEmpty()) {
                throw new ObjectiveException(400, "技能节点的 code 与 name 不能为空");
            }
            if (!nodeCodes.add(code)) {
                throw new ObjectiveException(400, "技能节点 code 重复: " + code);
            }
            if (!domainCodes.contains(domainCode)) {
                throw new ObjectiveException(400, "节点 " + code + " 引用了不存在的领域: " + domainCode);
            }
            if (node.getLayer() < 0) {
                throw new ObjectiveException(400, "节点 " + code + " 的层级 layer 不能为负数");
            }
            if (node.getTargetSolved() < 1) {
                throw new ObjectiveException(400, "节点 " + code + " 的目标通过题数 targetSolved 必须 >= 1");
            }
            node.setCode(code);
            node.setName(name);
            node.setDomainCode(domainCode);
            if (node.getPrerequisites() == null) node.setPrerequisites(new ArrayList<String>());
            if (node.getLessonIds() == null) node.setLessonIds(new ArrayList<String>());
            prerequisitesMap.put(code, node.getPrerequisites());
        }
        Map<String, Integer> indegree = new HashMap<>();
        Map<String, List<String>> adj = new HashMap<>();
        for (String code : nodeCodes) {
            indegree.put(code, 0);
            adj.put(code, new ArrayList<String>());
        }
        for (NodeConfig node : config.getNodes()) {
            Set<String> seenPrereq = new HashSet<>();
            List<String> cleanedPrereq = new ArrayList<>();
            for (String rawPrereq : prerequisitesMap.get(node.getCode())) {
                String prereq = trim(rawPrereq);
                if (prereq.isEmpty()) continue;
                if (!nodeCodes.contains(prereq)) {
                    throw new ObjectiveException(400, "节点 " + node.getCode() + " 引用了不存在的前置节点: " + prereq);
                }
                if (prereq.equals(node.getCode())) {
                    throw new ObjectiveException(400, "技能树存在自依赖环: " + prereq);
                }
                if (seenPrereq.add(prereq)) {
                    cleanedPrereq.add(prereq);
                    adj.get(prereq).add(node.getCode());
                    indegree.put(node.getCode(), indegree.get(node.getCode()) + 1);
                }
            }
            node.setPrerequisites(cleanedPrereq);
        }
        Deque<String> queue = new ArrayDeque<>();
        for (Map.Entry<String, Integer> entry : indegree.entrySet()) {
            if (entry.getValue() == 0) queue.add(entry.getKey());
        }
        int visited = 0;
        while (!queue.isEmpty()) {
            String cur = queue.poll();
            visited++;
            for (String nxt : adj.get(cur)) {
                int nextIn = indegree.get(nxt) - 1;
                indegree.put(nxt, nextIn);
                if (nextIn == 0) queue.add(nxt);
            }
        }
        if (visited != nodeCodes.size()) {
            throw new ObjectiveException(400, "技能树前置依赖存在循环，请检查 prerequisites");
        }
    }

    public Map<String, Object> skillTree(String uid) {
        if (uid == null || uid.trim().isEmpty() || uid.length() > 32
                || jdbc.queryForObject("SELECT COUNT(*) FROM user_info WHERE uuid=? AND status=0", Integer.class, uid) != 1) {
            throw new ObjectiveException(404, "用户不存在或不可访问");
        }
        LoadedConfig loaded = loadConfig();
        SkillTreeConfig config = mergeCatalogExtras(loaded.config);
        Map<String, LearningEvidenceManager.TopicEvidence> evidenceMap = evidenceManager.topicEvidence(uid);
        Set<String> readLessons = loadReadLessons(uid);
        Map<String, LessonMeta> lessonIndex = loadLessonIndex();
        Map<String, List<Map<String, Object>>> topicProblems = loadTopicProblems(uid);
        List<Map<String, Object>> publicDocs = loadPublicDocuments();
        Map<String, AlgorithmCatalog.Topic> catalogMap = new HashMap<>();
        for (AlgorithmCatalog.Topic t : catalog.topics()) {
            catalogMap.put(t.getCode(), t);
        }

        Map<String, Integer> masteryMap = new HashMap<>();
        Map<String, Boolean> masteredMap = new HashMap<>();
        Map<String, Boolean> startedMap = new HashMap<>();
        for (NodeConfig node : config.getNodes()) {
            LearningEvidenceManager.TopicEvidence ev = evidenceMap.get(node.getCode());
            long solved = ev == null ? 0 : ev.solved;
            long attempted = ev == null ? 0 : ev.attempted;
            long objSolved = ev == null ? 0 : ev.objectiveSolved;
            Integer repRating = ev == null ? null : ev.representativeRating;
            boolean anyLessonRead = false;
            for (String lid : node.getLessonIds()) {
                if (readLessons.contains(lid)) {
                    anyLessonRead = true;
                    break;
                }
            }
            int mastery = computeMastery(solved, node.getTargetSolved(), repRating, objSolved, anyLessonRead);
            boolean mastered = mastery >= 70 || solved >= node.getTargetSolved();
            boolean started = solved > 0 || attempted > 0 || (ev != null && ev.objectiveAttempted > 0) || anyLessonRead;
            masteryMap.put(node.getCode(), mastery);
            masteredMap.put(node.getCode(), mastered);
            startedMap.put(node.getCode(), started);
        }

        Map<String, String> statusMap = new HashMap<>();
        for (NodeConfig node : config.getNodes()) {
            if (Boolean.TRUE.equals(masteredMap.get(node.getCode()))) {
                statusMap.put(node.getCode(), "MASTERED");
            } else if (Boolean.TRUE.equals(startedMap.get(node.getCode()))) {
                statusMap.put(node.getCode(), "IN_PROGRESS");
            } else {
                boolean prereqsDone = true;
                for (String p : node.getPrerequisites()) {
                    if (!Boolean.TRUE.equals(masteredMap.get(p))) {
                        prereqsDone = false;
                        break;
                    }
                }
                statusMap.put(node.getCode(), prereqsDone ? "RECOMMENDED" : "LOCKED");
            }
        }

        Map<String, NodeConfig> nodeByCode = new HashMap<>();
        for (NodeConfig node : config.getNodes()) nodeByCode.put(node.getCode(), node);

        List<DomainConfig> orderedDomains = new ArrayList<>(config.getDomains());
        orderedDomains.sort(Comparator.comparingInt(DomainConfig::getSortOrder).thenComparing(DomainConfig::getCode));

        Map<String, List<NodeConfig>> nodesByDomain = new LinkedHashMap<>();
        for (DomainConfig d : orderedDomains) nodesByDomain.put(d.getCode(), new ArrayList<NodeConfig>());
        for (NodeConfig n : config.getNodes()) {
            List<NodeConfig> list = nodesByDomain.get(n.getDomainCode());
            if (list != null) list.add(n);
        }

        int totalMastered = 0;
        int totalInProgress = 0;
        int totalRecommended = 0;
        int totalLocked = 0;
        int masterySum = 0;
        List<Map<String, Object>> domainResults = new ArrayList<>();

        for (DomainConfig domain : orderedDomains) {
            List<NodeConfig> domNodes = nodesByDomain.get(domain.getCode());
            domNodes.sort(Comparator.comparingInt(NodeConfig::getLayer).thenComparingInt(NodeConfig::getOrder).thenComparing(NodeConfig::getCode));
            Set<String> domNodeCodes = new HashSet<>();
            for (NodeConfig n : domNodes) domNodeCodes.add(n.getCode());

            int domMastered = 0;
            int domMasterySum = 0;
            List<Map<String, Object>> nodeViews = new ArrayList<>();
            List<Map<String, Object>> edges = new ArrayList<>();
            List<Map<String, Object>> domRecommendedProblems = new ArrayList<>();
            Set<String> seenRecProblemIds = new HashSet<>();

            for (NodeConfig node : domNodes) {
                String status = statusMap.get(node.getCode());
                int mastery = masteryMap.get(node.getCode());
                domMasterySum += mastery;
                masterySum += mastery;
                if ("MASTERED".equals(status)) {
                    domMastered++;
                    totalMastered++;
                } else if ("IN_PROGRESS".equals(status)) {
                    totalInProgress++;
                } else if ("RECOMMENDED".equals(status)) {
                    totalRecommended++;
                } else {
                    totalLocked++;
                }

                LearningEvidenceManager.TopicEvidence ev = evidenceMap.get(node.getCode());
                List<Map<String, Object>> prereqViews = new ArrayList<>();
                for (String prereqCode : node.getPrerequisites()) {
                    NodeConfig prereq = nodeByCode.get(prereqCode);
                    Map<String, Object> pv = new LinkedHashMap<>();
                    pv.put("code", prereqCode);
                    pv.put("name", prereq == null ? prereqCode : prereq.getName());
                    pv.put("domainCode", prereq == null ? "" : prereq.getDomainCode());
                    pv.put("status", statusMap.getOrDefault(prereqCode, "LOCKED"));
                    prereqViews.add(pv);
                    if (domNodeCodes.contains(prereqCode)) {
                        Map<String, Object> edge = new LinkedHashMap<>();
                        edge.put("from", prereqCode);
                        edge.put("to", node.getCode());
                        edge.put("active", Boolean.TRUE.equals(masteredMap.get(prereqCode)));
                        edges.add(edge);
                    }
                }

                List<Map<String, Object>> lessons = new ArrayList<>();
                List<Map<String, Object>> docs = new ArrayList<>();
                Set<String> seenDocIds = new HashSet<>();
                for (String lid : node.getLessonIds()) {
                    LessonMeta lm = lessonIndex.get(lid);
                    Map<String, Object> lv = new LinkedHashMap<>();
                    lv.put("id", lid);
                    lv.put("title", lm == null ? lid : lm.title);
                    lv.put("read", readLessons.contains(lid));
                    lessons.add(lv);
                    if (lm != null) {
                        for (Map<String, Object> mat : lm.materials) {
                            String docId = String.valueOf(mat.get("documentId"));
                            if (seenDocIds.add(docId)) docs.add(mat);
                        }
                    }
                }
                AlgorithmCatalog.Topic catTopic = catalogMap.get(node.getCode());
                for (Map<String, Object> doc : publicDocs) {
                    if (docs.size() >= MAX_NODE_DOCUMENTS) break;
                    String docId = String.valueOf(doc.get("id"));
                    if (seenDocIds.contains(docId)) continue;
                    String title = String.valueOf(doc.get("title")).toLowerCase(Locale.ROOT);
                    if (matchesDoc(title, node.getName(), catTopic)) {
                        seenDocIds.add(docId);
                        Map<String, Object> dv = new LinkedHashMap<>();
                        dv.put("documentId", docId);
                        dv.put("title", doc.get("title"));
                        dv.put("version", doc.get("version"));
                        dv.put("format", doc.get("format"));
                        docs.add(dv);
                    }
                }

                List<Map<String, Object>> problems = topicProblems.getOrDefault(node.getCode(), Collections.<Map<String, Object>>emptyList());
                if ("RECOMMENDED".equals(status) || "IN_PROGRESS".equals(status)) {
                    for (Map<String, Object> prob : problems) {
                        if (domRecommendedProblems.size() >= MAX_DOMAIN_RECOMMENDED) break;
                        String pid = String.valueOf(prob.get("problemId"));
                        if (!Boolean.TRUE.equals(prob.get("solved")) && seenRecProblemIds.add(pid)) {
                            Map<String, Object> rec = new LinkedHashMap<>(prob);
                            rec.put("topicCode", node.getCode());
                            rec.put("topicName", node.getName());
                            domRecommendedProblems.add(rec);
                        }
                    }
                }

                Map<String, Object> nv = new LinkedHashMap<>();
                nv.put("code", node.getCode());
                nv.put("name", node.getName());
                nv.put("domainCode", node.getDomainCode());
                nv.put("layer", node.getLayer());
                nv.put("order", node.getOrder());
                nv.put("targetSolved", node.getTargetSolved());
                nv.put("mastery", mastery);
                nv.put("status", status);
                nv.put("solved", ev == null ? 0L : ev.solved);
                nv.put("attempted", ev == null ? 0L : ev.attempted);
                nv.put("ratedSolved", ev == null ? 0 : ev.ratedSolved);
                nv.put("representativeRating", ev == null ? null : ev.representativeRating);
                nv.put("objectiveAttempted", ev == null ? 0L : ev.objectiveAttempted);
                nv.put("objectiveSolved", ev == null ? 0L : ev.objectiveSolved);
                nv.put("prerequisites", prereqViews);
                nv.put("lessons", lessons);
                nv.put("documents", docs);
                nv.put("problems", problems);
                nodeViews.add(nv);
            }

            if (domRecommendedProblems.isEmpty()) {
                for (NodeConfig node : domNodes) {
                    for (Map<String, Object> prob : topicProblems.getOrDefault(node.getCode(), Collections.<Map<String, Object>>emptyList())) {
                        if (domRecommendedProblems.size() >= MAX_DOMAIN_RECOMMENDED) break;
                        String pid = String.valueOf(prob.get("problemId"));
                        if (!Boolean.TRUE.equals(prob.get("solved")) && seenRecProblemIds.add(pid)) {
                            Map<String, Object> rec = new LinkedHashMap<>(prob);
                            rec.put("topicCode", node.getCode());
                            rec.put("topicName", node.getName());
                            domRecommendedProblems.add(rec);
                        }
                    }
                }
            }

            Map<String, Object> dv = new LinkedHashMap<>();
            dv.put("code", domain.getCode());
            dv.put("name", domain.getName());
            dv.put("color", domain.getColor());
            dv.put("sortOrder", domain.getSortOrder());
            dv.put("totalNodes", domNodes.size());
            dv.put("masteredNodes", domMastered);
            dv.put("avgMastery", domNodes.isEmpty() ? 0 : (int) Math.round((double) domMasterySum / domNodes.size()));
            dv.put("nodes", nodeViews);
            dv.put("edges", edges);
            dv.put("recommendedProblems", domRecommendedProblems);
            domainResults.add(dv);
        }

        int totalNodes = config.getNodes().size();
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalNodes", totalNodes);
        summary.put("masteredNodes", totalMastered);
        summary.put("inProgressNodes", totalInProgress);
        summary.put("recommendedNodes", totalRecommended);
        summary.put("lockedNodes", totalLocked);
        summary.put("avgMastery", totalNodes == 0 ? 0 : (int) Math.round((double) masterySum / totalNodes));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("version", config.getVersion());
        result.put("isCustom", loaded.isCustom);
        result.put("uid", uid);
        result.put("summary", summary);
        result.put("domains", domainResults);
        return result;
    }

    static int computeMastery(long solved, int targetSolved, Integer representativeRating, long objectiveSolved, boolean lessonCompleted) {
        int safeTarget = Math.max(1, targetSolved);
        int coverageScore = Math.min(75, (int) Math.round(75.0 * solved / safeTarget));
        int depthBonus = 0;
        if (representativeRating != null) {
            depthBonus = Math.max(0, Math.min(20, (int) Math.round(20.0 * (representativeRating - 900) / 1300.0)));
        } else if (solved >= safeTarget) {
            depthBonus = 15;
        }
        int conceptBonus = (objectiveSolved > 0 || lessonCompleted) ? 5 : 0;
        return Math.min(100, coverageScore + depthBonus + conceptBonus);
    }

    private SkillTreeConfig mergeCatalogExtras(SkillTreeConfig base) {
        Set<String> domainCodes = new HashSet<>();
        List<DomainConfig> domains = new ArrayList<>();
        for (DomainConfig d : base.getDomains()) {
            domainCodes.add(d.getCode());
            domains.add(d);
        }
        Set<String> nodeCodes = new HashSet<>();
        List<NodeConfig> nodes = new ArrayList<>();
        Map<String, Integer> maxOrderByDomainLayer = new HashMap<>();
        for (NodeConfig n : base.getNodes()) {
            nodeCodes.add(n.getCode());
            nodes.add(n);
            String key = n.getDomainCode() + ":" + n.getLayer();
            int cur = maxOrderByDomainLayer.getOrDefault(key, -1);
            if (n.getOrder() > cur) maxOrderByDomainLayer.put(key, n.getOrder());
        }
        for (AlgorithmCatalog.Topic topic : catalog.topics()) {
            if (!domainCodes.contains(topic.getGroupCode())) {
                DomainConfig extraDom = new DomainConfig();
                extraDom.setCode(topic.getGroupCode());
                extraDom.setName(topic.getGroupName());
                extraDom.setColor(topic.getColor() == null ? "#217e9d" : topic.getColor());
                extraDom.setSortOrder(domains.size());
                domains.add(extraDom);
                domainCodes.add(extraDom.getCode());
            }
            if (!nodeCodes.contains(topic.getCode())) {
                String key = topic.getGroupCode() + ":0";
                int order = maxOrderByDomainLayer.getOrDefault(key, -1) + 1;
                maxOrderByDomainLayer.put(key, order);
                NodeConfig extraNode = new NodeConfig();
                extraNode.setCode(topic.getCode());
                extraNode.setName(topic.getName());
                extraNode.setDomainCode(topic.getGroupCode());
                extraNode.setLayer(0);
                extraNode.setOrder(order);
                extraNode.setTargetSolved(3);
                nodes.add(extraNode);
                nodeCodes.add(extraNode.getCode());
            }
        }
        SkillTreeConfig merged = new SkillTreeConfig();
        merged.setVersion(base.getVersion());
        merged.setDomains(domains);
        merged.setNodes(nodes);
        return merged;
    }

    private LoadedConfig loadConfig() {
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT content_json, updated_by, gmt_modified FROM skill_tree_config WHERE id=?", CONFIG_ROW_ID);
            if (!rows.isEmpty()) {
                Map<String, Object> row = rows.get(0);
                SkillTreeConfig parsed = json.readValue(String.valueOf(row.get("content_json")), SkillTreeConfig.class);
                validateConfig(parsed);
                return new LoadedConfig(parsed, true,
                        row.get("updated_by") == null ? "" : String.valueOf(row.get("updated_by")),
                        row.get("gmt_modified"));
            }
        } catch (Exception e) {
            log.warn("Fallback to default skill tree config: {}", e.getMessage());
        }
        return new LoadedConfig(getDefaultConfig(), false, "", null);
    }

    private Set<String> loadReadLessons(String uid) {
        try {
            List<String> rows = jdbc.queryForList(
                    "SELECT lesson_id FROM knowledge_learning_progress WHERE uid=? AND read_at IS NOT NULL", String.class, uid);
            return new HashSet<>(rows);
        } catch (Exception e) {
            return Collections.emptySet();
        }
    }

    private Map<String, LessonMeta> loadLessonIndex() {
        Map<String, LessonMeta> index = new HashMap<>();
        if (learningManager == null) return index;
        try {
            Map<String, Object> adminView = learningManager.adminGet();
            Object stagesObj = adminView.get("stages");
            if (!(stagesObj instanceof List)) return index;
            for (Object stageObj : (List<?>) stagesObj) {
                if (!(stageObj instanceof KnowledgeLearningManager.Stage)) continue;
                KnowledgeLearningManager.Stage stage = (KnowledgeLearningManager.Stage) stageObj;
                if (stage.getLessons() == null) continue;
                for (KnowledgeLearningManager.Lesson lesson : stage.getLessons()) {
                    LessonMeta lm = new LessonMeta();
                    lm.title = lesson.getTitle();
                    if (lesson.getMaterials() != null) {
                        for (KnowledgeLearningManager.Material mat : lesson.getMaterials()) {
                            Map<String, Object> mv = new LinkedHashMap<>();
                            mv.put("documentId", mat.getDocumentId());
                            mv.put("title", mat.getHeading() == null || mat.getHeading().isEmpty() ? lesson.getTitle() : mat.getHeading());
                            mv.put("page", mat.getPage());
                            lm.materials.add(mv);
                        }
                    }
                    index.put(lesson.getId(), lm);
                }
            }
        } catch (Exception e) {
            log.debug("Unable to resolve lesson metadata: {}", e.getMessage());
        }
        return index;
    }

    private Map<String, List<Map<String, Object>>> loadTopicProblems(String uid) {
        Map<String, List<Map<String, Object>>> map = new HashMap<>();
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT a.code AS topic_code, p.id, p.problem_id, p.title, p.rating, p.difficulty, "
                            + "MAX(CASE WHEN j.status=0 THEN 1 ELSE 0 END) AS solved "
                            + "FROM algorithm_topic a "
                            + "JOIN problem_tag pt ON pt.tid=a.problem_tag_id "
                            + "JOIN problem p ON p.id=pt.pid "
                            + "LEFT JOIN judge j ON j.pid=p.id AND j.uid=? AND j.status=0 "
                            + "WHERE p.auth=1 AND (p.is_group=0 OR p.is_group IS NULL) "
                            + "GROUP BY a.code, p.id, p.problem_id, p.title, p.rating, p.difficulty "
                            + "ORDER BY COALESCE(p.rating, 99999), p.difficulty, p.id",
                    uid);
            for (Map<String, Object> row : rows) {
                String code = String.valueOf(row.get("topic_code"));
                List<Map<String, Object>> list = map.computeIfAbsent(code, k -> new ArrayList<Map<String, Object>>());
                if (list.size() >= MAX_NODE_PROBLEMS) continue;
                Map<String, Object> pv = new LinkedHashMap<>();
                pv.put("id", row.get("id"));
                pv.put("problemId", row.get("problem_id"));
                pv.put("title", row.get("title"));
                pv.put("rating", row.get("rating"));
                pv.put("difficulty", row.get("difficulty"));
                pv.put("solved", row.get("solved") != null && ((Number) row.get("solved")).intValue() == 1);
                list.add(pv);
            }
        } catch (Exception e) {
            log.debug("Unable to load topic problems: {}", e.getMessage());
        }
        return map;
    }

    private List<Map<String, Object>> loadPublicDocuments() {
        try {
            return jdbc.queryForList(
                    "SELECT id, title, published_version AS version, format "
                            + "FROM knowledge_document "
                            + "WHERE visibility='PUBLIC' AND published_version IS NOT NULL AND deleted_at IS NULL "
                            + "ORDER BY gmt_modified DESC LIMIT 200");
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    private boolean matchesDoc(String docTitleLower, String nodeName, AlgorithmCatalog.Topic topic) {
        String nameLower = nodeName == null ? "" : nodeName.trim().toLowerCase(Locale.ROOT);
        if (nameLower.length() >= 2 && docTitleLower.contains(nameLower)) return true;
        if (topic != null && topic.getAliases() != null) {
            for (String alias : topic.getAliases()) {
                String a = alias == null ? "" : alias.trim().toLowerCase(Locale.ROOT);
                if (a.length() >= 3 && docTitleLower.contains(a)) return true;
            }
        }
        return false;
    }

    private String trim(String s) {
        return s == null ? "" : s.trim();
    }

    private static class LoadedConfig {
        final SkillTreeConfig config;
        final boolean isCustom;
        final String updatedBy;
        final Object gmtModified;

        LoadedConfig(SkillTreeConfig config, boolean isCustom, String updatedBy, Object gmtModified) {
            this.config = config;
            this.isCustom = isCustom;
            this.updatedBy = updatedBy;
            this.gmtModified = gmtModified;
        }
    }

    private static class LessonMeta {
        String title;
        List<Map<String, Object>> materials = new ArrayList<>();
    }
}
