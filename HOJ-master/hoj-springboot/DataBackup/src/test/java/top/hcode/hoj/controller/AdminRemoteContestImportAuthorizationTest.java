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
import top.hcode.hoj.controller.admin.AdminRemoteContestImportController;
import top.hcode.hoj.manager.oj.external.ContestGhostBoardManager;
import top.hcode.hoj.manager.oj.external.RemoteContestImportManager;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class AdminRemoteContestImportAuthorizationTest {
    private DefaultSecurityManager security;
    private AdminRemoteContestImportController controller;
    private RemoteContestImportManager importer;
    private ContestGhostBoardManager ghostBoards;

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
        importer = mock(RemoteContestImportManager.class);
        ghostBoards = mock(ContestGhostBoardManager.class);
        AdminRemoteContestImportController target = new AdminRemoteContestImportController();
        ReflectionTestUtils.setField(target, "importer", importer);
        ReflectionTestUtils.setField(target, "ghostBoards", ghostBoards);
        AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
        advisor.setSecurityManager(security);
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvisor(advisor);
        controller = (AdminRemoteContestImportController) factory.getProxy();
    }

    @AfterEach
    void close() {
        ThreadContext.remove();
        security.destroy();
    }

    private void login(String role) {
        Subject subject = new Subject.Builder(security).buildSubject();
        subject.login(new UsernamePasswordToken(role, "test"));
        ThreadContext.bind(subject);
    }

    @Test
    void rejectsAnonymousAndRegularUsersOnAllMethods() {
        assertThrows(UnauthenticatedException.class, () -> controller.search("XCPCIO", "xian"));
        assertThrows(UnauthenticatedException.class, () -> controller.preview(Collections.emptyMap()));
        assertThrows(UnauthenticatedException.class, () -> controller.importContest(Collections.emptyMap()));
        assertThrows(UnauthenticatedException.class, () -> controller.importGhostBoard(1L, Collections.emptyMap()));
        assertThrows(UnauthenticatedException.class, () -> controller.clearGhostBoard(1L));

        login("default_user");
        assertThrows(UnauthorizedException.class, () -> controller.search("XCPCIO", "xian"));
        assertThrows(UnauthorizedException.class, () -> controller.preview(Collections.emptyMap()));
        assertThrows(UnauthorizedException.class, () -> controller.importContest(Collections.emptyMap()));
        assertThrows(UnauthorizedException.class, () -> controller.importGhostBoard(1L, Collections.emptyMap()));
        assertThrows(UnauthorizedException.class, () -> controller.clearGhostBoard(1L));
        verifyNoInteractions(importer, ghostBoards);
    }

    @Test
    void allowsProblemAdminRoles() {
        for (String role : new String[]{"root", "admin", "problem_admin"}) {
            login(role);
            controller.search("XCPCIO", "xian");
            controller.preview(Collections.singletonMap("contestKey", "icpc/50th/xian"));
            controller.importContest(Collections.singletonMap("contestKey", "icpc/50th/xian"));
            controller.importGhostBoard(10L, Collections.singletonMap("contestKey", "icpc/50th/xian"));
            controller.clearGhostBoard(10L);
        }
        verify(importer, times(3)).search("XCPCIO", "xian");
        verify(importer, times(3)).preview(any());
        verify(importer, times(3)).importContestOrTraining(any());
        verify(ghostBoards, times(3)).importFromXcpcioPath(eq(10L), eq("icpc/50th/xian"));
        verify(ghostBoards, times(3)).clearGhostBoard(10L);
    }
}
