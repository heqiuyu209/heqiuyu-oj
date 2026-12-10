package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.util.StreamUtils;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.pojo.dto.KnowledgeDTO;
import top.hcode.hoj.shiro.AccountProfile;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class KnowledgeLearningManagerTest {
    private JdbcTemplate jdbc;
    private KnowledgeLearningManager manager;
    private AiAccessGuard access;

    @BeforeEach
    void setUp() throws Exception {
        DriverManagerDataSource source = new DriverManagerDataSource("jdbc:h2:mem:knowledge_path_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(source);
        String schema;
        try (InputStream input = new ClassPathResource("knowledge-base.sql").getInputStream()) {
            schema = StreamUtils.copyToString(input, StandardCharsets.UTF_8).replace(" COLLATE=utf8mb4_bin", "");
        }
        try (Connection connection = source.getConnection()) {
            ScriptUtils.executeSqlScript(connection, new ByteArrayResource(schema.getBytes(StandardCharsets.UTF_8)));
        }
        jdbc.execute("CREATE TABLE problem(id BIGINT PRIMARY KEY,problem_id VARCHAR(40),title VARCHAR(200),auth INT,gid BIGINT,is_group BOOLEAN)");
        jdbc.execute("CREATE TABLE judge(submit_id BIGINT PRIMARY KEY,uid VARCHAR(32),pid BIGINT,status INT,cid BIGINT,gid BIGINT,paper_run_id BIGINT,judger VARCHAR(40))");
        jdbc.execute("CREATE TABLE user_acproblem(uid VARCHAR(32),pid BIGINT,submit_id BIGINT)");
        jdbc.update("INSERT INTO problem VALUES(7,'1','A+B',1,NULL,FALSE)");
        access = mock(AiAccessGuard.class);
        ProxyFactory factory = new ProxyFactory(new KnowledgeLearningManager(jdbc, new ObjectMapper(), access));
        factory.setProxyTargetClass(true);
        factory.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(source), new AnnotationTransactionAttributeSource()));
        manager = (KnowledgeLearningManager) factory.getProxy();
        signIn("alice");
    }

    @AfterEach
    void clearSubject() {
        ThreadContext.remove();
    }

    @Test
    void exposesOrderedLessonsAndUsesOnlyPublicStandaloneAcceptedEvidence() {
        List<Map<String, Object>> stages = entries(manager.path(), "stages");
        assertEquals(Arrays.asList("C 语言入门", "C++ 语法与常用 STL", "算法学习"),
                stages.stream().map(stage -> stage.get("title")).collect(Collectors.toList()));
        assertEquals(17, stages.stream().mapToInt(stage -> entries(stage, "lessons").size()).sum());

        addSubmission(1, "bob", 0, 0, null, null, "local");
        addSubmission(2, "alice", -1, 0, null, null, "local");
        addSubmission(3, "alice", 0, 1, null, null, "local");
        addSubmission(4, "alice", 0, 0, 1L, null, "local");
        addSubmission(5, "alice", 0, 0, null, 1L, "local");
        addSubmission(6, "alice", 0, 0, null, null, "CodeforcesSync");
        assertEquals(false, exercises().get(0).get("solved"));

        addSubmission(7, "alice", 0, 0, null, null, "local");
        assertEquals(true, exercises().get(0).get("solved"));
        jdbc.update("UPDATE problem SET auth=2 WHERE id=7");
        assertTrue(exercises().isEmpty());
        jdbc.update("UPDATE problem SET auth=1,is_group=TRUE WHERE id=7");
        assertTrue(exercises().isEmpty());
    }

    @Test
    void savesLatestLessonAndPreservesReadTimeAcrossVisitsAndAccounts() {
        assertNull(manager.path().get("resumeLesson"));
        assertEquals(Collections.emptyList(), manager.record(event("c-input-output", false)).get("readLessons"));
        assertEquals(Collections.singletonList("c-input-output"),
                manager.record(event("c-input-output", true)).get("readLessons"));
        Timestamp readAt = jdbc.queryForObject("SELECT read_at FROM knowledge_learning_progress WHERE uid='alice'", Timestamp.class);
        assertNotNull(readAt);
        manager.record(event("c-input-output", false));
        manager.record(event("c-input-output", true));
        assertEquals(readAt, jdbc.queryForObject("SELECT read_at FROM knowledge_learning_progress WHERE uid='alice'", Timestamp.class));
        jdbc.update("UPDATE knowledge_learning_progress SET opened_at='2020-01-01 00:00:00' WHERE uid='alice'");
        assertEquals("cpp-streams", manager.record(event("cpp-streams", false)).get("resumeLesson"));
        assertEquals(Collections.singletonList("c-input-output"), manager.path().get("readLessons"));

        signIn("bob");
        assertNull(manager.path().get("resumeLesson"));
        assertEquals(Collections.emptyList(), manager.path().get("readLessons"));
        manager.record(event("algo-dp", true));
        signIn("alice");
        assertEquals("cpp-streams", manager.path().get("resumeLesson"));
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM knowledge_learning_progress", Integer.class));
    }

    @Test
    void rejectsUnknownLessonsAndRollsBackWhenAccessChangesDuringAWrite() {
        assertEquals(400, assertThrows(ObjectiveException.class,
                () -> manager.record(event("unknown-lesson", true))).getStatus());
        assertEquals(400, assertThrows(ObjectiveException.class,
                () -> manager.record(event("c-input-output", null))).getStatus());
        doNothing().doThrow(new ObjectiveException(403, "参赛限制")).when(access).requireChat("alice");
        assertEquals(403, assertThrows(ObjectiveException.class,
                () -> manager.record(event("c-input-output", true))).getStatus());
        assertEquals(403, assertThrows(ObjectiveException.class, manager::path).getStatus());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM knowledge_learning_progress", Integer.class));
    }

    private void signIn(String uid) {
        AccountProfile profile = new AccountProfile();
        profile.setUid(uid);
        Subject subject = mock(Subject.class);
        when(subject.getPrincipal()).thenReturn(profile);
        ThreadContext.bind(subject);
    }

    private void addSubmission(long id, String uid, int status, long cid, Long gid, Long paperRun, String judger) {
        jdbc.update("INSERT INTO judge VALUES(?,?,7,?,?,?,?,?)", id, uid, status, cid, gid, paperRun, judger);
        jdbc.update("INSERT INTO user_acproblem VALUES(?,7,?)", uid, id);
    }

    private KnowledgeDTO.LessonProgress event(String lesson, Boolean read) {
        KnowledgeDTO.LessonProgress event = new KnowledgeDTO.LessonProgress();
        event.setLessonId(lesson);
        event.setRead(read);
        return event;
    }

    private List<Map<String, Object>> exercises() {
        Map<String, Object> stage = entries(manager.path(), "stages").get(0);
        return entries(entries(stage, "lessons").get(0), "exercises");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> entries(Map<String, Object> container, String key) {
        return (List<Map<String, Object>>) container.get(key);
    }
}
