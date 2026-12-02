package top.hcode.hoj.shiro;

import org.apache.shiro.authc.IncorrectCredentialsException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.dao.user.UserInfoEntityService;
import top.hcode.hoj.pojo.entity.user.UserInfo;
import top.hcode.hoj.utils.JwtUtils;
import top.hcode.hoj.utils.RedisUtils;

import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import java.util.Base64;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CredentialVersionTest {
    private final JwtUtils jwt = new JwtUtils();
    private final RedisUtils redis = new RedisUtils();
    private Object previousRedis;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        previousRedis = ReflectionTestUtils.getField(RedisUtils.class, "redisTemplate");
        RedisTemplate<String, Object> template = mock(RedisTemplate.class);
        ValueOperations<String, Object> values = mock(ValueOperations.class);
        when(template.opsForValue()).thenReturn(values);
        when(template.hasKey(ShiroConstant.SHIRO_TOKEN_KEY + "alice")).thenReturn(true);
        when(values.setIfAbsent(eq(ShiroConstant.SHIRO_TOKEN_LOCK + "alice"), anyString(),
                eq(20L), eq(TimeUnit.SECONDS))).thenReturn(true);
        redis.setRedisTemplate(template);
        jwt.setSecret(Base64.getEncoder().encodeToString(new byte[64]));
        jwt.setExpire(300);
        jwt.setCheckRefreshExpire(60);
        jwt.setRedisUtils(redis);
    }

    @AfterEach
    void tearDown() {
        ReflectionTestUtils.setField(RedisUtils.class, "redisTemplate", previousRedis);
    }

    @Test
    void newLoginCannotRevalidateAnEarlierCredentialVersion() {
        AccountRealm realm = new AccountRealm();
        UserInfo user = new UserInfo().setUuid("alice").setStatus(0).setCredentialVersion(7L);
        UserInfoEntityService accounts = mock(UserInfoEntityService.class);
        when(accounts.getOne(any(), eq(false))).thenReturn(user);
        ReflectionTestUtils.setField(realm, "jwtUtils", jwt);
        ReflectionTestUtils.setField(realm, "userInfoEntityService", accounts);

        JwtToken original = new JwtToken(jwt.generateToken("alice", 7L));
        assertNotNull(realm.getAuthenticationInfo(original));

        user.setCredentialVersion(8L);
        JwtToken current = new JwtToken(jwt.generateToken("alice", 8L));
        assertNotNull(realm.getAuthenticationInfo(current));
        assertThrows(IncorrectCredentialsException.class, () -> realm.getAuthenticationInfo(original));
    }

    @Test
    void refreshRequiresSuccessfulAuthenticationAndKeepsItsCredentialVersion() throws Exception {
        TestFilter filter = new TestFilter();
        KnowledgeVideoSession media = mock(KnowledgeVideoSession.class);
        ReflectionTestUtils.setField(filter, "jwtUtils", jwt);
        ReflectionTestUtils.setField(filter, "redisUtils", redis);
        ReflectionTestUtils.setField(filter, "videoSessions", media);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Url-Type", "front");
        String credential = jwt.generateToken("alice", 7L);
        when(media.credential(request)).thenReturn(credential);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(filter.onAccessDenied(request, response));
        assertNull(response.getHeader("Authorization"));

        filter.accepted = true;
        assertTrue(filter.onAccessDenied(request, response));
        String refreshed = response.getHeader("Authorization");
        assertNotNull(refreshed);
        assertEquals(Long.valueOf(7), JwtUtils.credentialVersion(jwt.getClaimByToken(refreshed)));
    }

    private static class TestFilter extends JwtFilter {
        private boolean accepted;

        @Override
        protected boolean executeLogin(ServletRequest request, ServletResponse response) {
            return accepted;
        }
    }
}
