package top.hcode.hoj.judge;

import com.alibaba.druid.pool.DruidDataSource;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.dao.judge.JudgeServerEntityService;
import top.hcode.hoj.dao.judge.impl.RemoteJudgeAccountEntityServiceImpl;
import top.hcode.hoj.utils.JudgeRelease;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DispatcherInterruptTest {
    private final Dispatcher dispatcher = new Dispatcher();

    @AfterEach
    void clearInterrupt() {
        Thread.interrupted();
    }

    @Test
    void interruptedAccountReleaseStopsRetrying() {
        RemoteJudgeAccountEntityServiceImpl accounts = mock(RemoteJudgeAccountEntityServiceImpl.class);
        ReflectionTestUtils.setField(dispatcher, "remoteJudgeAccountService", accounts);
        when(accounts.update(any(UpdateWrapper.class))).thenReturn(false).thenAnswer(call -> {
            Thread.currentThread().interrupt();
            return false;
        }).thenReturn(true);

        dispatcher.changeAccountStatus("GYM", "test");

        assertTrue(Thread.interrupted(), "dispatcher lost interrupt");
        verify(accounts, times(2)).update(any(UpdateWrapper.class));
    }

    @Test
    void interruptedCleanupStillReleasesBothServerResourcesOnce() {
        JudgeServerEntityService servers = mock(JudgeServerEntityService.class);
        ReflectionTestUtils.setField(dispatcher, "judgeServerEntityService", servers);
        when(servers.update(any(UpdateWrapper.class))).thenReturn(false, false, true);

        Thread.currentThread().interrupt();
        dispatcher.releaseJudgeServer(1);
        dispatcher.changeServerSubmitCFStatus("127.0.0.1", 8088);

        assertTrue(Thread.interrupted());
        verify(servers, times(2)).update(any(UpdateWrapper.class));
    }

    @Test
    void interruptedReleaseReachesDatabaseOnceAndRestoresInterrupt() throws Exception {
        try (DruidDataSource pool = new DruidDataSource()) {
            pool.setUrl("jdbc:h2:mem:slot");
            pool.setInitialSize(1);
            pool.setValidationQuery("SELECT 1");
            pool.setMaxWait(1500);
            pool.init();
            JdbcTemplate jdbc = new JdbcTemplate(pool);
            jdbc.execute("CREATE TABLE slot (n INT)");
            jdbc.update("INSERT INTO slot VALUES (1)");
            JudgeServerEntityService servers = mock(JudgeServerEntityService.class);
            when(servers.update(any(UpdateWrapper.class))).thenAnswer(call -> jdbc.update("UPDATE slot SET n=n-1") == 1);
            ReflectionTestUtils.setField(dispatcher, "judgeServerEntityService", servers);
            Thread.currentThread().interrupt();

            dispatcher.releaseJudgeServer(1);

            assertTrue(Thread.interrupted());
            assertEquals(0, jdbc.queryForObject("SELECT n FROM slot", Integer.class).intValue());
        }
    }

    @Test
    void failedReleaseRestoresInterruptWithoutReplayingAnUncertainWrite() {
        IllegalStateException failure = new IllegalStateException();
        Thread.currentThread().interrupt();
        assertSame(failure, assertThrows(IllegalStateException.class, () -> JudgeRelease.run(() -> {
            assertFalse(Thread.currentThread().isInterrupted());
            throw failure;
        })));
        assertTrue(Thread.interrupted());
    }
}
