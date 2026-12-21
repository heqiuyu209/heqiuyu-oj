package top.hcode.hoj.manager.admin.user;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.jedis.JedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.config.RedisConfig;
import top.hcode.hoj.dao.user.UserInfoEntityService;
import top.hcode.hoj.dao.user.UserRecordEntityService;
import top.hcode.hoj.dao.user.UserRoleEntityService;
import top.hcode.hoj.manager.file.UserFileManager;
import top.hcode.hoj.manager.msg.AdminNoticeManager;
import top.hcode.hoj.utils.Constants;
import top.hcode.hoj.utils.RedisUtils;

import java.io.ByteArrayInputStream;
import java.sql.Connection;
import java.util.Collections;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.*;

class GeneratedUserCacheTest {
    private final AdminNoticeManager notices = mock(AdminNoticeManager.class);
    private final RedisUtils redis = new RedisUtils();
    private AdminUserManager manager;
    private JdbcTemplate jdbc;
    private Connection database;
    private Object previous;

    @BeforeEach
    void setup() throws Exception {
        previous = ReflectionTestUtils.getField(RedisUtils.class, "redisTemplate");
        DriverManagerDataSource source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID(), "sa", "");
        database = source.getConnection();
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE generated_users (id INT)");
        AdminUserManager target = new AdminUserManager();
        UserInfoEntityService users = mock(UserInfoEntityService.class);
        UserRoleEntityService roles = mock(UserRoleEntityService.class);
        UserRecordEntityService records = mock(UserRecordEntityService.class);
        when(users.saveBatch(anyCollection())).thenAnswer(call -> jdbc.update("INSERT INTO generated_users VALUES (1)") == 1);
        when(roles.saveBatch(anyCollection())).thenReturn(true);
        when(records.saveBatch(anyCollection())).thenReturn(true);
        ReflectionTestUtils.setField(target, "userInfoEntityService", users);
        ReflectionTestUtils.setField(target, "userRoleEntityService", roles);
        ReflectionTestUtils.setField(target, "userRecordEntityService", records);
        ReflectionTestUtils.setField(target, "adminNoticeManager", notices);
        ReflectionTestUtils.setField(target, "redisUtils", redis);
        ProxyFactory proxy = new ProxyFactory(target);
        proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(source),
                new AnnotationTransactionAttributeSource()));
        manager = (AdminUserManager) proxy.getProxy();
    }

    @AfterEach
    void restore() throws Exception {
        ReflectionTestUtils.setField(RedisUtils.class, "redisTemplate", previous);
        database.close();
    }

    @Test
    void failedExportCacheRollsBackBeforeNotification() {
        RedisTemplate template = mock(RedisTemplate.class);
        RedisConnectionFailureException offline = new RedisConnectionFailureException("offline");
        when(template.opsForHash()).thenThrow(offline);
        when(template.opsForValue()).thenThrow(offline);
        redis.setRedisTemplate(template);

        assertThrows(StatusFailException.class, () -> manager.generateUser(Collections.singletonMap("number_to", 1)));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM generated_users", Integer.class).intValue());
        verifyNoInteractions(notices);
    }

    @Test
    void exportedCredentialsExpireAndExistingLinksStillWork() throws Exception {
        String port = System.getenv("HOJ_REGISTRATION_TEST_REDIS_PORT");
        assumeTrue(port != null);
        JedisConnectionFactory factory = new JedisConnectionFactory(
                new RedisStandaloneConfiguration("127.0.0.1", Integer.parseInt(port)));
        factory.afterPropertiesSet();
        try {
            redis.setRedisTemplate(new RedisConfig().redisTemplate(factory));
            String key = (String) manager.generateUser(Collections.singletonMap("number_to", 1)).get("key");
            String cacheKey = Constants.Account.GENERATED_USERS.getCode() + key;
            long ttl = redis.getExpire(cacheKey);
            assertTrue(ttl > 0 && ttl <= 1800);
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM generated_users", Integer.class).intValue());
            verify(notices).syncNoticeToNewRegisterBatchUser(anyList());
            assertEquals(6, exportedPassword(key).length());

            String legacy = UUID.randomUUID().toString().replace("-", "");
            assertTrue(redis.hmset(legacy, Collections.singletonMap("1", "synthetic"), 60));
            assertEquals("synthetic", exportedPassword(legacy));
        } finally {
            factory.destroy();
        }
    }

    private String exportedPassword(String key) throws Exception {
        UserFileManager files = new UserFileManager();
        ReflectionTestUtils.setField(files, "redisUtils", redis);
        MockHttpServletResponse response = new MockHttpServletResponse();
        files.generateUserExcel(key, response);
        try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(response.getContentAsByteArray()))) {
            assertEquals("1", book.getSheetAt(0).getRow(1).getCell(0).getStringCellValue());
            return book.getSheetAt(0).getRow(1).getCell(1).getStringCellValue();
        }
    }
}
