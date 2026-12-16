package top.hcode.hoj.manager.oj;

import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import java.util.stream.Collectors;
import static org.junit.jupiter.api.Assertions.*;

/** A problem carrying several tags of one group is one solved problem, not one per tag. */
class LearningRankManagerTest {
    JdbcTemplate jdbc;LearningRankManager manager;
    @BeforeEach void setup(){
        DriverManagerDataSource source=new DriverManagerDataSource("jdbc:h2:mem:learning_rank;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa","");
        jdbc=new JdbcTemplate(source);jdbc.execute("DROP ALL OBJECTS");
        jdbc.execute("CREATE TABLE problem(id BIGINT PRIMARY KEY,auth INT,is_group INT,author VARCHAR(32))");
        jdbc.execute("CREATE TABLE user_info(uuid VARCHAR(32) PRIMARY KEY,username VARCHAR(32),nickname VARCHAR(32),avatar VARCHAR(32))");
        jdbc.execute("CREATE TABLE tag(id BIGINT PRIMARY KEY,name VARCHAR(64),gid BIGINT)");
        jdbc.execute("CREATE TABLE problem_tag(pid BIGINT,tid BIGINT)");
        jdbc.execute("CREATE TABLE judge(pid BIGINT,uid VARCHAR(32),status INT,cid BIGINT,gid BIGINT,paper_run_id BIGINT)");
        jdbc.update("INSERT INTO user_info VALUES('alice','alice','Alice','a.png'),('bob','bob','Bob',NULL)");
        // 1 最短路 and 2 图的遍历 belong to the graph group, 3 动态规划基础 to dp; 4 is a custom tag and 5 a group tag
        jdbc.update("INSERT INTO tag VALUES(1,'最短路',NULL),(2,'图的遍历',NULL),(3,'动态规划基础',NULL),(4,'自定义标签',NULL),(5,'题组标签',7)");
        jdbc.update("INSERT INTO problem VALUES(1,1,0,'teacher'),(2,1,0,'teacher'),(3,1,0,'teacher'),(4,2,0,'teacher'),(5,1,1,'teacher'),(6,1,0,'alice')");
        jdbc.update("INSERT INTO problem_tag VALUES(1,1),(1,2),(2,3),(3,1),(3,4),(3,5),(4,3),(5,3),(6,3)");
        manager=new LearningRankManager();
        ReflectionTestUtils.setField(manager,"jdbc",jdbc);ReflectionTestUtils.setField(manager,"catalog",new AlgorithmCatalog());
    }
    void submit(long pid,String uid,int status,long cid,Long gid,Long paperRunId){jdbc.update("INSERT INTO judge(pid,uid,status,cid,gid,paper_run_id) VALUES(?,?,?,?,?,?)",pid,uid,status,cid,gid,paperRunId);}
    void accept(long pid,String uid){submit(pid,uid,0,0,null,null);}
    @SuppressWarnings("unchecked") List<Map<String,Object>> top(List<Map<String,Object>> boards,String group){
        for(Map<String,Object> board:boards)if(group.equals(board.get("groupCode")))return (List<Map<String,Object>>)board.get("top");
        throw new AssertionError("no board for "+group);
    }
    Object solved(List<Map<String,Object>> boards,String group,String uid){
        for(Map<String,Object> item:top(boards,group))if(uid.equals(item.get("uid")))return item.get("solved");
        return null;
    }
    @Test void problemWithSeveralTagsOfOneGroupCountsOncePerUser(){
        accept(1,"alice");accept(1,"alice");accept(2,"alice");accept(3,"alice");accept(1,"bob");
        List<Map<String,Object>> boards=manager.groupLeaderboards();
        assertEquals(Arrays.asList("dp","graph"),boards.stream().map(board->board.get("groupCode")).collect(Collectors.toList()));
        assertEquals(1L,solved(boards,"dp","alice"));assertNull(solved(boards,"dp","bob"));
        // p1 carries two graph tags and was accepted twice, p3 carries a graph, a custom and a group tag: 2 problems, not 4
        assertEquals(2L,solved(boards,"graph","alice"));
        assertEquals(1L,solved(boards,"graph","bob"));
        List<Map<String,Object>> graph=top(boards,"graph");
        assertEquals("理工第一图论手",graph.get(0).get("title"));assertEquals("图论大师",graph.get(1).get("title"));
    }
    @Test void contestGroupPaperHiddenOwnAndFailedSubmissionsCountForNothing(){
        submit(1,"alice",0,5,null,null);submit(1,"alice",0,0,5L,null);submit(1,"alice",0,0,null,5L);
        accept(4,"alice");accept(5,"alice");accept(6,"alice");submit(2,"alice",1,0,null,null);
        assertTrue(manager.groupLeaderboards().isEmpty());
    }
}
