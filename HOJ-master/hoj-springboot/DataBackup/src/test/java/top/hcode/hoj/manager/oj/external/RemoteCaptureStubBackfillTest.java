package top.hcode.hoj.manager.oj.external;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.manager.admin.problem.RemoteProblemManager;
import top.hcode.hoj.pojo.dto.RemoteStatementDTO.Content;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class RemoteCaptureStubBackfillTest {
    private static final String CF_KEY = "cf:contest:2305:A";
    private static final String CF_URL = "https://codeforces.com/contest/2305/problem/A";
    private static final String ADMIN_UID = "capture-stub-admin";
    private static final String CF_HTML = "<div class='problem-statement'><div class='header'><div class='title'>A. Quiet-Hour Alarm</div>"
            + "<div class='time-limit'>2 seconds</div><div class='memory-limit'>256 megabytes</div></div>"
            + "<div><p>Given integers <script type='math/tex'>n</script>.</p></div>"
            + "<div class='input-specification'><p>One integer</p></div>"
            + "<div class='output-specification'><p>Yes or No</p></div>"
            + "<div class='sample-tests'><div class='input'><pre>3</pre></div><div class='output'><pre>Yes</pre></div></div></div>";

    private JdbcTemplate jdbc;
    private CodeforcesStatementClient cf;
    private AtCoderStatementClient at;
    private RemoteProblemManager remoteProblems;
    private RemoteStatementManager statements;
    private RemoteCaptureManager captures;

    @BeforeEach
    void setup() {
        DriverManagerDataSource db = new DriverManagerDataSource(
                "jdbc:h2:mem:capture_stub;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(db);
        jdbc.execute("DROP ALL OBJECTS");
        jdbc.execute("CREATE TABLE user_info (uuid VARCHAR(32) PRIMARY KEY, username VARCHAR(64) NOT NULL, password VARCHAR(128) NOT NULL, status INT NOT NULL DEFAULT 0)");
        jdbc.execute("CREATE TABLE remote_catalog_problem (problem_key VARCHAR(128) PRIMARY KEY, contest_id BIGINT, problem_index VARCHAR(32), title VARCHAR(255), tags_json VARCHAR(1024), rating INT, content_hash CHAR(64), available TINYINT(1) NOT NULL DEFAULT 1)");
        jdbc.execute("CREATE TABLE remote_statement_version (id BIGINT AUTO_INCREMENT PRIMARY KEY, problem_key VARCHAR(128) NOT NULL, language VARCHAR(16) NOT NULL, content_hash CHAR(64) NOT NULL, source_hash CHAR(64), content_json CLOB NOT NULL, origin VARCHAR(16) NOT NULL, review_status VARCHAR(16) NOT NULL, created_by VARCHAR(32), created_at TIMESTAMP, UNIQUE (problem_key, language, content_hash, source_hash))");
        jdbc.execute("CREATE TABLE remote_statement_current (problem_key VARCHAR(128) PRIMARY KEY, version_id BIGINT NOT NULL, translation_version_id BIGINT)");
        jdbc.execute("CREATE TABLE remote_problem_import (problem_key VARCHAR(128) PRIMARY KEY, requested_by VARCHAR(32), requested_author VARCHAR(64), state VARCHAR(16), last_requested_at TIMESTAMP, problem_id BIGINT, imported_hash CHAR(64), catalog_hash CHAR(64), auto_refresh TINYINT(1), last_checked_at TIMESTAMP, last_success_at TIMESTAMP, next_run_at TIMESTAMP, lease_token CHAR(64), lease_until TIMESTAMP, failures INT DEFAULT 0, last_error VARCHAR(255))");
        jdbc.execute("CREATE TABLE problem (id BIGINT AUTO_INCREMENT PRIMARY KEY, problem_id VARCHAR(64) UNIQUE NOT NULL, title VARCHAR(255), author VARCHAR(64), is_remote TINYINT(1) NOT NULL DEFAULT 0, is_group TINYINT(1) NOT NULL DEFAULT 0, gid BIGINT, description CLOB, input CLOB, output CLOB, hint CLOB, examples CLOB, time_limit INT, memory_limit INT, gmt_modified TIMESTAMP)");

        jdbc.update("INSERT INTO user_info(uuid, username, password, status) VALUES(?, ?, 'pw', 0)", ADMIN_UID, "root");
        jdbc.update("INSERT INTO remote_catalog_problem(problem_key, contest_id, problem_index, title, tags_json, rating, content_hash, available) VALUES(?, 2305, 'A', 'Quiet-Hour Alarm', '[]', 800, 'cat-hash', 1)", CF_KEY);

        ObjectMapper mapper = new ObjectMapper();
        DataSourceTransactionManager transactions = new DataSourceTransactionManager(db);
        cf = new CodeforcesStatementClient();
        at = new AtCoderStatementClient();
        remoteProblems = mock(RemoteProblemManager.class);
        statements = new RemoteStatementManager() {
            @Override
            protected String uid() {
                return ADMIN_UID;
            }
        };
        ReflectionTestUtils.setField(statements, "jdbc", jdbc);
        ReflectionTestUtils.setField(statements, "transactions", transactions);
        ReflectionTestUtils.setField(statements, "json", mapper);
        ReflectionTestUtils.setField(statements, "remoteProblems", remoteProblems);
        ReflectionTestUtils.setField(statements, "codeforcesStatements", cf);
        captures = new RemoteCaptureManager(jdbc, transactions, mapper, mock(CodeforcesDataClient.class), cf, at, statements);
    }

    @AfterEach
    void teardown() {
        cf.close();
        at.close();
    }

    @Test
    void remotePlaceholderIsAllowedForCaptureBackfilledAndThenBlocked() {
        jdbc.update("INSERT INTO problem(problem_id, title, author, is_remote, is_group, gid, description, time_limit, memory_limit) VALUES('CF-2305A', 'Quiet-Hour Alarm', 'root', 1, 0, NULL, 'placeholder', 1000, 256)");
        assertFalse(captures.hasPublishedStatement(CF_KEY, "CF-2305A"));

        Content parsed = cf.preview(CF_HTML, CF_KEY, CF_URL);
        assertTrue(statements.publishCapturedOriginal(CF_KEY, parsed, true));
        verifyNoInteractions(remoteProblems);

        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM remote_statement_current WHERE problem_key=?", Integer.class, CF_KEY));
        Long stubPid = jdbc.queryForObject("SELECT id FROM problem WHERE problem_id='CF-2305A'", Long.class);
        Long linkedPid = jdbc.queryForObject("SELECT problem_id FROM remote_problem_import WHERE problem_key=?", Long.class, CF_KEY);
        assertEquals(stubPid, linkedPid);

        Map<String, Object> row = jdbc.queryForMap("SELECT title, description, input, output, examples, time_limit, memory_limit FROM problem WHERE id=?", linkedPid);
        assertEquals("Quiet-Hour Alarm", row.get("title"));
        assertTrue(String.valueOf(row.get("description")).contains("Given integers"));
        assertTrue(String.valueOf(row.get("input")).contains("One integer"));
        assertTrue(String.valueOf(row.get("output")).contains("Yes or No"));
        assertTrue(String.valueOf(row.get("examples")).contains("Yes"));
        assertEquals(2000, ((Number) row.get("time_limit")).intValue());
        assertEquals(256, ((Number) row.get("memory_limit")).intValue());

        assertTrue(captures.hasPublishedStatement(CF_KEY, "CF-2305A"));
        assertFalse(statements.publishCapturedOriginal(CF_KEY, parsed, true));
    }

    @Test
    void nonRemoteProblemBlocksCapture() {
        jdbc.update("INSERT INTO problem(problem_id, title, author, is_remote, is_group, gid, description, time_limit, memory_limit) VALUES('P1000', 'A+B', 'root', 0, 0, NULL, 'local', 1000, 256)");
        assertTrue(captures.hasPublishedStatement("cf:contest:1000:A", "P1000"));
    }
}
