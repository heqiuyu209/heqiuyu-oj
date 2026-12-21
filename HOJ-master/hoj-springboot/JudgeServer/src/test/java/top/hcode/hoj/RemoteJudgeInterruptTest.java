package top.hcode.hoj;

import cn.hutool.core.io.IORuntimeException;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.dao.JudgeEntityService;
import top.hcode.hoj.dao.JudgeServerEntityService;
import top.hcode.hoj.dao.RemoteJudgeAccountEntityService;
import top.hcode.hoj.judge.JudgeContext;
import top.hcode.hoj.remoteJudge.RemoteJudgeToSubmit;
import top.hcode.hoj.remoteJudge.entity.RemoteJudgeDTO;
import top.hcode.hoj.remoteJudge.task.Impl.LibreJudge;
import top.hcode.hoj.service.RemoteJudgeService;
import top.hcode.hoj.service.impl.RemoteJudgeServiceImpl;
import top.hcode.hoj.util.Constants;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RemoteJudgeInterruptTest {
    private final RemoteJudgeServiceImpl release = new RemoteJudgeServiceImpl();

    @AfterEach
    void clearInterrupt() {
        Thread.interrupted();
    }

    @Test
    void accountReleaseStopsWhenInterruptedDuringBackoff() {
        RemoteJudgeAccountEntityService accounts = mock(RemoteJudgeAccountEntityService.class);
        ReflectionTestUtils.setField(release, "remoteJudgeAccountEntityService", accounts);
        when(accounts.update(any(UpdateWrapper.class))).thenReturn(false).thenAnswer(call -> {
            Thread.currentThread().interrupt();
            return false;
        }).thenReturn(true);

        release.changeAccountStatus("GYM", "test");

        assertTrue(Thread.interrupted(), "account release lost interrupt");
        verify(accounts, times(2)).update(any(UpdateWrapper.class));
    }

    @Test
    void alreadyInterruptedServerReleaseStillTriesOnce() {
        JudgeServerEntityService servers = mock(JudgeServerEntityService.class);
        ReflectionTestUtils.setField(release, "judgeServerEntityService", servers);
        when(servers.update(any(UpdateWrapper.class))).thenReturn(false, true);

        Thread.currentThread().interrupt();
        release.changeServerSubmitCFStatus("127.0.0.1", 8088);

        assertTrue(Thread.interrupted());
        verify(servers).update(any(UpdateWrapper.class));
    }

    @Test
    void uninterruptedReleaseRetriesAndStopsAfterSuccess() {
        JudgeServerEntityService servers = mock(JudgeServerEntityService.class);
        ReflectionTestUtils.setField(release, "judgeServerEntityService", servers);
        when(servers.update(any(UpdateWrapper.class))).thenReturn(false, false, true);

        release.changeServerSubmitCFStatus("127.0.0.1", 8088);

        assertFalse(Thread.interrupted());
        verify(servers, times(3)).update(any(UpdateWrapper.class));
    }

    @Test
    void interruptedLoginDoesNotResubmitOrPollAStaleId() {
        AtomicInteger logins = new AtomicInteger();
        LibreJudge strategy = new LibreJudge() {
            @Override
            public void login() {
                logins.incrementAndGet();
                Thread.currentThread().interrupt();
                throw new IORuntimeException("offline");
            }
        };
        strategy.setRemoteJudgeDTO(RemoteJudgeDTO.builder().oj("LIBRE").completeProblemId("1")
                .userCode("test").username("test").judgeId(42L).submitId(99L).cid(3L).build());
        RemoteJudgeToSubmit submit = new RemoteJudgeToSubmit();
        RemoteJudgeService resources = mock(RemoteJudgeService.class);
        JudgeEntityService judges = mock(JudgeEntityService.class);
        JudgeContext context = mock(JudgeContext.class);
        ReflectionTestUtils.setField(submit, "remoteJudgeService", resources);
        ReflectionTestUtils.setField(submit, "judgeEntityService", judges);
        ReflectionTestUtils.setField(submit, "judgeContext", context);

        boolean accepted = submit.process(strategy);

        assertTrue(Thread.interrupted());
        assertEquals(1, logins.get(), "interrupted login retried");
        assertFalse(accepted);
        verify(resources).changeAccountStatus("LIBRE", "test");
        verify(judges).update(any(UpdateWrapper.class));
        verify(context).updateOtherTable(42L, Constants.Judge.STATUS_SYSTEM_ERROR.getStatus(),
                3L, null, null, null, null, null);
    }
}
