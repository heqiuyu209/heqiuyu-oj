package top.hcode.hoj.manager.oj;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.utils.UserGradeUtils;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UserGradeAndFollowTest {
    private JdbcTemplate jdbc;
    private UserFollowManager followManager;

    @BeforeEach
    void setup() {
        DriverManagerDataSource source = new DriverManagerDataSource(
                "jdbc:h2:mem:user_follow_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("DROP ALL OBJECTS");
        jdbc.execute("CREATE TABLE user_info(uuid VARCHAR(32) PRIMARY KEY, username VARCHAR(32), nickname VARCHAR(32), avatar VARCHAR(64), school VARCHAR(64), grade INT, status INT)");
        jdbc.execute("CREATE TABLE user_follow(follower_uid VARCHAR(32), followee_uid VARCHAR(32), gmt_create TIMESTAMP, PRIMARY KEY(follower_uid, followee_uid))");
        jdbc.execute("CREATE TABLE problem(id BIGINT PRIMARY KEY, problem_id VARCHAR(32), title VARCHAR(64), auth INT, is_group INT)");
        jdbc.execute("CREATE TABLE judge(submit_id BIGINT PRIMARY KEY, pid BIGINT, uid VARCHAR(32), status INT, cid BIGINT, gid BIGINT, paper_run_id BIGINT, language VARCHAR(32), submit_time TIMESTAMP)");
        jdbc.update("INSERT INTO user_info VALUES('alice','alice','Alice',NULL,'CDUTETC',2024,0),('bob','bob','Bob',NULL,'CDUTETC',2025,0)");
        jdbc.update("INSERT INTO problem VALUES(1,'P1001','Public A+B',1,0),(2,'P1002','Hidden Task',2,0),(3,'P1003','Group Task',1,1)");
        followManager = new UserFollowManager();
        ReflectionTestUtils.setField(followManager, "jdbc", jdbc);
    }

    @Test
    void parsesAndValidatesTenDigitStudentNumber() throws Exception {
        assertEquals(Integer.valueOf(2024), UserGradeUtils.parseGradeFromNumber("1240010001"));
        assertEquals(Integer.valueOf(2025), UserGradeUtils.parseGradeFromNumber("2250030215"));
        assertEquals(Integer.valueOf(2026), UserGradeUtils.parseGradeFromNumber("12600050518"));
        assertEquals(Integer.valueOf(2025), UserGradeUtils.parseGradeFromNumber("12500050316"));
        assertEquals(Integer.valueOf(2023), UserGradeUtils.parseGradeFromNumber("12300070201"));
        assertNull(UserGradeUtils.parseGradeFromNumber("3240010001"));
        assertEquals(Integer.valueOf(2024), UserGradeUtils.resolveAndValidateGrade(null, "1240010001"));
        assertEquals(Integer.valueOf(2026), UserGradeUtils.resolveAndValidateGrade(null, "12600050518"));
        assertEquals(Integer.valueOf(2024), UserGradeUtils.resolveAndValidateGrade(2024, "1240010001"));
        assertEquals(Integer.valueOf(2025), UserGradeUtils.parseGradeText("25级"));
        assertThrows(StatusFailException.class, () -> UserGradeUtils.resolveAndValidateGrade(2025, "1240010001"));
    }

    @Test
    void followRejectsSelfAndTracksCounts() throws Exception {
        assertThrows(StatusFailException.class, () -> followManager.follow("alice", "alice"));
        Map<String, Object> st = followManager.follow("alice", "bob");
        assertEquals(true, st.get("following"));
        assertEquals(1, st.get("followerCount"));
        Map<String, Object> afterUnfollow = followManager.unfollow("alice", "bob");
        assertFalse((Boolean) afterUnfollow.get("following"));
        assertEquals(0, afterUnfollow.get("followerCount"));
    }

    @Test
    void feedOnlyReturnsPublicStandaloneAcSubmissions() throws Exception {
        followManager.follow("alice", "bob");
        jdbc.update("INSERT INTO judge VALUES(101,1,'bob',0,0,NULL,NULL,'C++',CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO judge VALUES(102,1,'bob',-1,0,NULL,NULL,'C++',CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO judge VALUES(103,1,'bob',0,99,NULL,NULL,'C++',CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO judge VALUES(104,2,'bob',0,0,NULL,NULL,'C++',CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO judge VALUES(105,3,'bob',0,0,NULL,NULL,'C++',CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO judge VALUES(106,1,'bob',0,0,7,NULL,'C++',CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO judge VALUES(107,1,'bob',0,0,NULL,88,'C++',CURRENT_TIMESTAMP)");

        List<Map<String, Object>> feed = followManager.followingFeed("alice", 20);
        assertEquals(1, feed.size());
        assertEquals(101L, ((Number) feed.get(0).get("submitId")).longValue());
        assertTrue(feed.get(0).containsKey("displayPid"));
    }
}
