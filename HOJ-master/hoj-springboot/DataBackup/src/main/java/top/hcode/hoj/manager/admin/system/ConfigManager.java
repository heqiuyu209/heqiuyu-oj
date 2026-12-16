package top.hcode.hoj.manager.admin.system;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.io.FileUtil;
import cn.hutool.core.lang.Validator;
import cn.hutool.core.text.UnicodeUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import cn.hutool.system.oshi.OshiUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestTemplate;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.config.NacosSwitchConfig;
import top.hcode.hoj.config.SwitchConfig;
import top.hcode.hoj.config.WebConfig;
import top.hcode.hoj.dao.common.FileEntityService;
import top.hcode.hoj.manager.email.EmailManager;
import top.hcode.hoj.pojo.dto.*;
import top.hcode.hoj.pojo.entity.common.File;
import top.hcode.hoj.pojo.vo.ConfigVO;
import top.hcode.hoj.utils.ConfigUtils;

import java.util.*;
import java.util.function.Consumer;

/**
 * @Author: Himit_ZH
 * @Date: 2022/3/9 21:50
 * @Description: 动态修改网站配置，获取后台服务状态及判题服务器的状态
 */

@Component
@Slf4j(topic = "hoj")
public class ConfigManager {
    @Autowired
    private ConfigVO configVo;

    @Autowired
    private EmailManager emailManager;

    @Autowired
    private FileEntityService fileEntityService;

    @Autowired
    private ConfigUtils configUtils;

    @Autowired
    private RestTemplate restTemplate;

    @Autowired
    private DiscoveryClient discoveryClient;

    @Autowired
    private NacosSwitchConfig nacosSwitchConfig;

    @Value("${service-url.name}")
    private String judgeServiceName;

    @Value("${spring.application.name}")
    private String currentServiceName;

    @Value("${spring.cloud.nacos.url}")
    private String NACOS_URL;

    @Value("${spring.cloud.nacos.config.prefix}")
    private String prefix;

    @Value("${spring.profiles.active}")
    private String active;

    @Value("${spring.cloud.nacos.config.file-extension}")
    private String fileExtension;

    @Value("${spring.cloud.nacos.config.type}")
    private String TYPE;

    /**
     * @MethodName getServiceInfo
     * @Params * @param null
     * @Description 获取当前服务的相关信息以及当前系统的cpu情况，内存使用情况
     * @Return CommonResult
     * @Since 2020/12/3
     */

    public JSONObject getServiceInfo() {

        JSONObject result = new JSONObject();

        List<ServiceInstance> serviceInstances = discoveryClient.getInstances(currentServiceName);

        // 获取nacos中心配置所在的机器环境
        String response = restTemplate.getForObject(NACOS_URL + "/nacos/v1/ns/operator/metrics", String.class);

        JSONObject jsonObject = JSONUtil.parseObj(response);
        // 获取当前数据后台所在机器环境
        int cores = OshiUtil.getCpuInfo().getCpuNum(); // 当前机器的cpu核数
        double cpuLoad = 100 - OshiUtil.getCpuInfo().getFree();
        String percentCpuLoad = String.format("%.2f", cpuLoad) + "%"; // 当前服务所在机器cpu使用率

        double totalVirtualMemory = OshiUtil.getMemory().getTotal(); // 当前服务所在机器总内存
        double freePhysicalMemorySize = OshiUtil.getMemory().getAvailable(); // 当前服务所在机器空闲内存
        double value = freePhysicalMemorySize / totalVirtualMemory;
        String percentMemoryLoad = String.format("%.2f", (1 - value) * 100) + "%"; // 当前服务所在机器内存使用率

        result.put("nacos", jsonObject);
        result.put("backupCores", cores);
        result.put("backupService", serviceInstances);
        result.put("backupPercentCpuLoad", percentCpuLoad);
        result.put("backupPercentMemoryLoad", percentMemoryLoad);
        return result;
    }

