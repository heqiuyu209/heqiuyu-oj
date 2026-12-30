package top.hcode.hoj.manager.oj;

import org.apache.shiro.authc.AuthenticationInfo;
import org.apache.shiro.authc.AuthenticationToken;
import org.apache.shiro.authc.SimpleAuthenticationInfo;
import org.apache.shiro.authz.AuthorizationInfo;
import org.apache.shiro.authz.SimpleAuthorizationInfo;
import org.apache.shiro.authz.UnauthenticatedException;
import org.apache.shiro.mgt.DefaultSecurityManager;
import org.apache.shiro.realm.AuthorizingRealm;
import org.apache.shiro.spring.security.interceptor.AuthorizationAttributeSourceAdvisor;
import org.apache.shiro.subject.PrincipalCollection;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.controller.oj.KnowledgeController;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LearningActivityManagerTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private JdbcTemplate jdbc;
    private LearningActivityManager manager;
    private DefaultSecurityManager security;

    @BeforeEach
    void setup() {
        DriverManagerDataSource source = new DriverManagerDataSource(
                "jdbc:h2:mem:learning_activity;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("DROP ALL OBJECTS");
        jdbc.execute("CREATE TABLE user_info(uuid VARCHAR(32) PRIMARY KEY,username VARCHAR(32),nickname VARCHAR(32),grade INT,status INT)");
        jdbc.execute("CREATE TABLE algorithm_trd_snippet(id BIGINT AUTO_INCREMENT PRIMARY KEY,title VARCHAR(128))");
        jdbc.execute("CREATE TABLE knowledge_learning_progress(uid VARCHAR(32) NOT NULL,lesson_id VARCHAR(49) NOT NULL,opened_at DATETIME NOT NULL,read_at DATETIME,PRIMARY KEY(uid,lesson_id))");

        manager = new LearningActivityManager();
        ReflectionTestUtils.setField(manager, "jdbc", jdbc);
        manager.ensureSchema();

        jdbc.update("INSERT INTO user_info VALUES('u1','stu1','张三',2024,0),('u2','stu2','李四',2025,0)");
        jdbc.update("INSERT INTO algorithm_trd_snippet(title) VALUES('并查集模板'),('线段树模板')");

        security = new DefaultSecurityManager(new AuthorizingRealm() {
            @Override
            protected AuthenticationInfo doGetAuthenticationInfo(AuthenticationToken t) {
                return new SimpleAuthenticationInfo(t.getPrincipal(), "test", getName());
            }

            @Override
            protected AuthorizationInfo doGetAuthorizationInfo(PrincipalCollection p) {
                return new SimpleAuthorizationInfo();
            }
        });
        ThreadContext.bind(security);
    }

    @AfterEach
    void tearDown() {
        ThreadContext.remove();
        security.destroy();
    }

    @Test
    void recordsAndAggregatesDocsTemplatesLessonsAndRespectsGradeFilter() {
        assertTrue(manager.record("u1", "DOC_VIEW", "doc1", "C++ STL", "pdf", 0));
        assertTrue(manager.record("u1", "DOC_DOWNLOAD", "doc1", "C++ STL", "pdf", 0));
        assertTrue(manager.record("u1", "DOC_READ_TIME", "doc1", "C++ STL", "pdf", 120));
        assertTrue(manager.record("u1", "TRD_COPY", "1", "并查集模板", "trd", 0));
        assertTrue(manager.record("u2", "DOC_VIEW", "doc2", "计算几何", "pdf", 0));
        assertTrue(manager.record("u2", "DOC_READ_TIME", "doc2", "计算几何", "pdf", 60));
        assertFalse(manager.record("u1", "INVALID", "x", "x", "pdf", 0));
        assertFalse(manager.record("", "DOC_VIEW", "x", "x", "pdf", 0));

        Timestamp now = Timestamp.valueOf(LocalDateTime.now(SHANGHAI).minusHours(1));
        jdbc.update("INSERT INTO knowledge_learning_progress VALUES('u1','dp-intro',?,?),('u2','dp-intro',?,NULL)", now, now, now);

        Map<String, Object> all = manager.summary(7, null);
        Map<?, ?> summary = (Map<?, ?>) all.get("summary");
        assertEquals(2L, summary.get("docViewCount"));
        assertEquals(2L, summary.get("docViewUsers"));
        assertEquals(1L, summary.get("docDownloadCount"));
        assertEquals(1L, summary.get("trdCopyCount"));
        assertEquals(2L, summary.get("trdTotalSnippets"));
        assertEquals(2L, summary.get("pathActiveUsers"));
        assertEquals(1L, summary.get("pathCompletedLessons"));
        assertEquals(90L, summary.get("avgReadSeconds"));

        List<?> topDocs = (List<?>) all.get("topDocuments");
        assertEquals(2, topDocs.size());
        assertEquals("C++ STL", ((Map<?, ?>) topDocs.get(0)).get("title"));
        assertEquals(1L, ((Map<?, ?>) topDocs.get(0)).get("downloads"));

        List<?> topTemplates = (List<?>) all.get("topTemplates");
        assertEquals(1, topTemplates.size());
        assertEquals("并查集模板", ((Map<?, ?>) topTemplates.get(0)).get("title"));

        List<?> topLessons = (List<?>) all.get("topLessons");
        assertEquals(1, topLessons.size());
        assertEquals(2L, ((Map<?, ?>) topLessons.get(0)).get("openedUsers"));
        assertEquals(1L, ((Map<?, ?>) topLessons.get(0)).get("completedUsers"));

        Map<String, Object> g2024 = manager.summary(7, 2024);
        Map<?, ?> s2024 = (Map<?, ?>) g2024.get("summary");
        assertEquals(1L, s2024.get("docViewCount"));
        assertEquals(1L, s2024.get("pathActiveUsers"));
        assertEquals(120L, s2024.get("avgReadSeconds"));
    }

    @Test
    void recordActivityRequiresAuthentication() {
        KnowledgeController target = new KnowledgeController();
        ReflectionTestUtils.setField(target, "activity", manager);
        AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
        advisor.setSecurityManager(security);
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvisor(advisor);
        KnowledgeController proxy = (KnowledgeController) factory.getProxy();

        assertThrows(UnauthenticatedException.class, () -> proxy.recordActivity(Collections.emptyMap()));
    }
}
