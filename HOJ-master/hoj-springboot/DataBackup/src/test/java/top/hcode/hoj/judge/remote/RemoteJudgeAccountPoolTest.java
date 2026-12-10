package top.hcode.hoj.judge.remote;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import top.hcode.hoj.config.SwitchConfig;
import top.hcode.hoj.dao.judge.impl.RemoteJudgeAccountEntityServiceImpl;
import top.hcode.hoj.mapper.RemoteJudgeAccountMapper;

import java.sql.Connection;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class RemoteJudgeAccountPoolTest {
    private JdbcTemplate jdbc;
    private JdbcTemplate mysqlAdmin;
    private String schema;
    private Connection database;
    private RemoteJudgeAccountPool pool;

    @BeforeEach
    void setUp() throws Exception {
        DriverManagerDataSource source = isolatedDataSource();
        database = source.getConnection();
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE remote_judge_account (id INT AUTO_INCREMENT PRIMARY KEY, oj VARCHAR(50) NOT NULL,"
                + " username VARCHAR(255) NOT NULL, password VARCHAR(255) NOT NULL, status TINYINT DEFAULT 1 NOT NULL,"
                + " version BIGINT DEFAULT 0, gmt_create DATETIME DEFAULT CURRENT_TIMESTAMP,"
                + " gmt_modified DATETIME DEFAULT CURRENT_TIMESTAMP, CHECK (password <> 'rejected-by-fixture'))");
        jdbc.update("INSERT INTO remote_judge_account (id,oj,username,password,status,version) VALUES"
                + " (10,'CF','retain','initial',0,7),(11,'CF','retire','initial',1,0),(30,'GYM','other','initial',1,0)");

        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setConfiguration(new MybatisConfiguration());
        factory.setDataSource(source);
        SqlSessionFactory sql = factory.getObject();
        sql.getConfiguration().addMapper(RemoteJudgeAccountMapper.class);
        SqlSessionTemplate session = new SqlSessionTemplate(sql);
        RemoteJudgeAccountEntityServiceImpl service = new RemoteJudgeAccountEntityServiceImpl();
        ReflectionTestUtils.setField(service, "baseMapper", session.getMapper(RemoteJudgeAccountMapper.class));

        ProxyFactory proxy = new ProxyFactory(new RemoteJudgeAccountPool(service));
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(source),
                new AnnotationTransactionAttributeSource()));
        pool = (RemoteJudgeAccountPool) proxy.getProxy();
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
    void reconciliationPreservesTheRetainedLeaseAndOtherPlatforms() {
        SwitchConfig desired = desired("synthetic-new");
        pool.reconcile(desired);
        pool.reconcile(desired);

        assertEquals("rotated", jdbc.queryForObject("SELECT password FROM remote_judge_account WHERE id=10", String.class));
        assertEquals(0, jdbc.queryForObject("SELECT status FROM remote_judge_account WHERE id=10", Integer.class).intValue());
        assertEquals(7L, jdbc.queryForObject("SELECT version FROM remote_judge_account WHERE id=10", Long.class).longValue());
        assertEquals(0, count("CF", "retire"));
        assertEquals(1, count("CF", "added"));
        assertEquals(1, count("GYM", "other"));
    }

    @Test
    void failedInsertRollsBackAccountRotationAndRemoval() {
        assertThrows(RuntimeException.class, () -> pool.reconcile(desired("rejected-by-fixture")));

        assertEquals("initial", jdbc.queryForObject("SELECT password FROM remote_judge_account WHERE id=10", String.class));
        assertEquals(1, count("CF", "retire"));
        assertEquals(0, count("CF", "added"));
    }

    @Test
    void concurrentApplicationOfTheSameConfirmedConfigCreatesOneAccount() throws Exception {
        assumeTrue(mysqlAdmin != null, "Uses the current-read semantics of MySQL row locks");
        SwitchConfig desired = desired("synthetic-new");
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<?> first = workers.submit(() -> reconcileTogether(desired, ready, start));
            Future<?> second = workers.submit(() -> reconcileTogether(desired, ready, start));
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        } finally {
            workers.shutdownNow();
        }

        assertEquals(1, count("CF", "retain"));
        assertEquals(1, count("CF", "added"));
    }

    @Test
    void blankPlaceholderPairsAreIgnoredWhileHalfBlankPairStillFails() {
        SwitchConfig placeholder = new SwitchConfig();
        placeholder.setCfUsernameList(Arrays.asList(""));
        placeholder.setCfPasswordList(Arrays.asList(""));
        pool.validate(placeholder);
        pool.reconcile(placeholder);
        assertEquals(0, count("CF", ""));

        SwitchConfig halfBlank = new SwitchConfig();
        halfBlank.setCfUsernameList(Arrays.asList("user"));
        halfBlank.setCfPasswordList(Arrays.asList(""));
        assertThrows(IllegalArgumentException.class, () -> pool.validate(halfBlank));
    }

    private void reconcileTogether(SwitchConfig desired, CountDownLatch ready, CountDownLatch start) {
        ready.countDown();
        try {
            assertTrue(start.await(5, TimeUnit.SECONDS));
            pool.reconcile(desired);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private int count(String platform, String username) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM remote_judge_account WHERE oj=? AND username=?",
                Integer.class, platform, username);
    }

    private SwitchConfig desired(String newPassword) {
        SwitchConfig config = new SwitchConfig();
        config.setCfUsernameList(Arrays.asList("retain", "added"));
        config.setCfPasswordList(Arrays.asList("rotated", newPassword));
        return config;
    }

    private DriverManagerDataSource isolatedDataSource() {
        String port = System.getenv("HOJ_REMOTE_POOL_TEST_MYSQL_PORT");
        String suffix = UUID.randomUUID().toString().replace("-", "");
        if (port == null) {
            return new DriverManagerDataSource("jdbc:h2:mem:remote-pool-" + suffix + ";MODE=MySQL", "sa", "");
        }
        if (!port.matches("[0-9]{1,5}")) {
            throw new IllegalArgumentException("Invalid MySQL test port");
        }
        String endpoint = "jdbc:mysql://127.0.0.1:" + port + "/";
        String options = "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";
        String password = System.getenv("HOJ_REMOTE_POOL_TEST_MYSQL_PASSWORD");
        mysqlAdmin = new JdbcTemplate(new DriverManagerDataSource(endpoint + options, "root", password));
        schema = "hoj_test_remote_pool_" + suffix;
        mysqlAdmin.execute("CREATE DATABASE " + schema);
        return new DriverManagerDataSource(endpoint + schema + options, "root", password);
    }
}
