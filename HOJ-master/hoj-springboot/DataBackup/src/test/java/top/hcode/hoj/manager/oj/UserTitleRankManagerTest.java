package top.hcode.hoj.manager.oj;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class UserTitleRankManagerTest {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    JdbcTemplate jdbc;
    HonorConfigManager config;
    UserTitleRankManager manager;

    @BeforeEach
    void setup() {
        DriverManagerDataSource source = new DriverManagerDataSource(
                "jdbc:h2:mem:user_title_rank;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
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

        jdbc.update("INSERT INTO user_info VALUES('carol','carol','Carol','','成都理工大学工程技术学院',2024,0),('dave','dave','Dave','','乐山师范学院',2024,0),('erin','erin','Erin','',NULL,2024,0)");
        jdbc.update("INSERT INTO tag VALUES(1,'最短路',NULL),(2,'图的遍历',NULL),(3,'动态规划基础',NULL)");
        jdbc.update("INSERT INTO problem VALUES(1,1,0,'teacher'),(2,1,0,'teacher'),(3,1,0,'teacher'),(4,1,0,'teacher')");
        jdbc.update("INSERT INTO problem_tag VALUES(1,1),(1,2),(2,3),(3,1),(4,2)");

        config = new HonorConfigManager();
        ReflectionTestUtils.setField(config, "jdbc", jdbc);
        manager = new UserTitleRankManager();
        ReflectionTestUtils.setField(manager, "jdbc", jdbc);
        ReflectionTestUtils.setField(manager, "catalog", new AlgorithmCatalog());
        ReflectionTestUtils.setField(manager, "honorConfig", config);
    }

    void accept(long pid, String uid) {
        Timestamp ts = Timestamp.valueOf(LocalDateTime.now(SHANGHAI).minusDays(10));
        jdbc.update("INSERT INTO judge(pid,uid,status,cid,submit_time) VALUES(?,?,0,0,?)", pid, uid, ts);
    }

    List<Map<String, Object>> groupRows(String uid) {
        return jdbc.queryForList(
                "SELECT group_code,rank_no,solved,title,badge_type FROM user_algorithm_title " +
                        "WHERE uid=? AND group_code NOT IN ('PRIMARY','TIER','CHAMPION','WEEKLY:GRINDER','WEEKLY:RISER','WEEKLY:STREAK') " +
                        "ORDER BY group_code", uid);
    }

    Map<String, Object> primaryRow(String uid) {
        return jdbc.queryForMap(
                "SELECT title,badge_type,school FROM user_algorithm_title WHERE uid=? AND group_code='PRIMARY'", uid);
    }

    int titled(String uid) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM user_algorithm_title WHERE uid=?", Integer.class, uid);
    }

    @Test
    void multiTagProblemCountsOnceAndUsesConfiguredSchoolAliasesAndTierNames() {
        accept(1, "dave");
        accept(1, "dave");
        accept(3, "carol");
        accept(4, "carol");
        manager.rebuild();

        List<Map<String, Object>> carolGroups = groupRows("carol");
        assertEquals(1, carolGroups.size());
        assertEquals("graph", carolGroups.get(0).get("group_code"));
        assertEquals(1, carolGroups.get(0).get("rank_no"));
        assertEquals(2, carolGroups.get(0).get("solved"));
        assertEquals("理工第一图论手", carolGroups.get(0).get("title"));
        assertEquals("理工第一图论手", primaryRow("carol").get("title"));
        assertEquals("CHAMPION", primaryRow("carol").get("badge_type"));

        List<Map<String, Object>> daveGroups = groupRows("dave");
        assertEquals(1, daveGroups.size());
        assertEquals(2, daveGroups.get(0).get("rank_no"));
        assertEquals(1, daveGroups.get(0).get("solved"));
        assertEquals("青铜", daveGroups.get(0).get("title"));
        assertEquals("TIER", daveGroups.get(0).get("badge_type"));
        assertEquals("师院", primaryRow("dave").get("school"));
        assertEquals(0, titled("erin"));
    }

    @Test
    void rebuildReplacesEarlierTitlesAndSkipsUsersWithoutAc() {
        accept(2, "erin");
        accept(3, "carol");
        manager.rebuild();

        assertEquals("本站第一DP手", primaryRow("erin").get("title"));
        assertEquals(1, groupRows("carol").get(0).get("solved"));

        jdbc.update("DELETE FROM judge WHERE uid='erin'");
        accept(4, "carol");
        manager.rebuild();

        assertEquals(0, titled("erin"));
        assertNull(manager.displayTitleOf("erin"));
        assertEquals("理工第一图论手", primaryRow("carol").get("title"));
        assertEquals(2, groupRows("carol").get(0).get("solved"));
    }
}
