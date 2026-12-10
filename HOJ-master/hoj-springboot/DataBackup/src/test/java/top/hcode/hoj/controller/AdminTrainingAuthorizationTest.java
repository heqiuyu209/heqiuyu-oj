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
import top.hcode.hoj.controller.admin.AdminTrainingController;
import top.hcode.hoj.controller.admin.CodeforcesTrainingImportController;
import top.hcode.hoj.manager.oj.external.CodeforcesTrainingImportManager;
import top.hcode.hoj.service.admin.training.AdminTrainingService;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class AdminTrainingAuthorizationTest {
    private DefaultSecurityManager security;
    private AdminTrainingController controller;
    private AdminTrainingService service;
    private CodeforcesTrainingImportController codeforces;
    private CodeforcesTrainingImportManager imports;

    @BeforeEach
    void setup() {
        security = new DefaultSecurityManager(new AuthorizingRealm() {
            @Override
            protected AuthenticationInfo doGetAuthenticationInfo(AuthenticationToken token) {
                return new SimpleAuthenticationInfo(token.getPrincipal(), "test", getName());
            }
            @Override
            protected AuthorizationInfo doGetAuthorizationInfo(PrincipalCollection principals) {
                SimpleAuthorizationInfo info = new SimpleAuthorizationInfo();
                info.addRole((String) principals.getPrimaryPrincipal());
                return info;
            }
        });
        ThreadContext.bind(security);
        service = mock(AdminTrainingService.class);
        AdminTrainingController target = new AdminTrainingController();
        ReflectionTestUtils.setField(target, "adminTrainingService", service);
        controller = authorized(target);
        imports = mock(CodeforcesTrainingImportManager.class);
        codeforces = authorized(new CodeforcesTrainingImportController(imports));
    }

    @SuppressWarnings("unchecked")
    private <T> T authorized(T target) {
        AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
        advisor.setSecurityManager(security);
        ProxyFactory proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        proxy.addAdvisor(advisor);
        return (T) proxy.getProxy();
    }

    @AfterEach
    void cleanup() {
        ThreadContext.remove();
        security.destroy();
    }

    private void login(String role) {
        Subject subject = new Subject.Builder(security).buildSubject();
        subject.login(new UsernamePasswordToken(role, "test"));
        ThreadContext.bind(subject);
    }

    private void denied(Class<? extends Throwable> exception) {
        assertThrows(exception, () -> controller.updateTraining(null));
        assertThrows(exception, () -> controller.changeTrainingStatus(7L, "untrusted", true));
        assertThrows(exception, codeforces::contests);
        assertThrows(exception, () -> codeforces.preview(null));
        assertThrows(exception, () -> codeforces.create(null));
        verifyNoInteractions(service);
        verifyNoInteractions(imports);
    }

    @Test
    void anonymousCannotReachTrainingAdministration() {
        denied(UnauthenticatedException.class);
    }

    @Test
    void studentCannotReachTrainingAdministration() {
        login("default_user");
        denied(UnauthorizedException.class);
    }

    @Test
    void allowedRolesReachTheServiceWhereStoredOwnershipIsChecked() {
        CodeforcesTrainingImportController.ImportRequest request = new CodeforcesTrainingImportController.ImportRequest();
        request.setContestId(4);
        request.setCategoryId(7L);
        for (String role : new String[]{"root", "admin", "problem_admin"}) {
            login(role);
            controller.updateTraining(null);
            controller.changeTrainingStatus(7L, "untrusted", true);
            codeforces.contests();
            codeforces.preview(request);
            codeforces.create(request);
        }
        verify(service, times(3)).updateTraining(null);
        verify(service, times(3)).changeTrainingStatus(7L, "untrusted", true);
        verify(imports, times(3)).contests();
        verify(imports, times(3)).preview(4, null);
        verify(imports, times(3)).create(4, 7L, null);
    }
}
