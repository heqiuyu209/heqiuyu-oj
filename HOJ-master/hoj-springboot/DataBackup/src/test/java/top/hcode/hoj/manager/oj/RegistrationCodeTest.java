package top.hcode.hoj.manager.oj;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.jedis.JedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import top.hcode.hoj.common.exception.StatusAccessDeniedException;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.config.NacosSwitchConfig;
import top.hcode.hoj.config.RedisConfig;
import top.hcode.hoj.config.WebConfig;
import top.hcode.hoj.dao.user.UserInfoEntityService;
import top.hcode.hoj.dao.user.UserRecordEntityService;
import top.hcode.hoj.dao.user.UserRoleEntityService;
import top.hcode.hoj.manager.email.EmailManager;
import top.hcode.hoj.manager.msg.NoticeManager;
import top.hcode.hoj.pojo.bo.EmailRuleBO;
import top.hcode.hoj.pojo.dto.RegisterDTO;
import top.hcode.hoj.pojo.entity.user.UserRecord;
import top.hcode.hoj.pojo.entity.user.UserRole;
import top.hcode.hoj.pojo.vo.RegisterCodeVO;
import top.hcode.hoj.utils.Constants;
import top.hcode.hoj.utils.RedisUtils;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RegistrationCodeTest {
    private final String email = UUID.randomUUID() + "@example.test";
    private final String key = Constants.Email.REGISTER_KEY_PREFIX.getValue() + email;
    private final PassportManager manager = new PassportManager();
    private final RedisUtils redis = new RedisUtils();
    private final EmailManager mail = mock(EmailManager.class);
    private final NoticeManager notices = mock(NoticeManager.class);
    private final UserRecordEntityService records = mock(UserRecordEntityService.class);
    private Object previousRedis;
    private JedisConnectionFactory connections;
    private RedisTemplate<String, Object> template;
    private TransactionTemplate transactions;

    @BeforeEach
    void setUp() {
        previousRedis = ReflectionTestUtils.getField(RedisUtils.class, "redisTemplate");
        template = testRedis();
        redis.setRedisTemplate(template);
        NacosSwitchConfig config = mock(NacosSwitchConfig.class);
        WebConfig web = new WebConfig();
        web.setRegister(true);
        when(config.getWebConfig()).thenReturn(web);
        when(mail.isOk()).thenReturn(true);
        EmailRuleBO rules = new EmailRuleBO();
        rules.setBlackList(Collections.emptyList());
        UserInfoEntityService users = mock(UserInfoEntityService.class);
        when(users.addUser(any(RegisterDTO.class))).thenReturn(true);
        UserRoleEntityService roles = mock(UserRoleEntityService.class);
        when(roles.save(any(UserRole.class))).thenReturn(true);
        when(records.save(any(UserRecord.class))).thenReturn(true);
        ReflectionTestUtils.setField(manager, "redisUtils", redis);
        ReflectionTestUtils.setField(manager, "nacosSwitchConfig", config);
        ReflectionTestUtils.setField(manager, "emailRuleBO", rules);
        ReflectionTestUtils.setField(manager, "emailManager", mail);
        ReflectionTestUtils.setField(manager, "noticeManager", notices);
        ReflectionTestUtils.setField(manager, "userInfoEntityService", users);
        ReflectionTestUtils.setField(manager, "userRoleEntityService", roles);
        ReflectionTestUtils.setField(manager, "userRecordEntityService", records);
        DriverManagerDataSource source = new DriverManagerDataSource("jdbc:h2:mem:register-code", "sa", "");
        transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
    }

    @AfterEach
    void tearDown() {
        ReflectionTestUtils.setField(RedisUtils.class, "redisTemplate", previousRedis);
        if (connections != null) {
            connections.destroy();
        }
    }

    @Test
    void issuanceUsesTheSameFiveMinuteDeadlineForRedisAndTheClient() throws Exception {
        RegisterCodeVO result = manager.getRegisterCode(" " + email + " ");

        String stored = (String) redis.get(key);
        long ttl = template.getExpire(key, TimeUnit.SECONDS);
        assertEquals(300, result.getExpire().intValue());
        assertTrue(ttl >= 295 && ttl <= 300);
        assertTrue(stored.matches("[0-9]{6}:[0-9a-f]{32}"));
        verify(mail).sendRegisterCode(email, stored.substring(0, 6));
    }

    @Test
    void deletesThePrefixedLegacyCodeOnlyAfterCommit() {
        redis.set(key, "123456", 300);
        redis.set(email, "other-entry", 300);

        transactions.executeWithoutResult(status -> {
            register();
            assertEquals("123456", redis.get(key));
            verifyNoInteractions(notices);
        });

        assertNull(redis.get(key));
        assertEquals("other-entry", redis.get(email));
        verify(notices).syncNoticeToNewRegisterUser(anyString());
    }

    @Test
    void keepsTheCodeAndSkipsNoticeOnRollback() {
        redis.set(key, "123456:original", 300);
        when(records.save(any(UserRecord.class))).thenReturn(false);

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> transactions.executeWithoutResult(status -> register()));

        assertTrue(failure.getCause() instanceof StatusFailException);
        assertEquals("123456:original", redis.get(key));
        verifyNoInteractions(notices);
    }

    @Test
    void keepsAReplacementIssuanceEvenWhenItsDigitsMatch() {
        redis.set(key, "123456:original", 300);

        transactions.executeWithoutResult(status -> {
            register();
            redis.set(key, "123456:replacement", 300);
        });

        assertEquals("123456:replacement", redis.get(key));
        verify(notices).syncNoticeToNewRegisterUser(anyString());
    }

    private void register() {
        RegisterDTO payload = new RegisterDTO();
        payload.setEmail(" " + email + " ");
        payload.setCode("123456");
        payload.setUsername("student");
        payload.setPassword("test-password");
        try {
            manager.register(payload);
        } catch (StatusAccessDeniedException | StatusFailException e) {
            throw new IllegalStateException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private RedisTemplate<String, Object> testRedis() {
        String port = System.getenv("HOJ_REGISTRATION_TEST_REDIS_PORT");
        if (port != null) {
            connections = new JedisConnectionFactory(new RedisStandaloneConfiguration("127.0.0.1", Integer.parseInt(port)));
            connections.afterPropertiesSet();
            return new RedisConfig().redisTemplate(connections);
        }
        Map<String, Object> entries = new HashMap<>();
        Map<String, Long> expiry = new HashMap<>();
        RedisTemplate<String, Object> redisTemplate = mock(RedisTemplate.class);
        ValueOperations<String, Object> values = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(values);
        when(redisTemplate.getExpire(anyString(), eq(TimeUnit.SECONDS))).thenAnswer(call -> expiry.get(call.getArgument(0)));
        when(values.get(anyString())).thenAnswer(call -> entries.get(call.getArgument(0)));
        doAnswer(call -> {
            entries.put(call.getArgument(0), call.getArgument(1));
            expiry.put(call.getArgument(0), call.getArgument(2));
            return null;
        }).when(values).set(anyString(), any(), anyLong(), eq(TimeUnit.SECONDS));
        when(redisTemplate.execute(Mockito.<RedisScript<Long>>any(), eq(Collections.singletonList(key)), anyString()))
                .thenAnswer(call -> entries.remove(key, call.getArgument(2)) ? 1L : 0L);
        return redisTemplate;
    }
}
