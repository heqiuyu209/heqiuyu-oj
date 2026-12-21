package top.hcode.hoj;

import org.junit.jupiter.api.Test;
import top.hcode.hoj.utils.JudgePolling;

import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class JudgePollingTest {
    @Test
    void completionBeforeSchedulerReturnsStillStopsTheTask() {
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        ScheduledFuture<?> task = mock(ScheduledFuture.class);
        doAnswer(call -> {
            Runnable first = call.getArgument(0);
            first.run();
            return task;
        }).when(scheduler).scheduleWithFixedDelay(any(Runnable.class), eq(0L), eq(3L), eq(TimeUnit.SECONDS));

        JudgePolling polling = new JudgePolling();
        polling.schedule(scheduler, polling::stop, 3, TimeUnit.SECONDS);

        verify(task).cancel(false);
    }

    @Test
    void pendingTasksRepeatUntilCompletionWithoutInterruptingTheWorker() {
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        ScheduledFuture<?> task = mock(ScheduledFuture.class);
        AtomicReference<Runnable> tick = new AtomicReference<>();
        doAnswer(call -> {
            tick.set(call.getArgument(0));
            return task;
        }).when(scheduler).scheduleWithFixedDelay(any(Runnable.class), eq(0L), eq(2500L), eq(TimeUnit.MILLISECONDS));
        JudgePolling polling = new JudgePolling();
        AtomicInteger calls = new AtomicInteger();
        polling.schedule(scheduler, () -> {
            if (calls.incrementAndGet() == 2) polling.stop();
        }, 2500, TimeUnit.MILLISECONDS);

        tick.get().run();
        verifyNoInteractions(task);
        tick.get().run();
        tick.get().run();

        verify(task).cancel(false);
        assertEquals(2, calls.get());
    }
}
