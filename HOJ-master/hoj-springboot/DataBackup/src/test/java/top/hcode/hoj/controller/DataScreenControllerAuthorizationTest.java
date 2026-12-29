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
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.controller.admin.DataScreenController;
import top.hcode.hoj.manager.oj.ai.AiAssistantManager;
import top.hcode.hoj.manager.oj.ai.AiStreamSink;
import top.hcode.hoj.pojo.dto.AiDTO;
import top.hcode.hoj.service.admin.datascreen.DataScreenService;
import top.hcode.hoj.shiro.AccountProfile;

import javax.servlet.http.HttpServletResponse;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Collections;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DataScreenControllerAuthorizationTest {
    private DefaultSecurityManager security;
    private DataScreenService service;
    private AiAssistantManager aiAssistantManager;
    private DataScreenController controller;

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
                if ("root".equals(principal.getUid()) || "admin".equals(principal.getUid()) || "problem_admin".equals(principal.getUid())) {
                    info.addRole(principal.getUid());
                } else {
                    info.addRole("default_user");
                }
                return info;
            }
        });
        ThreadContext.bind(security);
        service = mock(DataScreenService.class);
        aiAssistantManager = mock(AiAssistantManager.class);
        DataScreenController target = new DataScreenController();
        ReflectionTestUtils.setField(target, "dataScreenService", service);
        ReflectionTestUtils.setField(target, "aiAssistantManager", aiAssistantManager);
        AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
        advisor.setSecurityManager(security);
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvisor(advisor);
        controller = (DataScreenController) factory.getProxy();
    }

    @AfterEach
    void cleanup() {
        ThreadContext.remove();
        security.destroy();
    }

    @Test
    void rejectsUnauthenticatedRequests() {
        assertThrows(UnauthenticatedException.class, () -> controller.getDataScreenInfo(7, null));
        assertThrows(UnauthenticatedException.class, () -> controller.getOpsMetrics(7, false));
        assertThrows(UnauthenticatedException.class, () -> controller.compareGrades("2024,2025", null, null, true, 30));
        assertThrows(UnauthenticatedException.class, () -> controller.aiAnalyzeStream(new AiDTO.DataScreenAnalysis(), mock(HttpServletResponse.class)));
        verifyNoInteractions(service, aiAssistantManager);
    }

    @Test
    void rejectsNonAdminUsers() {
        bind("student");
        assertThrows(UnauthorizedException.class, () -> controller.getDataScreenInfo(7, 2024));
        assertThrows(UnauthorizedException.class, () -> controller.getOpsMetrics(7, false));
        assertThrows(UnauthorizedException.class, () -> controller.compareGrades("2024,2025", null, null, true, 30));
        assertThrows(UnauthorizedException.class, () -> controller.aiAnalyzeStream(new AiDTO.DataScreenAnalysis(), mock(HttpServletResponse.class)));
        verifyNoInteractions(service, aiAssistantManager);
    }

    @Test
    void allowsRootAndAdminUsers() throws Exception {
        CommonResult<Map<String, Object>> expected = CommonResult.successResponse(Collections.singletonMap("ok", true));
        when(service.getDataScreenInfo(7, 2024)).thenReturn(expected);
        when(service.getOpsMetrics(7, true)).thenReturn(expected);
        when(service.compareGrades("2024,2025", null, null, true, 30)).thenReturn(expected);
        AiDTO.DataScreenAnalysis dto = new AiDTO.DataScreenAnalysis();
        when(aiAssistantManager.analyzeDataScreen(eq(dto), any(AiStreamSink.class)))
                .thenReturn(Collections.singletonMap("content", "analysis-ok"));

        StringWriter sw = new StringWriter();
        HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getWriter()).thenReturn(new PrintWriter(sw));

        bind("admin");
        assertEquals(expected, controller.getDataScreenInfo(7, 2024));
        assertEquals(expected, controller.getOpsMetrics(7, true));
        controller.aiAnalyzeStream(dto, response);
        assertTrue(sw.toString().contains("analysis-ok"));

        bind("root");
        assertEquals(expected, controller.compareGrades("2024,2025", null, null, true, 30));
        assertEquals(expected, controller.getOpsMetrics(7, true));
        verify(service).getDataScreenInfo(7, 2024);
        verify(service, org.mockito.Mockito.times(2)).getOpsMetrics(7, true);
        verify(service).compareGrades("2024,2025", null, null, true, 30);
        verify(aiAssistantManager).analyzeDataScreen(eq(dto), any(AiStreamSink.class));
    }

    @Test
    void allowsProblemAdminReadOnlyStatsAndBlocksOpsAndAi() {
        CommonResult<Map<String, Object>> expected = CommonResult.successResponse(Collections.singletonMap("ok", true));
        when(service.getDataScreenInfo(7, 2024)).thenReturn(expected);
        when(service.compareGrades("2024,2025", null, null, true, 30)).thenReturn(expected);

        bind("problem_admin");
        assertEquals(expected, controller.getDataScreenInfo(7, 2024));
        assertEquals(expected, controller.compareGrades("2024,2025", null, null, true, 30));
        assertThrows(UnauthorizedException.class, () -> controller.getOpsMetrics(7, false));
        assertThrows(UnauthorizedException.class, () -> controller.aiAnalyzeStream(new AiDTO.DataScreenAnalysis(), mock(HttpServletResponse.class)));
        verify(service).getDataScreenInfo(7, 2024);
        verify(service).compareGrades("2024,2025", null, null, true, 30);
        verifyNoInteractions(aiAssistantManager);
    }

    private void bind(String uid) {
        AccountProfile profile = new AccountProfile();
        profile.setUid(uid);
        Subject subject = new Subject.Builder(security)
                .principals(new SimplePrincipalCollection(profile, "datascreen-test"))
                .authenticated(true)
                .buildSubject();
        ThreadContext.bind(subject);
    }
}
