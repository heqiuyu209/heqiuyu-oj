package top.hcode.hoj.manager.oj;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.dao.judge.JudgeEntityService;
import top.hcode.hoj.dao.problem.ProblemEntityService;
import top.hcode.hoj.manager.oj.external.CodeforcesTrainingImportManager;
import top.hcode.hoj.manager.oj.external.CodeforcesVirtualResults;
import top.hcode.hoj.pojo.dto.VirtualContestDTO;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.validator.ContestValidator;
import top.hcode.hoj.validator.JudgeValidator;
import top.hcode.hoj.validator.TrainingValidator;

import java.util.Arrays;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProgrammingVirtualCodeforcesTest {
    private static final long START = 1795950600L;
    private final ObjectMapper json = new ObjectMapper();
    private JdbcTemplate jdbc;
    private ProgrammingVirtualManager manager;
    private CodeforcesVirtualResults source;

    @BeforeEach
    void setup() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:vp_cf;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP ALL OBJECTS");
        jdbc.execute("CREATE TABLE user_info(uuid VARCHAR(32) PRIMARY KEY,status INT)");
        jdbc.execute("CREATE TABLE training(id BIGINT PRIMARY KEY,title VARCHAR(255),status BOOLEAN)");
        jdbc.execute("CREATE TABLE problem(id BIGINT PRIMARY KEY,problem_id VARCHAR(32),title VARCHAR(255),is_remote TINYINT,auth INT,io_score INT)");
        jdbc.execute("CREATE TABLE training_problem(id BIGINT PRIMARY KEY,tid BIGINT,pid BIGINT,display_id VARCHAR(32),rank INT)");
        jdbc.execute("CREATE TABLE external_account(id BIGINT PRIMARY KEY,uid VARCHAR(32),platform VARCHAR(24),handle_key VARCHAR(64),verified_identity VARCHAR(64))");
        jdbc.execute("CREATE TABLE contest_virtual_run(id BIGINT PRIMARY KEY AUTO_INCREMENT,uid VARCHAR(32),cid BIGINT,tid BIGINT,"
                + "request_id VARCHAR(64),title VARCHAR(255),started_at TIMESTAMP(3),ends_at TIMESTAMP(3),program_kind TINYINT,"
                + "oi_score_type VARCHAR(32),cf_round_id INT,cf_account_id BIGINT,cf_handle VARCHAR(64),cf_checked_at TIMESTAMP(3))");
        jdbc.execute("CREATE TABLE virtual_run_problem(run_id BIGINT,slot_id BIGINT,pid BIGINT,display_id VARCHAR(32),"
                + "problem_id VARCHAR(32),title VARCHAR(255),sort_order INT,is_remote TINYINT,max_score INT,PRIMARY KEY(run_id,slot_id))");
        jdbc.execute("CREATE TABLE virtual_run_submission(id BIGINT PRIMARY KEY AUTO_INCREMENT,run_id BIGINT,slot_id BIGINT,"
                + "cf_submit_id BIGINT UNIQUE,submitted_at TIMESTAMP(3),cf_status INT,cf_language VARCHAR(255))");
        jdbc.update("INSERT INTO user_info VALUES('uid',0)");
        jdbc.update("INSERT INTO training VALUES(1,'Imported round',TRUE)");
        jdbc.update("INSERT INTO problem VALUES(10,'CF-4A','A',1,1,100),(11,'CF-4B','B',1,1,100)");
        jdbc.update("INSERT INTO training_problem VALUES(100,1,10,'CF-4A',0),(101,1,11,'CF-4B',1)");
        jdbc.update("INSERT INTO external_account VALUES(5,'uid','CODEFORCES','alice','alice')");
        CodeforcesTrainingImportManager rounds = mock(CodeforcesTrainingImportManager.class);
        when(rounds.virtualDurationSeconds(4)).thenReturn(7200L);
        source = mock(CodeforcesVirtualResults.class);
        AccountProfile participant = new AccountProfile();
        participant.setUid("uid");
        manager = new ProgrammingVirtualManager(jdbc, new DataSourceTransactionManager(dataSource),
                mock(ContestValidator.class), mock(TrainingValidator.class), rounds, source,
                mock(JudgeValidator.class), mock(JudgeEntityService.class), mock(ProblemEntityService.class)) {
            @Override protected AccountProfile actor() { return participant; }
            @Override protected long now() { return (START + 8000) * 1000; }
        };
    }

    @Test
    void onlyVirtualReceiptsCreateAndFillTheRound() {
        when(source.submissions(4, "alice")).thenReturn(
                json.createArrayNode().add(receipt(201L, "PRACTICE", "alice", "A", START, 100)));

        ObjectiveException waiting = assertThrows(ObjectiveException.class,
                () -> manager.start("training", 1, request("native-waiting")));

        assertEquals(409, waiting.getStatus());
        assertEquals(Integer.valueOf(0), jdbc.queryForObject("SELECT COUNT(*) FROM contest_virtual_run", Integer.class));

        ArrayNode submissions = json.createArrayNode();
        submissions.add(receipt(101L, "VIRTUAL", "alice", "A", START, 60));
        submissions.add(receipt(102L, "VIRTUAL", "alice", "B", START, 7199));
        submissions.add(receipt(103L, "VIRTUAL", "alice", "B", START, 7200));
        submissions.add(receipt(104L, "PRACTICE", "alice", "A", START, 127));
        submissions.add(receipt(105L, "VIRTUAL", "alice", "A", START - 8000, 90));
        submissions.add(receipt(106L, "VIRTUAL", "other", "A", START, 85));
        when(source.submissions(4, "alice")).thenReturn(submissions);

        Map<String, Object> run = manager.start("training", 1, request("native-window-1"));

        assertEquals("ENDED", run.get("state"));
        assertEquals(START * 1000, run.get("startedAt"));
        assertEquals((START + 7200) * 1000, run.get("endsAt"));
        assertEquals(Arrays.asList(101L, 102L),
                jdbc.queryForList("SELECT cf_submit_id FROM virtual_run_submission ORDER BY submitted_at", Long.class));
        assertEquals(run.get("id"), manager.start("training", 1, request("native-window-2")).get("id"));
    }

    private static VirtualContestDTO request(String requestId) {
        VirtualContestDTO dto = new VirtualContestDTO();
        dto.setAccountId(5L);
        dto.setRequestId(requestId);
        return dto;
    }

    private ObjectNode receipt(long id, String type, String handle, String index, long start, int elapsed) {
        ObjectNode row = json.createObjectNode().put("id", id).put("contestId", 4)
                .put("creationTimeSeconds", start + elapsed).put("relativeTimeSeconds", elapsed)
                .put("verdict", "OK").put("programmingLanguage", "PyPy 3");
        row.putObject("problem").put("contestId", 4).put("index", index);
        row.putObject("author").put("participantType", type).put("startTimeSeconds", start)
                .putArray("members").addObject().put("handle", handle);
        return row;
    }
}
