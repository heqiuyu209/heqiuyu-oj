package top.hcode.hoj.manager.oj.external;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import top.hcode.hoj.mapper.JudgeMapper;
import top.hcode.hoj.pojo.entity.judge.Judge;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ExternalJudgeProjectionManagerTest {
    private static final Instant BASE = Instant.parse("2026-12-30T00:00:00Z");
    private JdbcTemplate jdbc;
    private ExternalJudgeProjectionManager manager;

    private static Timestamp ts(long secondsOffset) {
        return Timestamp.from(BASE.plusSeconds(secondsOffset));
    }

    @BeforeEach
    void setup() {
        DriverManagerDataSource db = new DriverManagerDataSource(
                "jdbc:h2:mem:ext_judge_proj;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(db);
        jdbc.execute("DROP ALL OBJECTS");
        jdbc.execute("CREATE TABLE user_info (uuid VARCHAR(32) PRIMARY KEY, username VARCHAR(64), status INT)");
        jdbc.execute("CREATE TABLE problem (id BIGINT PRIMARY KEY, problem_id VARCHAR(64), is_remote INT, auth INT, gid BIGINT)");
        jdbc.execute("CREATE TABLE external_account (id BIGINT PRIMARY KEY, uid VARCHAR(32), platform VARCHAR(24), "
                + "handle VARCHAR(64), handle_key VARCHAR(64), verified_identity VARCHAR(64), last_success_at TIMESTAMP(3))");
        jdbc.execute("CREATE TABLE external_sync_job (account_id BIGINT PRIMARY KEY, stage VARCHAR(24))");
        jdbc.execute("CREATE TABLE external_submission (account_id BIGINT, external_id BIGINT, problem_key VARCHAR(120), "
                + "verdict VARCHAR(32), submitted_at BIGINT, individual INT, programming_language VARCHAR(255), "
                + "time_ms INT, memory_kb INT, PRIMARY KEY (account_id, external_id))");
        jdbc.execute("CREATE TABLE judge (submit_id BIGINT AUTO_INCREMENT PRIMARY KEY, pid BIGINT, display_pid VARCHAR(64), "
                + "uid VARCHAR(32), username VARCHAR(64), cid BIGINT, cpid BIGINT, gid BIGINT, paper_run_id BIGINT, "
                + "judger VARCHAR(64), vjudge_submit_id BIGINT, status INT, code CLOB, submit_time TIMESTAMP(3), "
                + "language VARCHAR(255), time INT, memory INT, share INT)");
        jdbc.execute("CREATE TABLE external_judge_projection (platform VARCHAR(24) NOT NULL, external_id BIGINT NOT NULL, "
                + "pid BIGINT NOT NULL, submit_id BIGINT NOT NULL, PRIMARY KEY (platform, external_id, pid), "
                + "UNIQUE (submit_id))");
        jdbc.execute("CREATE TABLE external_judge_cursor (account_id BIGINT PRIMARY KEY, synced_at TIMESTAMP(3) NOT NULL)");
        jdbc.execute("CREATE TABLE training (id BIGINT PRIMARY KEY, gid BIGINT, auth VARCHAR(24), status INT)");
        jdbc.execute("CREATE TABLE training_problem (id BIGINT PRIMARY KEY, tid BIGINT, pid BIGINT)");
        jdbc.execute("CREATE TABLE training_register (tid BIGINT, uid VARCHAR(32), status INT)");
        jdbc.execute("CREATE TABLE training_record (tid BIGINT, tpid BIGINT, pid BIGINT, uid VARCHAR(32), submit_id BIGINT)");

        jdbc.update("INSERT INTO user_info VALUES('u1','alice',0),('u2','bob',0)");
        jdbc.update("INSERT INTO problem VALUES(101,'AC-abc489_a',1,1,NULL),(102,'NC-12345',1,1,NULL),(103,'QOJ-9001',1,1,NULL)");

        JudgeMapper judges = mock(JudgeMapper.class);
        when(judges.insert(any(Judge.class))).thenAnswer(invocation -> {
            Judge record = invocation.getArgument(0);
            GeneratedKeyHolder key = new GeneratedKeyHolder();
            jdbc.update(conn -> {
                PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO judge(pid,display_pid,uid,username,cid,cpid,gid,paper_run_id,judger,vjudge_submit_id,"
                                + "status,code,submit_time,language,time,memory,share) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                        Statement.RETURN_GENERATED_KEYS);
                ps.setLong(1, record.getPid());
                ps.setString(2, record.getDisplayPid());
                ps.setString(3, record.getUid());
                ps.setString(4, record.getUsername());
                ps.setLong(5, record.getCid());
                ps.setLong(6, record.getCpid());
                ps.setObject(7, record.getGid());
                ps.setObject(8, record.getPaperRunId());
                ps.setString(9, record.getJudger());
                ps.setLong(10, record.getVjudgeSubmitId());
                ps.setInt(11, record.getStatus());
                ps.setString(12, record.getCode());
                ps.setTimestamp(13, new Timestamp(record.getSubmitTime().getTime()));
                ps.setString(14, record.getLanguage());
                ps.setObject(15, record.getTime());
                ps.setObject(16, record.getMemory());
                ps.setInt(17, Boolean.TRUE.equals(record.getShare()) ? 1 : 0);
                return ps;
            }, key);
            record.setSubmitId(key.getKey().longValue());
            return 1;
        });

        manager = new ExternalJudgeProjectionManager(jdbc, new DataSourceTransactionManager(db), judges);
    }

    @Test
    void projectsAtCoderNowCoderAndQojIdempotentlyWithoutCrossPlatformCollision() {
        jdbc.update("INSERT INTO external_account VALUES"
                + "(1,'u1','ATCODER','alice_ac','alice_ac','alice_ac',?),"
                + "(2,'u1','NOWCODER','10086','10086','10086',?),"
                + "(3,'u1','QOJ','alice_qoj','alice_qoj','alice_qoj',?)", ts(10), ts(10), ts(10));
        jdbc.update("INSERT INTO external_sync_job VALUES(1,'DONE'),(2,'DONE'),(3,'DONE')");
        jdbc.update("INSERT INTO external_submission VALUES"
                + "(1,10001,'atcoder:task:abc489_a','OK',1700000001,0,'C++ 20 (gcc 12.2)',15,NULL),"
                + "(2,20001,'nowcoder:acm:12345','WRONG_ANSWER',1700000002,0,'C++',20,1024),"
                + "(3,10001,'qoj:problem:9001','PENDING',1700000003,0,'C++17',NULL,NULL),"
                + "(1,10002,'atcoder:task:unimported_z','OK',1700000004,0,'Python',5,NULL)");

        jdbc.update("INSERT INTO training VALUES(10,NULL,'Private',1)");
        jdbc.update("INSERT INTO training_problem VALUES(100,10,101)");
        jdbc.update("INSERT INTO training_register VALUES(10,'u1',1)");

        manager.projectReadyAccounts();
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM judge", Integer.class));
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM external_judge_projection", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM training_record", Integer.class));

        Map<String, Object> ac = jdbc.queryForMap("SELECT * FROM judge WHERE pid=101");
        assertEquals("ExternalSync:ATCODER", ac.get("judger"));
        assertEquals(10001L, ((Number) ac.get("vjudge_submit_id")).longValue());
        assertEquals(0, ((Number) ac.get("status")).intValue());
        assertEquals("C++ 20 (gcc 12.2)", ac.get("language"));
        assertEquals(15, ((Number) ac.get("time")).intValue());

        Map<String, Object> nc = jdbc.queryForMap("SELECT * FROM judge WHERE pid=102");
        assertEquals("ExternalSync:NOWCODER", nc.get("judger"));
        assertEquals(-1, ((Number) nc.get("status")).intValue());

        Map<String, Object> qoj = jdbc.queryForMap("SELECT * FROM judge WHERE pid=103");
        assertEquals("ExternalSync:QOJ", qoj.get("judger"));
        assertEquals(10001L, ((Number) qoj.get("vjudge_submit_id")).longValue());
        assertEquals(7, ((Number) qoj.get("status")).intValue());

        // Re-run with unchanged cursor and then with advanced cursor + rejudged QOJ verdict.
        manager.projectReadyAccounts();
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM judge", Integer.class));

        jdbc.update("UPDATE external_submission SET verdict='AC',time_ms=42,memory_kb=2048 WHERE account_id=3 AND external_id=10001");
        jdbc.update("UPDATE external_account SET last_success_at=? WHERE id IN (1,2,3)", ts(20));
        manager.projectReadyAccounts();

        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM judge", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM training_record", Integer.class));
        Map<String, Object> qojUpdated = jdbc.queryForMap("SELECT * FROM judge WHERE pid=103");
        assertEquals(0, ((Number) qojUpdated.get("status")).intValue());
        assertEquals(42, ((Number) qojUpdated.get("time")).intValue());
        assertEquals(2048, ((Number) qojUpdated.get("memory")).intValue());
    }

    @Test
    void skipsUnverifiedAccountsAndExistingJudgeSubmissions() {
        jdbc.update("INSERT INTO external_account VALUES"
                + "(1,'u1','ATCODER','alice_ac','alice_ac',NULL,?),"
                + "(2,'u2','QOJ','bob_qoj','bob_qoj','bob_qoj',?)", ts(10), ts(10));
        jdbc.update("INSERT INTO external_sync_job VALUES(1,'DONE'),(2,'DONE')");
        jdbc.update("INSERT INTO external_submission VALUES"
                + "(1,50001,'atcoder:task:abc489_a','OK',1700000001,0,'C++',10,NULL),"
                + "(2,50002,'qoj:problem:9001','OK',1700000002,0,'C++',10,NULL)");
        jdbc.update("INSERT INTO judge(pid,display_pid,uid,username,cid,cpid,gid,judger,vjudge_submit_id,status,code,submit_time,share) "
                + "VALUES(103,'QOJ-9001','u2','bob',0,0,NULL,'PersonalRemote',50002,0,'',?,0)", ts(1));

        manager.projectReadyAccounts();

        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM judge");
        assertEquals(1, rows.size());
        assertEquals("PersonalRemote", rows.get(0).get("judger"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM external_judge_projection", Integer.class));
    }
}
