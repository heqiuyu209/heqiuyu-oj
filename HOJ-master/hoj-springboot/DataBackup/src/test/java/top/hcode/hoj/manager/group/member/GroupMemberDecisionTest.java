package top.hcode.hoj.manager.group.member;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import top.hcode.hoj.dao.group.impl.GroupEntityServiceImpl;
import top.hcode.hoj.dao.group.impl.GroupMemberEntityServiceImpl;
import top.hcode.hoj.mapper.GroupMapper;
import top.hcode.hoj.mapper.GroupMemberMapper;
import top.hcode.hoj.pojo.entity.group.GroupMember;
import top.hcode.hoj.shiro.AccountProfile;

import java.sql.Connection;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GroupMemberDecisionTest {
    private final GroupMemberManager manager = new GroupMemberManager();
    private final GroupMemberEntityServiceImpl members = spy(new GroupMemberEntityServiceImpl());
    private JdbcTemplate jdbc;
    private JdbcTemplate mysqlAdmin;
    private String schema;
    private Connection database;
    private TransactionTemplate transactions;

    @BeforeEach
    void setUp() throws Exception {
        DriverManagerDataSource source = testDataSource();
        database = source.getConnection();
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE `group` (id BIGINT PRIMARY KEY, uid VARCHAR(32), name VARCHAR(32), status INT)");
        jdbc.execute("CREATE TABLE group_member (id BIGINT PRIMARY KEY, gid BIGINT, uid VARCHAR(32), auth INT,"
                + " reason VARCHAR(80), UNIQUE(gid, uid))");
        jdbc.update("INSERT INTO `group` VALUES (1,'owner-a','Team A',0),(2,'owner-b','Team B',0)");
        jdbc.update("INSERT INTO group_member VALUES (1,1,'reviewer',5,NULL),(2,1,'student',1,'original'),"
                + "(3,2,'student',3,'other team')");
        transactions = new TransactionTemplate(new DataSourceTransactionManager(source));

        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setConfiguration(new MybatisConfiguration());
        factory.setDataSource(source);
        SqlSessionFactory sql = factory.getObject();
        sql.getConfiguration().addMapper(GroupMapper.class);
        sql.getConfiguration().addMapper(GroupMemberMapper.class);
        SqlSessionTemplate session = new SqlSessionTemplate(sql);
        ReflectionTestUtils.setField(members, "baseMapper", session.getMapper(GroupMemberMapper.class));
        doNothing().when(members).addWelcomeNoticeToGroupNewMember(1L, "Team A", "student");
        GroupEntityServiceImpl groups = new GroupEntityServiceImpl();
        ReflectionTestUtils.setField(groups, "baseMapper", session.getMapper(GroupMapper.class));
        ReflectionTestUtils.setField(manager, "groupEntityService", groups);
        ReflectionTestUtils.setField(manager, "groupMemberEntityService", members);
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
    void updateUsesTheAuthorizedTeamAndMemberAndOnlyChangesTheirRole() {
        decide(3, 3L);

        assertEquals(Integer.valueOf(3), auth(2L));
        assertEquals(Integer.valueOf(3), auth(3L));
        assertEquals("original", jdbc.queryForObject("SELECT reason FROM group_member WHERE id=2", String.class));
        verify(members).addWelcomeNoticeToGroupNewMember(1L, "Team A", "student");
    }

    @Test
    void rejectingAnApplicationDoesNotSendWelcome() {
        decide(2, 2L);

        assertEquals(Integer.valueOf(2), auth(2L));
        verify(members, never()).addWelcomeNoticeToGroupNewMember(1L, "Team A", "student");
    }

    @Test
    void concurrentApprovalOfTheSameApplicationSendsWelcomeOnce() throws Exception {
        ExecutorService workers = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<?> first = workers.submit(() -> approveTogether(ready, start));
            Future<?> second = workers.submit(() -> approveTogether(ready, start));
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        } finally {
            workers.shutdownNow();
        }

        assertEquals(Integer.valueOf(3), auth(2L));
        verify(members).addWelcomeNoticeToGroupNewMember(1L, "Team A", "student");
    }

    private DriverManagerDataSource testDataSource() {
        String port = System.getenv("HOJ_GROUP_MEMBER_TEST_MYSQL_PORT");
        String suffix = UUID.randomUUID().toString().replace("-", "");
        if (port == null) {
            return new DriverManagerDataSource("jdbc:h2:mem:group-" + suffix + ";MODE=MySQL", "sa", "");
        }
        if (!port.matches("[0-9]{1,5}")) {
            throw new IllegalArgumentException("Invalid MySQL test port");
        }
        String endpoint = "jdbc:mysql://127.0.0.1:" + port + "/";
        String options = "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";
        String password = System.getenv("HOJ_GROUP_MEMBER_TEST_MYSQL_PASSWORD");
        mysqlAdmin = new JdbcTemplate(new DriverManagerDataSource(endpoint + options, "root", password));
        String databaseName = "hoj_group_member_test_" + suffix;
        mysqlAdmin.execute("CREATE DATABASE " + databaseName);
        schema = databaseName;
        return new DriverManagerDataSource(endpoint + schema + options, "root", password);
    }

    private Integer auth(long id) {
        return jdbc.queryForObject("SELECT auth FROM group_member WHERE id=?", Integer.class, id);
    }

    private void approveTogether(CountDownLatch ready, CountDownLatch start) {
        ready.countDown();
        try {
            assertTrue(start.await(5, TimeUnit.SECONDS));
            decide(3, 2L);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new AssertionError(error);
        }
    }

    private void decide(int nextAuth, long requestId) {
        Subject subject = mock(Subject.class);
        AccountProfile reviewer = new AccountProfile();
        reviewer.setUid("reviewer");
        when(subject.getPrincipal()).thenReturn(reviewer);
        ThreadContext.bind(subject);
        try {
            transactions.execute(status -> {
                try {
                    manager.updateMember(new GroupMember().setGid(1L).setUid("student").setAuth(nextAuth)
                            .setId(requestId).setReason("ignored"));
                    return null;
                } catch (Exception error) {
                    throw new AssertionError(error);
                }
            });
        } finally {
            ThreadContext.remove();
        }
    }
}
