package top.hcode.hoj.util;

import java.util.concurrent.*;

/**
 * @Author: Himit_ZH
 * @Date: 2021/12/21 12:06
 * @Description:
 */
public class ThreadPoolUtils {

    private static ExecutorService executorService;

    private static final int cpuNum = Runtime.getRuntime().availableProcessors();

    private ThreadPoolUtils() {
        executorService = new ThreadPoolExecutor(
                cpuNum,
                cpuNum,
                3,
                TimeUnit.SECONDS,
                new LinkedBlockingDeque<>(200 * cpuNum),
                Executors.defaultThreadFactory(),
                new ThreadPoolExecutor.CallerRunsPolicy());
    }

    private static class PluginConfigHolder {
        private final static ThreadPoolUtils INSTANCE = new ThreadPoolUtils();
    }

    public static ThreadPoolUtils getInstance() {
        return PluginConfigHolder.INSTANCE;
    }

    public ExecutorService getThreadPool() {
        return executorService;
    }

}