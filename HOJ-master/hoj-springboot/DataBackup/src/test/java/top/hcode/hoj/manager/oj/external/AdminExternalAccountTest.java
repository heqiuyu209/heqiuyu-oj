package top.hcode.hoj.manager.oj.external;

import org.apache.shiro.authc.AuthenticationInfo;
import org.apache.shiro.authc.AuthenticationToken;
import org.apache.shiro.authc.SimpleAuthenticationInfo;
import org.apache.shiro.authc.UsernamePasswordToken;
import org.apache.shiro.authz.AuthorizationInfo;
import org.apache.shiro.authz.SimpleAuthorizationInfo;
import org.apache.shiro.authz.UnauthenticatedException;
import org.apache.shiro.authz.UnauthorizedException;
import org.apache.shiro.mgt.DefaultSecurityManager;
import org.apache.shiro.realm.AuthorizingRealm;
import org.apache.shiro.spring.security.interceptor.AuthorizationAttributeSourceAdvisor;
import org.apache.shiro.subject.PrincipalCollection;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.controller.admin.AdminExternalAccountController;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AdminExternalAccountTest {
    private static PlatformTransactionManager noopTx() {
        PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        return tx;
    }

    @Test
    void proofCodeIsShortUppercaseAlphanumericWithoutAmbiguousChars() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 40; i++) {
            String code = ExternalAccountManager.generateProofCode();
            assertEquals(12, code.length());
            assertTrue(code.matches("HOJ-[ABCDEFGHJKLMNPQRSTUVWXYZ23456789]{8}"), code);
            seen.add(code);
        }
        assertTrue(seen.size() >= 38);
    }

    @Test
    void adminVerifyOwnershipCleansOrphanAndMapsDuplicateTo409() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ExternalAccountManager manager = new ExternalAccountManager();
        ReflectionTestUtils.setField(manager, "jdbc", jdbc);
        ReflectionTestUtils.setField(manager, "transactions", noopTx());

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", 7L);
        row.put("uid", "u1");
        row.put("platform", "CODEFORCES");
        row.put("handle", "Tourist");
        row.put("handle_key", "tourist");
        row.put("verified_identity", null);
        when(jdbc.queryForList(contains("SELECT * FROM external_account WHERE id=? FOR UPDATE"), eq(7L)))
                .thenReturn(Collections.singletonList(row));
        when(jdbc.queryForObject(contains("SELECT COUNT(*) FROM user_info"), eq(Integer.class), eq("u1")))
                .thenReturn(1);

        Map<String, Object> ok = manager.adminVerifyOwnership(7L);
        assertEquals(true, ok.get("verified"));
        assertEquals("Tourist", ok.get("handle"));
        verify(jdbc).update(contains("NOT EXISTS (SELECT 1 FROM user_info u"), eq("CODEFORCES"), eq("tourist"));
        verify(jdbc).update(contains("SET verified_identity=handle_key"), any(), eq(7L));

        when(jdbc.update(contains("SET verified_identity=handle_key"), any(), eq(7L)))
                .thenThrow(new DuplicateKeyException("dup"));
        ObjectiveException ex = assertThrows(ObjectiveException.class, () -> manager.adminVerifyOwnership(7L));
        assertEquals(409, ex.getStatus());
    }

    @Test
    void shiroEnforcesAdminRoleOnListAndVerify() {
        Map<String, Set<String>> rolesByUser = new HashMap<>();
        rolesByUser.put("student", Collections.singleton("default_user"));
        rolesByUser.put("admin", Collections.singleton("admin"));
        rolesByUser.put("root", Collections.singleton("root"));

        DefaultSecurityManager security = new DefaultSecurityManager(new AuthorizingRealm() {
            @Override
            protected AuthenticationInfo doGetAuthenticationInfo(AuthenticationToken token) {
                return new SimpleAuthenticationInfo(token.getPrincipal(), "pw", getName());
            }

            @Override
            protected AuthorizationInfo doGetAuthorizationInfo(PrincipalCollection principals) {
                String name = String.valueOf(principals.getPrimaryPrincipal());
                return new SimpleAuthorizationInfo(rolesByUser.getOrDefault(name, Collections.emptySet()));
            }
        });
        ThreadContext.bind(security);
        try {
            ExternalAccountManager manager = mock(ExternalAccountManager.class);
            AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
            advisor.setSecurityManager(security);
            ProxyFactory factory = new ProxyFactory(new AdminExternalAccountController(manager));
            factory.setProxyTargetClass(true);
            factory.addAdvisor(advisor);
            AdminExternalAccountController controller = (AdminExternalAccountController) factory.getProxy();

            assertThrows(UnauthenticatedException.class, () -> controller.list(1, 20, null, null, null));
            assertThrows(UnauthenticatedException.class, () -> controller.verify(1L));
            verifyNoInteractions(manager);

            Subject student = new Subject.Builder(security).buildSubject();
            student.login(new UsernamePasswordToken("student", "pw"));
            ThreadContext.bind(student);
            assertThrows(UnauthorizedException.class, () -> controller.list(1, 20, null, null, null));
            assertThrows(UnauthorizedException.class, () -> controller.verify(1L));
            verifyNoInteractions(manager);

            Subject admin = new Subject.Builder(security).buildSubject();
            admin.login(new UsernamePasswordToken("admin", "pw"));
            ThreadContext.bind(admin);
            controller.list(1, 20, "foo", "CODEFORCES", false);
            controller.verify(7L);
            verify(manager).adminList(1, 20, "foo", "CODEFORCES", false);
            verify(manager).adminVerifyOwnership(7L);
        } finally {
            ThreadContext.remove();
            security.destroy();
        }
    }
}
