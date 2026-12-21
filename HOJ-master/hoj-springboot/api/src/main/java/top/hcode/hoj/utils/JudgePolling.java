package top.hcode.hoj.utils;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public final class JudgePolling {
    private final CompletableFuture<Void> finished = new CompletableFuture<>();

    public void schedule(ScheduledExecutorService scheduler, Runnable poll, long delay, TimeUnit unit) {
        ScheduledFuture<?> task = scheduler.scheduleWithFixedDelay(() -> {
            if (!finished.isDone()) {
                poll.run();
            }
        }, 0, delay, unit);
        // 首轮可能在调度器返回任务句柄之前就结束。
        finished.thenRun(() -> task.cancel(false));
    }

    public void stop() {
        finished.complete(null);
    }
}
