package top.hcode.hoj.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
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
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.controller.admin.AdminGroupProblemController;
import top.hcode.hoj.dao.problem.ProblemEntityService;
import top.hcode.hoj.manager.admin.problem.AdminGroupProblemManager;
import top.hcode.hoj.pojo.dto.ChangeGroupProblemProgressDTO;
import top.hcode.hoj.pojo.entity.problem.Problem;
import top.hcode.hoj.service.admin.problem.AdminGroupProblemService;
import top.hcode.hoj.shiro.AccountProfile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AdminGroupProblemAuthorizationTest {
    private DefaultSecurityManager security;
    private AdminGroupProblemService service;
    private AdminGroupProblemController controller;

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
                if ("root".equals(principal.getUid()) || "problem_admin".equals(principal.getUid())) {
                    info.addRole(principal.getUid());
                } else {
                    info.addRole("default_user");
                }
                return info;
            }
        });
        ThreadContext.bind(security);
        service = mock(AdminGroupProblemService.class);
        AdminGroupProblemController target = new AdminGroupProblemController();
        ReflectionTestUtils.setField(target, "adminGroupProblemService", service);
        AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
        advisor.setSecurityManager(security);
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvisor(advisor);
        controller = (AdminGroupProblemController) factory.getProxy();
    }

    @AfterEach
    void cleanup() {
        ThreadContext.remove();
        security.destroy();
    }

    @Test
    void rejectsUnauthenticatedRequests() {
        ChangeGroupProblemProgressDTO dto = new ChangeGroupProblemProgressDTO();
        dto.setPid(1L);
        dto.setProgress(2);
        assertThrows(UnauthenticatedException.class, () -> controller.getProblemList(1, 10, null, null));
        assertThrows(UnauthenticatedException.class, () -> controller.changeProgress(dto));
        verifyNoInteractions(service);
    }

    @Test
    void rejectsRegularUsers() {
        bind("student");
        ChangeGroupProblemProgressDTO dto = new ChangeGroupProblemProgressDTO();
        dto.setPid(1L);
        dto.setProgress(2);
        assertThrows(UnauthorizedException.class, () -> controller.getProblemList(1, 10, null, null));
        assertThrows(UnauthorizedException.class, () -> controller.changeProgress(dto));
        verifyNoInteractions(service);
    }

    @Test
    void allowsRootAndProblemAdmin() {
        CommonResult<IPage<Problem>> listRes = CommonResult.successResponse(new Page<>());
        CommonResult<Void> changeRes = CommonResult.successResponse();
        ChangeGroupProblemProgressDTO dto = new ChangeGroupProblemProgressDTO();
        dto.setPid(1L);
        dto.setProgress(2);
        when(service.getProblemList(1, 10, null, null)).thenReturn(listRes);
        when(service.changeProgress(dto)).thenReturn(changeRes);

        bind("problem_admin");
        assertEquals(listRes, controller.getProblemList(1, 10, null, null));
        assertEquals(changeRes, controller.changeProgress(dto));

        bind("root");
        assertEquals(listRes, controller.getProblemList(1, 10, null, null));
        assertEquals(changeRes, controller.changeProgress(dto));
        verify(service, org.mockito.Mockito.times(2)).getProblemList(1, 10, null, null);
        verify(service, org.mockito.Mockito.times(2)).changeProgress(dto);
    }

    @Test
    @SuppressWarnings("unchecked")
    void managerRejectsNonGroupProblem() {
        ProblemEntityService problemEntityService = mock(ProblemEntityService.class);
        AdminGroupProblemManager manager = new AdminGroupProblemManager();
        ReflectionTestUtils.setField(manager, "problemEntityService", problemEntityService);

        Problem publicProblem = new Problem();
        publicProblem.setId(42L);
        publicProblem.setGid(null);
        when(problemEntityService.getOne(any(QueryWrapper.class))).thenReturn(publicProblem);

        ChangeGroupProblemProgressDTO dto = new ChangeGroupProblemProgressDTO();
        dto.setPid(42L);
        dto.setProgress(2);
        assertThrows(StatusFailException.class, () -> manager.changeProgress(dto));
    }

    private void bind(String uid) {
        AccountProfile profile = new AccountProfile();
        profile.setUid(uid);
        Subject subject = new Subject.Builder(security)
                .principals(new SimplePrincipalCollection(profile, "test"))
                .authenticated(true)
                .buildSubject();
        ThreadContext.bind(subject);
    }
}
