package top.hcode.hoj.manager.oj;

import org.junit.jupiter.api.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.dao.contest.ContestEntityService;
import top.hcode.hoj.pojo.entity.contest.Contest;
import top.hcode.hoj.pojo.vo.ACMContestRankVO;
import java.sql.Connection;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class SiteRatingManagerTest {
    JdbcTemplate jdbc; SiteRatingManager manager;
    ContestEntityService contests; ContestCalculateRankManager ranks; long clock=1800000000000L;
    @BeforeEach void setup() throws Exception {
        DriverManagerDataSource ds = new DriverManagerDataSource("jdbc:h2:mem:site_rating;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(ds); jdbc.execute("DROP ALL OBJECTS");
        jdbc.execute("CREATE TABLE problem(id BIGINT PRIMARY KEY,problem_id VARCHAR(100),is_remote BOOLEAN DEFAULT FALSE,title VARCHAR(255),author VARCHAR(32),auth INT,is_group BOOLEAN DEFAULT FALSE)");
        jdbc.execute("CREATE TABLE contest(id BIGINT PRIMARY KEY,visible BOOLEAN DEFAULT TRUE,is_group BOOLEAN DEFAULT FALSE,gid BIGINT,end_time TIMESTAMP)");
        try (Connection c = ds.getConnection()) { ScriptUtils.executeSqlScript(c, new ClassPathResource("site-rating.sql")); }
        jdbc.execute("CREATE TABLE user_info(uuid VARCHAR(32),username VARCHAR(32),nickname VARCHAR(32),avatar VARCHAR(255),status INT DEFAULT 0)");
        jdbc.execute("CREATE TABLE role(id BIGINT,role VARCHAR(32))"); jdbc.execute("CREATE TABLE user_role(uid VARCHAR(32),role_id BIGINT)");
        jdbc.execute("CREATE TABLE judge(submit_id BIGINT PRIMARY KEY,uid VARCHAR(32),pid BIGINT,cid BIGINT DEFAULT 0,gid BIGINT,paper_run_id BIGINT,submit_time TIMESTAMP,status INT)");
        jdbc.execute("CREATE TABLE paper_run(id BIGINT,contest_id BIGINT,state VARCHAR(16))");
        jdbc.execute("CREATE TABLE contest_paper(contest_id BIGINT)");
        jdbc.update("INSERT INTO user_info(uuid,username) VALUES('a','alice'),('b','bob'),('root','root')");
        jdbc.update("INSERT INTO role VALUES(1,'root')"); jdbc.update("INSERT INTO user_role VALUES('root',1)");
        jdbc.update("INSERT INTO problem(id,title,author,auth,rating) VALUES(1,'rated task','coach',1,1200),(2,'unrated','coach',1,NULL),(3,'hidden','coach',2,1600),(4,'own task','alice',1,1600)");
        manager = new SiteRatingManager() { @Override protected long now() { return clock; } }; contests = mock(ContestEntityService.class); ranks = mock(ContestCalculateRankManager.class);
        set("jdbc", jdbc); set("contests", contests); set("ranks", ranks); set("mixedRanks", mock(MixedContestRankManager.class));
    }
    @Test void chronologicalContestsUsePriorRatingAndRejudgesRepairLaterHistory() throws Exception {
        contest(1); contest(2);
        when(ranks.calcACMRank(eq(false), eq(true), any(), isNull(), isNull(), isNull(), eq(false))).thenReturn(Arrays.asList(row("a",1),row("b",2)));
        manager.rebuild(); assertEquals(2, number(profile("a", "contest").get("rated_count")));
        List<Map<String,Object>> history=jdbc.queryForList("SELECT * FROM site_rating_history WHERE uid='a' ORDER BY occurred_at");
        assertEquals(history.get(0).get("rating"),history.get(1).get("old_rating"));
        int original=number(profile("a","contest").get("rating"));
        when(ranks.calcACMRank(eq(false), eq(true), any(), isNull(), isNull(), isNull(), eq(false))).thenReturn(Arrays.asList(row("b",1),row("a",2)));
        manager.rebuild(); assertTrue(number(profile("a","contest").get("rating"))<original);
        assertEquals(4,jdbc.queryForObject("SELECT COUNT(*) FROM site_rating_history",Integer.class));
    }
    @Test void unfinishedJudgingBlocksLaterSettlementAndSingleParticipantIsUnrated() throws Exception {
        contest(1); contest(2); judge(1,"a",1,1,null,5);
        when(ranks.calcACMRank(eq(false),eq(true),any(),isNull(),isNull(),isNull(),eq(false))).thenReturn(Collections.singletonList(row("a",1)));
        manager.rebuild(); assertTrue(jdbc.queryForList("SELECT * FROM site_rating_profile").isEmpty()); verifyNoInteractions(ranks);
        jdbc.update("UPDATE judge SET status=0 WHERE submit_id=1"); manager.rebuild();
        assertTrue(jdbc.queryForList("SELECT * FROM site_rating_profile").isEmpty());
    }
    @Test void configuredParametersAndPriorRatedCountsDriveChronologicalReplay() throws Exception {
        set("initialRating", 1500); set("ratingScale", 500.0); set("learningRate", 0.5);
        set("newcomerMultiplier", 1.5); set("newcomerContests", 1);
        contest(1); contest(2);
        when(ranks.calcACMRank(eq(false),eq(true),any(),isNull(),isNull(),isNull(),eq(false))).thenReturn(Arrays.asList(row("a",1),row("b",2)));
        manager.rebuild();
        SiteRatingCalculator.Parameters parameters=new SiteRatingCalculator.Parameters(1500,500,0.5,1.5,1);
        Map<String,Integer> first=SiteRatingCalculator.contest(Arrays.asList(new SiteRatingCalculator.Player("a",1500,1,0),new SiteRatingCalculator.Player("b",1500,2,0)),parameters);
        Map<String,Integer> second=SiteRatingCalculator.contest(Arrays.asList(new SiteRatingCalculator.Player("a",1500+first.get("a"),1,1),new SiteRatingCalculator.Player("b",1500+first.get("b"),2,1)),parameters);
        assertEquals(1500+first.get("a")+second.get("a"),number(profile("a","contest").get("rating")));
        assertEquals(2,number(profile("a","contest").get("rated_count")));
        assertEquals(1500,jdbc.queryForObject("SELECT old_rating FROM site_rating_history WHERE uid='a' AND source_key='CONTEST:1'",Integer.class));
    }
    @Test void honorConfigRatingBaseOverridesDefaultAndRankReturnsMyRankAndInitialRating() throws Exception {
        HonorConfigManager honorConfig = mock(HonorConfigManager.class);
        Map<String, Object> cfg = new HashMap<>();
        cfg.put("ratingBase", 1600);
        when(honorConfig.getConfig()).thenReturn(cfg);
        set("honorConfigManager", honorConfig);
        contest(1);
        when(ranks.calcACMRank(eq(false), eq(true), any(), isNull(), isNull(), isNull(), eq(false)))
                .thenReturn(Arrays.asList(row("a", 1), row("b", 2)));
        manager.rebuild();
        assertEquals(1600, manager.currentParameters().initialRating);
        assertEquals(1600, jdbc.queryForObject(
                "SELECT old_rating FROM site_rating_history WHERE uid='a' AND source_key='CONTEST:1'", Integer.class));
        assertEquals(1600, manager.profile("a", "contest").get("initialRating"));
        Map<String, Object> rank = manager.rank("contest", 1, 1, "bob", "a");
        assertEquals(1600, rank.get("initialRating"));
        assertNotNull(rank.get("myRank"));
        assertEquals("a", ((Map<?, ?>) rank.get("myRank")).get("uid"));
    }
    @Test void tiesSearchAndPaginationPreserveGlobalRank() throws Exception {
        contest(1);when(ranks.calcACMRank(eq(false),eq(true),any(),isNull(),isNull(),isNull(),eq(false))).thenReturn(Arrays.asList(row("a",1),row("b",1)));manager.rebuild();
        Map<String,Object> rank=manager.rank("contest",1,1,"bob");
        List<?> records=(List<?>)rank.get("records"); assertEquals(1,records.size());
        assertEquals(1, number(((Map<?,?>)records.get(0)).get("rank")));
        assertEquals(1L,rank.get("total"));
        assertNull(manager.profile("unknown").get("contestRating"));
    }
    @Test void defaultAndTypedHistoryIgnoreArchivedPracticeEventsBeforeApplyingTheLimit() {
        jdbc.update("INSERT INTO site_rating_history(uid,type,source_key,title,occurred_at,old_rating,rating,delta,place) VALUES('a','contest','CONTEST:1','older round',?,1400,1496,96,1)", new Date(1000));
        for (int index = 0; index < 105; index++) jdbc.update("INSERT INTO site_rating_history(uid,type,source_key,title,occurred_at,old_rating,rating,delta) VALUES('a','practice',?,'practice',?,800,829,29)", "PROGRAMMING:"+index, new Date(2000+index));
        List<?> contestHistory = (List<?>) manager.profile("a", "contest").get("history");
        assertEquals(1, contestHistory.size());
        assertEquals("CONTEST:1", ((Map<?,?>)contestHistory.get(0)).get("sourceKey"));
        assertEquals(1, ((List<?>)manager.profile("a").get("history")).size());
        assertFalse(manager.profile("a").containsKey("practiceRating"));
        assertThrows(IllegalArgumentException.class, () -> manager.profile("a", "practice"));
        assertThrows(IllegalArgumentException.class, () -> manager.rank("practice",1,30,null));
        assertTrue(((List<?>)manager.profile("unknown", "contest").get("history")).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> manager.profile("a", "invalid"));
    }
    @Test void practiceWorkAndArchivedScoresAreNeitherRecalculatedNorPublished() throws Exception {
        jdbc.update("INSERT INTO site_rating_profile(uid,type,rating,peak,delta,rated_count) VALUES('a','practice',900,910,-10,4)");
        jdbc.update("INSERT INTO site_rating_history(uid,type,source_key,title,occurred_at,old_rating,rating,delta) VALUES('a','practice','OBJECTIVE:1','retired practice',?,880,900,20)",new Date(1000));
        List<Map<String,Object>> archived=jdbc.queryForList("SELECT * FROM site_rating_profile WHERE type='practice'");
        List<Map<String,Object>> oldHistory=jdbc.queryForList("SELECT * FROM site_rating_history WHERE type='practice'");
        // Deliberately no objective schema: contest settlement must not read single-question answer data.
        judge(1,"a",1,0,null,0);judge(2,"b",1,0,null,0);
        manager.rebuild();manager.rebuild();
        assertEquals(archived,jdbc.queryForList("SELECT * FROM site_rating_profile WHERE type='practice'"));
        assertEquals(oldHistory,jdbc.queryForList("SELECT * FROM site_rating_history WHERE type='practice'"));
        assertTrue(((List<?>)manager.rank("contest",1,30,null).get("records")).isEmpty());
        assertNull(manager.profile("a").get("contestRating"));assertFalse(manager.profile("a").containsKey("practiceRating"));
        assertTrue(((List<?>)manager.profile("a").get("history")).isEmpty());
        jdbc.update("UPDATE problem SET rating=5000");contest(1);
        when(ranks.calcACMRank(eq(false),eq(true),any(),isNull(),isNull(),isNull(),eq(false))).thenReturn(Arrays.asList(row("a",1),row("b",2)));
        manager.rebuild();int contestRating=number(profile("a","contest").get("rating"));
        jdbc.update("UPDATE judge SET status=-1 WHERE cid=0");manager.rebuild();
        assertEquals(contestRating,number(profile("a","contest").get("rating")));
        assertEquals(archived,jdbc.queryForList("SELECT * FROM site_rating_profile WHERE type='practice'"));
        assertEquals(oldHistory,jdbc.queryForList("SELECT * FROM site_rating_history WHERE type='practice'"));
    }
    void contest(long id) {
        Date end=new Date(100000+id*1000); jdbc.update("INSERT INTO contest(id,rated,end_time) VALUES(?,1,?)",id,end);
        Contest contest=new Contest().setId(id).setType(0).setUid("coach").setTitle("round "+id).setStartTime(new Date(1000)).setEndTime(end).setSealRank(false);
        when(contests.getById(id)).thenReturn(contest);
    }
    ACMContestRankVO row(String uid,int rank) { return new ACMContestRankVO().setUid(uid).setRank(rank); }
    void judge(long id,String uid,long pid,long cid,Long paper,int status) { jdbc.update("INSERT INTO judge(submit_id,uid,pid,cid,paper_run_id,status,submit_time) VALUES(?,?,?,?,?,?,?)",id,uid,pid,cid,paper,status,new Date(2000+id*1000)); }
    Map<String,Object> profile(String uid,String type) { return jdbc.queryForMap("SELECT * FROM site_rating_profile WHERE uid=? AND type=?",uid,type); }
    int number(Object value) { return ((Number)value).intValue(); }
    void set(String field,Object value) { ReflectionTestUtils.setField(manager,field,value); }
}
