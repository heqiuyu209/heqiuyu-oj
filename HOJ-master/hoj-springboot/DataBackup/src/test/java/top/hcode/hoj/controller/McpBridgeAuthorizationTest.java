package top.hcode.hoj.controller;

import org.apache.shiro.authz.UnauthenticatedException;
import org.apache.shiro.mgt.DefaultSecurityManager;
import org.apache.shiro.spring.security.interceptor.AuthorizationAttributeSourceAdvisor;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.controller.oj.McpBridgeController;
import top.hcode.hoj.controller.oj.UserApiTokenController;
import top.hcode.hoj.manager.oj.McpBridgeManager;
import top.hcode.hoj.manager.oj.UserApiTokenManager;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class McpBridgeAuthorizationTest {
    private DefaultSecurityManager security;
    private UserApiTokenManager tokenManager;
    private McpBridgeManager bridgeManager;
    private UserApiTokenController tokenController;
    private McpBridgeController bridgeController;

    @BeforeEach
    void setup() {
        security = new DefaultSecurityManager();
        ThreadContext.bind(security);
        tokenManager = mock(UserApiTokenManager.class);
        bridgeManager = mock(McpBridgeManager.class);

        UserApiTokenController rawToken = new UserApiTokenController();
        ReflectionTestUtils.setField(rawToken, "tokenManager", tokenManager);
        AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
        advisor.setSecurityManager(security);
        ProxyFactory factory = new ProxyFactory(rawToken);
        factory.setProxyTargetClass(true);
        factory.addAdvisor(advisor);
        tokenController = (UserApiTokenController) factory.getProxy();

        bridgeController = new McpBridgeController();
        ReflectionTestUtils.setField(bridgeController, "tokenManager", tokenManager);
        ReflectionTestUtils.setField(bridgeController, "bridge", bridgeManager);
    }

    @AfterEach
    void cleanup() {
        ThreadContext.remove();
        security.destroy();
    }

    @Test
    void tokenManagementEndpointsRequireShiroLogin() {
        assertThrows(UnauthenticatedException.class, () -> tokenController.list(null));
        assertThrows(UnauthenticatedException.class, () -> tokenController.create(Collections.<String, Object>emptyMap(), null));
        assertThrows(UnauthenticatedException.class, () -> tokenController.revoke(1L, null));
        verifyNoInteractions(tokenManager);
    }

    @Test
    void bridgeEndpointsEnforceContestFenceAndAdminFlag() {
        when(tokenManager.authenticate(isNull(), eq(false), eq(true)))
                .thenThrow(new ObjectiveException(401, "缺少 HOJ MCP 访问令牌"));
        assertEquals(401, bridgeController.whoami(null, null, null).getStatus());
        assertEquals(401, bridgeController.getProblem("P1000", null, null, null).getStatus());
        assertEquals(401, bridgeController.skillTree(null, null, null).getStatus());

        when(tokenManager.authenticate(eq("hoj_pat_student"), eq(true), eq(false)))
                .thenThrow(new ObjectiveException(403, "需要有效的管理员范围令牌"));
        assertEquals(403, bridgeController.cohortWeakness(7, null, null, "hoj_pat_student", null).getStatus());
        verifyNoInteractions(bridgeManager);
    }
}
