package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Getter;
import lombok.Setter;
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
import top.hcode.hoj.utils.ShiroUtils;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class KnowledgeLearningManager {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate parameters;
    private final AiAccessGuard access;
    private final List<Stage> stages;
    private final Set<String> lessonIds = new LinkedHashSet<>();
    private final Set<String> problemIds = new LinkedHashSet<>();
    private final Set<String> documentIds = new LinkedHashSet<>();

    public KnowledgeLearningManager(JdbcTemplate jdbc, ObjectMapper json, AiAccessGuard access) throws IOException {
        this.jdbc = jdbc;
        this.parameters = new NamedParameterJdbcTemplate(jdbc);
        this.access = access;
        try (InputStream input = new ClassPathResource("knowledge-learning-path.json").getInputStream()) {
            stages = json.readValue(input, new TypeReference<List<Stage>>() {});
        }
        validateCurriculum();
    }

    public Map<String, Object> path() {
        String uid = requireReader();
        Map<String, Map<String, Object>> problems = visibleProblems(uid);
        Map<String, Map<String, Object>> documents = visibleDocuments();
        List<Map<String, Object>> publicStages = new ArrayList<>();
        for (Stage stage : stages) {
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
        Map<String, Object> result = progress(uid);
        result.put("stages", publicStages);
        access.requireChat(uid);
        return result;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> record(KnowledgeDTO.LessonProgress event) {
        String uid = requireReader();
        if (event == null || !lessonIds.contains(event.getLessonId()) || event.getRead() == null) {
            throw new ObjectiveException(400, "请选择有效的学习小节");
        }
        jdbc.update("INSERT INTO knowledge_learning_progress(uid,lesson_id,opened_at,read_at)"
                        + " VALUES(?,?,CURRENT_TIMESTAMP(6),CASE WHEN ? THEN CURRENT_TIMESTAMP(6) ELSE NULL END)"
                        + " ON DUPLICATE KEY UPDATE opened_at=GREATEST(opened_at,VALUES(opened_at)),"
                        + "read_at=COALESCE(read_at,VALUES(read_at))",
                uid, event.getLessonId(), event.getRead());
        Map<String, Object> result = progress(uid);
        access.requireChat(uid);
        return result;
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

    private Map<String, Object> progress(String uid) {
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

    private Map<String, Map<String, Object>> visibleProblems(String uid) {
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

    private Map<String, Map<String, Object>> visibleDocuments() {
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

    private void validateCurriculum() {
        if (stages == null || stages.isEmpty()) {
            throw new IllegalStateException("学习路线缺少阶段");
        }
        Set<String> stageIds = new HashSet<>();
        for (Stage stage : stages) {
            if (!validId(stage.getId()) || !stageIds.add(stage.getId()) || stage.getLessons().isEmpty()) {
                throw new IllegalStateException("无效的学习阶段");
            }
            for (Lesson lesson : stage.getLessons()) {
                if (!validId(lesson.getId()) || !lessonIds.add(lesson.getId()) || lesson.getNotes().isEmpty()
                        || lesson.getProblems().size() > 3 || new HashSet<>(lesson.getProblems()).size() != lesson.getProblems().size()) {
                    throw new IllegalStateException("无效的学习小节");
                }
                problemIds.addAll(lesson.getProblems());
                for (Material material : lesson.getMaterials()) {
                    String id = material.getDocumentId();
                    if (id == null || !id.matches("[0-9a-f]{32}")) {
                        throw new IllegalStateException("无效的小节资料");
                    }
                    documentIds.add(id);
                }
            }
        }
    }

    private boolean validId(String id) {
        return id != null && id.matches("[a-z][a-z0-9-]{0,48}");
    }

    @Getter
    @Setter
    public static class Stage {
        private String id;
        private String title;
        private List<Lesson> lessons = Collections.emptyList();
    }

    @Getter
    @Setter
    public static class Lesson {
        private String id;
        private String title;
        private String goal;
        private List<String> notes = Collections.emptyList();
        private List<String> problems = Collections.emptyList();
        private List<Material> materials = Collections.emptyList();
    }

    @Getter
    @Setter
    public static class Material {
        private String documentId;
        private Integer page;
        private String heading;
    }
}
