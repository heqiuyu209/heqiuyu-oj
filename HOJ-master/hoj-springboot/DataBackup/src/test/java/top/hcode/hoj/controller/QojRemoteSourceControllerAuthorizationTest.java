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
import top.hcode.hoj.controller.admin.QojRemoteSourceController;
import top.hcode.hoj.manager.oj.external.QojCatalogManager;
import top.hcode.hoj.manager.oj.external.RemoteStatementManager;
import top.hcode.hoj.pojo.dto.RemoteStatementDTO;
import top.hcode.hoj.shiro.AccountProfile;

import java.util.Collections;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class QojRemoteSourceControllerAuthorizationTest {
    private DefaultSecurityManager security;
    private QojCatalogManager catalog;
    private RemoteStatementManager statements;
    private QojRemoteSourceController controller;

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
                info.addRole(principal.getUid());
                return info;
            }
        });
        ThreadContext.bind(security);
        catalog = mock(QojCatalogManager.class);
        statements = mock(RemoteStatementManager.class);
        QojRemoteSourceController target = new QojRemoteSourceController();
        ReflectionTestUtils.setField(target, "qojCatalogManager", catalog);
        ReflectionTestUtils.setField(target, "remoteStatementManager", statements);
        AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
        advisor.setSecurityManager(security);
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvisor(advisor);
        controller = (QojRemoteSourceController) factory.getProxy();
    }

    @AfterEach
    void cleanup() {
        ThreadContext.remove();
        security.destroy();
    }

    @Test
    void rejectsUnauthenticatedAndRegularUsersOnAllMethods() {
        RemoteStatementDTO dto = new RemoteStatementDTO();
        assertThrows(UnauthenticatedException.class, () -> controller.list(1, null, null));
        assertThrows(UnauthenticatedException.class, () -> controller.register(Collections.emptyMap()));
        assertThrows(UnauthenticatedException.class, () -> controller.previewHtml(Collections.emptyMap()));
        assertThrows(UnauthenticatedException.class, () -> controller.importTraining(Collections.emptyMap()));
        assertThrows(UnauthenticatedException.class, () -> controller.statements("qoj:problem:1"));
        assertThrows(UnauthenticatedException.class, () -> controller.saveEnglish(dto));
        assertThrows(UnauthenticatedException.class, () -> controller.saveChinese(dto));

        bind("default_user");
        assertThrows(UnauthorizedException.class, () -> controller.list(1, null, null));
        assertThrows(UnauthorizedException.class, () -> controller.register(Collections.emptyMap()));
        assertThrows(UnauthorizedException.class, () -> controller.previewHtml(Collections.emptyMap()));
        assertThrows(UnauthorizedException.class, () -> controller.importTraining(Collections.emptyMap()));
        assertThrows(UnauthorizedException.class, () -> controller.statements("qoj:problem:1"));
        assertThrows(UnauthorizedException.class, () -> controller.saveEnglish(dto));
        assertThrows(UnauthorizedException.class, () -> controller.saveChinese(dto));
        verifyNoInteractions(catalog, statements);
    }

    @Test
    void allowsRootAdminAndProblemAdmin() {
        Map<String, Object> ok = Collections.singletonMap("ok", true);
        when(catalog.list(1, null, null)).thenReturn(ok);
        when(catalog.register(any(), any(), any())).thenReturn(ok);
        when(catalog.previewHtml(any(), any())).thenReturn(ok);
        when(catalog.importTraining(any(), any(), any(), any())).thenReturn(ok);
        when(statements.adminView("qoj:problem:1")).thenReturn(ok);
        when(statements.save(any(), eq(false))).thenReturn(ok);
        when(statements.save(any(), eq(true))).thenReturn(ok);

        for (String role : new String[]{"root", "admin", "problem_admin"}) {
            bind(role);
            CommonResult<Map<String, Object>> listRes = controller.list(1, null, null);
            assertEquals(ok, listRes.getData());
            assertEquals(ok, controller.register(Collections.singletonMap("input", "1")).getData());
            assertEquals(ok, controller.previewHtml(Collections.emptyMap()).getData());
            assertEquals(ok, controller.importTraining(Collections.singletonMap("title", "T")).getData());
            assertEquals(ok, controller.statements("qoj:problem:1").getData());
            assertEquals(ok, controller.saveEnglish(new RemoteStatementDTO()).getData());
            assertEquals(ok, controller.saveChinese(new RemoteStatementDTO()).getData());
        }
    }

    private void bind(String role) {
        AccountProfile profile = new AccountProfile();
        profile.setUid(role);
        Subject subject = new Subject.Builder(security)
                .principals(new SimplePrincipalCollection(profile, "qoj-test"))
                .authenticated(true)
                .buildSubject();
        ThreadContext.bind(subject);
    }
}
