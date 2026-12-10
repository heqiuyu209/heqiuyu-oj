package top.hcode.hoj.manager.oj;

import org.apache.shiro.authc.*;
import org.apache.shiro.authz.*;
import org.apache.shiro.mgt.DefaultSecurityManager;
import org.apache.shiro.realm.AuthorizingRealm;
import org.apache.shiro.spring.security.interceptor.AuthorizationAttributeSourceAdvisor;
import org.apache.shiro.subject.*;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.*;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.controller.oj.SiteRatingController;
import top.hcode.hoj.dao.contest.ContestEntityService;
import top.hcode.hoj.pojo.entity.contest.Contest;
import top.hcode.hoj.pojo.vo.ACMContestRankVO;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.validator.ContestValidator;

import java.sql.Connection;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SiteRatingPredictionManagerTest {
    private JdbcTemplate jdbc;
    private ContestEntityService contests;
    private ContestCalculateRankManager ranks;
    private MixedContestRankManager mixedRanks;
    private ContestValidator validator;
    private SiteRatingManager siteRatingManager;
    private SiteRatingPredictionManager manager;
    private AccountProfile actor;
    private boolean root;
    private long clock = 1800000000000L;

    @BeforeEach
    void setup() throws Exception {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:site_rating_predict;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("DROP ALL OBJECTS");
        jdbc.execute("CREATE TABLE problem(id BIGINT PRIMARY KEY,problem_id VARCHAR(100),is_remote BOOLEAN DEFAULT FALSE,title VARCHAR(255),author VARCHAR(32),auth INT,is_group BOOLEAN DEFAULT FALSE)");
        jdbc.execute("CREATE TABLE contest(id BIGINT PRIMARY KEY,visible BOOLEAN DEFAULT TRUE,is_group BOOLEAN DEFAULT FALSE,gid BIGINT,end_time TIMESTAMP)");
        try (Connection c = ds.getConnection()) {
            ScriptUtils.executeSqlScript(c, new ClassPathResource("site-rating.sql"));
        }
        jdbc.execute("CREATE TABLE user_info(uuid VARCHAR(32),username VARCHAR(32),nickname VARCHAR(32),avatar VARCHAR(255),status INT DEFAULT 0)");
        jdbc.execute("CREATE TABLE role(id BIGINT,role VARCHAR(32))");
        jdbc.execute("CREATE TABLE user_role(uid VARCHAR(32),role_id BIGINT)");
        jdbc.execute("CREATE TABLE contest_paper(contest_id BIGINT)");

        jdbc.update("INSERT INTO user_info(uuid,username) VALUES('u1','alice'),('u2','bob'),('u3','carol'),('root','root')");
        jdbc.update("INSERT INTO role VALUES(1,'root')");
        jdbc.update("INSERT INTO user_role VALUES('root',1)");

        contests = mock(ContestEntityService.class);
        ranks = mock(ContestCalculateRankManager.class);
        mixedRanks = mock(MixedContestRankManager.class);
        validator = mock(ContestValidator.class);

        siteRatingManager = new SiteRatingManager();
        ReflectionTestUtils.setField(siteRatingManager, "jdbc", jdbc);
        siteRatingManager.validateParameters();

        actor = new AccountProfile();
        actor.setUid("u1");
        actor.setUsername("alice");
        root = false;
        clock = 1800000000000L;

        manager = new SiteRatingPredictionManager() {
            @Override protected AccountProfile currentUser() { return actor; }
            @Override protected boolean isRoot() { return root; }
            @Override protected long now() { return clock; }
        };
        ReflectionTestUtils.setField(manager, "jdbc", jdbc);
        ReflectionTestUtils.setField(manager, "contests", contests);
        ReflectionTestUtils.setField(manager, "ranks", ranks);
        ReflectionTestUtils.setField(manager, "mixedRanks", mixedRanks);
        ReflectionTestUtils.setField(manager, "contestValidator", validator);
        ReflectionTestUtils.setField(manager, "siteRatingManager", siteRatingManager);
    }

    @Test
    void controllerPredictRequiresAuthenticationButRankRemainsPublic() {
        DefaultSecurityManager security = new DefaultSecurityManager(new AuthorizingRealm() {
            @Override protected AuthenticationInfo doGetAuthenticationInfo(AuthenticationToken token) {
                return new SimpleAuthenticationInfo(token.getPrincipal(), "test", getName());
            }
            @Override protected AuthorizationInfo doGetAuthorizationInfo(PrincipalCollection principals) {
                return new SimpleAuthorizationInfo();
            }
        });
        ThreadContext.bind(security);
        try {
            SiteRatingManager rm = mock(SiteRatingManager.class);
            SiteRatingPredictionManager pm = mock(SiteRatingPredictionManager.class);
            SiteRatingController target = new SiteRatingController();
            ReflectionTestUtils.setField(target, "ratings", rm);
            ReflectionTestUtils.setField(target, "predictions", pm);
            AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
            advisor.setSecurityManager(security);
            ProxyFactory factory = new ProxyFactory(target);
            factory.setProxyTargetClass(true);
            factory.addAdvisor(advisor);
            SiteRatingController proxy = (SiteRatingController) factory.getProxy();

            assertThrows(UnauthenticatedException.class,
                    () -> proxy.predictContest(1L, false, null, new MockHttpServletResponse()));
            verifyNoInteractions(pm);

            proxy.rank("contest", 1, 30, null);
            verify(rm).rank("contest", 1, 30, null);

            Subject subject = new Subject.Builder(security).buildSubject();
            subject.login(new UsernamePasswordToken("u1", "test"));
            ThreadContext.bind(subject);
            proxy.predictContest(1L, false, "u1,u2", new MockHttpServletResponse());
            verify(pm).predictContest(eq(1L), eq(false), eq(Arrays.asList("u1", "u2")));
        } finally {
            ThreadContext.remove();
            security.destroy();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void unratedOrGroupContestReturnsUnratedStatus() {
        Contest unrated = contest(10L, false, false, false, null);
        when(contests.getById(10L)).thenReturn(unrated);
        Map<String, Object> res = manager.predictContest(10L, false, null);
        assertEquals(false, res.get("eligible"));
        assertEquals("UNRATED", res.get("status"));
        verifyNoInteractions(ranks);

        Contest groupContest = contest(11L, true, true, false, 99L);
        when(contests.getById(11L)).thenReturn(groupContest);
        Map<String, Object> groupRes = manager.predictContest(11L, false, null);
        assertEquals(false, groupRes.get("eligible"));
        assertEquals("UNRATED", groupRes.get("status"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void computesTiesAndUsesShortCacheAndIsolatesSealedFromUnsealed() {
        Contest c = contest(20L, true, false, true, null);
        when(contests.getById(20L)).thenReturn(c);
        when(validator.isSealRank("u1", c, false, false)).thenReturn(true);
        when(validator.isSealRank("u1", c, true, true)).thenReturn(false);

        jdbc.update("INSERT INTO site_rating_profile(uid,type,rating,peak,delta,rated_count) VALUES('u1','contest',1500,1500,0,5),('u2','contest',1500,1500,0,5)");
        when(ranks.calcACMRank(eq(true), eq(true), eq(c), isNull(), isNull(), isNull(), eq(false)))
                .thenReturn(Arrays.asList(row("u1", 1), row("u2", 1), row("u3", 3), row("root", 4), row("coach", 5)));
        when(ranks.calcACMRank(eq(false), eq(true), eq(c), isNull(), isNull(), isNull(), eq(false)))
                .thenReturn(Arrays.asList(row("u3", 1), row("u1", 2), row("u2", 3)));

        Map<String, Object> sealedRes = manager.predictContest(20L, false, Arrays.asList("u1", "u2"));
        assertEquals(true, sealedRes.get("eligible"));
        assertEquals("SEALED", sealedRes.get("status"));
        assertEquals(true, sealedRes.get("sealed"));
        assertEquals(3, sealedRes.get("participantCount"));

        Map<String, Map<String, Object>> items = (Map<String, Map<String, Object>>) sealedRes.get("items");
        assertEquals(2, items.size());
        assertEquals(1.5, items.get("u1").get("place"));
        assertEquals(items.get("u1").get("delta"), items.get("u2").get("delta"));
        assertNotNull(sealedRes.get("self"));

        clock += 5000L;
        manager.predictContest(20L, false, Collections.singletonList("u3"));
        verify(ranks, times(1)).calcACMRank(eq(true), eq(true), eq(c), isNull(), isNull(), isNull(), eq(false));

        root = true;
        Map<String, Object> adminRes = manager.predictContest(20L, true, null);
        assertEquals("LIVE", adminRes.get("status"));
        assertEquals(false, adminRes.get("sealed"));
        verify(ranks, times(1)).calcACMRank(eq(false), eq(true), eq(c), isNull(), isNull(), isNull(), eq(false));

        clock += 1000L;
        manager.predictContest(20L, true, null);
        verify(ranks, times(2)).calcACMRank(eq(false), eq(true), eq(c), isNull(), isNull(), isNull(), eq(false));
    }

    @Test
    @SuppressWarnings("unchecked")
    void settledContestReadsHistoryDirectlyWithoutRecalculation() {
        Contest c = contest(30L, true, false, false, null);
        when(contests.getById(30L)).thenReturn(c);
        jdbc.update("INSERT INTO site_rating_history(uid,type,source_key,title,occurred_at,old_rating,rating,delta,place) "
                + "VALUES('u1','contest','CONTEST:30','round 30',?,1400,1475,75,1),('u2','contest','CONTEST:30','round 30',?,1400,1325,-75,2)",
                new Date(1000), new Date(1000));

        Map<String, Object> res = manager.predictContest(30L, false, Arrays.asList("u1"));
        assertEquals("FINAL", res.get("status"));
        assertEquals(true, res.get("settled"));
        Map<String, Object> self = (Map<String, Object>) res.get("self");
        assertEquals(75, self.get("delta"));
        assertEquals(1475, self.get("newRating"));
        verifyNoInteractions(ranks);
        verifyNoInteractions(mixedRanks);
    }

    private static Contest contest(long id, boolean rated, boolean isGroup, boolean sealRank, Long gid) {
        return new Contest().setId(id).setType(0).setUid("coach").setTitle("round " + id)
                .setRated(rated).setVisible(true).setIsGroup(isGroup).setGid(gid)
                .setSealRank(sealRank).setStartTime(new Date(1000)).setEndTime(new Date(90000));
    }

    private static ACMContestRankVO row(String uid, int rank) {
        return new ACMContestRankVO().setUid(uid).setRank(rank);
    }
}
