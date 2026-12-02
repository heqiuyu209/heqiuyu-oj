package top.hcode.hoj.service.oj;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.dao.group.GroupEntityService;
import top.hcode.hoj.dao.problem.ProblemEntityService;
import top.hcode.hoj.manager.oj.CommonManager;
import top.hcode.hoj.pojo.entity.group.Group;
import top.hcode.hoj.pojo.entity.problem.Problem;
import top.hcode.hoj.service.oj.impl.CommonServiceImpl;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.utils.Constants.ProblemAuth;
import top.hcode.hoj.validator.GroupValidator;
import top.hcode.hoj.validator.ProblemValidator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ProblemMetadataAccessTest {
    private static final long PID = 12L;
    private static final long GROUP = 4L;
    private final Subject subject = mock(Subject.class);
    private final CommonManager metadata = mock(CommonManager.class);
    private final GroupValidator memberships = mock(GroupValidator.class);
    private final GroupEntityService groups = mock(GroupEntityService.class);
    private final Problem stored = new Problem().setAuth(ProblemAuth.PUBLIC.getAuth()).setAuthor("author");
    private final CommonServiceImpl service = new CommonServiceImpl();

    @BeforeEach
    void setUp() {
        ProblemEntityService problems = mock(ProblemEntityService.class);
        when(problems.getOne(any(Wrapper.class), eq(false))).thenReturn(stored);
        when(groups.getById(GROUP)).thenReturn(new Group().setStatus(0));
        ProblemValidator access = new ProblemValidator();
        ReflectionTestUtils.setField(access, "groupEntityService", groups);
        ReflectionTestUtils.setField(access, "groupValidator", memberships);
        ReflectionTestUtils.setField(service, "problemValidator", access);
        ReflectionTestUtils.setField(service, "problemEntityService", problems);
        ReflectionTestUtils.setField(service, "commonManager", metadata);
        ThreadContext.bind(subject);
    }

    @AfterEach
    void tearDown() {
        ThreadContext.remove();
    }

    @Test
    void publicMetadataAndSiteLanguageDirectoryRemainAvailableAnonymously() {
        assertEquals(200, service.getProblemTags(PID).getStatus().intValue());
        assertEquals(200, service.getLanguages(null, true).getStatus().intValue());
    }

    @Test
    void restrictedProblemMetadataIsCheckedAtEveryEntryPoint() {
        stored.setAuth(ProblemAuth.CONTEST.getAuth());

        assertEquals(403, service.getProblemTags(PID).getStatus().intValue());
        assertEquals(403, service.getLanguages(PID, false).getStatus().intValue());
        assertEquals(403, service.getProblemLanguages(PID).getStatus().intValue());
        assertEquals(403, service.getProblemCodeTemplate(PID).getStatus().intValue());
        verifyNoInteractions(metadata);
    }

    @Test
    void teamProblemMetadataFollowsMembershipVisibilityAndEditingRights() {
        stored.setIsGroup(true).setGid(GROUP);
        signIn("member");
        assertEquals(403, service.getProblemTags(PID).getStatus().intValue());

        when(memberships.isGroupMember("member", GROUP)).thenReturn(true);
        assertEquals(200, service.getProblemTags(PID).getStatus().intValue());

        stored.setAuth(ProblemAuth.PRIVATE.getAuth());
        assertEquals(403, service.getProblemCodeTemplate(PID).getStatus().intValue());

        signIn("author");
        assertEquals(200, service.getProblemCodeTemplate(PID).getStatus().intValue());
    }

    @Test
    void siteProblemMaintainerCanLoadDraftTemplates() {
        stored.setAuth(ProblemAuth.PRIVATE.getAuth());
        signIn("maintainer");
        when(subject.hasRole("problem_admin")).thenReturn(true);
        assertEquals(200, service.getProblemCodeTemplate(PID).getStatus().intValue());
    }

    private void signIn(String username) {
        AccountProfile profile = new AccountProfile();
        profile.setUid(username);
        profile.setUsername(username);
        when(subject.getPrincipal()).thenReturn(profile);
    }
}
