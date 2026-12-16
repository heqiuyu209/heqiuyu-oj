package top.hcode.hoj.manager.oj;

import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Ranks compare distinct solved problems per group: multi-tag problems are neither added up nor collapsed. */
class UserTitleRankManagerTest {
    JdbcTemplate jdbc;UserTitleRankManager manager;
    @BeforeEach void setup(){
        DriverManagerDataSource source=new DriverManagerDataSource("jdbc:h2:mem:user_title_rank;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa","");
        jdbc=new JdbcTemplate(source);jdbc.execute("DROP ALL OBJECTS");
        jdbc.execute("CREATE TABLE problem(id BIGINT PRIMARY KEY,auth INT,is_group INT,author VARCHAR(32))");
        jdbc.execute("CREATE TABLE user_info(uuid VARCHAR(32) PRIMARY KEY,username VARCHAR(32),school VARCHAR(200),status INT)");
        jdbc.execute("CREATE TABLE tag(id BIGINT PRIMARY KEY,name VARCHAR(64),gid BIGINT)");
        jdbc.execute("CREATE TABLE problem_tag(pid BIGINT,tid BIGINT)");
        jdbc.execute("CREATE TABLE judge(pid BIGINT,uid VARCHAR(32),status INT,cid BIGINT,gid BIGINT,paper_run_id BIGINT)");
        jdbc.execute("CREATE TABLE user_algorithm_title(id BIGINT AUTO_INCREMENT PRIMARY KEY,uid VARCHAR(32) NOT NULL,group_code VARCHAR(64) NOT NULL,rank_no INT,solved INT,title VARCHAR(128) NOT NULL,school VARCHAR(200),UNIQUE(uid,group_code))");
        jdbc.update("INSERT INTO user_info VALUES('carol','carol','四川大学',0),('dave','dave','四川大学',0),('erin','erin',NULL,0)");
        // 1 最短路 and 2 图的遍历 belong to the graph group, 3 动态规划基础 to dp
        jdbc.update("INSERT INTO tag VALUES(1,'最短路',NULL),(2,'图的遍历',NULL),(3,'动态规划基础',NULL)");
        jdbc.update("INSERT INTO problem VALUES(1,1,0,'teacher'),(2,1,0,'teacher'),(3,1,0,'teacher'),(4,1,0,'teacher')");
        jdbc.update("INSERT INTO problem_tag VALUES(1,1),(1,2),(2,3),(3,1),(4,2)");
        manager=new UserTitleRankManager();
        ReflectionTestUtils.setField(manager,"jdbc",jdbc);ReflectionTestUtils.setField(manager,"catalog",new AlgorithmCatalog());
    }
    void accept(long pid,String uid){jdbc.update("INSERT INTO judge(pid,uid,status,cid) VALUES(?,?,0,0)",pid,uid);}
    List<Map<String,Object>> rows(String uid){return jdbc.queryForList("SELECT group_code,rank_no,solved,title FROM user_algorithm_title WHERE uid=? ORDER BY group_code='PRIMARY',group_code",uid);}
    Map<String,Object> row(String group,int rank,int solved,String title){
        Map<String,Object> row=new HashMap<>();row.put("group_code",group);row.put("rank_no",rank);row.put("solved",solved);row.put("title",title);return row;
    }
    int titled(String uid){return jdbc.queryForObject("SELECT COUNT(*) FROM user_algorithm_title WHERE uid=?",Integer.class,uid);}
    @Test void multiTagProblemCountsOnceAndSeparateProblemsUnderDifferentTagsAddUp(){
        accept(1,"dave");accept(1,"dave");accept(3,"carol");accept(4,"carol");
        manager.rebuild();
        // carol solved p3 (最短路) and p4 (图的遍历): two graph problems, not one per tag maximum
        assertEquals(Arrays.asList(row("graph",1,2,"四川第一图论手"),row("PRIMARY",0,0,"四川第一图论手")),rows("carol"));
        // dave solved p1, which carries two graph tags and was accepted twice: one problem, not four
        assertEquals(Arrays.asList(row("graph",2,1,"四川图论大师"),row("PRIMARY",0,0,"四川图论大师")),rows("dave"));
        assertEquals(0,titled("erin"));
    }
    @Test void rebuildReplacesEarlierTitlesAndSkipsUsersWithoutAc(){
        accept(2,"erin");accept(3,"carol");manager.rebuild();
        assertEquals(2,titled("erin"));assertEquals(1,rows("carol").get(0).get("solved"));
        // dp 冠军的专名来自 CHAMPION_NOUN 按 groupCode 查找，而不是中文组名兜底
        assertEquals(Arrays.asList(row("dp",1,1,"本站第一DP手"),row("PRIMARY",0,0,"本站第一DP手")),rows("erin"));
        jdbc.update("DELETE FROM judge WHERE uid='erin'");accept(4,"carol");manager.rebuild();
        assertEquals(0,titled("erin"));
        assertEquals(Arrays.asList(row("graph",1,2,"四川第一图论手"),row("PRIMARY",0,0,"四川第一图论手")),rows("carol"));
    }
}