    public List<JSONObject> getJudgeServiceInfo() {
        List<JSONObject> serviceInfoList = new LinkedList<>();
        List<ServiceInstance> serviceInstances = discoveryClient.getInstances(judgeServiceName);
        for (ServiceInstance serviceInstance : serviceInstances) {
            try {
                String result = restTemplate.getForObject(serviceInstance.getUri() + "/get-sys-config", String.class);
                JSONObject jsonObject = JSONUtil.parseObj(result, false);
                jsonObject.put("service", serviceInstance);
                serviceInfoList.add(jsonObject);
            } catch (Exception e) {
                log.error("[Admin Dashboard] get judge service info error, uri={}, error={}", serviceInstance.getUri(), e);
            }
        }
        return serviceInfoList;
    }


    public WebConfigDTO getWebConfig() {
        WebConfig webConfig = nacosSwitchConfig.getWebConfig();
        return WebConfigDTO.builder()
                .baseUrl(UnicodeUtil.toString(webConfig.getBaseUrl()))
                .name(UnicodeUtil.toString(webConfig.getName()))
                .shortName(UnicodeUtil.toString(webConfig.getShortName()))
                .description(UnicodeUtil.toString(webConfig.getDescription()))
                .register(webConfig.getRegister())
                .recordName(UnicodeUtil.toString(webConfig.getRecordName()))
                .recordUrl(UnicodeUtil.toString(webConfig.getRecordUrl()))
                .projectName(UnicodeUtil.toString(webConfig.getProjectName()))
                .projectUrl(UnicodeUtil.toString(webConfig.getProjectUrl()))
                .build();
    }


    public void deleteHomeCarousel(Long id) throws StatusFailException {

        File imgFile = fileEntityService.getById(id);
        if (imgFile == null) {
            throw new StatusFailException("文件id错误，图片不存在");
        }
        boolean isOk = fileEntityService.removeById(id);
        if (isOk) {
            FileUtil.del(imgFile.getFilePath());
        } else {
            throw new StatusFailException("删除失败！");
        }
    }

    public void setWebConfig(WebConfigDTO config) throws StatusFailException {
        boolean published = nacosSwitchConfig.updateWebConfig(webConfig -> {
            if (!StringUtils.isEmpty(config.getBaseUrl())) {
                webConfig.setBaseUrl(config.getBaseUrl());
            }
            if (!StringUtils.isEmpty(config.getName())) {
                webConfig.setName(config.getName());
            }
            if (!StringUtils.isEmpty(config.getShortName())) {
                webConfig.setShortName(config.getShortName());
            }
            if (!StringUtils.isEmpty(config.getDescription())) {
                webConfig.setDescription(config.getDescription());
            }
            if (config.getRegister() != null) {
                webConfig.setRegister(config.getRegister());
            }
            if (!StringUtils.isEmpty(config.getRecordName())) {
                webConfig.setRecordName(config.getRecordName());
            }
            if (!StringUtils.isEmpty(config.getRecordUrl())) {
                webConfig.setRecordUrl(config.getRecordUrl());
            }
            if (!StringUtils.isEmpty(config.getProjectName())) {
                webConfig.setProjectName(config.getProjectName());
            }
            if (!StringUtils.isEmpty(config.getProjectUrl())) {
                webConfig.setProjectUrl(config.getProjectUrl());
            }
        });
        if (!published) {
            throw new StatusFailException("Nacos 未确认配置发布");
        }
    }

    public EmailConfigDTO getEmailConfig() {
        WebConfig webConfig = nacosSwitchConfig.getWebConfig();
        return EmailConfigDTO.builder()
                .emailUsername(webConfig.getEmailUsername())
                .emailPassword(webConfig.getEmailPassword())
                .emailHost(webConfig.getEmailHost())
                .emailPort(webConfig.getEmailPort())
                .emailBGImg(webConfig.getEmailBGImg())
                .emailSsl(webConfig.getEmailSsl())
                .build();
    }


    public void setEmailConfig(EmailConfigDTO config) throws StatusFailException {
        boolean published = nacosSwitchConfig.updateWebConfig(webConfig -> {
            if (!StringUtils.isEmpty(config.getEmailHost())) {
                webConfig.setEmailHost(config.getEmailHost());
            }
            if (!StringUtils.isEmpty(config.getEmailPassword())) {
                webConfig.setEmailPassword(config.getEmailPassword());
            }

            if (config.getEmailPort() != null) {
                webConfig.setEmailPort(config.getEmailPort());
            }

            if (!StringUtils.isEmpty(config.getEmailUsername())) {
                webConfig.setEmailUsername(config.getEmailUsername());
            }

            if (!StringUtils.isEmpty(config.getEmailBGImg())) {
                webConfig.setEmailBGImg(config.getEmailBGImg());
            }

            if (config.getEmailSsl() != null) {
                webConfig.setEmailSsl(config.getEmailSsl());
            }
        });
        if (!published) {
            throw new StatusFailException("Nacos 未确认配置发布");
        }
    }


