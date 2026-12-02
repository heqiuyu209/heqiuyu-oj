package top.hcode.hoj.manager.msg;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.dao.msg.impl.MsgRemindEntityServiceImpl;
import top.hcode.hoj.dao.msg.impl.UserSysNoticeEntityServiceImpl;
import top.hcode.hoj.mapper.MsgRemindMapper;
import top.hcode.hoj.mapper.UserSysNoticeMapper;
import top.hcode.hoj.shiro.AccountProfile;

import java.sql.Connection;
import java.util.Arrays;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UserMessageCleanupTest {
    private final UserMessageManager manager = new UserMessageManager();
    private JdbcTemplate jdbc;
    private Connection database;

    @BeforeEach
    void setUp() throws Exception {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:messages-" + UUID.randomUUID() + ";MODE=MySQL", "sa", "");
        database = dataSource.getConnection();
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE TABLE msg_remind(id BIGINT PRIMARY KEY, recipient_id VARCHAR(32), `action` VARCHAR(32))");
        jdbc.execute("CREATE TABLE user_sys_notice(id BIGINT PRIMARY KEY, recipient_id VARCHAR(32), `type` VARCHAR(32))");
        jdbc.update("INSERT INTO msg_remind VALUES (1,'alice','Like_Post'), (2,'alice','Like_Discuss'),"
                + " (3,'alice','Discuss'), (4,'alice','Reply'), (5,'bob','Like_Post')");
        jdbc.update("INSERT INTO user_sys_notice VALUES (1,'alice','Sys'), (2,'alice','Mine'), (3,'bob','Sys')");

        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setConfiguration(new MybatisConfiguration());
        factory.setMapperLocations(new ClassPathResource("top/hcode/hoj/mapper/xml/MsgRemindMapper.xml"));
        SqlSessionFactory sessionFactory = factory.getObject();
        sessionFactory.getConfiguration().addMapper(UserSysNoticeMapper.class);
        SqlSessionTemplate session = new SqlSessionTemplate(sessionFactory);
        MsgRemindEntityServiceImpl reminders = new MsgRemindEntityServiceImpl();
        ReflectionTestUtils.setField(reminders, "msgRemindMapper", session.getMapper(MsgRemindMapper.class));
        UserSysNoticeEntityServiceImpl notices = new UserSysNoticeEntityServiceImpl();
        ReflectionTestUtils.setField(notices, "baseMapper", session.getMapper(UserSysNoticeMapper.class));
        ReflectionTestUtils.setField(manager, "msgRemindEntityService", reminders);
        ReflectionTestUtils.setField(manager, "userSysNoticeEntityService", notices);

        Subject subject = mock(Subject.class);
        AccountProfile actor = new AccountProfile();
        actor.setUid("alice");
        when(subject.getPrincipal()).thenReturn(actor);
        ThreadContext.bind(subject);
    }

    @AfterEach
    void tearDown() throws Exception {
        ThreadContext.remove();
        if (database != null) {
            database.close();
        }
    }

    @Test
    void clearingLikesRemovesBothLikeActionsOnlyForThisRecipient() throws Exception {
        manager.cleanMsg("Like", null);

        assertEquals(Arrays.asList(3L, 4L, 5L), jdbc.queryForList("SELECT id FROM msg_remind ORDER BY id", Long.class));
    }

    @Test
    void clearingSystemNoticesPreservesPersonalNoticesAndOtherRecipients() throws Exception {
        manager.cleanMsg("Sys", null);

        assertEquals(Arrays.asList(2L, 3L), jdbc.queryForList("SELECT id FROM user_sys_notice ORDER BY id", Long.class));
    }

    @Test
    void deletingOneMessageAlsoChecksItsCategoryAndRecipient() throws Exception {
        assertThrows(StatusFailException.class, () -> manager.cleanMsg("Like", 3L));
        assertThrows(StatusFailException.class, () -> manager.cleanMsg("Like", 5L));
        assertThrows(StatusFailException.class, () -> manager.cleanMsg("Sys", 2L));

        manager.cleanMsg("Like", 1L);

        assertEquals(Arrays.asList(2L, 3L, 4L, 5L), jdbc.queryForList("SELECT id FROM msg_remind ORDER BY id", Long.class));
        assertEquals(Arrays.asList(1L, 2L, 3L), jdbc.queryForList("SELECT id FROM user_sys_notice ORDER BY id", Long.class));
    }
}
