package top.hcode.hoj.manager.oj.external;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import top.hcode.hoj.annotation.HOJAccessEnum;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.exception.AccessException;
import top.hcode.hoj.mapper.JudgeMapper;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.validator.AccessValidator;

import java.sql.Connection;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

class CodeforcesBrowserPermissionTest {
    private static final String CLAIM = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private final AccessValidator access = mock(AccessValidator.class);
    private JdbcTemplate jdbc;
    private JdbcTemplate mysqlAdmin;
    private String schema;
    private Connection database;
    private CodeforcesBrowserSubmitManager manager;
    private long taskId;
    private String receipt;

    @BeforeEach
    void setUp() throws Exception {
        DriverManagerDataSource source = isolatedDataSource();
        database = source.getConnection();
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE user_info(uuid VARCHAR(32) PRIMARY KEY,username VARCHAR(32),status INT)");
        jdbc.execute("CREATE TABLE external_account(id BIGINT PRIMARY KEY,uid VARCHAR(32),platform VARCHAR(32),"
                + " handle_key VARCHAR(64),verified_identity VARCHAR(64))");
        jdbc.execute("CREATE TABLE problem(id BIGINT PRIMARY KEY,problem_id VARCHAR(100),auth INT,is_group BOOLEAN,"
                + " gid BIGINT,is_remote BOOLEAN)");
        jdbc.execute("CREATE TABLE codeforces_browser_submit(id BIGINT AUTO_INCREMENT PRIMARY KEY,owner_uid VARCHAR(32),"
                + " account_id BIGINT,handle_key VARCHAR(64),pid BIGINT,problem_key VARCHAR(128),request_id VARCHAR(64),"
                + " claim_hash VARCHAR(64),receipt_hash VARCHAR(64),code TEXT,code_hash VARCHAR(64),cpp_standard VARCHAR(16),"
                + " state VARCHAR(32),error_code VARCHAR(64),source_language VARCHAR(128),baseline_id BIGINT,"
                + " remote_id BIGINT,submit_id BIGINT,verdict VARCHAR(32),sent_at DATETIME(3),created_at DATETIME(3),"
                + " updated_at DATETIME(3),UNIQUE(owner_uid,request_id))");
        jdbc.update("INSERT INTO user_info VALUES('student','student',0)");
        jdbc.update("INSERT INTO external_account VALUES(2,'student','CODEFORCES','studentcf','studentcf')");
        jdbc.update("INSERT INTO problem VALUES(7,'CF-10A',1,FALSE,NULL,TRUE)");

        manager = new CodeforcesBrowserSubmitManager(jdbc, new DataSourceTransactionManager(source), access,
                mock(JudgeMapper.class), mock(CodeforcesDataClient.class), mock(StringRedisTemplate.class)) {
            @Override protected AccountProfile actor() {
                AccountProfile account = new AccountProfile();
                account.setUid("student");
                return account;
            }
        };
        CodeforcesBrowserSubmitManager.NewSubmission request = new CodeforcesBrowserSubmitManager.NewSubmission();
        request.problem = "CF-10A";
        request.accountId = 2L;
        request.language = "GNU G++20";
        request.code = "int main() { return 0; }";
        request.requestId = "fixture-request-001";
        request.claim = CLAIM;
        taskId = Long.parseLong((String) manager.create(request).get("id"));
        receipt = (String) manager.claim(taskId, CLAIM).get("receipt");
    }

    @AfterEach
    void tearDown() throws Exception {
        if (database != null) {
            database.close();
        }
        if (mysqlAdmin != null && schema != null) {
            mysqlAdmin.execute("DROP DATABASE " + schema);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"auth=2", "gid=8", "is_group=1", "is_remote=0", "problem_id='CF-21A'"})
    void permissionOrSourceChangeStopsDispatchAndClearsCode(String fixtureChange) {
        jdbc.update("UPDATE problem SET " + fixtureChange + " WHERE id=7");

        assertEquals(403, rejected());
        assertFailedAndCleared();
    }

    @Test
    void disabledPublicJudgingStopsAnAlreadyClaimedTask() throws Exception {
        doThrow(new AccessException("public judging is disabled")).when(access).validateAccess(HOJAccessEnum.PUBLIC_JUDGE);

        assertEquals(403, rejected());
        assertFailedAndCleared();
    }

    @Test
    void unchangedPublicTaskCanStillMoveToSent() {
        assertEquals("SENT", manager.browserEvent(taskId, receipt, sending()).get("state"));
        assertEquals(409, rejected());
    }

    @Test
    void lockingReadUsesTheLatestCommittedVisibility() throws Exception {
        assumeTrue(mysqlAdmin != null, "Uses MySQL REPEATABLE READ");
        assertEquals("REPEATABLE-READ", jdbc.queryForObject("SELECT @@transaction_isolation", String.class));
        CountDownLatch readStarted = new CountDownLatch(1);
        CountDownLatch updated = new CountDownLatch(1);
        doAnswer(call -> {
            readStarted.countDown();
            assertTrue(updated.await(5, TimeUnit.SECONDS));
            return null;
        }).when(access).validateAccess(HOJAccessEnum.PUBLIC_JUDGE);

        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> result = worker.submit(this::rejected);
            assertTrue(readStarted.await(5, TimeUnit.SECONDS));
            jdbc.update("UPDATE problem SET auth=2 WHERE id=7");
            updated.countDown();
            assertEquals(403, result.get(10, TimeUnit.SECONDS).intValue());
            assertFailedAndCleared();
        } finally {
            updated.countDown();
            worker.shutdownNow();
        }
    }

    private int rejected() {
        return assertThrows(ObjectiveException.class, () -> manager.browserEvent(taskId, receipt, sending())).getStatus();
    }

    private CodeforcesBrowserSubmitManager.BrowserEvent sending() {
        CodeforcesBrowserSubmitManager.BrowserEvent event = new CodeforcesBrowserSubmitManager.BrowserEvent();
        event.event = "sending";
        event.handle = "StudentCF";
        event.language = "GNU G++20";
        event.baselineId = 0L;
        return event;
    }

    private void assertFailedAndCleared() {
        Map<String, Object> result = manager.status(taskId);
        assertEquals("FAILED", result.get("state"));
        assertEquals("HOJ_ACCESS_CHANGED", result.get("error"));
        assertEquals(false, result.get("sendStarted"));
        assertNull(result.get("remoteId"));
        assertEquals("", jdbc.queryForObject("SELECT code FROM codeforces_browser_submit WHERE id=?", String.class, taskId));
    }

    private DriverManagerDataSource isolatedDataSource() {
        String port = System.getenv("HOJ_CF_PERMISSION_TEST_MYSQL_PORT");
        String suffix = UUID.randomUUID().toString().replace("-", "");
        if (port == null) {
            return new DriverManagerDataSource("jdbc:h2:mem:cf-permission-" + suffix + ";MODE=MySQL", "sa", "");
        }
        if (!port.matches("[0-9]{1,5}")) {
            throw new IllegalArgumentException("Invalid MySQL test port");
        }
        String endpoint = "jdbc:mysql://127.0.0.1:" + port + "/";
        String options = "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";
        String password = System.getenv("HOJ_CF_PERMISSION_TEST_MYSQL_PASSWORD");
        mysqlAdmin = new JdbcTemplate(new DriverManagerDataSource(endpoint + options, "root", password));
        schema = "hoj_test_cf_permission_" + suffix;
        mysqlAdmin.execute("CREATE DATABASE " + schema);
        return new DriverManagerDataSource(endpoint + schema + options, "root", password);
    }
}
