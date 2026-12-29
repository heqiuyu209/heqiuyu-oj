package top.hcode.hoj.manager.oj;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.config.NacosSwitchConfig;
import top.hcode.hoj.config.WebConfig;
import top.hcode.hoj.dao.user.UserInfoEntityService;
import top.hcode.hoj.dao.user.UserRecordEntityService;
import top.hcode.hoj.dao.user.UserRoleEntityService;
import top.hcode.hoj.pojo.dto.RegisterDTO;
import top.hcode.hoj.pojo.entity.user.UserInfo;
import top.hcode.hoj.pojo.entity.user.UserRecord;
import top.hcode.hoj.pojo.entity.user.UserRole;
import top.hcode.hoj.pojo.vo.UserInfoVO;
import top.hcode.hoj.pojo.vo.UserRolesVO;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.utils.Constants;
import top.hcode.hoj.utils.RedisUtils;
import top.hcode.hoj.validator.CommonValidator;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RealnameBindingTest {

    private AccountManager accountManager;
    private PassportManager passportManager;
    private UserInfoEntityService userInfoEntityService;
    private UserRoleEntityService userRoleEntityService;
    private UserRecordEntityService userRecordEntityService;
    private ValueOperations<String, Object> valueOps;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        userInfoEntityService = mock(UserInfoEntityService.class);
        userRoleEntityService = mock(UserRoleEntityService.class);
        userRecordEntityService = mock(UserRecordEntityService.class);

        accountManager = new AccountManager();
        ReflectionTestUtils.setField(accountManager, "userInfoEntityService", userInfoEntityService);
        ReflectionTestUtils.setField(accountManager, "userRoleEntityService", userRoleEntityService);
        ReflectionTestUtils.setField(accountManager, "commonValidator", new CommonValidator());

        AccountProfile profile = new AccountProfile();
        profile.setUid("u-1");
        profile.setUsername("student1");
        Subject subject = mock(Subject.class);
        when(subject.getPrincipal()).thenReturn(profile);
        ThreadContext.bind(subject);

        RedisTemplate<String, Object> redisTemplate = mock(RedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        RedisUtils redisUtils = new RedisUtils();
        ReflectionTestUtils.setField(redisUtils, "redisTemplate", redisTemplate);

        WebConfig webConfig = new WebConfig();
        webConfig.setRegister(true);
        NacosSwitchConfig nacosSwitchConfig = mock(NacosSwitchConfig.class);
        when(nacosSwitchConfig.getWebConfig()).thenReturn(webConfig);

        passportManager = new PassportManager();
        ReflectionTestUtils.setField(passportManager, "redisUtils", redisUtils);
        ReflectionTestUtils.setField(passportManager, "nacosSwitchConfig", nacosSwitchConfig);
        ReflectionTestUtils.setField(passportManager, "userInfoEntityService", userInfoEntityService);
        ReflectionTestUtils.setField(passportManager, "userRoleEntityService", userRoleEntityService);
        ReflectionTestUtils.setField(passportManager, "userRecordEntityService", userRecordEntityService);
    }

    @AfterEach
    void tearDown() {
        ThreadContext.unbindSubject();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void changeUserInfoLocksBoundRealnameAndAllowsBlankStudentNumber() throws Exception {
        UserInfo existing = new UserInfo().setUuid("u-1").setRealname("张三");
        when(userInfoEntityService.getById("u-1")).thenReturn(existing);
        when(userInfoEntityService.update(any(UpdateWrapper.class))).thenReturn(true);

        UserRolesVO rolesVO = new UserRolesVO();
        rolesVO.setUid("u-1");
        rolesVO.setUsername("student1");
        rolesVO.setRealname("张三");
        rolesVO.setRoles(Collections.emptyList());
        when(userRoleEntityService.getUserRoles("u-1", null)).thenReturn(rolesVO);

        UserInfoVO tamper = new UserInfoVO();
        tamper.setRealname("李四");
        tamper.setNickname("nick");
        assertThrows(StatusFailException.class, () -> accountManager.changeUserInfo(tamper));
        verify(userInfoEntityService, never()).update(any(UpdateWrapper.class));

        UserInfoVO validEdit = new UserInfoVO();
        validEdit.setRealname("");
        validEdit.setNickname("nick");
        validEdit.setNumber(null);
        UserInfoVO updated = accountManager.changeUserInfo(validEdit);
        assertEquals("张三", updated.getRealname());
        ArgumentCaptor<UpdateWrapper<UserInfo>> captor = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(userInfoEntityService).update(captor.capture());
        assertTrue(captor.getValue().getSqlSet().contains("realname="));
    }

    @Test
    @SuppressWarnings("unchecked")
    void changeUserInfoRequiresRealnameWhenUnbound() throws Exception {
        UserInfo existing = new UserInfo().setUuid("u-1").setRealname(null);
        when(userInfoEntityService.getById("u-1")).thenReturn(existing);
        when(userInfoEntityService.update(any(UpdateWrapper.class))).thenReturn(true);
        UserRolesVO rolesVO = new UserRolesVO();
        rolesVO.setUid("u-1");
        rolesVO.setUsername("student1");
        rolesVO.setRealname("王五");
        rolesVO.setRoles(Collections.emptyList());
        when(userRoleEntityService.getUserRoles("u-1", null)).thenReturn(rolesVO);

        UserInfoVO blankEdit = new UserInfoVO();
        blankEdit.setRealname("   ");
        assertThrows(StatusFailException.class, () -> accountManager.changeUserInfo(blankEdit));

        UserInfoVO bind = new UserInfoVO();
        bind.setRealname(" 王五 ");
        bind.setNumber("");
        assertEquals("王五", accountManager.changeUserInfo(bind).getRealname());
    }

    @Test
    void registerRequiresValidRealnameAndTrimsIt() throws Exception {
        when(valueOps.get(Constants.Email.REGISTER_KEY_PREFIX.getValue() + "a@example.com"))
                .thenReturn("123456:token");
        when(userInfoEntityService.addUser(any(RegisterDTO.class))).thenReturn(true);
        when(userRoleEntityService.save(any(UserRole.class))).thenReturn(true);
        when(userRecordEntityService.save(any(UserRecord.class))).thenReturn(true);

        RegisterDTO blank = new RegisterDTO()
                .setUsername("k12_user").setRealname("   ").setPassword("abc12345")
                .setEmail("a@example.com").setCode("123456");
        assertThrows(StatusFailException.class, () -> passportManager.register(blank));

        RegisterDTO tooShort = new RegisterDTO()
                .setUsername("k12_user").setRealname("王").setPassword("abc12345")
                .setEmail("a@example.com").setCode("123456");
        assertThrows(StatusFailException.class, () -> passportManager.register(tooShort));

        TransactionSynchronizationManager.initSynchronization();
        RegisterDTO valid = new RegisterDTO()
                .setUsername("k12_user").setRealname(" 林小华 ").setPassword("abc12345")
                .setEmail("a@example.com").setCode("123456");
        passportManager.register(valid);
        assertEquals("林小华", valid.getRealname());
        verify(userInfoEntityService).addUser(valid);
        verify(userRoleEntityService).save(any(UserRole.class));
        verify(userRecordEntityService).save(any(UserRecord.class));
        verify(valueOps, never()).set(anyString(), any());
    }
}
