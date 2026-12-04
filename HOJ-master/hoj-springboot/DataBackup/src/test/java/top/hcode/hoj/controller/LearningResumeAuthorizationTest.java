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
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import top.hcode.hoj.controller.oj.LearningResumeController;
import top.hcode.hoj.manager.oj.LearningResumeManager;
import top.hcode.hoj.shiro.AccountProfile;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class LearningResumeAuthorizationTest {
    private DefaultSecurityManager security;
    private LearningResumeManager manager;
    private LearningResumeController controller;

    @BeforeEach void setup() {
        security = new DefaultSecurityManager(new AuthorizingRealm() {
            @Override protected AuthenticationInfo doGetAuthenticationInfo(AuthenticationToken token) {
                return null;
            }

            @Override protected AuthorizationInfo doGetAuthorizationInfo(PrincipalCollection principals) {
                AccountProfile principal = (AccountProfile) principals.getPrimaryPrincipal();
                SimpleAuthorizationInfo permissions = new SimpleAuthorizationInfo();
                if (!"restricted".equals(principal.getUid())) {
                    permissions.addStringPermission("submit");
                }
                return permissions;
            }
        });
        ThreadContext.bind(security);
        manager = mock(LearningResumeManager.class);
        AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
        advisor.setSecurityManager(security);
        ProxyFactory factory = new ProxyFactory(new LearningResumeController(manager));
        factory.setProxyTargetClass(true);
        factory.addAdvisor(advisor);
        controller = (LearningResumeController) factory.getProxy();
    }

    @AfterEach void cleanup() {
        ThreadContext.remove();
        security.destroy();
    }

    @Test void everyRouteRequiresLogin() {
        for (Runnable route : routes()) {
            assertThrows(UnauthenticatedException.class, route::run);
        }
        verifyNoInteractions(manager);
    }

    @Test void everyRouteRequiresSubmitPermission() {
        bind("restricted");
        for (Runnable route : routes()) {
            assertThrows(UnauthorizedException.class, route::run);
        }
        verifyNoInteractions(manager);
    }

    @Test void requestBodyCannotReplaceTheLoggedInAccount() throws Exception {
        bind("actual-user");
        MockMvc http = MockMvcBuilders.standaloneSetup(controller).build();
        http.perform(post("/api/learning/resume").contentType(MediaType.APPLICATION_JSON)
                .content("{\"uid\":\"other-user\",\"targetKind\":1,\"targetId\":101}"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"));
        verify(manager).resume(eq("actual-user"), any(LearningResumeManager.TargetQuery.class));
    }

    private void bind(String uid) {
        AccountProfile profile = new AccountProfile();
        profile.setUid(uid);
        Subject subject = new Subject.Builder(security)
                .principals(new SimplePrincipalCollection(profile, "resume-test"))
                .authenticated(true).buildSubject();
        ThreadContext.bind(subject);
    }

    private List<Runnable> routes() {
        return Arrays.asList(() -> controller.resume(null), controller::state,
                () -> controller.switchTarget(null), () -> controller.clear(1L),
                () -> controller.recordAction(null));
    }
}
