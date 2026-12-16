package top.hcode.hoj.controller;

import org.apache.shiro.authc.AuthenticationInfo;
import org.apache.shiro.authc.AuthenticationToken;
import org.apache.shiro.authz.AuthorizationInfo;
import org.apache.shiro.authz.SimpleAuthorizationInfo;
import org.apache.shiro.authz.UnauthenticatedException;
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
import top.hcode.hoj.controller.oj.UserFollowController;
import top.hcode.hoj.manager.oj.UserFollowManager;
import top.hcode.hoj.shiro.AccountProfile;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class UserFollowControllerAuthorizationTest {
    private DefaultSecurityManager security;
    private UserFollowManager manager;
    private UserFollowController controller;

    @BeforeEach
    void setup() {
        security = new DefaultSecurityManager(new AuthorizingRealm() {
            @Override
            protected AuthenticationInfo doGetAuthenticationInfo(AuthenticationToken token) {
                return null;
            }

            @Override
            protected AuthorizationInfo doGetAuthorizationInfo(PrincipalCollection principals) {
                return new SimpleAuthorizationInfo();
            }
        });
        ThreadContext.bind(security);
        manager = mock(UserFollowManager.class);
        UserFollowController target = new UserFollowController();
        ReflectionTestUtils.setField(target, "userFollowManager", manager);
        AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
        advisor.setSecurityManager(security);
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvisor(advisor);
        controller = (UserFollowController) factory.getProxy();
    }

    @AfterEach
    void cleanup() {
        ThreadContext.remove();
        security.destroy();
    }

    @Test
    void protectedRoutesRequireAuthentication() {
        assertThrows(UnauthenticatedException.class, () -> controller.follow("bob"));
        assertThrows(UnauthenticatedException.class, () -> controller.unfollow("bob"));
        assertThrows(UnauthenticatedException.class, () -> controller.following());
        assertThrows(UnauthenticatedException.class, () -> controller.feed(20));
        verifyNoInteractions(manager);
    }

    @Test
    void statusAllowsAnonymousViewer() {
        when(manager.status(null, "bob")).thenReturn(Collections.singletonMap("following", false));
        assertEquals(200, controller.status("bob").getStatus());
        verify(manager).status(null, "bob");
    }

    @Test
    void authenticatedUserPassesOwnUid() throws Exception {
        bind("alice");
        when(manager.follow("alice", "bob")).thenReturn(Collections.singletonMap("following", true));
        when(manager.followingActivity("alice")).thenReturn(Collections.emptyList());
        when(manager.followingFeed("alice", 10)).thenReturn(Collections.emptyList());
        assertEquals(200, controller.follow("bob").getStatus());
        assertEquals(200, controller.following().getStatus());
        assertEquals(200, controller.feed(10).getStatus());
        verify(manager).follow("alice", "bob");
        verify(manager).followingActivity("alice");
        verify(manager).followingFeed("alice", 10);
    }

    private void bind(String uid) {
        AccountProfile profile = new AccountProfile();
        profile.setUid(uid);
        Subject subject = new Subject.Builder(security)
                .principals(new SimplePrincipalCollection(profile, "follow-test"))
                .authenticated(true)
                .buildSubject();
        ThreadContext.bind(subject);
    }
}
