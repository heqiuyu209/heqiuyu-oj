package top.hcode.hoj.manager.oj;

import org.apache.shiro.authc.AuthenticationInfo;
import org.apache.shiro.authc.AuthenticationToken;
import org.apache.shiro.authc.SimpleAuthenticationInfo;
import org.apache.shiro.authc.UsernamePasswordToken;
import org.apache.shiro.authz.AuthorizationInfo;
import org.apache.shiro.authz.SimpleAuthorizationInfo;
import org.apache.shiro.authz.UnauthenticatedException;
import org.apache.shiro.authz.UnauthorizedException;
import org.apache.shiro.mgt.DefaultSecurityManager;
import org.apache.shiro.realm.AuthorizingRealm;
import org.apache.shiro.spring.security.interceptor.AuthorizationAttributeSourceAdvisor;
import org.apache.shiro.subject.PrincipalCollection;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.controller.admin.AdminHonorController;
import top.hcode.hoj.controller.oj.UserTitleController;
import top.hcode.hoj.shiro.AccountProfile;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class HonorSystemTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private JdbcTemplate jdbc;
    private HonorConfigManager configManager;
    private AlgorithmCatalog catalog;
    private UserTitleRankManager rankManager;
    private LearningRankManager learningRankManager;
    private DefaultSecurityManager security;

    @BeforeEach
    void setup() {
        DriverManagerDataSource source = new DriverManagerDataSource(
                "jdbc:h2:mem:honor_system;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("DROP ALL OBJECTS");
        jdbc.execute("CREATE TABLE problem(id BIGINT PRIMARY KEY,auth INT,is_group INT,author VARCHAR(32))");
        jdbc.execute("CREATE TABLE user_info(uuid VARCHAR(32) PRIMARY KEY,username VARCHAR(32),nickname VARCHAR(32),avatar VARCHAR(128),school VARCHAR(200),grade INT,status INT)");
        jdbc.execute("CREATE TABLE tag(id BIGINT PRIMARY KEY,name VARCHAR(64),gid BIGINT)");
        jdbc.execute("CREATE TABLE problem_tag(pid BIGINT,tid BIGINT)");
        jdbc.execute("CREATE TABLE judge(pid BIGINT,uid VARCHAR(32),status INT,cid BIGINT,gid BIGINT,paper_run_id BIGINT,submit_time DATETIME)");
        jdbc.execute("CREATE TABLE site_rating_profile(uid VARCHAR(32) NOT NULL,type VARCHAR(12) NOT NULL,rating INT NOT NULL,PRIMARY KEY(uid,type))");
        jdbc.execute("CREATE TABLE site_rating_history(uid VARCHAR(32) NOT NULL,type VARCHAR(12) NOT NULL,occurred_at DATETIME NOT NULL,delta INT NOT NULL)");
        jdbc.execute("CREATE TABLE user_algorithm_title(id BIGINT AUTO_INCREMENT PRIMARY KEY,uid VARCHAR(32) NOT NULL,group_code VARCHAR(64) NOT NULL,rank_no INT,solved INT,title VARCHAR(128) NOT NULL,school VARCHAR(200),badge_type VARCHAR(24),badge_color VARCHAR(32),gmt_modified DATETIME DEFAULT CURRENT_TIMESTAMP,UNIQUE(uid,group_code))");
        jdbc.execute("CREATE TABLE honor_system_config(id INT PRIMARY KEY,config_json CLOB NOT NULL,updated_by VARCHAR(64),gmt_modified DATETIME DEFAULT CURRENT_TIMESTAMP)");
        jdbc.execute("CREATE TABLE user_honor_preference(uid VARCHAR(32) PRIMARY KEY,display_mode VARCHAR(16) NOT NULL DEFAULT 'AUTO',selected_key VARCHAR(64),gmt_modified DATETIME DEFAULT CURRENT_TIMESTAMP)");

        catalog = new AlgorithmCatalog();
        configManager = new HonorConfigManager();
        ReflectionTestUtils.setField(configManager, "jdbc", jdbc);
        rankManager = new UserTitleRankManager();
        ReflectionTestUtils.setField(rankManager, "jdbc", jdbc);
        ReflectionTestUtils.setField(rankManager, "catalog", catalog);
        ReflectionTestUtils.setField(rankManager, "honorConfig", configManager);
        learningRankManager = new LearningRankManager();
        ReflectionTestUtils.setField(learningRankManager, "jdbc", jdbc);
        ReflectionTestUtils.setField(learningRankManager, "catalog", catalog);
        ReflectionTestUtils.setField(learningRankManager, "honorConfig", configManager);

        jdbc.update("INSERT INTO tag VALUES(1,'模拟',NULL),(2,'深度优先搜索',NULL),(3,'动态规划基础',NULL),(4,'并查集',NULL),(5,'最短路',NULL),(6,'质数',NULL),(7,'KMP',NULL)");
        jdbc.update("INSERT INTO problem VALUES(1,1,0,'t'),(2,1,0,'t'),(3,1,0,'t'),(4,1,0,'t'),(5,1,0,'t'),(6,1,0,'t'),(7,1,0,'t'),(8,1,0,'t'),(9,1,0,'t')");
        jdbc.update("INSERT INTO problem_tag VALUES(1,1),(2,2),(3,3),(4,4),(5,5),(6,6),(7,7),(8,5),(9,3)");

        security = new DefaultSecurityManager(new AuthorizingRealm() {
            @Override
            protected AuthenticationInfo doGetAuthenticationInfo(AuthenticationToken t) {
                return new SimpleAuthenticationInfo(t.getPrincipal(), "test", getName());
            }

            @Override
            protected AuthorizationInfo doGetAuthorizationInfo(PrincipalCollection p) {
                SimpleAuthorizationInfo info = new SimpleAuthorizationInfo();
                Object principal = p.getPrimaryPrincipal();
                String role = principal instanceof AccountProfile ? ((AccountProfile) principal).getUsername() : principal.toString();
                info.addRole(role);
                return info;
            }
        });
        ThreadContext.bind(security);
    }

    @AfterEach
    void cleanup() {
        ThreadContext.remove();
        security.destroy();
    }

    private void addUser(String uid, String school) {
        jdbc.update("INSERT INTO user_info VALUES(?,?,?,?,?,2024,0)", uid, uid, uid, "", school);
    }

    private void ac(long pid, String uid, LocalDateTime when) {
        jdbc.update("INSERT INTO judge(pid,uid,status,cid,submit_time) VALUES(?,?,0,0,?)",
                pid, uid, Timestamp.valueOf(when));
    }

    private void loginAs(String role) {
        AccountProfile profile = new AccountProfile();
        profile.setUid(role);
        profile.setUsername(role);
        Subject subject = new Subject.Builder(security).buildSubject();
        subject.login(new UsernamePasswordToken(role, "test"));
        ThreadContext.bind(subject);
    }

    @Test
    void schoolAliasesMapDefaultTwoSchoolsAndSupportAdminAddition() {
        assertEquals("理工", configManager.resolveSchoolAlias("成都理工大学工程技术学院"));
        assertEquals("理工", configManager.resolveSchoolAlias("工程技术学院计算机系"));
        assertEquals("师院", configManager.resolveSchoolAlias("乐山师范学院"));
        assertEquals("师院", configManager.resolveSchoolAlias("师范学院"));
        assertEquals("本站", configManager.resolveSchoolAlias("未知学校"));
        assertEquals("本站", configManager.resolveSchoolAlias(null));

        Map<String, Object> cfg = configManager.getConfig();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> schools = new ArrayList<>((List<Map<String, Object>>) cfg.get("schools"));
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("name", "电子科技大学");
        extra.put("alias", "成电");
        schools.add(extra);
        cfg.put("schools", schools);
        configManager.saveConfig(cfg, "root");

        assertEquals("成电", configManager.resolveSchoolAlias("电子科技大学"));
    }

    @Test
    void convergenceCoversSingleDualHexAndAllRounder() {
        Map<String, Object> cfg = configManager.getConfig();
        Map<String, String> groups = catalog.groups();
        assertEquals("理工第一DP手", rankManager.convergeChampionTitle("理工", Collections.singletonList("dp"), groups, cfg));
        assertEquals("理工DP图论双冠王", rankManager.convergeChampionTitle("理工", Arrays.asList("dp", "graph"), groups, cfg));
        assertEquals("师院六边形战士", rankManager.convergeChampionTitle("师院", Arrays.asList("basics", "dp", "graph"), groups, cfg));
        assertEquals("理工全能王", rankManager.convergeChampionTitle("理工", Arrays.asList("basics", "search", "dp", "data-structure", "graph", "math"), groups, cfg));
    }

    @Test
    void tierLadderMatchesThresholdsAndProgress() {
        Map<String, Object> cfg = configManager.getConfig();
        assertEquals(0, configManager.computeScore(0, 1400, 0, cfg));
        assertEquals(150, configManager.computeScore(0, 1550, 0, cfg));
        assertEquals("青铜", configManager.resolveTier(0, cfg).get("name"));
        assertEquals("白银", configManager.resolveTier(100, cfg).get("name"));
        assertEquals("黄金", configManager.resolveTier(300, cfg).get("name"));
        assertEquals("铂金", configManager.resolveTier(650, cfg).get("name"));
        assertEquals("钻石", configManager.resolveTier(1100, cfg).get("name"));
        assertEquals("星耀", configManager.resolveTier(1600, cfg).get("name"));
        assertEquals("王者", configManager.resolveTier(2200, cfg).get("name"));

        Map<String, Object> progress = configManager.nextTierProgress(95, cfg);
        assertNotNull(progress);
        assertEquals("白银", progress.get("nextTierName"));
        assertEquals(5, progress.get("gap"));
        assertNull(configManager.nextTierProgress(2500, cfg));
    }

    @Test
    void deterministicTieBreakAndDualChampionAndLeaderboardsAndWeeklyBadges() {
        addUser("u1", "成都理工大学工程技术学院");
        addUser("u2", "乐山师范学院");
        addUser("u3", "乐山师范学院");
        LocalDateTime now = LocalDateTime.now(SHANGHAI);

        ac(5, "u1", now.minusDays(5));
        ac(3, "u1", now.minusDays(4));
        ac(5, "u2", now.minusDays(3));
        ac(3, "u2", now.minusDays(2));
        ac(8, "u3", now.minusDays(3));
        jdbc.update("INSERT INTO site_rating_profile VALUES('u3','contest',1600),('u2','contest',1400)");
        jdbc.update("INSERT INTO site_rating_history VALUES('u3','contest',?,120)", Timestamp.valueOf(now.minusDays(1)));

        for (int d = 0; d < 7; d++) {
            ac(1, "u2", now.minusDays(d));
        }

        rankManager.rebuild();

        Map<String, Object> u1 = rankManager.displayTitleOf("u1");
        assertEquals("理工DP图论双冠王", u1.get("title"));
        assertEquals("CHAMPION", u1.get("badgeType"));
        assertNotNull(u1.get("snapshotVersion"));
        assertFalse(String.valueOf(u1.get("snapshotVersion")).isEmpty());

        Map<String, Object> u3 = rankManager.displayTitleOf("u3");
        assertNotNull(u3);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> u3Badges = (List<Map<String, Object>>) u3.get("earnedBadges");
        assertTrue(u3Badges.stream().anyMatch(b -> "本周涨分王".equals(b.get("title"))));

        Map<String, Object> u2 = rankManager.displayTitleOf("u2");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> u2Badges = (List<Map<String, Object>>) u2.get("earnedBadges");
        assertTrue(u2Badges.stream().anyMatch(b -> "连胜达人".equals(b.get("title"))));
        assertTrue(u2Badges.stream().anyMatch(b -> "本周卷王".equals(b.get("title"))));
        assertNotNull(u2.get("closestDirectionChase"));

        Map<String, Object> selected = rankManager.updatePreference("u2", "SELECTED", "WEEKLY:STREAK");
        assertEquals("连胜达人", selected.get("title"));
        assertEquals("SELECTED", selected.get("displayMode"));

        Map<String, Object> batch = rankManager.batchDisplayTitles(Arrays.asList("u1", "u2"), Collections.emptyList());
        @SuppressWarnings("unchecked")
        Map<String, Object> byUid = (Map<String, Object>) batch.get("byUid");
        assertEquals("连胜达人", ((Map<?, ?>) byUid.get("u2")).get("title"));

        Map<String, Object> hidden = rankManager.updatePreference("u2", "HIDDEN", null);
        assertEquals(Boolean.TRUE, hidden.get("hidden"));
        assertNull(hidden.get("title"));

        Map<String, Object> batchHidden = rankManager.batchDisplayTitles(Collections.singletonList("u2"), Collections.emptyList());
        @SuppressWarnings("unchecked")
        Map<String, Object> byUidHidden = (Map<String, Object>) batchHidden.get("byUid");
        assertFalse(byUidHidden.containsKey("u2"));

        Map<String, Object> auto = rankManager.updatePreference("u2", "AUTO", null);
        assertEquals("AUTO", auto.get("displayMode"));
        assertEquals(Boolean.FALSE, auto.get("hidden"));
        assertNotNull(auto.get("title"));

        assertThrows(IllegalArgumentException.class, () -> rankManager.updatePreference("u1", "SELECTED", "WEEKLY:STREAK"));

        List<Map<String, Object>> lbs = learningRankManager.groupLeaderboards();
        Map<String, Object> graphLb = lbs.stream()
                .filter(g -> "graph".equals(g.get("groupCode")))
                .findFirst().orElseThrow(AssertionError::new);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> top = (List<Map<String, Object>>) graphLb.get("top");
        assertEquals("u1", top.get(0).get("uid"));
        assertEquals("理工第一图论手", top.get(0).get("title"));
        assertEquals("u3", top.get(1).get("uid"));
        assertEquals("u2", top.get(2).get("uid"));
        for (Map<String, Object> row : top) {
            String title = String.valueOf(row.get("title"));
            assertFalse(title.contains("大师"));
            assertFalse(title.contains("宗师"));
        }

        List<Map<String, Object>> comparison = learningRankManager.schoolComparison();
        assertEquals(2, comparison.size());
        assertEquals("理工", comparison.get(0).get("alias"));
        assertEquals(1, comparison.get(0).get("totalUsers"));
        assertEquals("师院", comparison.get(1).get("alias"));
        assertEquals(2, comparison.get(1).get("totalUsers"));
    }

    @Test
    void adminHonorControllerProtectsEveryMethodWithShiro() {
        HonorConfigManager mockConfig = mock(HonorConfigManager.class);
        UserTitleRankManager mockRank = mock(UserTitleRankManager.class);
        UserTitleManager mockUserTitle = mock(UserTitleManager.class);
        UserTitleController mockPublic = mock(UserTitleController.class);

        AdminHonorController target = new AdminHonorController();
        ReflectionTestUtils.setField(target, "honorConfigManager", mockConfig);
        ReflectionTestUtils.setField(target, "userTitleRankManager", mockRank);
        ReflectionTestUtils.setField(target, "userTitleManager", mockUserTitle);
        ReflectionTestUtils.setField(target, "userTitleController", mockPublic);

        AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
        advisor.setSecurityManager(security);
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvisor(advisor);
        AdminHonorController proxy = (AdminHonorController) factory.getProxy();

        assertThrows(UnauthenticatedException.class, proxy::getConfig);
        assertThrows(UnauthenticatedException.class, () -> proxy.saveConfig(Collections.emptyMap()));
        assertThrows(UnauthenticatedException.class, proxy::rebuild);

        loginAs("default_user");
        assertThrows(UnauthorizedException.class, proxy::getConfig);
        assertThrows(UnauthorizedException.class, () -> proxy.saveConfig(Collections.emptyMap()));
        assertThrows(UnauthorizedException.class, proxy::rebuild);
        verifyNoInteractions(mockConfig, mockRank, mockUserTitle, mockPublic);

        for (String role : new String[]{"root", "admin"}) {
            loginAs(role);
            proxy.getConfig();
            proxy.rebuild();
        }
        verify(mockConfig, times(2)).getConfig();
        verify(mockRank, times(2)).rebuild();
        verify(mockPublic, times(2)).clearCache();
    }

    @Test
    void updatePreferenceRequiresAuthentication() {
        UserTitleController target = new UserTitleController();
        AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
        advisor.setSecurityManager(security);
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvisor(advisor);
        UserTitleController proxy = (UserTitleController) factory.getProxy();

        assertThrows(UnauthenticatedException.class, () -> proxy.updatePreference(Collections.emptyMap()));
    }
}
