package top.hcode.hoj.manager.oj;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import top.hcode.hoj.common.exception.StatusForbiddenException;
import top.hcode.hoj.pojo.entity.contest.Contest;
import top.hcode.hoj.pojo.entity.problem.Problem;
import top.hcode.hoj.pojo.vo.ACMContestRankVO;
import top.hcode.hoj.pojo.vo.ContestUpsolveVO;

import java.sql.Timestamp;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class ContestUpsolveManagerTest {
    private static final long END = 1700000000000L;

    @Test
    void acceptsAtContestEndAndStopsAtTheDefaultSevenDayDeadline() throws Exception {
        Contest contest = new Contest().setEndTime(new Date(END)).setAllowEndSubmit(true);
        Problem local = new Problem().setProblemId("1").setIsRemote(false);
        long deadline = END + TimeUnit.DAYS.toMillis(7);
        assertEquals(deadline, ContestUpsolveManager.deadline(contest));
        ContestUpsolveManager.validateSubmission(contest, local, new Date(END));
        ContestUpsolveManager.validateSubmission(contest, local, new Date(deadline - 1));
        assertThrows(StatusForbiddenException.class,
                () -> ContestUpsolveManager.validateSubmission(contest, local, new Date(deadline)));
    }

    @Test
    void appliesAdminSettingsWithoutRestrictingInContestSubmissions() throws Exception {
        Contest contest = new Contest().setEndTime(new Date(END)).setAllowEndSubmit(true).setUpsolveDays(2);
        Problem local = new Problem().setProblemId("1").setIsRemote(false);
        Problem codeforces = new Problem().setProblemId("CF-4A").setIsRemote(true);
        assertEquals(END + TimeUnit.DAYS.toMillis(2), ContestUpsolveManager.deadline(contest));
        assertThrows(StatusForbiddenException.class,
                () -> ContestUpsolveManager.validateSubmission(contest, local, new Date(END + TimeUnit.DAYS.toMillis(2))));
        assertThrows(StatusForbiddenException.class,
                () -> ContestUpsolveManager.validateSubmission(contest, codeforces, new Date(END)));
        contest.setAllowEndSubmit(false);
        assertThrows(StatusForbiddenException.class,
                () -> ContestUpsolveManager.validateSubmission(contest, local, new Date(END)));
        ContestUpsolveManager.validateSubmission(contest, codeforces, new Date(END - 1));
    }

    @Test
    void showsHistoricalUpsolvingWithoutChangingFormalRankFields() {
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:upsolve_marks;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("DROP ALL OBJECTS");
        jdbc.execute("CREATE TABLE judge(uid VARCHAR(16),cid BIGINT,cpid BIGINT,paper_run_id BIGINT,submit_time TIMESTAMP,status INT)");
        jdbc.execute("CREATE TABLE contest_problem(id BIGINT,cid BIGINT,pid BIGINT,display_id VARCHAR(8))");
        jdbc.execute("CREATE TABLE problem(id BIGINT,problem_id VARCHAR(30),is_remote TINYINT)");
        jdbc.execute("CREATE TABLE user_info(uuid VARCHAR(16),username VARCHAR(32),realname VARCHAR(32),nickname VARCHAR(32),school VARCHAR(32),gender VARCHAR(16),avatar VARCHAR(64))");
        jdbc.update("INSERT INTO user_info(uuid,username) VALUES('alice','alice'),('bob','bob')");
        jdbc.update("INSERT INTO problem VALUES(1,'1',0),(2,'CF-4A',1),(3,'GYM-1A',1)");
        jdbc.update("INSERT INTO contest_problem VALUES(10,20,1,'A'),(11,20,2,'B'),(12,20,3,'C')");
        insert(jdbc, 10, END - 1, -1, null);
        insert(jdbc, 10, END, -1, null);
        insert(jdbc, 10, END + 100, -2, null);
        insert(jdbc, 10, END + 200, 5, null);
        insert(jdbc, 10, END + 300, 4, null);
        insert(jdbc, 10, END + 400, 0, 500L);
        insert(jdbc, 10, END + 500, 0, null);
        insert(jdbc, 11, END + 600, 0, null);
        insert(jdbc, 12, END + 700, 0, null);
        jdbc.update("INSERT INTO judge VALUES('bob',20,10,NULL,?,0)", new Timestamp(END + 500));

        Contest contest = new Contest().setId(20L).setEndTime(new Date(END)).setAllowEndSubmit(false);
        ContestUpsolveManager manager = new ContestUpsolveManager(jdbc);
        Map<Long, ContestUpsolveVO> personal = manager.personalProgress(contest, "alice");
        assertEquals(Collections.singletonMap(1L, new ContestUpsolveVO(true, 2)), personal);

        ACMContestRankVO ranked = new ACMContestRankVO().setUid("alice").setRank(2).setAc(0).setTotalTime(17L);
        Page<ACMContestRankVO> page = new Page<>(1, 30);
        List<ACMContestRankVO> display = manager.appendUnrankedParticipants(contest,
                Collections.singletonList(ranked), Collections.emptySet(),
                user -> new ACMContestRankVO().setUid(user.getUuid()).setUpsolveOnly(true));
        page.setRecords(display);
        manager.addRankMarks(page, contest);
        assertEquals(Arrays.asList("alice", "bob"), Arrays.asList(display.get(0).getUid(), display.get(1).getUid()));
        ACMContestRankVO unranked = display.get(1);
        assertTrue(unranked.isUpsolveOnly());
        assertNull(unranked.getRank());
        assertNull(unranked.getAc());
        assertEquals(Collections.singletonMap("A", new ContestUpsolveVO(true, 0)), unranked.getUpsolveInfo());
        assertEquals(Collections.singletonMap("A", new ContestUpsolveVO(true, 2)), ranked.getUpsolveInfo());
        assertEquals(0, ranked.getAc());
        assertEquals(2, ranked.getRank());
        assertEquals(17L, ranked.getTotalTime());
    }

    private static void insert(JdbcTemplate jdbc, long slot, long submittedAt, int status, Long paperRunId) {
        jdbc.update("INSERT INTO judge VALUES('alice',20,?,?,?,?)", slot, paperRunId, new Timestamp(submittedAt), status);
    }
}
