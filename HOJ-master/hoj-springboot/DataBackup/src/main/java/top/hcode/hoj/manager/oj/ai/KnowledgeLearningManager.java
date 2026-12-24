package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.pojo.dto.KnowledgeDTO;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.utils.RedisUtils;
import top.hcode.hoj.utils.ShiroUtils;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;

@Slf4j(topic = "hoj")
@Component
public class KnowledgeLearningManager {
    static final String LEARNING_PATH_CACHE_KEY = "hoj:knowledge:learning-path:v1";
    private static final long LEARNING_PATH_CACHE_TTL_SECONDS = 120L;

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate parameters;
    private final ObjectMapper json;
    private final AiAccessGuard access;
    private volatile RedisUtils redisUtils;
    private volatile CanonicalTopicRegistry canonicalTopics;
    private volatile CurriculumSnapshot current;
    private volatile String cachedSerializedJson;

    public KnowledgeLearningManager(JdbcTemplate jdbc, ObjectMapper json, AiAccessGuard access) throws IOException {
        this.jdbc = jdbc;
        this.parameters = new NamedParameterJdbcTemplate(jdbc);
        this.json = json;
        this.access = access;
        List<Stage> loaded = loadFromDatabase();
        if (loaded == null) {
            try (InputStream input = new ClassPathResource("knowledge-learning-path.json").getInputStream()) {
                loaded = json.readValue(input, new TypeReference<List<Stage>>() {});
            }
        }
        this.current = validateAndBuild(loaded);
        this.cachedSerializedJson = serializeQuietly(this.current.stages);
    }

    @Autowired(required = false)
    void setRedisUtils(RedisUtils redisUtils) {
        this.redisUtils = redisUtils;
    }

    @Autowired(required = false)
    void setCanonicalTopics(CanonicalTopicRegistry canonicalTopics) {
        this.canonicalTopics = canonicalTopics;
    }

    private String serializeQuietly(List<Stage> stages) {
        try {
            return json.writeValueAsString(stages);
        } catch (Exception e) {
            return null;
        }
    }

