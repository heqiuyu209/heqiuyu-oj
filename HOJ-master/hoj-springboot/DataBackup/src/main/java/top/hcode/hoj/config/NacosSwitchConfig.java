package top.hcode.hoj.config;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import com.alibaba.nacos.api.NacosFactory;
import com.alibaba.nacos.api.config.ConfigService;
import com.alibaba.nacos.api.config.ConfigType;
import com.alibaba.nacos.api.config.listener.Listener;
import com.alibaba.nacos.api.exception.NacosException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;
import top.hcode.hoj.judge.remote.RemoteJudgeAccountPool;

import javax.annotation.PostConstruct;
import java.util.Properties;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * @Author Himit_ZH
 * @Date 2022/10/26
 */
@Component
@Slf4j(topic = "hoj")
public class NacosSwitchConfig {

    @Value("${spring.cloud.nacos.url}")
    private String NACOS_URL;

    @Value("${spring.cloud.nacos.config.username}")
    private String nacosUsername;

    @Value("${spring.cloud.nacos.config.password}")
    private String nacosPassword;

    @Value("${nacos-switch-config}")
    private String switchConfigFileName;

    @Value("${nacos-web-config}")
    private String webConfigFileName;

    @Value("${spring.cloud.nacos.config.group}")
    private String group;

    private static AtomicBoolean init = new AtomicBoolean(false);

    private static ConfigService configService;

    private static volatile SwitchConfig switchConfig = new SwitchConfig();

    private static volatile WebConfig webConfig = new WebConfig();

    @Autowired
    private RemoteJudgeAccountPool accountPool;

    private SwitchConfig pendingSwitchConfig;

    private boolean switchConfigApplied;

    @PostConstruct
    public void init() throws NacosException {
        if (init.compareAndSet(false, true)) {
            Properties properties = new Properties();
            properties.put("serverAddr", NACOS_URL);
            // if need username and password to login
            properties.put("username", nacosUsername);
            properties.put("password", nacosPassword);

            configService = NacosFactory.createConfigService(properties);

            refreshSwitchConfig(configService.getConfig(switchConfigFileName, group, 6000));

            configService.addListener(switchConfigFileName, group, new Listener() {
                @Override
                public Executor getExecutor() {
                    return null;
                }

                @Override
                public void receiveConfigInfo(String configInfo) {
                    refreshSwitchConfig(configInfo);
                }
            });
            log.info("[Switch Config] [Init Succeeded] [{}]", getSwitchConfig());


            refreshWebConfig(configService.getConfig(webConfigFileName, group, 6000));
            configService.addListener(webConfigFileName, group, new Listener() {
                @Override
                public Executor getExecutor() {
                    return null;
                }

                @Override
                public void receiveConfigInfo(String configInfo) {
                    refreshWebConfig(configInfo);
                }
            });
            log.info("[Web Config] [Init Succeeded]");
        }
    }

    private synchronized void refreshSwitchConfig(String config) {
        if (StrUtil.isBlank(config)) {
            return;
        }
        try {
            SwitchConfig confirmed = new Yaml().loadAs(config, SwitchConfig.class);
            if (confirmed == null) {
                return;
            }
            confirmed.convertUnicodeRemoteAccount2Str();
            accountPool.validate(confirmed);
            applyConfirmedSwitchConfig(confirmed);
        } catch (Exception e) {
            log.error("[Nacos Config] Could not refresh switch configuration: {}", e.getClass().getSimpleName());
        }
    }

    public SwitchConfig getSwitchConfig() {
        return switchConfig;
    }

    private synchronized void refreshWebConfig(String config) {
        if (StrUtil.isBlank(config)) {
            webConfig = new WebConfig();
        } else {
            try {
                Yaml yaml = new Yaml();
                WebConfig confirmed = yaml.loadAs(config, WebConfig.class);
                if (confirmed != null) {
                    webConfig = confirmed;
                }
            } catch (Exception e) {
                log.error("[Nacos Config] Could not refresh web configuration: {}", e.getClass().getSimpleName());
            }
        }
    }

    public WebConfig getWebConfig() {
        return webConfig;
    }

    public synchronized SwitchConfig getPublishedSwitchConfig() {
        return pendingSwitchConfig == null ? switchConfig : pendingSwitchConfig;
    }

    public synchronized SwitchUpdate updateSwitchConfig(Consumer<SwitchConfig> change) {
        SwitchConfig base = getPublishedSwitchConfig();
        SwitchConfig draft = BeanUtil.copyProperties(base, SwitchConfig.class);
        change.accept(draft);
        accountPool.validate(draft);
        if (draft.equals(base)) {
            return pendingSwitchConfig == null ? SwitchUpdate.APPLIED : synchronizePendingSwitchConfig();
        }

        SwitchConfig encoded = BeanUtil.copyProperties(draft, SwitchConfig.class);
        encoded.formatStrRemoteAccount2Unicode();
        if (!publish(switchConfigFileName, dumper().dumpAsMap(encoded), ConfigType.YAML.getType(), "switch")) {
            return SwitchUpdate.NOT_CONFIRMED;
        }
        return applyConfirmedSwitchConfig(draft);
    }

    private SwitchUpdate applyConfirmedSwitchConfig(SwitchConfig confirmed) {
        pendingSwitchConfig = confirmed;
        try {
            if (!switchConfigApplied || !accountPool.sameAccounts(switchConfig, confirmed)) {
                accountPool.reconcile(confirmed);
            }
            switchConfig = confirmed;
            switchConfigApplied = true;
            pendingSwitchConfig = null;
            return SwitchUpdate.APPLIED;
        } catch (RuntimeException e) {
            log.error("[Nacos Config] Remote judge account synchronization pending: {}", e.getClass().getSimpleName());
            return SwitchUpdate.SYNC_PENDING;
        }
    }

    @Async
    @Scheduled(initialDelay = 60000, fixedDelay = 60000)
    public synchronized void retrySwitchConfigSynchronization() {
        if (pendingSwitchConfig != null) {
            synchronizePendingSwitchConfig();
        }
    }

    private SwitchUpdate synchronizePendingSwitchConfig() {
        try {
            String current = configService.getConfig(switchConfigFileName, group, 6000);
            refreshSwitchConfig(current);
        } catch (NacosException e) {
            log.error("[Nacos Config] Could not read pending switch configuration: error code {}", e.getErrCode());
        }
        return pendingSwitchConfig == null ? SwitchUpdate.APPLIED : SwitchUpdate.SYNC_PENDING;
    }

    public synchronized boolean updateWebConfig(Consumer<WebConfig> change) {
        WebConfig draft = BeanUtil.copyProperties(webConfig, WebConfig.class);
        change.accept(draft);
        if (draft.equals(webConfig)) {
            return true;
        }
        if (!publish(webConfigFileName, dumper().dumpAsMap(draft), ConfigType.YAML.getType(), "web")) {
            return false;
        }
        webConfig = draft;
        return true;
    }

    public boolean publishBackendConfig(String dataId, String content, String type) {
        return publish(dataId, content, type, "backend");
    }

    private Yaml dumper() {
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setDefaultScalarStyle(DumperOptions.ScalarStyle.PLAIN);
        return new Yaml(options);
    }

    private boolean publish(String dataId, String content, String type, String configName) {
        try {
            return configService.publishConfig(dataId, group, content, type);
        } catch (NacosException e) {
            log.error("[Nacos Config] Could not publish {} configuration: error code {}", configName, e.getErrCode());
            return false;
        }
    }

    public enum SwitchUpdate {
        APPLIED, NOT_CONFIRMED, SYNC_PENDING
    }

}
