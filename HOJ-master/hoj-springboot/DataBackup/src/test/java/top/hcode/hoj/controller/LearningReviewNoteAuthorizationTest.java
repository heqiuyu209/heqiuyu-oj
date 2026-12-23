package top.hcode.hoj.controller;

import org.apache.shiro.authz.UnauthenticatedException;
import org.apache.shiro.mgt.DefaultSecurityManager;
import org.apache.shiro.spring.security.interceptor.AuthorizationAttributeSourceAdvisor;
import org.apache.shiro.subject.SimplePrincipalCollection;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.controller.oj.LearningReviewNoteController;
import top.hcode.hoj.manager.oj.LearningReviewNoteManager;
import top.hcode.hoj.shiro.AccountProfile;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class LearningReviewNoteAuthorizationTest {
    private DefaultSecurityManager security;
    private LearningReviewNoteManager manager;
    private LearningReviewNoteController controller;

    @BeforeEach
    void setup() {
        security = new DefaultSecurityManager();
        ThreadContext.bind(security);
        manager = mock(LearningReviewNoteManager.class);
        LearningReviewNoteController target = new LearningReviewNoteController();
        ReflectionTestUtils.setField(target, "notes", manager);
        AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
        advisor.setSecurityManager(security);
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvisor(advisor);
        controller = (LearningReviewNoteController) factory.getProxy();
    }

    @AfterEach
    void cleanup() {
        ThreadContext.remove();
        security.destroy();
    }

    @Test
    void everyEndpointRequiresAuthentication() {
        assertThrows(UnauthenticatedException.class, () -> controller.list(null, null, null, null, 1, 20, null));
        assertThrows(UnauthenticatedException.class, () -> controller.backlinks("problem", "P1000", null));
        assertThrows(UnauthenticatedException.class, () -> controller.proactive(null));
        assertThrows(UnauthenticatedException.class, () -> controller.create(Collections.<String, Object>emptyMap(), null));
        assertThrows(UnauthenticatedException.class, () -> controller.update(1L, Collections.<String, Object>emptyMap(), null));
        assertThrows(UnauthenticatedException.class, () -> controller.delete(1L, null));
        verifyNoInteractions(manager);
    }

    @Test
    void authenticatedUserUsesOwnUid() {
        AccountProfile profile = new AccountProfile();
        profile.setUid("student-1");
        Subject subject = new Subject.Builder(security)
                .principals(new SimplePrincipalCollection(profile, "review-test"))
                .authenticated(true)
                .buildSubject();
        ThreadContext.bind(subject);
        when(manager.proactiveSuggestions("student-1")).thenReturn(Collections.<String, Object>singletonMap("contestBlocked", false));
        assertEquals(200, controller.proactive(null).getStatus());
        verify(manager).proactiveSuggestions("student-1");
    }
}
