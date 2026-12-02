package top.hcode.hoj.manager.admin.user;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.dao.user.UserInfoEntityService;
import top.hcode.hoj.dao.user.UserRecordEntityService;
import top.hcode.hoj.dao.user.UserRoleEntityService;
import top.hcode.hoj.manager.msg.AdminNoticeManager;
import top.hcode.hoj.pojo.entity.user.UserInfo;
import top.hcode.hoj.pojo.entity.user.UserRecord;
import top.hcode.hoj.pojo.entity.user.UserRole;

import java.sql.Connection;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AdminUserImportTest {
    private final AdminUserManager manager = new AdminUserManager();
    private final AdminNoticeManager notices = mock(AdminNoticeManager.class);
    private JdbcTemplate jdbc;
    private JdbcTemplate mysqlAdmin;
    private String schema;
    private Connection database;

    @BeforeEach
    void setUp() throws Exception {
        DriverManagerDataSource source = testDataSource();
        database = source.getConnection();
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE user_info (uuid VARCHAR(32) PRIMARY KEY, username VARCHAR(100) UNIQUE NOT NULL)");
        jdbc.execute("CREATE TABLE user_role (uid VARCHAR(32) PRIMARY KEY REFERENCES user_info(uuid))");
        jdbc.execute("CREATE TABLE user_record (uid VARCHAR(32) PRIMARY KEY REFERENCES user_info(uuid))");

        UserInfoEntityService users = mock(UserInfoEntityService.class);
        UserRoleEntityService roles = mock(UserRoleEntityService.class);
        UserRecordEntityService records = mock(UserRecordEntityService.class);
        when(users.save(any(UserInfo.class))).thenAnswer(call -> {
            UserInfo user = call.getArgument(0);
            return jdbc.update("INSERT INTO user_info VALUES (?,?)", user.getUuid(), user.getUsername()) == 1;
        });
        when(roles.save(any(UserRole.class))).thenAnswer(call -> {
            UserRole role = call.getArgument(0);
            jdbc.update("INSERT INTO user_role VALUES (?)", role.getUid());
            if ("role-error".equals(username(role.getUid()))) {
                throw new DataIntegrityViolationException("test role failure");
            }
            return true;
        });
        when(records.save(any(UserRecord.class))).thenAnswer(call -> {
            UserRecord record = call.getArgument(0);
            jdbc.update("INSERT INTO user_record VALUES (?)", record.getUid());
            return !"record-error".equals(username(record.getUid()));
        });
        ReflectionTestUtils.setField(manager, "userInfoEntityService", users);
        ReflectionTestUtils.setField(manager, "userRoleEntityService", roles);
        ReflectionTestUtils.setField(manager, "userRecordEntityService", records);
        ReflectionTestUtils.setField(manager, "adminNoticeManager", notices);
        ReflectionTestUtils.setField(manager, "transactionManager", new DataSourceTransactionManager(source));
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

    @Test
    void commitsCompleteRowsAndRollsBackBothFailurePathsBeforeNotifying() {
        doAnswer(call -> {
            List<String> recipients = call.getArgument(0);
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            assertEquals(Arrays.asList("first", "last"), Arrays.asList(username(recipients.get(0)), username(recipients.get(1))));
            assertEquals(2, recipients.size());
            return null;
        }).when(notices).syncNoticeToNewRegisterBatchUser(anyList());

        StatusFailException failure = assertThrows(StatusFailException.class, () -> manager.insertBatchUser(Arrays.asList(
                row("first"), row("role-error"), row("record-error"), row("first"), row("first"), row("last"))));

        assertTrue(failure.getMessage().contains("成功数：2"));
        assertTrue(failure.getMessage().contains("失败数：4"));
        assertTrue(failure.getMessage().contains("[role-error, record-error, first, first]"));
        assertEquals(Arrays.asList("first", "last"), jdbc.queryForList("SELECT username FROM user_info ORDER BY username", String.class));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM user_role", Integer.class).intValue());
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM user_record", Integer.class).intValue());
        verify(notices).syncNoticeToNewRegisterBatchUser(anyList());
    }

    @Test
    void reportsMalformedRowsAndSkipsEmptyNoticeBatches() {
        StatusFailException failure = assertThrows(StatusFailException.class, () ->
                manager.insertBatchUser(Arrays.asList(null, Collections.emptyList(), Collections.singletonList("short"))));

        assertTrue(failure.getMessage().contains("成功数：0"));
        assertTrue(failure.getMessage().contains("[第 1 行, 第 2 行, short]"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM user_info", Integer.class).intValue());
        verifyNoInteractions(notices);
    }

    private String username(String uid) {
        return jdbc.queryForObject("SELECT username FROM user_info WHERE uuid=?", String.class, uid);
    }

    private List<String> row(String name) {
        return Arrays.asList(name, "test-password");
    }

    private DriverManagerDataSource testDataSource() {
        String port = System.getenv("HOJ_ADMIN_IMPORT_TEST_MYSQL_PORT");
        String suffix = UUID.randomUUID().toString().replace("-", "");
        if (port == null) {
            return new DriverManagerDataSource("jdbc:h2:mem:admin-import-" + suffix + ";MODE=MySQL", "sa", "");
        }
        if (!port.matches("[0-9]{1,5}")) {
            throw new IllegalArgumentException("Invalid MySQL test port");
        }
        String endpoint = "jdbc:mysql://127.0.0.1:" + port + "/";
        String options = "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";
        String password = System.getenv("HOJ_ADMIN_IMPORT_TEST_MYSQL_PASSWORD");
        mysqlAdmin = new JdbcTemplate(new DriverManagerDataSource(endpoint + options, "root", password));
        schema = "hoj_test_user_import_" + suffix;
        mysqlAdmin.execute("CREATE DATABASE " + schema);
        return new DriverManagerDataSource(endpoint + schema + options, "root", password);
    }
}
