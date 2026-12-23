package top.hcode.hoj.controller;

import org.apache.shiro.authc.AuthenticationInfo;
import org.apache.shiro.authc.AuthenticationToken;
import org.apache.shiro.authz.AuthorizationInfo;
import org.apache.shiro.authz.SimpleAuthorizationInfo;
import org.apache.shiro.authz.UnauthenticatedException;
import org.apache.shiro.authz.UnauthorizedException;
import org.apache.shiro.mgt.DefaultSecurityManager;
import org.apache.shiro.realm.AuthorizingRealm;
import org.apache.shiro.spring.security.interceptor.AuthorizationAttributeSourceAdvisor;
import org.apache.shiro.subject.PrincipalCollection;
import org.apache.shiro.subject.SimplePrincipalCollection;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.controller.oj.SkillTreeController;
import top.hcode.hoj.manager.oj.SkillTreeManager;
import top.hcode.hoj.shiro.AccountProfile;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class SkillTreeAuthorizationTest {
    private DefaultSecurityManager security;
    private SkillTreeManager manager;
    private SkillTreeController controller;

    @BeforeEach
    void setup() {
        security = new DefaultSecurityManager(new AuthorizingRealm() {
            @Override
            protected AuthenticationInfo doGetAuthenticationInfo(AuthenticationToken token) {
                return null;
            }

            @Override
            protected AuthorizationInfo doGetAuthorizationInfo(PrincipalCollection principals) {
                AccountProfile principal = (AccountProfile) principals.getPrimaryPrincipal();
                SimpleAuthorizationInfo info = new SimpleAuthorizationInfo();
                if ("admin".equals(principal.getUid())) {
                    info.addRole("admin");
                } else {
                    info.addRole("default");
                }
                return info;
            }
        });
        ThreadContext.bind(security);
        manager = mock(SkillTreeManager.class);
        SkillTreeController target = new SkillTreeController();
        ReflectionTestUtils.setField(target, "skillTreeManager", manager);
        AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
        advisor.setSecurityManager(security);
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvisor(advisor);
        controller = (SkillTreeController) factory.getProxy();
    }

    @AfterEach
    void cleanup() {
        ThreadContext.remove();
        security.destroy();
    }

    @Test
    void allEndpointsRequireLogin() {
        assertThrows(UnauthenticatedException.class, () -> controller.skillTree(null, null));
        assertThrows(UnauthenticatedException.class, () -> controller.getConfig(null));
        assertThrows(UnauthenticatedException.class, () -> controller.saveConfig(Collections.<String, Object>emptyMap()));
        assertThrows(UnauthenticatedException.class, () -> controller.resetConfig());
        verifyNoInteractions(manager);
    }

    @Test
    void configEndpointsRequireAdminOrRootRole() {
        bind("student");
        when(manager.skillTree("student")).thenReturn(Collections.<String, Object>singletonMap("ok", true));
        assertEquals(200, controller.skillTree(null, null).getStatus());
        assertThrows(UnauthorizedException.class, () -> controller.getConfig(null));
        assertThrows(UnauthorizedException.class, () -> controller.saveConfig(Collections.<String, Object>emptyMap()));
        assertThrows(UnauthorizedException.class, () -> controller.resetConfig());
        verify(manager, times(1)).skillTree("student");
        verify(manager, never()).getConfig();
        verify(manager, never()).saveConfig(anyMap(), anyString());
        verify(manager, never()).resetConfig();
    }

    @Test
    void adminCanAccessConfigEndpoints() {
        bind("admin");
        when(manager.getConfig()).thenReturn(Collections.<String, Object>singletonMap("version", "v1"));
        assertEquals(200, controller.getConfig(null).getStatus());
        verify(manager, times(1)).getConfig();
    }

    private void bind(String uid) {
        AccountProfile profile = new AccountProfile();
        profile.setUid(uid);
        profile.setUsername(uid);
        Subject subject = new Subject.Builder(security)
                .principals(new SimplePrincipalCollection(profile, "skill-tree-test"))
                .authenticated(true)
                .buildSubject();
        ThreadContext.bind(subject);
    }
}
