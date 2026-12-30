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
import top.hcode.hoj.controller.admin.AtCoderRemoteSourceController;
import top.hcode.hoj.manager.oj.external.AtCoderCatalogManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AtCoderRemoteSourceAuthorizationTest {
    DefaultSecurityManager security;AtCoderRemoteSourceController controller;AtCoderCatalogManager catalogue;
    @BeforeEach void setup(){
        security=new DefaultSecurityManager(new AuthorizingRealm(){
            @Override protected AuthenticationInfo doGetAuthenticationInfo(AuthenticationToken t){return new SimpleAuthenticationInfo(t.getPrincipal(),"test",getName());}
            @Override protected AuthorizationInfo doGetAuthorizationInfo(PrincipalCollection p){SimpleAuthorizationInfo info=new SimpleAuthorizationInfo();info.addRole(p.getPrimaryPrincipal().toString());return info;}
        });ThreadContext.bind(security);catalogue=mock(AtCoderCatalogManager.class);
        AtCoderRemoteSourceController target=new AtCoderRemoteSourceController();ReflectionTestUtils.setField(target,"catalogue",catalogue);
        AuthorizationAttributeSourceAdvisor advisor=new AuthorizationAttributeSourceAdvisor();advisor.setSecurityManager(security);ProxyFactory factory=new ProxyFactory(target);factory.setProxyTargetClass(true);factory.addAdvisor(advisor);controller=(AtCoderRemoteSourceController)factory.getProxy();
    }
    @AfterEach void close(){ThreadContext.remove();security.destroy();}
    void login(String role){Subject subject=new Subject.Builder(security).buildSubject();subject.login(new UsernamePasswordToken(role,"test"));ThreadContext.bind(subject);}
    @Test void anonymousAndOrdinaryUsersCannotUseAnySourceOperation(){
        assertThrows(UnauthenticatedException.class,()->controller.list(1,null,null,null,null));
        assertThrows(UnauthenticatedException.class,controller::sync);
        login("default_user");
        assertThrows(UnauthorizedException.class,()->controller.list(1,null,null,null,null));
        assertThrows(UnauthorizedException.class,controller::sync);
        verifyNoInteractions(catalogue);
    }
    @Test void allExistingProblemAdministrationRolesCanUseSourceOperations(){
        for(String role:new String[]{"admin","root","problem_admin"}){
            login(role);
            controller.list(1,null,null,null,null);
            controller.sync();
        }
        verify(catalogue,times(3)).list(1,null,null,null,null);
        verify(catalogue,times(3)).requestSync();
    }
}