    public void testEmail(TestEmailDTO testEmailDto) throws StatusFailException {
        String email = testEmailDto.getEmail();
        if (StringUtils.isEmpty(email)) {
            throw new StatusFailException("测试的邮箱不能为空！");
        }
        boolean isEmail = Validator.isEmail(email);
        if (isEmail) {
            emailManager.testEmail(email);
        } else {
            throw new StatusFailException("测试的邮箱格式不正确！");
        }
    }

    public synchronized DBAndRedisConfigDTO getDBAndRedisConfig() {
        return DBAndRedisConfigDTO.builder()
                .dbName(configVo.getMysqlDBName())
                .dbHost(configVo.getMysqlHost())
                .dbPort(configVo.getMysqlPort())
                .dbUsername(configVo.getMysqlUsername())
                .dbPassword(configVo.getMysqlPassword())
                .redisHost(configVo.getRedisHost())
                .redisPort(configVo.getRedisPort())
                .redisPassword(configVo.getRedisPassword())
                .build();
    }


    public synchronized void setDBAndRedisConfig(DBAndRedisConfigDTO config) throws StatusFailException {
        ConfigVO draft = BeanUtil.copyProperties(configVo, ConfigVO.class);
        if (!StringUtils.isEmpty(config.getDbName())) {
            draft.setMysqlDBName(config.getDbName());
        }

        if (!StringUtils.isEmpty(config.getDbHost())) {
            draft.setMysqlHost(config.getDbHost());
        }
        if (config.getDbPort() != null) {
            draft.setMysqlPort(config.getDbPort());
        }
        if (!StringUtils.isEmpty(config.getDbUsername())) {
            draft.setMysqlUsername(config.getDbUsername());
        }
        if (!StringUtils.isEmpty(config.getDbPassword())) {
            draft.setMysqlPassword(config.getDbPassword());
        }

        if (!StringUtils.isEmpty(config.getRedisHost())) {
            draft.setRedisHost(config.getRedisHost());
        }

        if (config.getRedisPort() != null) {
            draft.setRedisPort(config.getRedisPort());
        }
        if (!StringUtils.isEmpty(config.getRedisPassword())) {
            draft.setRedisPassword(config.getRedisPassword());
        }

        if (!sendNewConfigToNacos(draft)) {
            throw new StatusFailException("Nacos 未确认配置发布");
        }
    }

    public SwitchConfigDTO getSwitchConfig() {
        SwitchConfig switchConfig = nacosSwitchConfig.getPublishedSwitchConfig();
        SwitchConfigDTO switchConfigDTO = new SwitchConfigDTO();
        BeanUtil.copyProperties(switchConfig, switchConfigDTO);
        return switchConfigDTO;
    }

    public void setSwitchConfig(SwitchConfigDTO config) throws StatusFailException {
        NacosSwitchConfig.SwitchUpdate result;
        try {
            result = nacosSwitchConfig.updateSwitchConfig(draft -> applySwitchConfig(config, draft));
        } catch (IllegalArgumentException e) {
            throw new StatusFailException(e.getMessage());
        }
        if (result == NacosSwitchConfig.SwitchUpdate.NOT_CONFIRMED) {
            throw new StatusFailException("Nacos 未确认配置发布");
        }
        if (result == NacosSwitchConfig.SwitchUpdate.SYNC_PENDING) {
            throw new StatusFailException("配置已发布，远程评测账号池待同步，系统将自动重试");
        }
    }

