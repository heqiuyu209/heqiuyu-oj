package top.hcode.hoj.manager.oj.external;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import top.hcode.hoj.pojo.vo.ACMContestRankVO;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ContestGhostBoardManagerTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private JdbcTemplate jdbc;
    private ContestGhostBoardManager manager;

    @BeforeEach
    void setup() {
        DriverManagerDataSource db = new DriverManagerDataSource(
                "jdbc:h2:mem:ghost_board;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(db);
        jdbc.execute("DROP ALL OBJECTS");
        jdbc.execute("CREATE TABLE contest_ghost_team (id BIGINT AUTO_INCREMENT PRIMARY KEY, cid BIGINT NOT NULL, "
                + "team_key VARCHAR(128) NOT NULL, team_name VARCHAR(255) NOT NULL, school VARCHAR(255), "
                + "is_unofficial INT NOT NULL DEFAULT 0, medal VARCHAR(32), UNIQUE (cid, team_key))");
        jdbc.execute("CREATE TABLE contest_ghost_submission (id BIGINT AUTO_INCREMENT PRIMARY KEY, cid BIGINT NOT NULL, "
                + "team_id BIGINT NOT NULL, display_id VARCHAR(32) NOT NULL, status INT NOT NULL, submit_seconds BIGINT NOT NULL)");
        manager = new ContestGhostBoardManager(jdbc, new DataSourceTransactionManager(db), mapper);
    }

    @Test
    void importsXcpcioIdempotentlyAndComputesElapsedRanking() throws Exception {
        JsonNode config = mapper.readTree("{"
                + "\"contest_name\":{\"texts\":{\"zh-CN\":\"第 50 届 ICPC 西安站\"}},"
                + "\"start_time\":1760835600000,\"end_time\":1760853600000,"
                + "\"problems\":[{\"id\":\"0\",\"label\":\"A\"},{\"id\":\"6\",\"label\":\"G\"}]}");
        JsonNode teams = mapper.readTree("["
                + "{\"id\":\"t1\",\"name\":{\"texts\":{\"zh-CN\":\"仨人成行\",\"en\":\"it takes three\"}},\"organization\":\"北京大学\",\"group\":[\"official\"]},"
                + "{\"id\":\"t2\",\"name\":\"打星队\",\"organization\":\"某校\",\"group\":[\"unofficial\"]}"
                + "]");
        JsonNode runs = mapper.readTree("["
                + "{\"id\":\"1\",\"team_id\":\"t1\",\"problem_id\":\"6\",\"timestamp\":300000,\"status\":\"WRONG_ANSWER\"},"
                + "{\"id\":\"2\",\"team_id\":\"t1\",\"problem_id\":\"6\",\"timestamp\":600000,\"status\":\"ACCEPTED\"},"
                + "{\"id\":\"3\",\"team_id\":\"t2\",\"problem_id\":\"6\",\"timestamp\":180000,\"status\":\"ACCEPTED\"},"
                + "{\"id\":\"4\",\"team_id\":\"t1\",\"problem_id\":\"0\",\"timestamp\":7200000,\"status\":\"ACCEPTED\"}"
                + "]");

        Map<String, Object> first = manager.importXcpcioBoard(100L, config, teams, runs);
        assertEquals(2, first.get("teamCount"));
        assertEquals(4, first.get("submissionCount"));

        // Re-import must overwrite cleanly without duplicates.
        Map<String, Object> second = manager.importXcpcioBoard(100L, config, teams, runs);
        assertEquals(2, second.get("teamCount"));
        assertEquals(4, second.get("submissionCount"));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM contest_ghost_team WHERE cid=100", Integer.class));
        assertEquals(4, jdbc.queryForObject("SELECT COUNT(*) FROM contest_ghost_submission WHERE cid=100", Integer.class));

        // At elapsed=1000s, t1 solved G at 600s with 1 WA -> penalty = 600 + 1200 = 1800s; problem A (7200s) not yet seen.
        List<ACMContestRankVO> early = manager.acmRankRows(100L, 1000L, false);
        assertEquals(2, early.size());
        ACMContestRankVO official = early.stream().filter(r -> "仨人成行".equals(r.getUsername())).findFirst().orElse(null);
        assertNotNull(official);
        assertEquals("北京大学", official.getSchool());
        assertEquals(1, official.getAc());
        assertEquals(1800L, official.getTotalTime());
        assertTrue(Boolean.TRUE.equals(official.getIsGhost()));
        assertNull(official.getRank());

        ACMContestRankVO star = early.stream().filter(r -> "打星队".equals(r.getUsername())).findFirst().orElse(null);
        assertNotNull(star);
        assertEquals(-1, star.getRank());

        // Full contest (18000s) with removeStar=true excludes unofficial team and includes problem A.
        List<ACMContestRankVO> full = manager.acmRankRows(100L, 18000L, true);
        assertEquals(1, full.size());
        assertEquals(2, full.get(0).getAc());
        assertEquals(1800L + 7200L, full.get(0).getTotalTime());

        List<Map<String, Object>> vpRows = manager.virtualRankRows(100L, 18000L);
        assertEquals(1, vpRows.size());
        assertEquals(2, vpRows.get(0).get("score"));
        assertEquals(9000L, vpRows.get(0).get("seconds"));
        assertEquals(Boolean.TRUE, vpRows.get(0).get("ghost"));
    }
}
