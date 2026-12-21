package top.hcode.hoj.utils;

import java.util.function.BooleanSupplier;

public final class JudgeRelease {
    private static final int MAX_RETRIES = 8;
    private static final int RETRY_DELAY_MILLIS = 300;

    private JudgeRelease() {
    }

    public static boolean run(BooleanSupplier update) {
        return persist(update) || retry(update);
    }

    public static boolean persist(BooleanSupplier write) {
        // Druid 取连接时会消耗中断并拒绝写入。仅在必要的收尾操作期间暂存已有中断。
        boolean interrupted = Thread.interrupted();
        try {
            return write.getAsBoolean();
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public static boolean retry(BooleanSupplier update) {
        for (int retry = 0; retry < MAX_RETRIES; retry++) {
            if (retry > 0) {
                try {
                    Thread.sleep(RETRY_DELAY_MILLIS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
            if (Thread.currentThread().isInterrupted()) {
                return false;
            }
            if (update.getAsBoolean()) {
                return true;
            }
        }
        return false;
    }
}
