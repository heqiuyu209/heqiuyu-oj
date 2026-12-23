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
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.controller.admin.KnowledgeAdminController;
import top.hcode.hoj.pojo.dto.KnowledgeDTO;
import top.hcode.hoj.shiro.AccountProfile;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class KnowledgeLectureManagerTest {
    private static final String FINGERPRINT = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
    private static final String DOC_ID = "14274274690a444c848b506a1319200c";

    @Test
    void normalizesBilibiliAndDirectUrlsAndRejectsUnsafeSchemes() {
        assertEquals("https://www.bilibili.com/video/BV1Ya411L7gb",
                KnowledgeLectureManager.normalizeVideoSourceUrl("https://www.bilibili.com/video/BV1Ya411L7gb?t=4.5&vd_source=xyz"));
        assertEquals("https://www.bilibili.com/video/BV1Ya411L7gb?p=2",
                KnowledgeLectureManager.normalizeVideoSourceUrl("https://m.bilibili.com/video/BV1Ya411L7gb?p=2&t=10"));
        assertEquals("https://cdn.example.com/lecture.mp4",
                KnowledgeLectureManager.normalizeVideoSourceUrl("https://cdn.example.com/lecture.mp4"));

        assertNull(KnowledgeLectureManager.normalizeVideoSourceUrl(null));
        assertNull(KnowledgeLectureManager.normalizeVideoSourceUrl("   "));
        assertNull(KnowledgeLectureManager.normalizeVideoSourceUrl("javascript:alert(1)"));
        assertNull(KnowledgeLectureManager.normalizeVideoSourceUrl("file:///etc/passwd"));
        assertNull(KnowledgeLectureManager.normalizeVideoSourceUrl("http://localhost/a.mp4"));
        assertNull(KnowledgeLectureManager.normalizeVideoSourceUrl("https://cdn.example.com:8080/a.mp4"));
    }

    @Test
    void wholeVideoGenerationCleansHallucinationsPrependsCanonicalVideoCalloutAndPersistsSourceUrl() {
        KnowledgeManager knowledge = mock(KnowledgeManager.class);
        AiAssistantManager assistant = mock(AiAssistantManager.class);
        AiAccessGuard access = mock(AiAccessGuard.class);
        when(knowledge.admin()).thenReturn("root");

        String transcriptJson = "{\"schema\":1,\"durationMs\":1800000,\"segments\":["
                + "{\"startMs\":300,\"endMs\":4000,\"text\":\"好我们学习单元最短路 Dijkstra 算法\"},"
                + "{\"startMs\":780000,\"endMs\":810000,\"text\":\"远远远远远远远远远远\"},"
                + "{\"startMs\":810000,\"endMs\":839000,\"text\":\"负边权是不行的\"}"
                + "]}";
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("content_hash", RagServiceClient.hash(transcriptJson));
        row.put("title", "D02 Dijkstra");
        row.put("format", "video");
        row.put("content", transcriptJson);
        row.put("uploader", "root");
        row.put("source_url", "https://www.bilibili.com/video/BV1Ya411L7gb?t=4.5");
        KnowledgeManager.LectureSource source = new KnowledgeManager.LectureSource(DOC_ID, 1, row);

        AtomicReference<String> capturedPayload = new AtomicReference<>();
        when(knowledge.lectureSource(DOC_ID, 1)).thenReturn(source);
        when(knowledge.replayLecture(eq("lec_req_001"), any())).thenReturn(null);
        when(assistant.generateFromMaterial(any(), eq(FINGERPRINT), any()))
                .thenAnswer(inv -> {
                    List<?> sent = inv.getArgument(0);
                    Map<?, ?> userMessage = (Map<?, ?>) sent.get(1);
                    capturedPayload.set(String.valueOf(userMessage.get("content")));
                    return Collections.singletonMap("content", "## 1. 教学方式与讲解脉络\n由浅入深。\n- [13:30] 负边权限制");
                });
        when(knowledge.createLecture(eq(source), eq("lec_req_001"), any(), eq("D02 教学讲义"), any()))
                .thenAnswer(inv -> {
                    Map<String, Object> saved = new LinkedHashMap<>();
                    saved.put("id", "abcd1234abcd1234abcd1234abcd1234");
                    saved.put("content", inv.getArgument(4));
                    saved.put("sourceUrl", ((KnowledgeManager.LectureSource) inv.getArgument(0)).sourceUrl);
                    return saved;
                });

        KnowledgeLectureManager manager = new KnowledgeLectureManager();
        ReflectionTestUtils.setField(manager, "knowledge", knowledge);
        ReflectionTestUtils.setField(manager, "assistant", assistant);
        ReflectionTestUtils.setField(manager, "access", access);
        ReflectionTestUtils.setField(manager, "json", new ObjectMapper());

        KnowledgeDTO.LectureDraft dto = new KnowledgeDTO.LectureDraft();
        dto.setRequestId("lec_req_001");
        dto.setTitle("D02 教学讲义");
        dto.setWholeVideo(true);
        dto.setAllowModelExcerpts(true);
        dto.setModelFingerprint(FINGERPRINT);

        Map<String, Object> out = manager.generate(DOC_ID, 1, dto);
        String content = (String) out.get("content");
        assertTrue(content.startsWith("> **配套原视频**：[《D02 教学讲义》](https://www.bilibili.com/video/BV1Ya411L7gb)"));
        assertTrue(content.contains("## 1. 教学方式与讲解脉络"));
        assertEquals("https://www.bilibili.com/video/BV1Ya411L7gb", out.get("sourceUrl"));

        String userPayload = capturedPayload.get();
        assertNotNull(userPayload);
        assertTrue(userPayload.contains("[00:00]"));
        assertTrue(userPayload.contains("[13:30] 负边权是不行的"));
        assertFalse(userPayload.contains("远远远远"));

        KnowledgeDTO.LectureDraft bad = new KnowledgeDTO.LectureDraft();
        bad.setRequestId("lec_req_002");
        bad.setTitle("bad");
        bad.setWholeVideo(true);
        bad.setAllowModelExcerpts(true);
        bad.setModelFingerprint(FINGERPRINT);
        Map<String, Object> pdfRow = new LinkedHashMap<>(row);
        pdfRow.put("format", "pdf");
        when(knowledge.lectureSource("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", 1))
                .thenReturn(new KnowledgeManager.LectureSource("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", 1, pdfRow));
        assertThrows(ObjectiveException.class, () -> manager.generate("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", 1, bad));
    }

    @Test
    void lectureDraftControllerEnforcesMethodLevelShiroRoles() {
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
            KnowledgeLectureManager manager = mock(KnowledgeLectureManager.class);
            KnowledgeAdminController target = new KnowledgeAdminController();
            ReflectionTestUtils.setField(target, "knowledgeLectures", manager);
            AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
            advisor.setSecurityManager(security);
            ProxyFactory factory = new ProxyFactory(target);
            factory.setProxyTargetClass(true);
            factory.addAdvisor(advisor);
            KnowledgeAdminController proxy = (KnowledgeAdminController) factory.getProxy();

            KnowledgeDTO.LectureDraft dto = new KnowledgeDTO.LectureDraft();
            assertThrows(UnauthenticatedException.class, () -> proxy.lectureDraft(DOC_ID, 1, dto));
            verifyNoInteractions(manager);

            bind(security, "student");
            assertThrows(UnauthorizedException.class, () -> proxy.lectureDraft(DOC_ID, 1, dto));
            verifyNoInteractions(manager);

            Map<String, Object> ok = Collections.singletonMap("id", "x");
            when(manager.generate(DOC_ID, 1, dto)).thenReturn(ok);
            bind(security, "admin");
            CommonResult<Map<String, Object>> res = proxy.lectureDraft(DOC_ID, 1, dto);
            assertEquals(200, res.getStatus());
            assertEquals(ok, res.getData());
            verify(manager).generate(DOC_ID, 1, dto);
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
