package top.hcode.hoj.manager.oj;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.dao.contest.ContestEntityService;
import top.hcode.hoj.manager.oj.ai.AiAccessGuard;
import top.hcode.hoj.pojo.entity.contest.Contest;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.validator.ContestValidator;

import java.sql.Timestamp;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UpsolveReviewManagerTest {

    private JdbcTemplate h2(String name) {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:" + name + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE problem (id BIGINT PRIMARY KEY, problem_id VARCHAR(64), title VARCHAR(255), auth INT, gid BIGINT, is_group TINYINT(1), is_remote TINYINT(1))");
        jdbc.execute("CREATE TABLE contest_problem (id BIGINT PRIMARY KEY, cid BIGINT, pid BIGINT, display_id VARCHAR(32), display_title VARCHAR(255))");
        jdbc.execute("CREATE TABLE contest_paper (contest_id BIGINT PRIMARY KEY)");
        jdbc.execute("CREATE TABLE judge (submit_id BIGINT AUTO_INCREMENT PRIMARY KEY, cid BIGINT, pid BIGINT, gid BIGINT, uid VARCHAR(32), status INT, submit_time TIMESTAMP)");
        jdbc.execute("CREATE TABLE tag (id BIGINT PRIMARY KEY, name VARCHAR(64), gid BIGINT)");
        jdbc.execute("CREATE TABLE problem_tag (pid BIGINT, tid BIGINT)");
        jdbc.execute("CREATE TABLE knowledge_document (id VARCHAR(32) PRIMARY KEY, state VARCHAR(16), visibility VARCHAR(16), published_version INT, updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbc.execute("CREATE TABLE knowledge_version (document_id VARCHAR(32), version INT, title VARCHAR(200), state VARCHAR(16))");
        jdbc.execute("CREATE TABLE knowledge_lecture_source (document_id VARCHAR(32), version INT)");
        jdbc.execute("CREATE TABLE learning_account_task (id VARCHAR(32) PRIMARY KEY, uid VARCHAR(32), kind VARCHAR(16), problem_id BIGINT, title VARCHAR(255), original_due_at VARCHAR(16), current_due_at VARCHAR(16), minutes INT, assigned_ms BIGINT, import_key VARCHAR(64), deleted_ms BIGINT, revision INT, created_ms BIGINT, updated_ms BIGINT)");
        jdbc.execute("CREATE TABLE learning_task_event (id BIGINT AUTO_INCREMENT PRIMARY KEY, task_id VARCHAR(32), kind VARCHAR(16), occurred_ms BIGINT, recorded_ms BIGINT)");
        return jdbc;
    }

    @Test
    @SuppressWarnings("unchecked")
    void classifiesContestProblemsMatchesLecturesAndCreatesIdempotentTodos() {
        JdbcTemplate jdbc = h2("upsolve_review_test");
        long now = System.currentTimeMillis();
        long start = now - 7_200_000L;
        long end = now - 3_600_000L;

        jdbc.update("INSERT INTO problem VALUES (1,'1001','Binary Search Task',1,NULL,0,0)");
        jdbc.update("INSERT INTO problem VALUES (2,'1002','Contest Private DP',3,NULL,0,0)");
        jdbc.update("INSERT INTO contest_problem VALUES (10,100,1,'A','A. Binary Search Task')");
        jdbc.update("INSERT INTO contest_problem VALUES (11,100,2,'B','B. Contest Private DP')");
        jdbc.update("INSERT INTO tag VALUES (1,'二分',NULL)");
        jdbc.update("INSERT INTO problem_tag VALUES (1,1)");
        jdbc.update("INSERT INTO knowledge_document(id,state,visibility,published_version) VALUES('aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa','ACTIVE','PUBLIC',1)");
        jdbc.update("INSERT INTO knowledge_version VALUES('aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',1,'二分答案精讲','INDEXED')");
        jdbc.update("INSERT INTO knowledge_lecture_source VALUES('aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',1)");

        // Problem 1: 2 WA in contest, not solved -> UNSOLVED_ATTEMPTED
        jdbc.update("INSERT INTO judge(cid,pid,gid,uid,status,submit_time) VALUES(100,1,NULL,'stu-1',-1,?)", new Timestamp(start + 1000));
        jdbc.update("INSERT INTO judge(cid,pid,gid,uid,status,submit_time) VALUES(100,1,NULL,'stu-1',-1,?)", new Timestamp(start + 2000));
        // Problem 2: 2 WA + AC in contest -> HIGH_PENALTY_SOLVED
        jdbc.update("INSERT INTO judge(cid,pid,gid,uid,status,submit_time) VALUES(100,2,NULL,'stu-1',-1,?)", new Timestamp(start + 3000));
        jdbc.update("INSERT INTO judge(cid,pid,gid,uid,status,submit_time) VALUES(100,2,NULL,'stu-1',-1,?)", new Timestamp(start + 4000));
        jdbc.update("INSERT INTO judge(cid,pid,gid,uid,status,submit_time) VALUES(100,2,NULL,'stu-1',0,?)", new Timestamp(start + 5000));

        Contest contest = new Contest().setId(100L).setTitle("Weekly #1").setVisible(true)
                .setStartTime(new Date(start)).setEndTime(new Date(end));
        ContestEntityService contestService = mock(ContestEntityService.class);
        when(contestService.getById(100L)).thenReturn(contest);

        UpsolveReviewManager manager = new UpsolveReviewManager() {
            @Override protected AccountProfile actor() {
                AccountProfile p = new AccountProfile();
                p.setUid("stu-1");
                return p;
            }
            @Override protected boolean isRoot() { return false; }
        };
        ReflectionTestUtils.setField(manager, "jdbc", jdbc);
        ReflectionTestUtils.setField(manager, "access", mock(AiAccessGuard.class));
        ReflectionTestUtils.setField(manager, "contestEntityService", contestService);
        ReflectionTestUtils.setField(manager, "contestValidator", mock(ContestValidator.class));
        ReflectionTestUtils.setField(manager, "catalog", new AlgorithmCatalog());
        ReflectionTestUtils.setField(manager, "json", new ObjectMapper());

        Map<String, Object> review = manager.contestReview(100L);
        List<Map<String, Object>> items = (List<Map<String, Object>>) review.get("items");
        assertEquals(2, items.size());
        assertEquals("UNSOLVED_ATTEMPTED", items.get(0).get("category"));
        assertEquals(true, items.get(0).get("publicPractice"));
        assertFalse(((List<?>) items.get(0).get("lectures")).isEmpty());
        assertNotNull(items.get(0).get("lesson"));
        assertEquals("HIGH_PENALTY_SOLVED", items.get(1).get("category"));
        assertEquals(false, items.get(1).get("publicPractice"));

        UpsolveReviewManager.AddTodosRequest req = new UpsolveReviewManager.AddTodosRequest();
        req.sourceType = "CONTEST";
        req.sourceId = 100L;
        req.problemIds = Arrays.asList(1L, 2L);
        Map<String, Object> firstAdd = manager.addUpsolveTodos(req);
        assertEquals(2, firstAdd.get("addedCount"));
        assertEquals(0, firstAdd.get("skippedCount"));

        // Public problem stored as PROBLEM, non-public contest problem stored as TODO
        assertEquals("PROBLEM", jdbc.queryForObject("SELECT kind FROM learning_account_task WHERE problem_id=1", String.class));
        assertEquals("TODO", jdbc.queryForObject("SELECT kind FROM learning_account_task WHERE problem_id IS NULL", String.class));

        // Second call is idempotent
        Map<String, Object> secondAdd = manager.addUpsolveTodos(req);
        assertEquals(0, secondAdd.get("addedCount"));
        assertEquals(2, secondAdd.get("skippedCount"));

        // Running contest is rejected
        contest.setEndTime(new Date(now + 3_600_000L));
        ObjectiveException running = assertThrows(ObjectiveException.class, () -> manager.contestReview(100L));
        assertEquals(400, running.getStatus());
    }
}
