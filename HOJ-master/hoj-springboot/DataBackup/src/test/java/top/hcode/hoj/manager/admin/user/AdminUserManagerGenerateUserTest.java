package top.hcode.hoj.manager.admin.user;

import cn.hutool.crypto.SecureUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.dao.user.UserInfoEntityService;
import top.hcode.hoj.dao.user.UserRecordEntityService;
import top.hcode.hoj.dao.user.UserRoleEntityService;
import top.hcode.hoj.manager.msg.AdminNoticeManager;
import top.hcode.hoj.pojo.entity.user.UserInfo;
import top.hcode.hoj.pojo.entity.user.UserRole;
import top.hcode.hoj.utils.RedisUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class AdminUserManagerGenerateUserTest {

    @Mock
    private UserInfoEntityService userInfoEntityService;

    @Mock
    private UserRoleEntityService userRoleEntityService;

    @Mock
    private UserRecordEntityService userRecordEntityService;

    @Mock
    private AdminNoticeManager adminNoticeManager;

    @InjectMocks
    private AdminUserManager adminUserManager;

    @BeforeEach
    @SuppressWarnings("unchecked")
    public void setupRedis() {
        RedisUtils redisUtils = new RedisUtils();
        RedisTemplate<String, Object> template = mock(RedisTemplate.class);
        ValueOperations<String, Object> ops = mock(ValueOperations.class);
        org.mockito.Mockito.lenient().when(template.opsForValue()).thenReturn(ops);
        redisUtils.setRedisTemplate(template);
        ReflectionTestUtils.setField(adminUserManager, "redisUtils", redisUtils);
    }

    @Test
    @SuppressWarnings("unchecked")
    public void generatesZeroPaddedSchoolBoundFixedPasswordTeacherAccounts() throws Exception {
        when(userInfoEntityService.saveBatch(any())).thenReturn(true);
        when(userRoleEntityService.saveBatch(any())).thenReturn(true);
        when(userRecordEntityService.saveBatch(any())).thenReturn(true);

        Map<String, Object> params = new HashMap<>();
        params.put("prefix", "tch");
        params.put("suffix", "");
        params.put("number_from", 1);
        params.put("number_to", 2);
        params.put("pad_width", 3);
        params.put("school", "CDUTETC");
        params.put("role_id", 1008);
        params.put("password_mode", "fixed");
        params.put("fixed_password", "InitPass123");

        Map<Object, Object> result = adminUserManager.generateUser(params);
        assertTrue(result.get("key") instanceof String);

        ArgumentCaptor<List<UserInfo>> userCaptor = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<List<UserRole>> roleCaptor = ArgumentCaptor.forClass(List.class);
        verify(userInfoEntityService).saveBatch(userCaptor.capture());
        verify(userRoleEntityService).saveBatch(roleCaptor.capture());

        List<UserInfo> savedUsers = userCaptor.getValue();
        assertEquals(2, savedUsers.size());
        assertEquals("tch001", savedUsers.get(0).getUsername());
        assertEquals("tch002", savedUsers.get(1).getUsername());
        assertEquals("CDUTETC", savedUsers.get(0).getSchool());
        assertEquals(SecureUtil.md5("InitPass123"), savedUsers.get(0).getPassword());
        assertEquals(Long.valueOf(1008L), roleCaptor.getValue().get(0).getRoleId());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void generatesPrefixSuffix6PasswordMode() throws Exception {
        when(userInfoEntityService.saveBatch(any())).thenReturn(true);
        when(userRoleEntityService.saveBatch(any())).thenReturn(true);
        when(userRecordEntityService.saveBatch(any())).thenReturn(true);

        Map<String, Object> params = new HashMap<>();
        params.put("prefix", "2024");
        params.put("number_from", 1001);
        params.put("number_to", 1001);
        params.put("password_mode", "prefix_suffix6");
        params.put("password_prefix", "Oj@");

        adminUserManager.generateUser(params);

        ArgumentCaptor<List<UserInfo>> userCaptor = ArgumentCaptor.forClass(List.class);
        verify(userInfoEntityService).saveBatch(userCaptor.capture());
        assertEquals("20241001", userCaptor.getValue().get(0).getUsername());
        assertEquals(SecureUtil.md5("Oj@241001"), userCaptor.getValue().get(0).getPassword());
    }

    @Test
    public void rejectsDisallowedRoleAndInvalidPasswordMode() {
        Map<String, Object> adminRole = new HashMap<>();
        adminRole.put("number_from", 1);
        adminRole.put("number_to", 1);
        adminRole.put("role_id", 1000);
        assertThrows(StatusFailException.class, () -> adminUserManager.generateUser(adminRole));

        Map<String, Object> badPwd = new HashMap<>();
        badPwd.put("number_from", 1);
        badPwd.put("number_to", 1);
        badPwd.put("password_mode", "fixed");
        badPwd.put("fixed_password", "123");
        assertThrows(StatusFailException.class, () -> adminUserManager.generateUser(badPwd));
    }
}
