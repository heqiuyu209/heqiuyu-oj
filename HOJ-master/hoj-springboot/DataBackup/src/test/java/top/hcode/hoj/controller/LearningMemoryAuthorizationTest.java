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
import top.hcode.hoj.controller.oj.LearningMemoryController;
import top.hcode.hoj.judge.learning.SemanticClaimStore;
import top.hcode.hoj.judge.learning.SemanticGrouping;
import top.hcode.hoj.shiro.AccountProfile;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class LearningMemoryAuthorizationTest {
    private DefaultSecurityManager security;
    private SemanticClaimStore store;
    private SemanticGrouping grouping;
    private LearningMemoryController controller;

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
                SimpleAuthorizationInfo permissions = new SimpleAuthorizationInfo();
                if (!"restricted".equals(principal.getUid())) {
                    permissions.addStringPermission("submit");
                }
                return permissions;
            }
        });
        ThreadContext.bind(security);
        store = mock(SemanticClaimStore.class);
        grouping = mock(SemanticGrouping.class);
        AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
        advisor.setSecurityManager(security);
        ProxyFactory factory = new ProxyFactory(new LearningMemoryController(store, grouping));
        factory.setProxyTargetClass(true);
        factory.addAdvisor(advisor);
        controller = (LearningMemoryController) factory.getProxy();
    }

    @AfterEach
    void cleanup() {
        ThreadContext.remove();
        security.destroy();
    }

    @Test
    void everyRouteRequiresLogin() {
        for (Runnable route : routes()) {
            assertThrows(UnauthenticatedException.class, route::run);
        }
        verifyNoInteractions(store, grouping);
    }

    @Test
    void everyRouteRequiresSubmitPermission() {
        bind("restricted");
        for (Runnable route : routes()) {
            assertThrows(UnauthorizedException.class, route::run);
        }
        verifyNoInteractions(store, grouping);
    }

    @Test
    void createClaimUsesLoggedInAccountAndNoStoreHeader() throws Exception {
        bind("actual-user");
        when(store.createManual(eq("actual-user"), eq("二分边界漏判"), eq(1), isNull(), eq("边界条件"), eq("ai-chat:1")))
                .thenReturn(Collections.singletonMap("claim", Collections.singletonMap("id", 7L)));
        MockMvc http = MockMvcBuilders.standaloneSetup(controller).build();
        http.perform(post("/api/learning/memory/claims")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"二分边界漏判\",\"scopeKind\":1,\"scopeNote\":\"边界条件\",\"sourceRef\":\"ai-chat:1\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"));
        verify(store).createManual(eq("actual-user"), eq("二分边界漏判"), eq(1), isNull(), eq("边界条件"), eq("ai-chat:1"));
    }

    private void bind(String uid) {
        AccountProfile profile = new AccountProfile();
        profile.setUid(uid);
        Subject subject = new Subject.Builder(security)
                .principals(new SimplePrincipalCollection(profile, "memory-test"))
                .authenticated(true)
                .buildSubject();
        ThreadContext.bind(subject);
    }

    private List<Runnable> routes() {
        return Arrays.asList(
                () -> controller.upgrade(1L),
                () -> controller.claims(null, 20),
                () -> controller.createClaim(null),
                () -> controller.claim(1L),
                () -> controller.evidence(1L, null),
                () -> controller.resolve(1L),
                () -> controller.createGroup(null),
                () -> controller.groups(),
                () -> controller.remove(1L, 2L),
                () -> controller.propose(null),
                () -> controller.proposals(null),
                () -> controller.reviewProposal(1L, null)
        );
    }
}
