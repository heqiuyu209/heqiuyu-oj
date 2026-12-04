package top.hcode.hoj.manager.oj;

import com.alibaba.druid.pool.DruidDataSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import top.hcode.hoj.manager.oj.ai.AiAccessGuard;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.Connection;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class StudyResumeMySqlFixture implements AutoCloseable {
    static final String ALICE = "aaaaaaaa11111111aaaaaaaa11111111";
    static final String BOB = "bbbbbbbb22222222bbbbbbbb22222222";
    static final String TODO = "cab0cab0cab0cab0cab0cab0cab0cab0";
    static final LocalDateTime ACTION_TIME = LocalDateTime.of(2025, 11, 25, 20, 0, 33);

    final String schema = "hoj_resume_it_" + UUID.randomUUID().toString().replace("-", "");
    final JdbcTemplate admin;
    final JdbcTemplate db;
    final DruidDataSource pool;
    final StudyResumeStore store;
    final StudyResumeTargets targets;
    final LearningResumeManager manager;
    final TransactionTemplate transaction;

    StudyResumeMySqlFixture() throws Exception {
        this(false);
    }

    StudyResumeMySqlFixture(boolean pooled) throws Exception {
        String prefix = System.getenv("HOJ_RESUME_TEST_DB_PREFIX");
        String password = System.getenv("HOJ_RESUME_TEST_DB_PASSWORD");
        String options = "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai";
        admin = new JdbcTemplate(new DriverManagerDataSource(prefix + "mysql" + options, "root", password));
        admin.execute("CREATE DATABASE " + schema + " CHARACTER SET utf8mb4");
        String url = prefix + schema + options;
        pool = pooled ? dataSource(url, password) : null;
        DataSource source = pool == null ? new DriverManagerDataSource(url, "root", password) : pool;
        db = new JdbcTemplate(source);
        try {
            assertEquals("REPEATABLE-READ", db.queryForObject("SELECT @@transaction_isolation", String.class));
            initialize(source);
        } catch (Exception | AssertionError e) {
            close();
            throw e;
        }
        DataSourceTransactionManager transactions = new DataSourceTransactionManager(source);
        transaction = new TransactionTemplate(transactions);
        store = transactional(new StudyResumeStore(db), transactions);
        targets = new StudyResumeTargets(db);
        AiAccessGuard access = new AiAccessGuard();
        ReflectionTestUtils.setField(access, "jdbc", db);
        manager = transactional(new LearningResumeManager(store, targets, access), transactions);
    }

    private static DruidDataSource dataSource(String url, String password) {
        DruidDataSource dataSource = new DruidDataSource();
        dataSource.setUrl(url);
        dataSource.setUsername("root");
        dataSource.setPassword(password);
        dataSource.setInitialSize(20);
        dataSource.setMinIdle(20);
        dataSource.setMaxActive(32);
        dataSource.setMaxWait(5000);
        dataSource.setValidationQuery("SELECT 1");
        return dataSource;
    }

    @SuppressWarnings("unchecked")
    private static <T> T transactional(T target, DataSourceTransactionManager transactions) {
        ProxyFactory proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        return (T) proxy.getProxy();
    }

    private void initialize(DataSource source) throws Exception {
        String baseline = sql("hoj.sql");
        try (Connection connection = source.getConnection()) {
            for (String table : new String[]{"user_info", "user_record", "group", "problem", "judge"}) {
                String marker = "CREATE TABLE `" + table + "`";
                int start = baseline.indexOf(marker);
                int end = baseline.indexOf(';', baseline.indexOf(") ENGINE=", start));
                script(connection, baseline.substring(start, end + 1));
            }
            for (String file : new String[]{"learning-training-plan.sql", "learning-agent.sql",
                    "learning-account-todos.sql", "learning-resume.sql"}) {
                script(connection, sql(file).replace("USE hoj;", ""));
            }
            script(connection, "CREATE TABLE user_role(uid VARCHAR(32), role_id BIGINT, KEY(uid));"
                    + "CREATE TABLE role_auth(role_id BIGINT, auth_id BIGINT);"
                    + "CREATE TABLE auth(id BIGINT PRIMARY KEY, permission VARCHAR(20));"
                    + "CREATE TABLE contest(id BIGINT PRIMARY KEY, start_time DATETIME, end_time DATETIME);"
                    + "CREATE TABLE contest_register(cid BIGINT, uid VARCHAR(32), status INT);"
                    + "CREATE TABLE ai_contest_entry(cid BIGINT, uid VARCHAR(32));"
                    + "CREATE TABLE paper_run(contest_id BIGINT, uid VARCHAR(32));"
                    + "CREATE TABLE contest_virtual_run(uid VARCHAR(32), started_at DATETIME, ends_at DATETIME);"
                    + "INSERT INTO auth VALUES (1,'submit'); INSERT INTO role_auth VALUES (1,1);");
        }
        account(ALICE, 11);
        account(BOB, 22);
        db.update("INSERT INTO problem(id,problem_id,title,author) VALUES(101,'T101','示例题一',?),"
                + "(102,'T102','示例题二',?)", ALICE, ALICE);
    }

    private void account(String uid, long numericId) {
        db.update("INSERT INTO user_info(uuid,username,password,gmt_create) VALUES(?,?, 'unused', '2024-01-01')", uid, uid);
        db.update("INSERT INTO user_record(id,uid,gmt_create) VALUES(?,?, '2024-01-01')", numericId, uid);
        db.update("INSERT INTO user_role(uid,role_id) VALUES(?,1)", uid);
    }

    private static String sql(String file) throws Exception {
        return new String(Files.readAllBytes(Paths.get("../../sqlAndsetting", file)), StandardCharsets.UTF_8);
    }

    private static void script(Connection connection, String sql) {
        ScriptUtils.executeSqlScript(connection, new EncodedResource(
                new ByteArrayResource(sql.getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8));
    }

    Map<String, Object> select(String uid, long epoch, int kind, String id) {
        LearningResumeManager.TargetChange change = new LearningResumeManager.TargetChange();
        change.resumeEpoch = epoch;
        change.targetKind = kind;
        change.targetId = id;
        return manager.switchTarget(uid, change);
    }

    Map<String, Object> action(String uid, long epoch, String reference) {
        LearningResumeManager.ActionChange change = new LearningResumeManager.ActionChange();
        change.resumeEpoch = epoch;
        change.lastActionRef = reference;
        return manager.recordAction(uid, change);
    }

    void submit(long id, long pid, String uid, int status, LocalDateTime time) {
        db.update("INSERT INTO judge(submit_id,pid,display_pid,uid,submit_time,status,code) VALUES(?,?,?,?,?,?,'test')",
                id, pid, "T" + pid, uid, StudyResumeStore.writeTime(time), status);
    }

    void todo(String id, String owner, long assignedEventId) {
        db.update("INSERT INTO learning_account_task(id,uid,kind,title,assigned_ms,budget_minutes) "
                + "VALUES(?,?,'TODO','练习待办',UNIX_TIMESTAMP(NOW())*1000,30)", id, owner);
        db.update("INSERT INTO learning_task_event(id,task_id,kind,occurred_ms,observed_ms) "
                + "VALUES(?,?,'ASSIGNED',UNIX_TIMESTAMP(NOW())*1000,UNIX_TIMESTAMP(NOW())*1000)",
                assignedEventId, id);
    }

    @Override
    public void close() {
        if (pool != null) {
            pool.close();
        }
        if (!schema.matches("hoj_resume_it_[a-f0-9]{32}")) {
            throw new IllegalStateException("Unexpected isolated schema name");
        }
        admin.execute("DROP DATABASE " + schema);
    }
}
