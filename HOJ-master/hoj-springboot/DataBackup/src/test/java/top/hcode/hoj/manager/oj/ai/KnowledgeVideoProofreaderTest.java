package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.shiro.authc.AuthenticationInfo;
import org.apache.shiro.authc.AuthenticationToken;
import org.apache.shiro.authz.AuthorizationInfo;
import org.apache.shiro.authz.SimpleAuthorizationInfo;
import org.apache.shiro.authz.UnauthenticatedException;
import org.apache.shiro.authz.UnauthorizedException;
import org.apache.shiro.mgt.DefaultSecurityManager;
import org.apache.shiro.realm.AuthorizingRealm;
import org.apache.shiro.spring.security.interceptor.AuthorizationAttributeSourceAdvisor;
import org.apache.shiro.subject.PrincipalCollection;
import org.apache.shiro.subject.SimplePrincipalCollection;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.controller.admin.KnowledgeVideoAdminController;
import top.hcode.hoj.pojo.dto.KnowledgeVideoDTO;
import top.hcode.hoj.shiro.AccountProfile;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class KnowledgeVideoProofreaderTest {
    private static final String FINGERPRINT = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    @Test
    void batchesPreserveExactTimestampsSegmentCountAndFallbackOnBadBatch() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        List<Map<String, Object>> segments = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            Map<String, Object> seg = new LinkedHashMap<>();
            seg.put("startMs", i * 1000L);
            seg.put("endMs", (i + 1) * 1000L);
            if (i == 0) {
                seg.put("text", "用Weckert创建艺术组");
            } else if (i == 1) {
                seg.put("text", "远远远远远远远远远远");
            } else {
                seg.put("text", "第" + i + "段讲解");
            }
            segments.add(seg);
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schema", 1);
        root.put("durationMs", 50000L);
        root.put("segments", segments);
        String originalJson = mapper.writeValueAsString(root);

        KnowledgeManager knowledge = mock(KnowledgeManager.class);
        AiAssistantManager assistant = mock(AiAssistantManager.class);
        AiAccessGuard access = mock(AiAccessGuard.class);
        when(knowledge.admin()).thenReturn("root");

        AtomicInteger calls = new AtomicInteger();
        when(assistant.generateFromMaterial(any(), eq(FINGERPRINT), any())).thenAnswer(inv -> {
            int batchIdx = calls.getAndIncrement();
            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("model", "test-model");
            if (batchIdx == 0) {
                resp.put("content", "```json\n[{\"i\":0,\"t\":\"用vector创建e数组\"},{\"i\":1,\"t\":\"\"}]\n```");
            } else {
                resp.put("content", "not valid json");
            }
            return resp;
        });

        KnowledgeVideoProofreader proofreader = new KnowledgeVideoProofreader();
        ReflectionTestUtils.setField(proofreader, "knowledge", knowledge);
        ReflectionTestUtils.setField(proofreader, "assistant", assistant);
        ReflectionTestUtils.setField(proofreader, "access", access);
        ReflectionTestUtils.setField(proofreader, "json", mapper);

        KnowledgeVideoDTO.Proofread dto = new KnowledgeVideoDTO.Proofread();
        dto.setContent(originalJson);
        dto.setTitle("D02 Dijkstra");
        dto.setModelFingerprint(FINGERPRINT);
        dto.setAllowModelExcerpts(true);

        Map<String, Object> result = proofreader.proofread(dto);
        assertEquals(2, result.get("batches"));
        assertEquals(1, result.get("failedBatches"));
        assertEquals(50, result.get("totalSegments"));
        assertEquals(2, result.get("changedCount"));
        assertEquals("test-model", result.get("model"));

        VideoTranscript rebuilt = VideoTranscript.parse((String) result.get("content"));
        assertEquals(50000L, rebuilt.durationMs);
        assertEquals(50, rebuilt.segments.size());
        for (int i = 0; i < 50; i++) {
            assertEquals(i * 1000L, rebuilt.segments.get(i).startMs);
            assertEquals((i + 1) * 1000L, rebuilt.segments.get(i).endMs);
        }
        assertEquals("用vector创建e数组", rebuilt.segments.get(0).text);
        assertEquals(KnowledgeVideoProofreader.SILENCE_PLACEHOLDER, rebuilt.segments.get(1).text);
        assertEquals("第49段讲解", rebuilt.segments.get(49).text);
    }

    @Test
    void proofreadControllerEnforcesMethodLevelShiroRoles() {
        DefaultSecurityManager security = new DefaultSecurityManager(new AuthorizingRealm() {
            @Override
            protected AuthenticationInfo doGetAuthenticationInfo(AuthenticationToken token) {
                return null;
            }

            @Override
            protected AuthorizationInfo doGetAuthorizationInfo(PrincipalCollection principals) {
                AccountProfile principal = (AccountProfile) principals.getPrimaryPrincipal();
                SimpleAuthorizationInfo info = new SimpleAuthorizationInfo();
                if ("root".equals(principal.getUid()) || "admin".equals(principal.getUid())) {
                    info.addRole(principal.getUid());
                } else {
                    info.addRole("default_user");
                }
                return info;
            }
        });
        ThreadContext.bind(security);
        try {
            KnowledgeVideoProofreader proofreader = mock(KnowledgeVideoProofreader.class);
            KnowledgeVideoAdminController target = new KnowledgeVideoAdminController();
            ReflectionTestUtils.setField(target, "proofreader", proofreader);
            AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
            advisor.setSecurityManager(security);
            ProxyFactory factory = new ProxyFactory(target);
            factory.setProxyTargetClass(true);
            factory.addAdvisor(advisor);
            KnowledgeVideoAdminController proxy = (KnowledgeVideoAdminController) factory.getProxy();

            KnowledgeVideoDTO.Proofread dto = new KnowledgeVideoDTO.Proofread();
            assertThrows(UnauthenticatedException.class, () -> proxy.proofread(dto));
            verifyNoInteractions(proofreader);

            bind(security, "student");
            assertThrows(UnauthorizedException.class, () -> proxy.proofread(dto));
            verifyNoInteractions(proofreader);

            Map<String, Object> ok = Collections.singletonMap("totalSegments", 1);
            when(proofreader.proofread(dto)).thenReturn(ok);
            bind(security, "admin");
            CommonResult<Map<String, Object>> res = proxy.proofread(dto);
            assertEquals(200, res.getStatus());
            assertEquals(ok, res.getData());
            verify(proofreader).proofread(dto);
        } finally {
            ThreadContext.remove();
            security.destroy();
        }
    }

    private static void bind(DefaultSecurityManager security, String uid) {
        AccountProfile profile = new AccountProfile();
        profile.setUid(uid);
        Subject subject = new Subject.Builder(security)
                .principals(new SimplePrincipalCollection(profile, "test"))
                .authenticated(true)
                .buildSubject();
        ThreadContext.bind(subject);
    }
}
