package top.hcode.hoj.config;

import com.alibaba.cloud.nacos.NacosDiscoveryProperties;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.dao.JudgeServerEntityService;
import top.hcode.hoj.pojo.entity.judge.JudgeServer;

import java.util.HashMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class StartupRunnerTest {
    private StartupRunner runner(String name, String ip, int port, String nacosIp, JudgeServerEntityService service) {
        StartupRunner runner = new StartupRunner();
        NacosDiscoveryProperties discovery = mock(NacosDiscoveryProperties.class);
        when(discovery.getIp()).thenReturn(nacosIp);
        ReflectionTestUtils.setField(runner, "maxTaskNum", 4);
        ReflectionTestUtils.setField(runner, "maxRemoteTaskNum", 4);
        ReflectionTestUtils.setField(runner, "openRemoteJudge", false);
        ReflectionTestUtils.setField(runner, "name", name);
        ReflectionTestUtils.setField(runner, "ip", ip);
        ReflectionTestUtils.setField(runner, "port", port);
        ReflectionTestUtils.setField(runner, "judgeServerEntityService", service);
        ReflectionTestUtils.setField(runner, "nacosDiscoveryProperties", discovery);
        return runner;
    }

    @Test
    void purgesStaleRowsByIpPortOrNameAndRegistersFreshAddress() throws Exception {
        JudgeServerEntityService service = mock(JudgeServerEntityService.class);
        when(service.remove(any(UpdateWrapper.class))).thenReturn(true);
        when(service.save(any(JudgeServer.class))).thenReturn(true);
        when(service.getJudgeServerInfo()).thenReturn(new HashMap<>());

        runner("local-judger-1", "-1", 8088, "172.18.0.25", service).run();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<UpdateWrapper<JudgeServer>> wrapperCaptor = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(service).remove(wrapperCaptor.capture());
        String sqlSegment = wrapperCaptor.getValue().getSqlSegment();
        assertTrue(sqlSegment.contains("ip") && sqlSegment.contains("port") && sqlSegment.contains("name"), sqlSegment);

        ArgumentCaptor<JudgeServer> saved = ArgumentCaptor.forClass(JudgeServer.class);
        verify(service).save(saved.capture());
        assertEquals("172.18.0.25", saved.getValue().getIp());
        assertEquals(8088, saved.getValue().getPort());
        assertEquals("172.18.0.25:8088", saved.getValue().getUrl());
        assertEquals("local-judger-1", saved.getValue().getName());
    }

    @Test
    void rejectsLoopbackAddressInAutoRegistrationMode() {
        JudgeServerEntityService service = mock(JudgeServerEntityService.class);
        assertThrows(IllegalStateException.class,
                () -> runner("local-judger-1", "-1", 8088, "127.0.0.1", service).run());
        verify(service, never()).save(any(JudgeServer.class));
    }
}
