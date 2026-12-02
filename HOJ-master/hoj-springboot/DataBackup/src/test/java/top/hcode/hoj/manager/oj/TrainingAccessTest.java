package top.hcode.hoj.manager.oj;

import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.common.exception.StatusAccessDeniedException;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.common.exception.StatusForbiddenException;
import top.hcode.hoj.dao.training.TrainingEntityService;
import top.hcode.hoj.dao.training.TrainingRegisterEntityService;
import top.hcode.hoj.pojo.entity.training.Training;
import top.hcode.hoj.pojo.entity.training.TrainingRegister;
import top.hcode.hoj.pojo.vo.AccessVO;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.validator.GroupValidator;
import top.hcode.hoj.validator.TrainingValidator;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TrainingAccessTest {
    private final TrainingManager manager = new TrainingManager();
    private final TrainingValidator validator = new TrainingValidator();
    private final TrainingEntityService trainings = mock(TrainingEntityService.class);
    private final TrainingRegisterEntityService registrations = mock(TrainingRegisterEntityService.class);
    private final GroupValidator groups = mock(GroupValidator.class);
    private final Subject subject = mock(Subject.class);
    private final Training training = new Training().setId(1L).setStatus(true).setIsGroup(false)
            .setAuthor("owner").setAuth("Private");
    private final AccountProfile student = new AccountProfile();

    @BeforeEach
    void setUp() {
        student.setUid("student-id");
        student.setUsername("student");
        when(subject.getPrincipal()).thenReturn(student);
        ThreadContext.bind(subject);
        when(trainings.getById(1L)).thenReturn(training);
        ReflectionTestUtils.setField(manager, "trainingEntityService", trainings);
        ReflectionTestUtils.setField(manager, "trainingValidator", validator);
        ReflectionTestUtils.setField(validator, "trainingRegisterEntityService", registrations);
        ReflectionTestUtils.setField(validator, "groupValidator", groups);
    }

    @AfterEach
    void tearDown() {
        ThreadContext.unbindSubject();
    }

    @Test
    void privateStatusAndProtectedOperationsDistinguishPasswordFromBan() throws Exception {
        assertDenied("PASSWORD_REQUIRED");
        assertThrows(StatusAccessDeniedException.class, () -> validator.validateTrainingAuth(training));

        TrainingRegister registration = new TrainingRegister().setStatus(false);
        when(registrations.getOne(any(), eq(false))).thenReturn(registration);
        assertDenied("REGISTRATION_DISABLED");
        assertThrows(StatusForbiddenException.class, () -> validator.validateTrainingAuth(training));

        registration.setStatus(true);
        assertAllowed();
        assertDoesNotThrow(() -> validator.validateTrainingAuth(training));
    }

    @Test
    void publicTrainingOwnerAndSiteRootDoNotNeedARegistration() throws Exception {
        training.setAuth("Public");
        assertAllowed();

        training.setAuth("Private").setAuthor("student");
        assertAllowed();

        training.setAuthor("owner").setIsGroup(true).setGid(5L);
        when(subject.hasRole("root")).thenReturn(true);
        assertAllowed();
        verifyNoInteractions(groups, registrations);
    }

    @Test
    void teamMembershipIsCheckedBeforeRegistrationAndTeamRootHasAccess() throws Exception {
        training.setIsGroup(true).setGid(5L);
        assertDenied("GROUP_MEMBERSHIP_REQUIRED");
        assertThrows(StatusForbiddenException.class, () -> validator.validateTrainingAuth(training));
        verifyNoInteractions(registrations);

        when(groups.isGroupMember("student-id", 5L)).thenReturn(true);
        when(groups.isGroupRoot("student-id", 5L)).thenReturn(true);
        assertAllowed();
        assertDoesNotThrow(() -> validator.validateTrainingAuth(training));
        verifyNoInteractions(registrations);
    }

    @Test
    void hiddenAndMissingTrainingsFailBeforeCheckingRegistration() {
        training.setStatus(false);

        assertThrows(StatusFailException.class, () -> manager.getTrainingAccess(1L));
        assertThrows(StatusFailException.class, () -> manager.getTrainingAccess(2L));
        verifyNoInteractions(groups, registrations);
    }

    private void assertAllowed() throws Exception {
        AccessVO result = manager.getTrainingAccess(1L);
        assertTrue(result.getAccess());
        assertNull(result.getReason());
    }

    private void assertDenied(String reason) throws Exception {
        AccessVO result = manager.getTrainingAccess(1L);
        assertFalse(result.getAccess());
        assertEquals(reason, result.getReason());
    }
}
