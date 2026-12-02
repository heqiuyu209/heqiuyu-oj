package top.hcode.hoj.config;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.alibaba.nacos.api.config.ConfigService;
import com.alibaba.nacos.api.exception.NacosException;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.dao.judge.RemoteJudgeAccountEntityService;
import top.hcode.hoj.manager.admin.system.ConfigManager;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RemoteJudgeConfigLoggingTest {
    private static final String TEST_CREDENTIAL = "synthetic-credential-for-log-assertion";

    @Test
    void nacosErrorsLogTheFailureWithoutTheConfiguration() throws Exception {
        Object previousClient = ReflectionTestUtils.getField(NacosSwitchConfig.class, "configService");
        Object previousSwitches = ReflectionTestUtils.getField(NacosSwitchConfig.class, "switchConfig");
        ConfigService client = mock(ConfigService.class);
        when(client.publishConfig(anyString(), anyString(), anyString(), anyString()))
                .thenThrow(new NacosException(500, TEST_CREDENTIAL));
        NacosSwitchConfig publisher = new NacosSwitchConfig();
        ReflectionTestUtils.setField(publisher, "switchConfigFileName", "test-switches.yaml");
        ReflectionTestUtils.setField(publisher, "group", "test-group");
        SwitchConfig switches = new SwitchConfig();
        switches.setCfPasswordList(Collections.singletonList(TEST_CREDENTIAL));
        ReflectionTestUtils.setField(NacosSwitchConfig.class, "configService", client);
        ReflectionTestUtils.setField(NacosSwitchConfig.class, "switchConfig", switches);
        try {
            assertSafeLog("refresh switch configuration", () ->
                    ReflectionTestUtils.invokeMethod(NacosSwitchConfig.class, "refreshSwitchConfig",
                            "cfPasswordList: [" + TEST_CREDENTIAL));
            assertSafeLog("error code 500", () ->
                    assertFalse(publisher.publishSwitchConfig()));
        } finally {
            ReflectionTestUtils.setField(NacosSwitchConfig.class, "configService", previousClient);
            ReflectionTestUtils.setField(NacosSwitchConfig.class, "switchConfig", previousSwitches);
        }
    }

    @Test
    void invalidAccountListsLogCountsInsteadOfEntries() {
        ConfigManager admin = new ConfigManager();
        ReflectionTestUtils.setField(admin, "remoteJudgeAccountEntityService", mock(RemoteJudgeAccountEntityService.class));
        assertSafeLog("Username entries: 0, password entries: 1", () ->
                ReflectionTestUtils.invokeMethod(admin, "changeRemoteJudgeAccount",
                        Collections.emptyList(), Collections.singletonList(TEST_CREDENTIAL), "CF"));

        assertSafeLog("Username entries: 0, password entries: 1", () ->
                ReflectionTestUtils.invokeMethod(new StartupRunner(), "addRemoteJudgeAccountToMySQL",
                        "CF", Collections.emptyList(), Collections.singletonList(TEST_CREDENTIAL)));
    }

    private void assertSafeLog(String expectedMessage, Runnable action) {
        Logger logger = (Logger) LoggerFactory.getLogger("hoj");
        ListAppender<ILoggingEvent> capture = new ListAppender<>();
        capture.start();
        logger.addAppender(capture);
        try {
            action.run();
            assertEquals(1, capture.list.size());
            ILoggingEvent event = capture.list.get(0);
            assertTrue(event.getFormattedMessage().contains(expectedMessage));
            assertFalse(event.getFormattedMessage().contains(TEST_CREDENTIAL));
            assertFalse(event.getFormattedMessage().contains("cfPasswordList"));
            assertNull(event.getThrowableProxy());
        } finally {
            logger.detachAppender(capture);
            capture.stop();
        }
    }
}
