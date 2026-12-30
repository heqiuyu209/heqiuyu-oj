package top.hcode.hoj.controller;

import org.apache.shiro.authc.AuthenticationInfo;
import org.apache.shiro.authc.AuthenticationToken;
import org.apache.shiro.authc.SimpleAuthenticationInfo;
import org.apache.shiro.authc.UsernamePasswordToken;
import org.apache.shiro.authz.AuthorizationInfo;
import org.apache.shiro.authz.SimpleAuthorizationInfo;
import org.apache.shiro.authz.UnauthenticatedException;
import org.apache.shiro.authz.UnauthorizedException;
import org.apache.shiro.mgt.DefaultSecurityManager;
import org.apache.shiro.realm.AuthorizingRealm;
import org.apache.shiro.spring.security.interceptor.AuthorizationAttributeSourceAdvisor;
import org.apache.shiro.subject.PrincipalCollection;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.controller.admin.AdminRemoteStatementController;
import top.hcode.hoj.manager.oj.external.RemoteStatementManager;
import top.hcode.hoj.pojo.dto.RemoteStatementDTO;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class AdminRemoteStatementAuthorizationTest {
    DefaultSecurityManager security;
    AdminRemoteStatementController controller;
    RemoteStatementManager statements;

    @BeforeEach
    void setup() {
        security = new DefaultSecurityManager(new AuthorizingRealm() {
            @Override
            protected AuthenticationInfo doGetAuthenticationInfo(AuthenticationToken t) {
                return new SimpleAuthenticationInfo(t.getPrincipal(), "test", getName());
            }

            @Override
            protected AuthorizationInfo doGetAuthorizationInfo(PrincipalCollection p) {
                SimpleAuthorizationInfo info = new SimpleAuthorizationInfo();
                info.addRole(p.getPrimaryPrincipal().toString());
                return info;
            }
        });
        ThreadContext.bind(security);
        statements = mock(RemoteStatementManager.class);
        AdminRemoteStatementController target = new AdminRemoteStatementController();
        ReflectionTestUtils.setField(target, "statements", statements);
        AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
        advisor.setSecurityManager(security);
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvisor(advisor);
        controller = (AdminRemoteStatementController) factory.getProxy();
    }

    @AfterEach
    void close() {
        ThreadContext.remove();
        security.destroy();
    }

    void login(String role) {
        Subject subject = new Subject.Builder(security).buildSubject();
        subject.login(new UsernamePasswordToken(role, "test"));
        ThreadContext.bind(subject);
    }

    @Test
    void anonymousAndOrdinaryUsersCannotUseAnyStatementOperation() {
        RemoteStatementDTO dto = new RemoteStatementDTO();
        assertThrows(UnauthenticatedException.class, () -> controller.statement("cf:contest:2290:A"));
        assertThrows(UnauthenticatedException.class, () -> controller.english(dto));
        assertThrows(UnauthenticatedException.class, () -> controller.chinese(dto));
        assertThrows(UnauthenticatedException.class, () -> controller.request(dto));
        assertThrows(UnauthenticatedException.class, () -> controller.refresh(dto));

        login("default_user");
        assertThrows(UnauthorizedException.class, () -> controller.statement("cf:contest:2290:A"));
        assertThrows(UnauthorizedException.class, () -> controller.english(dto));
        assertThrows(UnauthorizedException.class, () -> controller.chinese(dto));
        assertThrows(UnauthorizedException.class, () -> controller.request(dto));
        assertThrows(UnauthorizedException.class, () -> controller.refresh(dto));
        verifyNoInteractions(statements);
    }

    @Test
    void allowsProblemAdminRolesAndPreservesNowCoderLanguageDirection() {
        for (String role : new String[]{"root", "admin", "problem_admin"}) {
            login(role);
            controller.statement("cf:contest:2290:A");

            RemoteStatementDTO cfDto = new RemoteStatementDTO();
            cfDto.setProblemKey("cf:contest:2290:A");
            controller.english(cfDto);
            controller.chinese(cfDto);

            RemoteStatementDTO ncDto = new RemoteStatementDTO();
            ncDto.setProblemKey("nowcoder:acm:6");
            controller.chinese(ncDto);
            controller.english(ncDto);

            RemoteStatementDTO acDto = new RemoteStatementDTO();
            acDto.setProblemKey("atcoder:task:abc489_a");
            acDto.setAutoRefresh(true);
            controller.request(acDto);
            controller.refresh(acDto);

            RemoteStatementDTO ncFetch = new RemoteStatementDTO();
            ncFetch.setProblemKey("nowcoder:acm:6");
            ncFetch.setAutoRefresh(false);
            controller.request(ncFetch);
            controller.refresh(ncFetch);
        }
        verify(statements, times(3)).adminView("cf:contest:2290:A");
        verify(statements, times(3)).save(argThat(d -> "cf:contest:2290:A".equals(d.getProblemKey())), eq(false));
        verify(statements, times(3)).save(argThat(d -> "cf:contest:2290:A".equals(d.getProblemKey())), eq(true));
        verify(statements, times(3)).save(argThat(d -> "nowcoder:acm:6".equals(d.getProblemKey())), eq(false));
        verify(statements, times(3)).save(argThat(d -> "nowcoder:acm:6".equals(d.getProblemKey())), eq(true));
        verify(statements, times(3)).request("atcoder:task:abc489_a");
        verify(statements, times(3)).refresh("atcoder:task:abc489_a", true);
        verify(statements, times(3)).request("nowcoder:acm:6");
        verify(statements, times(3)).refresh("nowcoder:acm:6", false);
    }

    @Test
    void rejectsDirectFetchAndRefreshForCloudflareProtectedPlatforms() {
        login("admin");
        for (String key : new String[]{"cf:contest:2290:A", "qoj:problem:1234"}) {
            RemoteStatementDTO dto = new RemoteStatementDTO();
            dto.setProblemKey(key);
            dto.setAutoRefresh(true);
            CommonResult<Map<String, Object>> imp = controller.request(dto);
            CommonResult<Map<String, Object>> ref = controller.refresh(dto);
            assertEquals(400, imp.getStatus());
            assertEquals(400, ref.getStatus());
        }
        verifyNoInteractions(statements);
    }
}
