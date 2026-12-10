package top.hcode.hoj.manager.oj;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.pojo.vo.UserCalendarHeatmapVO;

import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LearningCompareManagerTest {
    private JdbcTemplate jdbc;
    private AccountManager accountManager;
    private LearningEvidenceManager evidenceManager;
    private SiteRatingManager siteRatingManager;
    private LearningCompareManager manager;

    @BeforeEach
    void setup() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:learning_compare_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("DROP ALL OBJECTS");
        jdbc.execute("CREATE TABLE user_info("
                + "uuid VARCHAR(32) PRIMARY KEY, username VARCHAR(100), nickname VARCHAR(100), "
                + "avatar VARCHAR(255), title_name VARCHAR(255), title_color VARCHAR(255), "
                + "status INT, gmt_modified TIMESTAMP)");
        jdbc.execute("CREATE TABLE problem("
                + "id BIGINT PRIMARY KEY, problem_id VARCHAR(64), title VARCHAR(255), "
                + "difficulty INT, auth INT, is_group BOOLEAN, gid BIGINT)");
        jdbc.execute("CREATE TABLE judge("
                + "submit_id BIGINT PRIMARY KEY, uid VARCHAR(32), pid BIGINT, "
                + "status INT, cid BIGINT, gid BIGINT, submit_time TIMESTAMP)");

        jdbc.update("INSERT INTO user_info VALUES('u1','alice','Alice','a.png',NULL,NULL,0,CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO user_info VALUES('u2','bob','Bob','b.png',NULL,NULL,0,CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO user_info VALUES('u3','disabled_u','Disabled',NULL,NULL,NULL,1,CURRENT_TIMESTAMP)");

        jdbc.update("INSERT INTO problem VALUES(1,'P1000','A+B',0,1,FALSE,NULL)");
        jdbc.update("INSERT INTO problem VALUES(2,'P1001','Tree DP',2,1,FALSE,NULL)");
        jdbc.update("INSERT INTO problem VALUES(3,'P1002','Secret Group',2,1,TRUE,99)");

        jdbc.update("INSERT INTO judge VALUES(10,'u1',1,0,0,NULL,CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO judge VALUES(11,'u2',1,0,0,NULL,CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO judge VALUES(12,'u2',2,0,0,NULL,CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO judge VALUES(13,'u2',3,0,0,NULL,CURRENT_TIMESTAMP)");

        accountManager = mock(AccountManager.class);
        evidenceManager = mock(LearningEvidenceManager.class);
        siteRatingManager = mock(SiteRatingManager.class);

        manager = new LearningCompareManager() {
            @Override protected LocalDate today() { return LocalDate.of(2026, 12, 10); }
            @Override protected long now() { return 123456789L; }
        };
        ReflectionTestUtils.setField(manager, "jdbc", jdbc);
        ReflectionTestUtils.setField(manager, "accountManager", accountManager);
        ReflectionTestUtils.setField(manager, "evidence", evidenceManager);
        ReflectionTestUtils.setField(manager, "siteRatingManager", siteRatingManager);
    }

    @Test
    void summarizeHeatmapComputesWindowsAndStreaks() {
        UserCalendarHeatmapVO vo = new UserCalendarHeatmapVO();
        vo.setEndDate("2026-12-10");
        List<HashMap<String, Object>> rows = new ArrayList<>();
        rows.add(day("2026-12-10", 3));
        rows.add(day("2026-12-09", 2));
        rows.add(day("2026-12-08", 1));
        rows.add(day("2026-10-01", 4));
        rows.add(day("2026-10-02", 2));
        rows.add(day("2026-10-03", 1));
        rows.add(day("2026-10-04", 1));
        rows.add(day("2025-01-01", 5));
        vo.setDataList(rows);

        Map<String, Object> summary = LearningCompareManager.summarizeHeatmap(vo, LocalDate.of(2026, 12, 10));
        assertEquals(7, summary.get("activeDays365"));
        assertEquals(7, summary.get("activeDays90"));
        assertEquals(3, summary.get("activeDays30"));
        assertEquals(14L, summary.get("submissions365"));
        assertEquals(6L, summary.get("submissions30"));
        assertEquals(3, summary.get("currentStreak"));
        assertEquals(4, summary.get("longestStreak"));
    }

    @Test
    void summarizeHeatmapHandlesEmptyData() {
        UserCalendarHeatmapVO vo = new UserCalendarHeatmapVO();
        vo.setEndDate("2026-12-10");
        vo.setDataList(Collections.<HashMap<String, Object>>emptyList());
        Map<String, Object> summary = LearningCompareManager.summarizeHeatmap(vo, LocalDate.of(2026, 12, 10));
        assertEquals(0, summary.get("activeDays365"));
        assertEquals(0, summary.get("currentStreak"));
        assertEquals(0, summary.get("longestStreak"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void buildComplementaryProblemsFindsCommonAndExclusive() {
        Map<String, Object> p1 = problem(1L, "P1000", "A+B", 0);
        Map<String, Object> p2 = problem(2L, "P1001", "Tree DP", 2);
        Map<String, Object> p3 = problem(3L, "CF-1A", "Theatre Square", 1);

        List<LearningCompareManager.SolvedSnapshot> snapshots = Arrays.asList(
                new LearningCompareManager.SolvedSnapshot("u1", "alice", Arrays.asList(p1, p3)),
                new LearningCompareManager.SolvedSnapshot("u2", "bob", Arrays.asList(p1, p2)));

        Map<String, Object> out = LearningCompareManager.buildComplementaryProblems(snapshots);
        assertEquals(1, out.get("commonSolvedCount"));
        Map<String, List<Map<String, Object>>> excl =
                (Map<String, List<Map<String, Object>>>) out.get("exclusiveByUid");
        assertEquals(1, excl.get("u1").size());
        assertEquals("P1001", excl.get("u1").get(0).get("problemId"));
        assertEquals(1, excl.get("u2").size());
        assertEquals("CF-1A", excl.get("u2").get(0).get("problemId"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void compareRejectsEmptyOrOverLimitAndExcludesPrivateGroupProblems() throws Exception {
        ObjectiveException emptyErr = assertThrows(ObjectiveException.class,
                () -> manager.compare(Collections.<String>emptyList()));
        assertEquals(400, emptyErr.getStatus());

        ObjectiveException tooManyErr = assertThrows(ObjectiveException.class,
                () -> manager.compare(Arrays.asList("u1", "u2", "u3", "u4", "u5")));
        assertEquals(400, tooManyErr.getStatus());

        ObjectiveException disabledErr = assertThrows(ObjectiveException.class,
                () -> manager.compare(Arrays.asList("u1", "disabled_u")));
        assertEquals(404, disabledErr.getStatus());

        UserCalendarHeatmapVO emptyHeat = new UserCalendarHeatmapVO();
        emptyHeat.setEndDate("2026-12-10");
        emptyHeat.setDataList(Collections.<HashMap<String, Object>>emptyList());
        when(accountManager.getUserCalendarHeatmap(anyString(), isNull())).thenReturn(emptyHeat);
        when(evidenceManager.profile(anyString())).thenReturn(Collections.<String, Object>emptyMap());
        when(siteRatingManager.profile(anyString(), eq("contest"))).thenReturn(Collections.<String, Object>emptyMap());

        Map<String, Object> res = manager.compare(Arrays.asList("alice", "bob"));
        assertEquals(1, res.get("commonSolvedCount"));
        List<Map<String, Object>> users = (List<Map<String, Object>>) res.get("users");
        assertEquals(2, users.size());
        // Group problem P1002 must not appear in bob's public solved count or alice's complementary list.
        assertEquals(2, users.get(1).get("publicSolvedCount"));
        List<Map<String, Object>> aliceExcl = (List<Map<String, Object>>) users.get(0).get("exclusiveToOthers");
        assertEquals(1, aliceExcl.size());
        assertEquals("P1001", aliceExcl.get(0).get("problemId"));
    }

    @Test
    void searchUsersEscapesLikeWildcards() {
        assertTrue(manager.searchUsers("%").isEmpty());
        assertTrue(manager.searchUsers("_").isEmpty());
        List<Map<String, Object>> ali = manager.searchUsers("ali");
        assertEquals(1, ali.size());
        assertEquals("alice", ali.get(0).get("username"));
    }

    private static HashMap<String, Object> day(String date, int count) {
        HashMap<String, Object> m = new HashMap<>();
        m.put("date", date);
        m.put("count", count);
        return m;
    }

    private static Map<String, Object> problem(long id, String problemId, String title, int diff) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("problemId", problemId);
        m.put("title", title);
        m.put("difficulty", diff);
        return m;
    }
}
