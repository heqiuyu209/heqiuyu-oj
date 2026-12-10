package top.hcode.learningworker;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.*;

class PlanningWorkerLoggingTest {
    private Level prevRoot;
    private Level prevRedis;
    private Level prevWire;
    private Level prevHeaders;

    @BeforeEach
    void captureLevels() {
        LoggerContext ctx = loggerContext();
        if (ctx == null) return;
        prevRoot = ctx.getLogger(Logger.ROOT_LOGGER_NAME).getLevel();
        prevRedis = ctx.getLogger("org.springframework.data.redis").getLevel();
        prevWire = ctx.getLogger("org.apache.http.wire").getLevel();
        prevHeaders = ctx.getLogger("org.apache.http.headers").getLevel();
    }

    @AfterEach
    void restoreLevels() {
        LoggerContext ctx = loggerContext();
        if (ctx == null) return;
        ctx.getLogger(Logger.ROOT_LOGGER_NAME).setLevel(prevRoot);
        ctx.getLogger("org.springframework.data.redis").setLevel(prevRedis);
        ctx.getLogger("org.apache.http.wire").setLevel(prevWire);
        ctx.getLogger("org.apache.http.headers").setLevel(prevHeaders);
    }

    @Test
    void configureLoggingSilencesRedisDebugAndHttpWireLogs() {
        Logger redisUtils = LoggerFactory.getLogger("org.springframework.data.redis.core.RedisConnectionUtils");
        Logger httpWire = LoggerFactory.getLogger("org.apache.http.wire");
        Logger root = LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);

        PlanningWorkerMain.configureLogging();

        assertFalse(root.isDebugEnabled());
        assertTrue(root.isInfoEnabled());
        assertFalse(redisUtils.isDebugEnabled());
        assertFalse(redisUtils.isInfoEnabled());
        assertTrue(redisUtils.isWarnEnabled());
        assertFalse(httpWire.isErrorEnabled());
    }

    private static LoggerContext loggerContext() {
        ILoggerFactory factory = LoggerFactory.getILoggerFactory();
        return factory instanceof LoggerContext ? (LoggerContext) factory : null;
    }
}
