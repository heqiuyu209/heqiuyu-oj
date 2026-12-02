package top.hcode.hoj.manager.oj;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.dao.contest.ContestEntityService;
import top.hcode.hoj.dao.contest.ContestRecordEntityService;
import top.hcode.hoj.dao.contest.ContestRegisterEntityService;
import top.hcode.hoj.pojo.entity.contest.Contest;
import top.hcode.hoj.pojo.entity.contest.ContestRegister;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.validator.ContestValidator;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class ContestAccessTest {
    private static final long CONTEST_ID = 3L;
    private static final String ACCOUNT_RULE = "<prefix>team</prefix><suffix></suffix><start>1</start><end>5</end>";
    private final ContestManager manager = new ContestManager();
    private final ContestRegisterEntityService registrations = mock(ContestRegisterEntityService.class);
    private final ContestRecordEntityService records = mock(ContestRecordEntityService.class);
    private final AccountProfile profile = new AccountProfile();

    @BeforeEach
    void setUp() {
        Subject subject = mock(Subject.class);
        profile.setUid("entrant");
        when(subject.getPrincipal()).thenReturn(profile);
        ThreadContext.bind(subject);

        ContestEntityService contests = mock(ContestEntityService.class);
        when(contests.getById(CONTEST_ID)).thenReturn(new Contest()
                .setVisible(true).setOpenAccountLimit(true).setAccountLimitRule(ACCOUNT_RULE));
        when(registrations.getOne(any(Wrapper.class), eq(false))).thenReturn(new ContestRegister().setId(42L));
        ReflectionTestUtils.setField(manager, "contestEntityService", contests);
        ReflectionTestUtils.setField(manager, "contestRegisterEntityService", registrations);
        ReflectionTestUtils.setField(manager, "contestRecordEntityService", records);
        ReflectionTestUtils.setField(manager, "contestValidator", new ContestValidator());
    }

    @AfterEach
    void clearSubject() {
        ThreadContext.remove();
    }

    @Test
    void ineligibleRegistrationDoesNotChangeRegistrationsOrScoringRecords() throws Exception {
        profile.setUsername("team6");

        assertFalse(manager.getContestAccess(CONTEST_ID).getAccess());

        verify(registrations).getOne(any(Wrapper.class), eq(false));
        verifyNoMoreInteractions(registrations);
        verifyNoInteractions(records);
    }

    @Test
    void eligibleRegistrationStillAllowsAccess() throws Exception {
        profile.setUsername("team3");

        assertTrue(manager.getContestAccess(CONTEST_ID).getAccess());
        verifyNoInteractions(records);
    }
}
