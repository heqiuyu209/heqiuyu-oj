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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.controller.admin.KnowledgeAdminController;
import top.hcode.hoj.controller.admin.KnowledgeLearningAdminController;
import top.hcode.hoj.pojo.dto.KnowledgeDTO;
import top.hcode.hoj.shiro.AccountProfile;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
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
        AtomicInteger calls = new AtomicInteger();
        when(knowledge.lectureSourceForAdmin("root", DOC_ID, 1)).thenReturn(source);
        when(knowledge.replayLectureForAdmin(eq("root"), eq("lec_req_001"), any())).thenReturn(null);
        when(assistant.generateFromMaterialForActor(eq("root"), any(), eq(FINGERPRINT), any()))
                .thenAnswer(inv -> {
                    int step = calls.incrementAndGet();
                    List<?> sent = inv.getArgument(1);
                    Map<?, ?> userMessage = (Map<?, ?>) sent.get(1);
                    if (step == 1) {
                        capturedPayload.set(String.valueOf(userMessage.get("content")));
                        return Collections.singletonMap("content",
                                "## 1. 教学方式与讲解脉络\n由浅入深。\n\n"
                                        + "## 2. 核心算法原理与推导\n贪心松弛。\n\n"
                                        + "## 4. 复杂度与语言选型对比\n时间复杂度 O(m log m)。\n\n"
                                        + "## 5. 常见易错点与适用边界\n不可处理负边权。\n\n"
                                        + "## 6. 关键讲解时间轴\n- [13:30] 负边权限制");
                    }
                    return Collections.singletonMap("content",
                            "```cpp\n#include <bits/stdc++.h>\nusing namespace std;\nint main() { return 0; }\n```\n\n"
                                    + "```python\nimport sys, heapq\ndef solve():\n    pass\n```\n\n"
                                    + "```java\nimport java.io.*;\npublic class Main {\n    public static void main(String[] args) {}\n}\n```");
                });
        when(knowledge.createLectureForAdmin(eq("root"), eq(source), eq("lec_req_001"), any(), eq("D02 教学讲义"), any()))
                .thenAnswer(inv -> {
                    Map<String, Object> saved = new LinkedHashMap<>();
                    saved.put("id", "abcd1234abcd1234abcd1234abcd1234");
                    saved.put("content", inv.getArgument(5));
                    saved.put("sourceUrl", ((KnowledgeManager.LectureSource) inv.getArgument(1)).sourceUrl);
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
        assertEquals(2, calls.get());
        assertTrue(content.startsWith("> **配套原视频**：[《D02 教学讲义》](https://www.bilibili.com/video/BV1Ya411L7gb)"));
        assertTrue(content.contains("## 1. 教学方式与讲解脉络"));
        assertTrue(content.contains("## 3. 多语言标准实现"));
        assertTrue(content.contains("```cpp\n"));
        assertTrue(content.contains("```python\n"));
        assertTrue(content.contains("```java\n"));
        assertTrue(content.indexOf("## 3. 多语言标准实现") < content.indexOf("## 4. 复杂度与语言选型对比"));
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
        when(knowledge.lectureSourceForAdmin("root", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", 1))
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

    @Test
    void codeLanguageNormalizationAndAntiTruncationValidation() {
        assertEquals(Arrays.asList("cpp", "python", "java"), KnowledgeLectureManager.normalizeCodeLanguages(null, true));
        assertEquals(Collections.emptyList(), KnowledgeLectureManager.normalizeCodeLanguages(null, false));
        assertEquals(Collections.emptyList(), KnowledgeLectureManager.normalizeCodeLanguages(Collections.emptyList(), true));
        assertEquals(Arrays.asList("cpp", "python", "java"),
                KnowledgeLectureManager.normalizeCodeLanguages(Arrays.asList("Java", "py", "C++", "python3"), false));
        assertThrows(ObjectiveException.class,
                () -> KnowledgeLectureManager.normalizeCodeLanguages(Collections.singletonList("rust"), false));

        String valid = "```python\nimport sys\ndata = sys.stdin.read()\nprint(data)\n```\n"
                + "```c++\n#include <bits/stdc++.h>\nusing namespace std;\nint main(){}\n```";
        String normalized = KnowledgeLectureManager.extractAndValidateCodeBlocks(valid, Arrays.asList("cpp", "python"));
        assertTrue(normalized.startsWith("```cpp\n"));
        assertTrue(normalized.contains("\n\n```python\n"));

        assertThrows(ObjectiveException.class, () -> KnowledgeLectureManager.extractAndValidateCodeBlocks(
                "```cpp\n#include <bits/stdc++.h>\nint main() {\n", Arrays.asList("cpp")));
        assertThrows(ObjectiveException.class, () -> KnowledgeLectureManager.extractAndValidateCodeBlocks(
                "```cpp\n#include <bits/stdc++.h>\nusing namespace std;\nint main(){}\n```", Arrays.asList("cpp", "java")));
    }

    @Test
    void mergeCodeTemplatesReplacesSection3OrInsertsBeforeSection4() {
        String proseWithout3 = "## 1. 脉络\nA\n\n## 4. 复杂度\nB";
        String blocks = "```cpp\nint x = 1;\nint y = 2;\nreturn x + y;\n```";
        String inserted = KnowledgeLectureManager.mergeCodeTemplatesSection(proseWithout3, blocks);
        assertTrue(inserted.indexOf("## 1. 脉络") < inserted.indexOf("## 3. 多语言标准实现"));
        assertTrue(inserted.indexOf("## 3. 多语言标准实现") < inserted.indexOf("## 4. 复杂度"));

        String proseWith3 = "## 1. 脉络\nA\n\n## 3. 代码实现要点\nold\n\n## 4. 复杂度\nB";
        String replaced = KnowledgeLectureManager.mergeCodeTemplatesSection(proseWith3, blocks);
        assertFalse(replaced.contains("old"));
        assertTrue(replaced.contains("## 3. 多语言标准实现"));
        assertTrue(replaced.contains("## 4. 复杂度"));
    }

    @Test
    void codeTemplatesAndAttachMaterialEnforceMethodLevelShiroAndIdempotency() throws Exception {
        DefaultSecurityManager security = new DefaultSecurityManager(new AuthorizingRealm() {
            @Override
            protected AuthenticationInfo doGetAuthenticationInfo(AuthenticationToken token) {
                return null;
            }

            @Override
            protected AuthorizationInfo doGetAuthorizationInfo(PrincipalCollection principals) {
                AccountProfile principal = (AccountProfile) principals.getPrimaryPrincipal();
                SimpleAuthorizationInfo info = new SimpleAuthorizationInfo();
                info.addRole("root".equals(principal.getUid()) || "admin".equals(principal.getUid()) ? principal.getUid() : "default_user");
                return info;
            }
        });
        ThreadContext.bind(security);
        try {
            KnowledgeLectureManager lecManager = mock(KnowledgeLectureManager.class);
            KnowledgeAdminController adminTarget = new KnowledgeAdminController();
            ReflectionTestUtils.setField(adminTarget, "knowledgeLectures", lecManager);
            AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
            advisor.setSecurityManager(security);
            ProxyFactory adminFactory = new ProxyFactory(adminTarget);
            adminFactory.setProxyTargetClass(true);
            adminFactory.addAdvisor(advisor);
            KnowledgeAdminController adminProxy = (KnowledgeAdminController) adminFactory.getProxy();

            KnowledgeDTO.CodeTemplates ctDto = new KnowledgeDTO.CodeTemplates();
            assertThrows(UnauthenticatedException.class, () -> adminProxy.codeTemplates(DOC_ID, 1, ctDto));
            bind(security, "student");
            assertThrows(UnauthorizedException.class, () -> adminProxy.codeTemplates(DOC_ID, 1, ctDto));
            bind(security, "admin");
            when(lecManager.generateCodeTemplates(DOC_ID, 1, ctDto)).thenReturn(Collections.singletonMap("content", "ok"));
            assertEquals(200, adminProxy.codeTemplates(DOC_ID, 1, ctDto).getStatus());

            DriverManagerDataSource ds = new DriverManagerDataSource(
                    "jdbc:h2:mem:attach_test_" + System.nanoTime() + ";MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1", "sa", "");
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            jdbc.execute("CREATE TABLE knowledge_document (id VARCHAR(32) PRIMARY KEY, state VARCHAR(16) NOT NULL)");
            jdbc.execute("CREATE TABLE knowledge_learning_path_config (id INT PRIMARY KEY, content_json TEXT NOT NULL, updated_by VARCHAR(64), gmt_modified TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
            jdbc.update("INSERT INTO knowledge_document(id, state) VALUES (?, 'ACTIVE')", DOC_ID);
            KnowledgeLearningManager realLearning = new KnowledgeLearningManager(jdbc, new ObjectMapper(), mock(AiAccessGuard.class));

            KnowledgeLearningAdminController lpTarget = new KnowledgeLearningAdminController();
            ReflectionTestUtils.setField(lpTarget, "manager", realLearning);
            ProxyFactory lpFactory = new ProxyFactory(lpTarget);
            lpFactory.setProxyTargetClass(true);
            lpFactory.addAdvisor(advisor);
            KnowledgeLearningAdminController lpProxy = (KnowledgeLearningAdminController) lpFactory.getProxy();

            KnowledgeLearningAdminController.AttachRequest req = new KnowledgeLearningAdminController.AttachRequest();
            req.lessonId = "algo-graphs";
            req.documentId = DOC_ID;
            req.heading = "Dijkstra 最短路讲义";

            ThreadContext.unbindSubject();
            assertThrows(UnauthenticatedException.class, () -> lpProxy.attachMaterial(req));
            bind(security, "student");
            assertThrows(UnauthorizedException.class, () -> lpProxy.attachMaterial(req));

            bind(security, "admin");
            Map<String, Object> first = lpProxy.attachMaterial(req).getData();
            assertEquals(true, first.get("attached"));
            assertEquals(false, first.get("alreadyAttached"));
            Map<String, Object> second = lpProxy.attachMaterial(req).getData();
            assertEquals(true, second.get("attached"));
            assertEquals(true, second.get("alreadyAttached"));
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