    private void applySwitchConfig(SwitchConfigDTO config, SwitchConfig switchConfig) {
        if (config.getOpenPublicDiscussion() != null) {
            switchConfig.setOpenPublicDiscussion(config.getOpenPublicDiscussion());
        }
        if (config.getOpenGroupDiscussion() != null) {
            switchConfig.setOpenGroupDiscussion(config.getOpenGroupDiscussion());
        }
        if (config.getOpenContestComment() != null) {
            switchConfig.setOpenContestComment(config.getOpenContestComment());
        }
        if (config.getOpenPublicJudge() != null) {
            switchConfig.setOpenPublicJudge(config.getOpenPublicJudge());
        }
        if (config.getOpenGroupJudge() != null) {
            switchConfig.setOpenGroupJudge(config.getOpenGroupJudge());
        }
        if (config.getOpenContestJudge() != null) {
            switchConfig.setOpenContestJudge(config.getOpenContestJudge());
        }
        if (config.getOpenPublicRemoteJudge() != null) {
            switchConfig.setOpenPublicRemoteJudge(config.getOpenPublicRemoteJudge());
        }

        if (config.getHideNonContestSubmissionCode() != null) {
            switchConfig.setHideNonContestSubmissionCode(config.getHideNonContestSubmissionCode());
        }

        if (config.getDefaultCreateDiscussionACInitValue() != null) {
            switchConfig.setDefaultCreateDiscussionACInitValue(config.getDefaultCreateDiscussionACInitValue());
        }

        if (config.getDefaultCreateDiscussionDailyLimit() != null) {
            switchConfig.setDefaultCreateDiscussionDailyLimit(config.getDefaultCreateDiscussionDailyLimit());
        }

        if (config.getDefaultCreateCommentACInitValue() != null) {
            switchConfig.setDefaultCreateCommentACInitValue(config.getDefaultCreateCommentACInitValue());
        }

        if (config.getDefaultSubmitInterval() != null) {
            if (config.getDefaultSubmitInterval() >= 0) {
                switchConfig.setDefaultSubmitInterval(config.getDefaultSubmitInterval());
            } else {
                switchConfig.setDefaultSubmitInterval(0);
            }
        }

        if (config.getDefaultCreateGroupACInitValue() != null) {
            switchConfig.setDefaultCreateGroupACInitValue(config.getDefaultCreateGroupACInitValue());
        }

        if (config.getDefaultCreateGroupDailyLimit() != null) {
            switchConfig.setDefaultCreateGroupDailyLimit(config.getDefaultCreateGroupDailyLimit());
        }

        if (config.getDefaultCreateGroupLimit() != null) {
            switchConfig.setDefaultCreateGroupLimit(config.getDefaultCreateGroupLimit());
        }

        updateJudgeAccounts(config.getCfUsernameList(), config.getCfPasswordList(),
                switchConfig::setCfUsernameList, switchConfig::setCfPasswordList);
        updateJudgeAccounts(config.getHduUsernameList(), config.getHduPasswordList(),
                switchConfig::setHduUsernameList, switchConfig::setHduPasswordList);
        updateJudgeAccounts(config.getPojUsernameList(), config.getPojPasswordList(),
                switchConfig::setPojUsernameList, switchConfig::setPojPasswordList);
        updateJudgeAccounts(config.getSpojUsernameList(), config.getSpojPasswordList(),
                switchConfig::setSpojUsernameList, switchConfig::setSpojPasswordList);
        updateJudgeAccounts(config.getAtcoderUsernameList(), config.getAtcoderPasswordList(),
                switchConfig::setAtcoderUsernameList, switchConfig::setAtcoderPasswordList);
        updateJudgeAccounts(config.getLibreojUsernameList(), config.getLibreojPasswordList(),
                switchConfig::setLibreojUsernameList, switchConfig::setLibreojPasswordList);
    }

    private void updateJudgeAccounts(List<String> usernames, List<String> passwords,
                                     Consumer<List<String>> setUsernames, Consumer<List<String>> setPasswords) {
        if (usernames == null && passwords == null) {
            return;
        }
        if (usernames == null || passwords == null) {
            throw new IllegalArgumentException("请同时提供远程评测账号和密码");
        }
        setUsernames.accept(new ArrayList<>(usernames));
        setPasswords.accept(new ArrayList<>(passwords));
    }

    public synchronized boolean sendNewConfigToNacos(ConfigVO config) {
        boolean published = nacosSwitchConfig.publishBackendConfig(
                prefix + "-" + active + "." + fileExtension, configUtils.buildYamlStr(config), TYPE);
        if (published) {
            BeanUtil.copyProperties(config, configVo);
        }
        return published;
    }
}
