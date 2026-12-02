package top.hcode.hoj.manager.oj;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.common.exception.StatusForbiddenException;
import top.hcode.hoj.dao.contest.ContestEntityService;
import top.hcode.hoj.dao.contest.ContestRegisterEntityService;
import top.hcode.hoj.dao.judge.impl.JudgeEntityServiceImpl;
import top.hcode.hoj.mapper.JudgeMapper;
import top.hcode.hoj.pojo.dto.SubmitIdListDTO;
import top.hcode.hoj.pojo.entity.contest.Contest;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.utils.Constants;
import top.hcode.hoj.validator.ContestValidator;
import top.hcode.hoj.validator.GroupValidator;

import java.sql.Connection;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JudgePollingAccessTest {
    private final JudgeManager manager = new JudgeManager();
    private final Subject subject = mock(Subject.class);
    private final GroupValidator groups = mock(GroupValidator.class);
    private final Contest contest = new Contest().setId(6L).setUid("coach").setIsGroup(false)
            .setVisible(true).setAuth(Constants.Contest.AUTH_PUBLIC.getCode())
            .setStatus(Constants.Contest.STATUS_RUNNING.getCode())
            .setType(Constants.Contest.TYPE_ACM.getCode()).setSealRank(true);
    private Connection database;

    @BeforeEach
    void setUp() throws Exception {
        DriverManagerDataSource source = new DriverManagerDataSource(
                "jdbc:h2:mem:poll-" + UUID.randomUUID() + ";MODE=MySQL", "sa", "");
        database = source.getConnection();
        JdbcTemplate jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE judge(submit_id BIGINT PRIMARY KEY, uid VARCHAR(32), cid BIGINT, cpid BIGINT,"
                + " gid BIGINT, paper_run_id BIGINT, submit_time TIMESTAMP, status INT, score INT,"
                + " time INT, memory INT, judger VARCHAR(32), is_manual BOOLEAN, ip VARCHAR(45))");
        jdbc.execute("CREATE TABLE virtual_run_submission(submit_id BIGINT)");
        long now = System.currentTimeMillis();
        contest.setStartTime(new Date(now - 7_200_000L)).setSealRankTime(new Date(now - 3_600_000L))
                .setEndTime(new Date(now + 3_600_000L));
        insert(jdbc, 1, "alice", 0, 0, null, null, now);
        insert(jdbc, 2, "alice", 0, 0, 42L, null, now);
        insert(jdbc, 3, "bob", 6, 1, null, null, now);
        insert(jdbc, 4, "alice", 6, 1, null, null, now);
        insert(jdbc, 5, "bob", 6, 1, null, null, now - 5_400_000L);
        insert(jdbc, 6, "alice", 0, 0, null, 11L, now);

        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        MybatisConfiguration config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        factory.setConfiguration(config);
        SqlSessionFactory sql = factory.getObject();
        sql.getConfiguration().addMapper(JudgeMapper.class);
        JudgeEntityServiceImpl judges = new JudgeEntityServiceImpl();
        ReflectionTestUtils.setField(judges, "baseMapper", new SqlSessionTemplate(sql).getMapper(JudgeMapper.class));
        ContestEntityService contests = mock(ContestEntityService.class);
        when(contests.getById(6L)).thenReturn(contest);
        ContestValidator access = new ContestValidator();
        ReflectionTestUtils.setField(access, "contestRegisterEntityService", mock(ContestRegisterEntityService.class));
        ReflectionTestUtils.setField(access, "groupValidator", groups);
        ReflectionTestUtils.setField(manager, "judgeEntityService", judges);
        ReflectionTestUtils.setField(manager, "contestEntityService", contests);
        ReflectionTestUtils.setField(manager, "contestValidator", access);
        ReflectionTestUtils.setField(manager, "groupValidator", groups);
        ThreadContext.bind(subject);
    }

    @AfterEach
    void tearDown() throws Exception {
        ThreadContext.remove();
        if (database != null) database.close();
    }

    @Test
    void publicPollingReturnsOnlyPublicPracticeFields() {
        Map<Long, Object> result = manager.checkCommonJudgeResult(request());

        assertEquals(Collections.singleton(1L), result.keySet());
        assertEquals(new HashSet<>(Arrays.asList("status", "score", "time", "memory", "judger", "isManual")),
                ((Map<?, ?>) result.get(1L)).keySet());
    }

    @Test
    void teamPollingUsesTheRequestedMembership() {
        signIn();
        SubmitIdListDTO request = request();
        request.setGid(42L);
        assertTrue(manager.checkCommonJudgeResult(request).isEmpty());

        when(groups.isGroupMember("alice", 42L)).thenReturn(true);
        assertEquals(Collections.singleton(2L), manager.checkCommonJudgeResult(request).keySet());
    }

    @Test
    void contestPollingPreservesAcmOwnStatusAndOiFreeze() throws Exception {
        signIn();
        SubmitIdListDTO request = request();
        request.setCid(6L);
        Map<Long, Object> acm = manager.checkContestJudgeResult(request);
        assertEquals(new HashSet<>(Arrays.asList(4L, 5L)), acm.keySet());
        assertEquals(18, ((Map<?, ?>) acm.get(4L)).get("time"));
        assertNull(((Map<?, ?>) acm.get(5L)).get("time"));

        contest.setType(Constants.Contest.TYPE_OI.getCode());
        assertEquals(Collections.singleton(5L), manager.checkContestJudgeResult(request).keySet());
    }

    @Test
    void contestPollingChecksPrivateContestAccess() {
        signIn();
        contest.setAuth(Constants.Contest.AUTH_PRIVATE.getCode());
        SubmitIdListDTO request = request();
        request.setCid(6L);
        assertThrows(StatusForbiddenException.class, () -> manager.checkContestJudgeResult(request));
    }

    private SubmitIdListDTO request() {
        SubmitIdListDTO request = new SubmitIdListDTO();
        request.setSubmitIds(Arrays.asList(1L, 2L, 3L, 4L, 5L, 6L));
        return request;
    }

    private void signIn() {
        AccountProfile profile = new AccountProfile();
        profile.setUid("alice");
        profile.setUsername("alice");
        when(subject.getPrincipal()).thenReturn(profile);
    }

    private void insert(JdbcTemplate jdbc, long id, String uid, long cid, long cpid, Long gid, Long paperRun, long time) {
        jdbc.update("INSERT INTO judge VALUES (?,?,?,?,?,?,?,0,80,18,32,'local',false,'192.0.2.1')",
                id, uid, cid, cpid, gid, paperRun, new java.sql.Timestamp(time));
    }
}
