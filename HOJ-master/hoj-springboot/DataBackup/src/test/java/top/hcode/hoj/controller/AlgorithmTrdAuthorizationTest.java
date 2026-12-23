package top.hcode.hoj.controller;

import org.apache.shiro.authz.UnauthenticatedException;
import org.apache.shiro.mgt.DefaultSecurityManager;
import org.apache.shiro.spring.security.interceptor.AuthorizationAttributeSourceAdvisor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.apache.shiro.util.ThreadContext;
import top.hcode.hoj.controller.oj.AlgorithmTrdController;
import top.hcode.hoj.manager.oj.AlgorithmTrdManager;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class AlgorithmTrdAuthorizationTest {
    private DefaultSecurityManager security;
    private AlgorithmTrdManager manager;
    private AlgorithmTrdController controller;

    @BeforeEach
    void setup() {
        security = new DefaultSecurityManager();
        ThreadContext.bind(security);
        manager = mock(AlgorithmTrdManager.class);
        AlgorithmTrdController target = new AlgorithmTrdController();
        ReflectionTestUtils.setField(target, "trdManager", manager);
        AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
        advisor.setSecurityManager(security);
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvisor(advisor);
        controller = (AlgorithmTrdController) factory.getProxy();
    }

    @AfterEach
    void cleanup() {
        ThreadContext.remove();
        security.destroy();
    }

    @Test
    void everyRouteRequiresAuthentication() {
        assertThrows(UnauthenticatedException.class, () -> controller.list("ALL", null, null, null, null));
        assertThrows(UnauthenticatedException.class, () -> controller.create(Collections.<String, Object>emptyMap(), null));
        assertThrows(UnauthenticatedException.class, () -> controller.update(1L, Collections.<String, Object>emptyMap(), null));
        assertThrows(UnauthenticatedException.class, () -> controller.delete(1L, null));
        assertThrows(UnauthenticatedException.class, () -> controller.fork(1L, null));
        verifyNoInteractions(manager);
    }
}