    public Map<String, Object> path() {
        String uid = requireReader();
        CurriculumSnapshot snap = getCurrentSnapshot();
        Map<String, Map<String, Object>> problems = visibleProblems(uid, snap.problemIds);
        Map<String, Map<String, Object>> documents = visibleDocuments(snap.documentIds);
        List<Map<String, Object>> publicStages = new ArrayList<>();
        for (Stage stage : snap.stages) {
            List<Map<String, Object>> lessons = new ArrayList<>();
            for (Lesson lesson : stage.getLessons()) {
                List<Map<String, Object>> exercises = new ArrayList<>();
                for (String id : lesson.getProblems()) {
                    Map<String, Object> problem = problems.get(id);
                    if (problem != null) {
                        exercises.add(problem);
                    }
                }
                List<Map<String, Object>> references = new ArrayList<>();
                for (Material material : lesson.getMaterials()) {
                    Map<String, Object> document = documents.get(material.getDocumentId());
                    if (document != null) {
                        Map<String, Object> reference = new LinkedHashMap<>(document);
                        reference.put("page", material.getPage());
                        reference.put("heading", material.getHeading());
                        references.add(reference);
                    }
                }
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("id", lesson.getId());
                entry.put("title", lesson.getTitle());
                entry.put("goal", lesson.getGoal());
                entry.put("content", String.join("\n", lesson.getNotes()));
                entry.put("exercises", exercises);
                entry.put("materials", references);
                lessons.add(entry);
            }
            Map<String, Object> section = new LinkedHashMap<>();
            section.put("id", stage.getId());
            section.put("title", stage.getTitle());
            section.put("lessons", lessons);
            publicStages.add(section);
        }
        Map<String, Object> result = progress(uid, snap.lessonIds);
        result.put("stages", publicStages);
        access.requireChat(uid);
        return result;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> record(KnowledgeDTO.LessonProgress event) {
        String uid = requireReader();
        CurriculumSnapshot snap = getCurrentSnapshot();
        if (event == null || !snap.lessonIds.contains(event.getLessonId()) || event.getRead() == null) {
            throw new ObjectiveException(400, "请选择有效的学习小节");
        }
        jdbc.update("INSERT INTO knowledge_learning_progress(uid,lesson_id,opened_at,read_at)"
                        + " VALUES(?,?,CURRENT_TIMESTAMP(6),CASE WHEN ? THEN CURRENT_TIMESTAMP(6) ELSE NULL END)"
                        + " ON DUPLICATE KEY UPDATE opened_at=GREATEST(opened_at,VALUES(opened_at)),"
                        + "read_at=COALESCE(read_at,VALUES(read_at))",
                uid, event.getLessonId(), event.getRead());
        Map<String, Object> result = progress(uid, snap.lessonIds);
        access.requireChat(uid);
        return result;
    }

    public Map<String, Object> adminGet() {
        CurriculumSnapshot snap = getCurrentSnapshot();
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("stages", snap.stages);
        try {
            List<Map<String, Object>> meta = jdbc.queryForList(
                    "SELECT updated_by, gmt_modified FROM knowledge_learning_path_config WHERE id=1");
            if (!meta.isEmpty()) {
                res.put("updatedBy", meta.get(0).get("updated_by"));
                res.put("gmtModified", meta.get(0).get("gmt_modified"));
            }
        } catch (Exception e) {
            log.warn("Failed to read learning path metadata: {}", e.getMessage());
        }
        return res;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> adminSave(List<Stage> incoming) {
        AccountProfile profile = ShiroUtils.getProfile();
        if (profile == null) {
            throw new ObjectiveException(401, "请先登录");
        }
        CurriculumSnapshot validated;
        try {
            validated = validateAndBuild(incoming);
        } catch (IllegalStateException e) {
            throw new ObjectiveException(400, e.getMessage());
        }
        String serialized;
        try {
            serialized = json.writeValueAsString(validated.stages);
        } catch (Exception e) {
            throw new ObjectiveException(500, "序列化学习路线失败");
        }
        jdbc.update("INSERT INTO knowledge_learning_path_config(id, content_json, updated_by) VALUES(1, ?, ?) "
                        + "ON DUPLICATE KEY UPDATE content_json=VALUES(content_json), updated_by=VALUES(updated_by)",
                serialized, profile.getUsername());
        this.current = validated;
        this.cachedSerializedJson = serialized;
        if (redisUtils != null) {
            try {
                redisUtils.del(LEARNING_PATH_CACHE_KEY);
            } catch (Exception e) {
                log.warn("Failed to invalidate learning path Redis cache: {}", e.getMessage());
            }
        }
        return adminGet();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public synchronized Map<String, Object> attachMaterial(String lessonId, String documentId, String heading) {
        AccountProfile profile = ShiroUtils.getProfile();
        if (profile == null) {
            throw new ObjectiveException(401, "请先登录");
        }
        String normalizedLesson = lessonId == null ? "" : lessonId.trim();
        String normalizedDoc = documentId == null ? "" : documentId.trim();
        if (!validId(normalizedLesson)) {
            throw new ObjectiveException(400, "请选择有效的学习路线小节");
        }
        if (!normalizedDoc.matches("[0-9a-f]{32}")) {
            throw new ObjectiveException(400, "资料标识无效");
        }
        Integer activeCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM knowledge_document WHERE id=? AND state='ACTIVE'", Integer.class, normalizedDoc);
        if (activeCount == null || activeCount != 1) {
            throw new ObjectiveException(404, "资料不存在或已撤回");
        }
        String trimmedHeading = heading == null || heading.trim().isEmpty() ? null : heading.trim();
        if (trimmedHeading != null && trimmedHeading.length() > 200) {
            trimmedHeading = trimmedHeading.substring(0, 200);
        }
        List<Stage> source = loadFromDatabase();
        if (source == null) {
            source = this.current.stages;
        }
        List<Stage> stages;
        try {
            stages = json.readValue(json.writeValueAsString(source), new TypeReference<List<Stage>>() {});
        } catch (Exception e) {
            throw new ObjectiveException(500, "读取学习路线失败");
        }
        Stage matchedStage = null;
        Lesson matchedLesson = null;
        for (Stage stage : stages) {
            if (stage == null || stage.getLessons() == null) continue;
            for (Lesson lesson : stage.getLessons()) {
                if (lesson != null && normalizedLesson.equals(lesson.getId())) {
                    matchedStage = stage;
                    matchedLesson = lesson;
                    break;
                }
            }
            if (matchedLesson != null) break;
        }
        if (matchedLesson == null) {
            throw new ObjectiveException(404, "目标学习路线小节不存在");
        }
        if (matchedLesson.getMaterials() == null) {
            matchedLesson.setMaterials(new ArrayList<>());
        }
        boolean alreadyAttached = false;
        boolean changed = false;
        for (Material material : matchedLesson.getMaterials()) {
            if (material != null && normalizedDoc.equals(material.getDocumentId())) {
                alreadyAttached = true;
                if (trimmedHeading != null && !trimmedHeading.equals(material.getHeading())) {
                    material.setHeading(trimmedHeading);
                    changed = true;
                }
                break;
            }
        }
        if (!alreadyAttached) {
            Material added = new Material();
            added.setDocumentId(normalizedDoc);
            added.setHeading(trimmedHeading);
            matchedLesson.getMaterials().add(added);
            changed = true;
        }
        Map<String, Object> saved = changed ? adminSave(stages) : adminGet();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("attached", true);
        result.put("alreadyAttached", alreadyAttached);
        result.put("stageId", matchedStage.getId());
        result.put("stageTitle", matchedStage.getTitle());
        result.put("lessonId", matchedLesson.getId());
        result.put("lessonTitle", matchedLesson.getTitle());
        result.put("stages", saved.get("stages"));
        return result;
    }

    public List<Map<String, Object>> lessonsForCanonicalTopic(String canonicalTopicId) {
        if (!CanonicalTopicRegistry.isValidCanonicalId(canonicalTopicId)) {
            return Collections.emptyList();
        }
        Set<String> mappedLessonIds = canonicalTopics == null
                ? Collections.emptySet()
                : new HashSet<>(canonicalTopics.lessonIdsFor(canonicalTopicId));
        CurriculumSnapshot snap = getCurrentSnapshot();
        Map<String, Map<String, Object>> documents = visibleDocuments(snap.documentIds);
        List<Map<String, Object>> matched = new ArrayList<>();
        for (Stage stage : snap.stages) {
            for (Lesson lesson : stage.getLessons()) {
                String explicit = lesson.getCanonicalTopicId();
                boolean matches = canonicalTopicId.equals(explicit)
                        || mappedLessonIds.contains(lesson.getId());
                if (!matches) continue;
                List<Map<String, Object>> refs = new ArrayList<>();
                for (Material material : lesson.getMaterials()) {
                    Map<String, Object> doc = documents.get(material.getDocumentId());
                    if (doc != null) {
                        Map<String, Object> ref = new LinkedHashMap<>(doc);
                        ref.put("page", material.getPage());
                        ref.put("heading", material.getHeading());
                        refs.add(ref);
                    }
                }
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("stageId", stage.getId());
                entry.put("stageTitle", stage.getTitle());
                entry.put("lessonId", lesson.getId());
                entry.put("lessonTitle", lesson.getTitle());
                entry.put("goal", lesson.getGoal());
                entry.put("canonicalTopicId", explicit != null ? explicit : canonicalTopicId);
                entry.put("problems", lesson.getProblems());
                entry.put("materials", refs);
                matched.add(entry);
            }
        }
        return matched;
    }

    private CurriculumSnapshot getCurrentSnapshot() {
        RedisUtils redis = this.redisUtils;
        if (redis == null) {
            return this.current;
        }
        try {
            Object cached = redis.get(LEARNING_PATH_CACHE_KEY);
            if (cached instanceof String && !((String) cached).trim().isEmpty()) {
                String raw = (String) cached;
                if (raw.equals(this.cachedSerializedJson) && this.current != null) {
                    return this.current;
                }
                List<Stage> parsed = json.readValue(raw, new TypeReference<List<Stage>>() {});
                CurriculumSnapshot rebuilt = validateAndBuild(parsed);
                this.current = rebuilt;
                this.cachedSerializedJson = raw;
                return rebuilt;
            }
            List<Stage> loaded = loadFromDatabase();
            CurriculumSnapshot rebuilt;
            String serialized;
            if (loaded != null) {
                rebuilt = validateAndBuild(loaded);
                serialized = serializeQuietly(rebuilt.stages);
            } else {
                rebuilt = this.current;
                serialized = this.cachedSerializedJson != null ? this.cachedSerializedJson : serializeQuietly(rebuilt.stages);
            }
            this.current = rebuilt;
            this.cachedSerializedJson = serialized;
            if (serialized != null) {
                redis.set(LEARNING_PATH_CACHE_KEY, serialized, LEARNING_PATH_CACHE_TTL_SECONDS);
            }
            return rebuilt;
        } catch (Exception e) {
            log.warn("Learning path Redis cache unavailable, using local snapshot: {}", e.getMessage());
            return this.current;
        }
    }

    private List<Stage> loadFromDatabase() {
        try {
            List<String> rows = jdbc.queryForList(
                    "SELECT content_json FROM knowledge_learning_path_config WHERE id=1", String.class);
            if (rows.isEmpty() || rows.get(0) == null || rows.get(0).trim().isEmpty()) {
                return null;
            }
            return json.readValue(rows.get(0), new TypeReference<List<Stage>>() {});
        } catch (Exception e) {
            log.warn("Falling back to default learning path resource: {}", e.getMessage());
            return null;
        }
    }

    private String requireReader() {
        AccountProfile profile = ShiroUtils.getProfile();
        if (profile == null) {
            throw new ObjectiveException(401, "请先登录");
        }
        String uid = profile.getUid();
        access.requireChat(uid);
        return uid;
    }

    private Map<String, Object> progress(String uid, Set<String> lessonIds) {
        List<String> readLessons = new ArrayList<>();
        String resumeLesson = null;
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT lesson_id,read_at FROM knowledge_learning_progress"
                + " WHERE uid=? ORDER BY opened_at DESC,lesson_id ASC", uid);
        for (Map<String, Object> row : rows) {
            String lesson = (String) row.get("lesson_id");
            if (!lessonIds.contains(lesson)) {
                continue;
            }
            if (resumeLesson == null) {
                resumeLesson = lesson;
            }
            if (row.get("read_at") != null) {
                readLessons.add(lesson);
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("resumeLesson", resumeLesson);
        result.put("readLessons", readLessons);
        return result;
    }

    private Map<String, Map<String, Object>> visibleProblems(String uid, Set<String> problemIds) {
        if (problemIds.isEmpty()) {
            return Collections.emptyMap();
        }
        return parameters.query("SELECT p.problem_id,p.title,"
                        + " EXISTS (SELECT 1 FROM user_acproblem a JOIN judge j ON j.submit_id=a.submit_id"
                        + " WHERE a.pid=p.id AND a.uid=:uid AND j.uid=a.uid AND j.pid=p.id AND j.status=0"
                        + " AND j.cid=0 AND j.gid IS NULL AND j.paper_run_id IS NULL"
                        + " AND COALESCE(j.judger,'')<>'CodeforcesSync') AS solved"
                        + " FROM problem p WHERE p.problem_id IN (:ids) AND p.auth=1"
                        + " AND p.gid IS NULL AND COALESCE(p.is_group,0)=0",
                new MapSqlParameterSource().addValue("uid", uid).addValue("ids", problemIds), rows -> {
                    Map<String, Map<String, Object>> result = new HashMap<>();
                    while (rows.next()) {
                        String problemId = rows.getString("problem_id");
                        Map<String, Object> problem = new LinkedHashMap<>();
                        problem.put("id", problemId);
                        problem.put("title", rows.getString("title"));
                        problem.put("solved", rows.getBoolean("solved"));
                        result.put(problemId, problem);
                    }
                    return result;
                });
    }

    private Map<String, Map<String, Object>> visibleDocuments(Set<String> documentIds) {
        if (documentIds.isEmpty()) {
            return Collections.emptyMap();
        }
        return parameters.query("SELECT d.id,v.title,v.format,v.version FROM knowledge_document d"
                        + " JOIN knowledge_version v ON v.document_id=d.id AND v.version=d.published_version"
                        + " WHERE d.id IN (:ids) AND d.state='ACTIVE' AND d.visibility='PUBLIC' AND v.state='INDEXED'",
                Collections.singletonMap("ids", documentIds), rows -> {
                    Map<String, Map<String, Object>> result = new HashMap<>();
                    while (rows.next()) {
                        String id = rows.getString("id");
                        Map<String, Object> document = new LinkedHashMap<>();
                        document.put("id", id);
                        document.put("title", rows.getString("title"));
                        document.put("format", rows.getString("format"));
                        document.put("version", rows.getInt("version"));
                        result.put(id, document);
                    }
                    return result;
                });
    }

    private CurriculumSnapshot validateAndBuild(List<Stage> stages) {
        if (stages == null || stages.isEmpty()) {
            throw new IllegalStateException("学习路线至少需要包含一个阶段");
        }
        Set<String> stageIds = new HashSet<>();
        Set<String> lIds = new LinkedHashSet<>();
        Set<String> pIds = new LinkedHashSet<>();
        Set<String> dIds = new LinkedHashSet<>();
        for (Stage stage : stages) {
            if (stage == null || !validId(stage.getId()) || !stageIds.add(stage.getId())
                    || stage.getTitle() == null || stage.getTitle().trim().isEmpty()
                    || stage.getLessons() == null || stage.getLessons().isEmpty()) {
                throw new IllegalStateException("无效的学习阶段（ID 须为小写字母/数字/连字符且包含至少一个小节）");
            }
            for (Lesson lesson : stage.getLessons()) {
                if (lesson == null || !validId(lesson.getId()) || !lIds.add(lesson.getId())
                        || lesson.getTitle() == null || lesson.getTitle().trim().isEmpty()
                        || lesson.getNotes() == null || lesson.getNotes().isEmpty()) {
                    throw new IllegalStateException("无效的学习小节：" + (lesson == null ? "" : lesson.getId()));
                }
                List<String> probs = lesson.getProblems() == null ? Collections.emptyList() : lesson.getProblems();
                if (probs.size() > 3 || new HashSet<>(probs).size() != probs.size()) {
                    throw new IllegalStateException("小节关联题号不能超过 3 道且不能重复：" + lesson.getId());
                }
                pIds.addAll(probs);
                List<Material> mats = lesson.getMaterials() == null ? Collections.emptyList() : lesson.getMaterials();
                for (Material material : mats) {
                    String id = material == null ? null : material.getDocumentId();
                    if (id == null || !id.matches("[0-9a-f]{32}")) {
                        throw new IllegalStateException("无效的小节资料 ID（须为 32 位十六进制）：" + id);
                    }
                    dIds.add(id);
                }
            }
        }
        return new CurriculumSnapshot(stages, lIds, pIds, dIds);
    }

    private boolean validId(String id) {
        return id != null && id.matches("[a-z][a-z0-9-]{0,48}");
    }

    private static final class CurriculumSnapshot {
        final List<Stage> stages;
        final Set<String> lessonIds;
        final Set<String> problemIds;
        final Set<String> documentIds;

        CurriculumSnapshot(List<Stage> stages, Set<String> lessonIds, Set<String> problemIds, Set<String> documentIds) {
            this.stages = Collections.unmodifiableList(stages);
            this.lessonIds = Collections.unmodifiableSet(lessonIds);
            this.problemIds = Collections.unmodifiableSet(problemIds);
            this.documentIds = Collections.unmodifiableSet(documentIds);
        }
    }

    @Getter
    @Setter
    public static class Stage {
        private String id;
        private String title;
        private List<Lesson> lessons = new ArrayList<>();
    }

    @Getter
    @Setter
    public static class Lesson {
        private String id;
        private String title;
        private String goal;
        private String canonicalTopicId;
        private List<String> notes = new ArrayList<>();
        private List<String> problems = new ArrayList<>();
        private List<Material> materials = new ArrayList<>();
    }

    @Getter
    @Setter
    public static class Material {
        private String documentId;
        private Integer page;
        private String heading;
    }
}
