package top.hcode.hoj.controller;

import org.apache.shiro.authc.AuthenticationInfo;
import org.apache.shiro.authc.AuthenticationToken;
import org.apache.shiro.authz.AuthorizationInfo;
import org.apache.shiro.authz.SimpleAuthorizationInfo;
import org.apache.shiro.authz.UnauthenticatedException;
import org.apache.shiro.mgt.DefaultSecurityManager;
import org.apache.shiro.realm.AuthorizingRealm;
import org.apache.shiro.spring.security.interceptor.AuthorizationAttributeSourceAdvisor;
import org.apache.shiro.subject.PrincipalCollection;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import top.hcode.hoj.controller.group.GroupAnnouncementController;
import top.hcode.hoj.controller.group.GroupContestController;
import top.hcode.hoj.controller.group.GroupDiscussionController;
import top.hcode.hoj.controller.group.GroupMemberController;
import top.hcode.hoj.controller.group.GroupProblemController;
import top.hcode.hoj.controller.group.GroupTrainingController;
import top.hcode.hoj.service.group.announcement.GroupAnnouncementService;
import top.hcode.hoj.service.group.contest.GroupContestAnnouncementService;
import top.hcode.hoj.service.group.contest.GroupContestProblemService;
import top.hcode.hoj.service.group.contest.GroupContestService;
import top.hcode.hoj.service.group.discussion.GroupDiscussionService;
import top.hcode.hoj.service.group.member.GroupMemberService;
import top.hcode.hoj.service.group.problem.GroupProblemService;
import top.hcode.hoj.service.group.training.GroupTrainingProblemService;
import top.hcode.hoj.service.group.training.GroupTrainingService;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class GroupControllersAuthorizationTest {

    @Test
    void everyHandlerMethodInSixGroupControllersRequiresAuthenticationAtMethodLevel() throws Exception {
        DefaultSecurityManager security = new DefaultSecurityManager(new AuthorizingRealm() {
            @Override
            protected AuthenticationInfo doGetAuthenticationInfo(AuthenticationToken token) {
                return null;
            }

            @Override
            protected AuthorizationInfo doGetAuthorizationInfo(PrincipalCollection principals) {
                return new SimpleAuthorizationInfo();
            }
        });
        ThreadContext.bind(security);
        try {
            AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
            advisor.setSecurityManager(security);

            GroupProblemService problemSvc = mock(GroupProblemService.class);
            GroupProblemController problemCtrl = new GroupProblemController();
            ReflectionTestUtils.setField(problemCtrl, "groupProblemService", problemSvc);

            GroupContestService contestSvc = mock(GroupContestService.class);
            GroupContestProblemService contestProbSvc = mock(GroupContestProblemService.class);
            GroupContestAnnouncementService contestAnnSvc = mock(GroupContestAnnouncementService.class);
            GroupContestController contestCtrl = new GroupContestController();
            ReflectionTestUtils.setField(contestCtrl, "groupContestService", contestSvc);
            ReflectionTestUtils.setField(contestCtrl, "groupContestProblemService", contestProbSvc);
            ReflectionTestUtils.setField(contestCtrl, "groupContestAnnouncementService", contestAnnSvc);

            GroupTrainingService trainingSvc = mock(GroupTrainingService.class);
            GroupTrainingProblemService trainingProbSvc = mock(GroupTrainingProblemService.class);
            GroupTrainingController trainingCtrl = new GroupTrainingController();
            ReflectionTestUtils.setField(trainingCtrl, "groupTrainingService", trainingSvc);
            ReflectionTestUtils.setField(trainingCtrl, "groupTrainingProblemService", trainingProbSvc);

            GroupAnnouncementService annSvc = mock(GroupAnnouncementService.class);
            GroupAnnouncementController annCtrl = new GroupAnnouncementController();
            ReflectionTestUtils.setField(annCtrl, "groupAnnouncementService", annSvc);

            GroupDiscussionService discSvc = mock(GroupDiscussionService.class);
            GroupDiscussionController discCtrl = new GroupDiscussionController();
            ReflectionTestUtils.setField(discCtrl, "groupDiscussionService", discSvc);

            GroupMemberService memberSvc = mock(GroupMemberService.class);
            GroupMemberController memberCtrl = new GroupMemberController();
            ReflectionTestUtils.setField(memberCtrl, "groupMemberService", memberSvc);

            List<Object> targets = Arrays.asList(problemCtrl, contestCtrl, trainingCtrl, annCtrl, discCtrl, memberCtrl);
            int verifiedHandlers = 0;
            for (Object target : targets) {
                ProxyFactory factory = new ProxyFactory(target);
                factory.setProxyTargetClass(true);
                factory.addAdvisor(advisor);
                Object proxy = factory.getProxy();
                for (Method method : target.getClass().getDeclaredMethods()) {
                    if (!isHandlerMethod(method)) continue;
                    Method proxyMethod = proxy.getClass().getMethod(method.getName(), method.getParameterTypes());
                    Object[] args = new Object[method.getParameterCount()];
                    Throwable thrown = null;
                    try {
                        proxyMethod.invoke(proxy, args);
                    } catch (InvocationTargetException e) {
                        thrown = e.getCause();
                    }
                    assertTrue(thrown instanceof UnauthenticatedException,
                            target.getClass().getSimpleName() + "." + method.getName() + " should throw UnauthenticatedException, got " + thrown);
                    verifiedHandlers++;
                }
            }
            assertEquals(58, verifiedHandlers);
            verifyNoInteractions(problemSvc, contestSvc, contestProbSvc, contestAnnSvc,
                    trainingSvc, trainingProbSvc, annSvc, discSvc, memberSvc);
        } finally {
            ThreadContext.remove();
            security.destroy();
        }
    }

    private static boolean isHandlerMethod(Method method) {
        return method.isAnnotationPresent(GetMapping.class)
                || method.isAnnotationPresent(PostMapping.class)
                || method.isAnnotationPresent(PutMapping.class)
                || method.isAnnotationPresent(DeleteMapping.class);
    }
}
