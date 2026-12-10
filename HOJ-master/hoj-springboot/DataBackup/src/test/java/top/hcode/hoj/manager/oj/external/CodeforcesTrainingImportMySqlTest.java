package top.hcode.hoj.manager.oj.external;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.dao.training.TrainingProblemEntityService;
import top.hcode.hoj.manager.admin.training.AdminTrainingManager;
import top.hcode.hoj.pojo.dto.TrainingDTO;
import top.hcode.hoj.pojo.entity.training.TrainingProblem;
import top.hcode.hoj.shiro.AccountProfile;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named = "HOJ_CF_IMPORT_MYSQL_PORT", matches = "[1-9][0-9]{0,4}")
class CodeforcesTrainingImportMySqlTest {
    @Test
    void failedDraftRollsBackAndConcurrentImportsShareOneDraft() throws Exception {
        String port = System.getenv("HOJ_CF_IMPORT_MYSQL_PORT");
        DriverManagerDataSource database = new DriverManagerDataSource("jdbc:mysql://127.0.0.1:" + port
                + "/hoj_cf_training_it?useSSL=false&serverTimezone=UTC&allowPublicKeyRetrieval=true",
                "root", "");
        JdbcTemplate jdbc = new JdbcTemplate(database);
        assertEquals("REPEATABLE-READ", jdbc.queryForObject("SELECT @@transaction_isolation", String.class));
        jdbc.execute("CREATE TABLE training(id BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY, title VARCHAR(500), "
                + "is_group BOOLEAN DEFAULT FALSE, description TEXT)");
        jdbc.execute("CREATE TABLE training_category(id BIGINT PRIMARY KEY)");
        jdbc.execute("CREATE TABLE problem(id BIGINT AUTO_INCREMENT PRIMARY KEY,problem_id VARCHAR(255) UNIQUE,"
                + "auth INT,is_remote BOOLEAN,is_group BOOLEAN,gid BIGINT,description TEXT)");
        jdbc.execute("CREATE TABLE training_problem(id BIGINT AUTO_INCREMENT PRIMARY KEY,tid BIGINT UNSIGNED,"
                + "pid BIGINT,display_id VARCHAR(255),`rank` INT, FOREIGN KEY(tid) REFERENCES training(id),"
                + "FOREIGN KEY(pid) REFERENCES problem(id),FOREIGN KEY(display_id) REFERENCES problem(problem_id))");
        jdbc.execute("CREATE TABLE remote_catalog_problem(problem_key VARCHAR(128) PRIMARY KEY,"
                + "contest_id INT, problem_index VARCHAR(16), title VARCHAR(255),available BOOLEAN)");
        jdbc.execute("CREATE TABLE codeforces_training_import(contest_id INT UNSIGNED PRIMARY KEY,"
                + "training_id BIGINT UNSIGNED UNIQUE NOT NULL,FOREIGN KEY(training_id) REFERENCES training(id) ON DELETE CASCADE)");
        jdbc.update("INSERT INTO training_category VALUES(7)");
        jdbc.update("INSERT INTO problem(problem_id,auth,is_remote,is_group,description) VALUES('CF-4A',1,1,0,'Existing')");
        jdbc.update("INSERT INTO remote_catalog_problem VALUES('cf:contest:4:A',4,'A','First',1),"
                + "('cf:contest:4:B',4,'B','Second',1)");

        CodeforcesDataClient source = mock(CodeforcesDataClient.class);
        when(source.contests()).thenReturn(new ObjectMapper().readTree("[{\"id\":4,\"name\":\"Round 4\",\"phase\":\"FINISHED\"}]"));
        RemoteCaptureManager capture = mock(RemoteCaptureManager.class);
        when(capture.trainingCaptureEnabled()).thenReturn(true);
        when(capture.approveForTraining(eq("cf:contest:4:B"), any())).thenAnswer(call -> jdbc.update(
                "INSERT INTO problem(problem_id,auth,is_remote,is_group,description) VALUES('CF-4B',1,1,0,'Imported')") == 1);
        AdminTrainingManager training = mock(AdminTrainingManager.class);
        AtomicReference<CyclicBarrier> bothCreating = new AtomicReference<>();
        doAnswer(call -> {
            CyclicBarrier gate = bothCreating.get();
            if (gate != null) gate.await(10, TimeUnit.SECONDS);
            TrainingDTO input = call.getArgument(0);
            assertFalse(input.getTraining().getStatus());
            assertEquals("fixture-admin", input.getTraining().getAuthor());
            jdbc.update("INSERT INTO training(title,description) VALUES(?,?)",
                    input.getTraining().getTitle(), input.getTraining().getDescription());
            input.getTraining().setId(jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class));
            return null;
        }).when(training).addTraining(any(TrainingDTO.class));
        TrainingProblemEntityService assignments = mock(TrainingProblemEntityService.class);
        AtomicBoolean fail = new AtomicBoolean(true);
        when(assignments.saveBatch(anyCollection())).thenAnswer(call -> {
            Collection<TrainingProblem> links = call.getArgument(0);
            for (TrainingProblem link : links) jdbc.update("INSERT INTO training_problem(tid,pid,display_id,`rank`) VALUES(?,?,?,?)",
                    link.getTid(), link.getPid(), link.getDisplayId(), link.getRank());
            return !fail.get();
        });

        CodeforcesTrainingImportManager manager = new CodeforcesTrainingImportManager(jdbc,
                new DataSourceTransactionManager(database), source, new CodeforcesStatementClient(),
                mock(RemoteCatalogManager.class), capture, training, assignments);
        String page = "<div class='problem-statement'><div class='header'><div class='title'>B. Second</div>"
                + "<div class='time-limit'>1 second</div><div class='memory-limit'>64 megabytes</div></div><p>Fixture.</p></div>";
        Callable<Map<String,Object>> create = () -> {
            Subject user = mock(Subject.class);
            AccountProfile profile = mock(AccountProfile.class);
            when(profile.getUsername()).thenReturn("fixture-admin");
            when(user.getPrincipal()).thenReturn(profile);
            ThreadContext.bind(user);
            try {
                return manager.create(4, 7L, page);
            } finally {
                ThreadContext.remove();
            }
        };
        assertThrows(ObjectiveException.class, create::call);
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM training", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM problem", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM codeforces_training_import", Integer.class));

        fail.set(false);
        bothCreating.set(new CyclicBarrier(2));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Map<String,Object>> first = pool.submit(create);
            Future<Map<String,Object>> second = pool.submit(create);
            Map<String,Object> a = first.get(30, TimeUnit.SECONDS), b = second.get(30, TimeUnit.SECONDS);
            assertEquals(a.get("trainingId"), b.get("trainingId"));
            assertNotEquals(a.get("created"), b.get("created"));
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM training", Integer.class));
            assertEquals(Arrays.asList("CF-4A", "CF-4B"), jdbc.queryForList(
                    "SELECT display_id FROM training_problem ORDER BY training_problem.rank", String.class));
            assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM problem", Integer.class));
        } finally {
            pool.shutdownNow();
        }
    }
}
