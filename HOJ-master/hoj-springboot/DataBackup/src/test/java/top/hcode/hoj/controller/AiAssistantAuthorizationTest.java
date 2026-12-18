package top.hcode.hoj.controller;

import org.apache.shiro.authc.*;
import org.apache.shiro.authz.*;
import org.apache.shiro.mgt.DefaultSecurityManager;
import org.apache.shiro.realm.AuthorizingRealm;
import org.apache.shiro.spring.security.interceptor.AuthorizationAttributeSourceAdvisor;
import org.apache.shiro.subject.*;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.*;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.controller.admin.AiProblemHelpAdminController;
import top.hcode.hoj.controller.oj.AiAssistantController;
import top.hcode.hoj.manager.oj.ai.AiAssistantManager;
import top.hcode.hoj.manager.oj.ai.AiCbmCloudManager;
import top.hcode.hoj.manager.oj.ai.AiConversationHistory;
import top.hcode.hoj.manager.oj.ai.AiProblemHelpStore;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiAssistantAuthorizationTest {
    DefaultSecurityManager security; AiAssistantController controller; AiAssistantManager manager;
    AiConversationHistory history; AiCbmCloudManager cbmCloudManager;
    @BeforeEach void setup() {
        security=new DefaultSecurityManager(new AuthorizingRealm() {
            @Override protected AuthenticationInfo doGetAuthenticationInfo(AuthenticationToken token) { return new SimpleAuthenticationInfo(token.getPrincipal(),"test",getName()); }
            @Override protected AuthorizationInfo doGetAuthorizationInfo(PrincipalCollection principals) { SimpleAuthorizationInfo info=new SimpleAuthorizationInfo();if(!"restricted".equals(principals.getPrimaryPrincipal()))info.addStringPermission("submit");if ("admin".equals(principals.getPrimaryPrincipal())) info.addRole("admin");return info; }
        });
        ThreadContext.bind(security);manager=mock(AiAssistantManager.class);
        AiAssistantController target=new AiAssistantController();ReflectionTestUtils.setField(target,"manager",manager);
        history=mock(AiConversationHistory.class);ReflectionTestUtils.setField(target,"history",history);
        cbmCloudManager=mock(AiCbmCloudManager.class);ReflectionTestUtils.setField(target,"cbmCloudManager",cbmCloudManager);
        AuthorizationAttributeSourceAdvisor advisor=new AuthorizationAttributeSourceAdvisor();advisor.setSecurityManager(security);
        ProxyFactory factory=new ProxyFactory(target);factory.setProxyTargetClass(true);factory.addAdvisor(advisor);controller=(AiAssistantController)factory.getProxy();
    }
    @AfterEach void cleanup() { ThreadContext.remove();security.destroy(); }
    void login(String user) { Subject subject=new Subject.Builder(security).buildSubject();subject.login(new UsernamePasswordToken(user,"test"));ThreadContext.bind(subject); }
    @Test void anonymousCannotReadWriteDeleteSettingsOrChat() {
        assertThrows(UnauthenticatedException.class,controller::settings);assertThrows(UnauthenticatedException.class,()->controller.save(null));assertThrows(UnauthenticatedException.class,controller::remove);assertThrows(UnauthenticatedException.class,()->controller.chat(null));assertThrows(UnauthenticatedException.class,()->controller.chatStream(null,null));assertThrows(UnauthenticatedException.class,()->controller.recommendations(null));assertThrows(UnauthenticatedException.class,()->controller.explain(null));verifyNoInteractions(manager);
    }
    @Test void restrictedUserCannotSendPrompts() { login("restricted");assertThrows(UnauthorizedException.class,()->controller.chat(null));assertThrows(UnauthorizedException.class,()->controller.chatStream(null,null));assertThrows(UnauthorizedException.class,()->controller.recommendations(null));assertThrows(UnauthorizedException.class,()->controller.explain(null));verifyNoInteractions(manager); }
    @Test void ordinaryAuthenticatedUserCanReachOwnSettingsAndChatManager() throws Exception {
        login("user");controller.settings();controller.save(null);controller.remove();controller.chat(null);
        javax.servlet.http.HttpServletResponse response = mock(javax.servlet.http.HttpServletResponse.class);
        java.io.StringWriter out = new java.io.StringWriter();
        when(response.getWriter()).thenReturn(new java.io.PrintWriter(out));
        when(history.chat(isNull(), any())).thenReturn(java.util.Collections.singletonMap("content", "ok"));
        controller.chatStream(null, response);
        assertTrue(out.toString().contains("event: done"));
        controller.recommendations(null);controller.explain(null);
        verify(manager).settings();verify(manager).save(null);verify(manager).remove();verify(history).chat(null);verify(history).chat(isNull(), any());verify(manager).recommendations(null);verify(manager).explain(null);
    }

    @Test void allPlanningRoutesAreProtectedByTheActualAdvisor() throws Exception {
        top.hcode.hoj.controller.oj.PlanningController target=new top.hcode.hoj.controller.oj.PlanningController();
        AuthorizationAttributeSourceAdvisor advisor=new AuthorizationAttributeSourceAdvisor();advisor.setSecurityManager(security);
        ProxyFactory factory=new ProxyFactory(target);factory.setProxyTargetClass(true);factory.addAdvisor(advisor);
        Object proxy=factory.getProxy();
        for (boolean restricted:new boolean[]{false,true}) {
            if(restricted) login("restricted");
            for(java.lang.reflect.Method route:target.getClass().getDeclaredMethods()) {
                if(!org.springframework.core.annotation.AnnotatedElementUtils.hasAnnotation(route,org.springframework.web.bind.annotation.RequestMapping.class)) continue;
                Object[] args=new Object[route.getParameterCount()];
                for(int i=0;i<args.length;i++) if(route.getParameterTypes()[i]==int.class) args[i]=1;
                Throwable cause=assertThrows(java.lang.reflect.InvocationTargetException.class,()->route.invoke(proxy,args)).getCause();
                assertTrue(restricted?cause instanceof UnauthorizedException:cause instanceof UnauthenticatedException,route.getName());
            }
        }
    }
    @Test void problemPreviewUsesTheActualMethodAdvisorForAllThreeActorTypes() {
        assertThrows(UnauthenticatedException.class,()->controller.problemContext(null));login("restricted");assertThrows(UnauthorizedException.class,()->controller.problemContext(null));verifyNoInteractions(manager);
        login("user");controller.problemContext(null);verify(manager).problemContext(null);
    }
    @Test void cbmCloudEndpointsRequireAuthAndSubmitPermission() {
        assertThrows(UnauthenticatedException.class, () -> controller.problemCbmCheck(null));
        assertThrows(UnauthenticatedException.class, () -> controller.proactiveFeedback(null));
        login("restricted");
        assertThrows(UnauthorizedException.class, () -> controller.problemCbmCheck(null));
        assertThrows(UnauthorizedException.class, () -> controller.proactiveFeedback(null));
        verifyNoInteractions(cbmCloudManager);
        login("user");
        controller.problemCbmCheck(null);
        controller.proactiveFeedback(null);
        verify(cbmCloudManager).check(null);
        verify(cbmCloudManager).recordFeedback(null);
    }
    @Test void teachingMaterialPublicationRequiresAnAdministratorOnEachMethod() {
        AiProblemHelpStore store = mock(AiProblemHelpStore.class);
        AiProblemHelpAdminController target = new AiProblemHelpAdminController();
        ReflectionTestUtils.setField(target, "store", store);
        AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
        advisor.setSecurityManager(security);
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvisor(advisor);
        AiProblemHelpAdminController admin = (AiProblemHelpAdminController) factory.getProxy();
        assertThrows(UnauthenticatedException.class, () -> admin.preview("P1000"));
        assertThrows(UnauthenticatedException.class, () -> admin.publish(null));
        assertThrows(UnauthenticatedException.class, () -> admin.withdraw("P1000", "hash"));
        login("user");
        assertThrows(UnauthorizedException.class, () -> admin.preview("P1000"));
        assertThrows(UnauthorizedException.class, () -> admin.publish(null));
        assertThrows(UnauthorizedException.class, () -> admin.withdraw("P1000", "hash"));
        verifyNoInteractions(store);
        login("admin");
        admin.preview("P1000"); admin.publish(null); admin.withdraw("P1000", "hash");
        verify(store).preview("P1000");
        verify(store).publish(null);
        verify(store).withdraw("P1000", "hash");
    }
}
