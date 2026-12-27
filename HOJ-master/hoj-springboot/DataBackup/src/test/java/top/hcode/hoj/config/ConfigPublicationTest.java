package top.hcode.hoj.config;

import com.alibaba.nacos.api.config.ConfigService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.yaml.snakeyaml.Yaml;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.judge.remote.RemoteJudgeAccountPool;
import top.hcode.hoj.manager.admin.system.ConfigManager;
import top.hcode.hoj.pojo.dto.DBAndRedisConfigDTO;
import top.hcode.hoj.pojo.dto.EmailConfigDTO;
import top.hcode.hoj.pojo.dto.SwitchConfigDTO;
import top.hcode.hoj.pojo.dto.WebConfigDTO;
import top.hcode.hoj.pojo.vo.ConfigVO;
import top.hcode.hoj.utils.ConfigUtils;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConfigPublicationTest {
    private final ConfigService nacos = mock(ConfigService.class);
    private final RemoteJudgeAccountPool pool = mock(RemoteJudgeAccountPool.class);
    private final NacosSwitchConfig publisher = new NacosSwitchConfig();
    private final ConfigManager manager = new ConfigManager();
    private final SwitchConfig active = new SwitchConfig();
    private final WebConfig web = new WebConfig();
    private final ConfigVO backend = new ConfigVO();
    private Object previousClient;
    private Object previousSwitch;
    private Object previousWeb;

    @BeforeEach
    void setUp() {
        previousClient = ReflectionTestUtils.getField(NacosSwitchConfig.class, "configService");
        previousSwitch = ReflectionTestUtils.getField(NacosSwitchConfig.class, "switchConfig");
        previousWeb = ReflectionTestUtils.getField(NacosSwitchConfig.class, "webConfig");
        active.setCfUsernameList(Collections.singletonList("current"));
        active.setCfPasswordList(Collections.singletonList("synthetic-current-password"));
        web.setName("Current site");
        web.setEmailHost("current.example.test");
        backend.setMysqlHost("mysql-existing");
        ReflectionTestUtils.setField(NacosSwitchConfig.class, "configService", nacos);
        ReflectionTestUtils.setField(NacosSwitchConfig.class, "switchConfig", active);
        ReflectionTestUtils.setField(NacosSwitchConfig.class, "webConfig", web);
        ReflectionTestUtils.setField(publisher, "accountPool", pool);
        ReflectionTestUtils.setField(publisher, "switchConfigFileName", "switch.yaml");
        ReflectionTestUtils.setField(publisher, "webConfigFileName", "web.yaml");
        ReflectionTestUtils.setField(publisher, "group", "TEST");
        ReflectionTestUtils.setField(manager, "nacosSwitchConfig", publisher);
        ReflectionTestUtils.setField(manager, "configVo", backend);
        ReflectionTestUtils.setField(manager, "configUtils", new ConfigUtils());
        ReflectionTestUtils.setField(manager, "prefix", "backend");
        ReflectionTestUtils.setField(manager, "active", "test");
        ReflectionTestUtils.setField(manager, "fileExtension", "yaml");
        ReflectionTestUtils.setField(manager, "TYPE", "yaml");
    }

    @AfterEach
    void tearDown() {
        ReflectionTestUtils.setField(NacosSwitchConfig.class, "configService", previousClient);
        ReflectionTestUtils.setField(NacosSwitchConfig.class, "switchConfig", previousSwitch);
        ReflectionTestUtils.setField(NacosSwitchConfig.class, "webConfig", previousWeb);
    }

    @Test
    void declinedPublishesLeaveAllLiveConfigurationAndAccountRowsAlone() {
        assertThrows(StatusFailException.class, () -> manager.setSwitchConfig(changeAccounts()));
        assertThrows(StatusFailException.class, () -> manager.setWebConfig(WebConfigDTO.builder().name("Requested site").build()));
        assertThrows(StatusFailException.class, () -> manager.setEmailConfig(EmailConfigDTO.builder().emailHost("new.example.test").build()));
        assertThrows(StatusFailException.class, () -> manager.setDBAndRedisConfig(DBAndRedisConfigDTO.builder().dbHost("mysql-proposed").build()));

        assertSame(active, publisher.getSwitchConfig());
        assertEquals("current", publisher.getSwitchConfig().getCfUsernameList().get(0));
        assertSame(web, publisher.getWebConfig());
        assertEquals("Current site", publisher.getWebConfig().getName());
        assertEquals("current.example.test", publisher.getWebConfig().getEmailHost());
        assertEquals("mysql-existing", manager.getDBAndRedisConfig().getDbHost());
        verify(pool, never()).reconcile(any());
    }

    @Test
    void acknowledgedSwitchUpdateWaitsForAccountPoolAndRetriesTheLatestNacosConfig() throws Exception {
        when(nacos.publishConfig(eq("switch.yaml"), eq("TEST"), anyString(), eq("yaml"))).thenAnswer(call -> {
            assertSame(active, publisher.getSwitchConfig());
            verify(pool, never()).reconcile(any());
            return true;
        });
        doThrow(new IllegalStateException("simulated database failure")).doNothing().when(pool).reconcile(any());

        StatusFailException pending = assertThrows(StatusFailException.class, () -> manager.setSwitchConfig(changeAccounts()));

        assertTrue(pending.getMessage().contains("账号池待同步"));
        assertSame(active, publisher.getSwitchConfig());
        assertEquals("proposed", manager.getSwitchConfig().getCfUsernameList().get(0));

        SwitchConfig refreshed = new SwitchConfig();
        refreshed.setOpenContestJudge(false);
        refreshed.setCfUsernameList(Collections.singletonList("confirmed"));
        refreshed.setCfPasswordList(Collections.singletonList("synthetic-confirmed-password"));
        when(nacos.getConfig(eq("switch.yaml"), eq("TEST"), anyLong())).thenReturn(new Yaml().dumpAsMap(refreshed));

        publisher.retrySwitchConfigSynchronization();
        assertEquals("confirmed", publisher.getSwitchConfig().getCfUsernameList().get(0));
        assertFalse(publisher.getSwitchConfig().getOpenContestJudge());
        assertSame(publisher.getSwitchConfig(), publisher.getPublishedSwitchConfig());
        verify(pool).reconcile(refreshed);
    }

    @Test
    void acceptedWebAndBackendUpdatesCommitTheirDrafts() throws Exception {
        when(nacos.publishConfig(anyString(), eq("TEST"), anyString(), eq("yaml"))).thenReturn(true);

        manager.setWebConfig(WebConfigDTO.builder().name("New site").build());
        manager.setEmailConfig(EmailConfigDTO.builder().emailHost("smtp.example.test").build());
        manager.setDBAndRedisConfig(DBAndRedisConfigDTO.builder().dbHost("mysql-new").build());

        assertEquals("New site", publisher.getWebConfig().getName());
        assertEquals("smtp.example.test", publisher.getWebConfig().getEmailHost());
        assertEquals("Current site", web.getName());
        assertEquals("mysql-new", manager.getDBAndRedisConfig().getDbHost());
    }

    @Test
    void defaultBaseUrlDoesNotExposeInternalContainerIp() {
        assertEquals("", new WebConfig().getBaseUrl());
    }

    private SwitchConfigDTO changeAccounts() {
        return new SwitchConfigDTO().setOpenContestJudge(false)
                .setCfUsernameList(Collections.singletonList("proposed"))
                .setCfPasswordList(Collections.singletonList("synthetic-proposed-password"));
    }
}
