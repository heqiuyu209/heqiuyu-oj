package top.hcode.hoj.manager.oj.ai;

import org.apache.shiro.authc.AuthenticationInfo;
import org.apache.shiro.authc.AuthenticationToken;
import org.apache.shiro.authc.SimpleAuthenticationInfo;
import org.apache.shiro.authc.UsernamePasswordToken;
import org.apache.shiro.authz.AuthorizationException;
import org.apache.shiro.authz.AuthorizationInfo;
import org.apache.shiro.authz.SimpleAuthorizationInfo;
import org.apache.shiro.authz.UnauthenticatedException;
import org.apache.shiro.mgt.DefaultSecurityManager;
import org.apache.shiro.realm.AuthorizingRealm;
import org.apache.shiro.spring.security.interceptor.AuthorizationAttributeSourceAdvisor;
import org.apache.shiro.subject.PrincipalCollection;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.controller.admin.KnowledgeAdminController;

import java.lang.reflect.Constructor;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class KnowledgeManagerDiversityTest {
    @AfterEach
    void tearDown() {
        ThreadContext.unbindSubject();
    }

    private static KnowledgeIndexDTO.Hit hit(String docId, String chunkId, double score) {
        KnowledgeIndexDTO.Hit h = new KnowledgeIndexDTO.Hit();
        h.setDocumentId(docId);
        h.setChunkId(chunkId);
        h.setScore(score);
        h.setVersion(1);
        return h;
    }

    @Test
    void capsDominantPdfAndPromotesDiverseLecture() {
        List<KnowledgeIndexDTO.Hit> raw = Arrays.asList(
                hit("pdf", "c1", 0.70),
                hit("pdf", "c2", 0.69),
                hit("pdf", "c3", 0.68),
                hit("pdf", "c4", 0.67),
                hit("pdf", "c5", 0.66),
                hit("lec04", "s1", 0.62),
                hit("lec05", "s2", 0.60),
                hit("lec06", "s3", 0.58)
        );
        List<KnowledgeIndexDTO.Hit> out = KnowledgeManager.diversifyHits(raw, 5, 2);
        assertEquals(5, out.size());
        long pdfCount = out.stream().filter(h -> "pdf".equals(h.getDocumentId())).count();
        assertEquals(2L, pdfCount);
        assertEquals("pdf", out.get(0).getDocumentId());
        assertEquals("pdf", out.get(1).getDocumentId());
        assertEquals("lec04", out.get(2).getDocumentId());
        assertEquals("lec05", out.get(3).getDocumentId());
        assertEquals("lec06", out.get(4).getDocumentId());
    }

    @Test
    void backfillsFromOverflowWhenNotEnoughDistinctDocs() {
        List<KnowledgeIndexDTO.Hit> raw = Arrays.asList(
                hit("pdf", "c1", 0.70),
                hit("pdf", "c2", 0.69),
                hit("pdf", "c3", 0.68),
                hit("pdf", "c4", 0.67)
        );
        List<KnowledgeIndexDTO.Hit> out = KnowledgeManager.diversifyHits(raw, 4, 2);
        assertEquals(4, out.size());
        assertEquals("c1", out.get(0).getChunkId());
        assertEquals("c2", out.get(1).getChunkId());
        assertEquals("c3", out.get(2).getChunkId());
        assertEquals("c4", out.get(3).getChunkId());
    }

    @Test
    void promotesExactTitleMatchWithoutMutatingRawScore() {
        KnowledgeIndexDTO.Hit pdf = hit("pdf", "c1", 0.6387);
        pdf.setTitle("《算法竞赛中的初等数论》全文");
        KnowledgeIndexDTO.Hit prefix = hit("lec04", "p1", 0.6100);
        prefix.setTitle("04 一维前缀和与差分算法");
        List<KnowledgeIndexDTO.Hit> out = KnowledgeManager.diversifyHits(
                "一维前缀和和二维前缀和容斥公式推导", Arrays.asList(pdf, prefix), 2, 2);
        assertEquals("lec04", out.get(0).getDocumentId());
        assertEquals(0.6100, out.get(0).getScore(), 1e-6);
        assertEquals("pdf", out.get(1).getDocumentId());
    }

    @Test
    void syncStatusRouteEnforcesAdminRoleViaShiroAdvisor() {
        AuthorizingRealm realm = new AuthorizingRealm() {
            @Override
            protected AuthorizationInfo doGetAuthorizationInfo(PrincipalCollection principals) {
                SimpleAuthorizationInfo info = new SimpleAuthorizationInfo();
                if ("admin".equals(principals.getPrimaryPrincipal())) {
                    info.addRole("admin");
                }
                return info;
            }

            @Override
            protected AuthenticationInfo doGetAuthenticationInfo(AuthenticationToken token) {
                return new SimpleAuthenticationInfo(token.getPrincipal(), token.getCredentials(), getName());
            }
        };
        DefaultSecurityManager sm = new DefaultSecurityManager(realm);
        AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
        advisor.setSecurityManager(sm);

        KnowledgeManager manager = mock(KnowledgeManager.class);
        Map<String, Object> ok = Collections.singletonMap("synced", 16);
        when(manager.syncAllDocumentStatuses()).thenReturn(ok);

        KnowledgeAdminController target = new KnowledgeAdminController();
        ReflectionTestUtils.setField(target, "manager", manager);
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvisor(advisor);
        KnowledgeAdminController proxy = (KnowledgeAdminController) factory.getProxy();

        Subject anon = new Subject.Builder(sm).buildSubject();
        ThreadContext.bind(anon);
        assertThrows(UnauthenticatedException.class, proxy::syncStatus);

        Subject student = new Subject.Builder(sm).authenticated(true).buildSubject();
        student.login(new UsernamePasswordToken("student", "pw"));
        ThreadContext.bind(student);
        assertThrows(AuthorizationException.class, proxy::syncStatus);

        Subject admin = new Subject.Builder(sm).authenticated(true).buildSubject();
        admin.login(new UsernamePasswordToken("admin", "pw"));
        ThreadContext.bind(admin);
        assertEquals(200, proxy.syncStatus().getStatus());
        verify(manager).syncAllDocumentStatuses();
    }

    @Test
    void viewForTrustedPrincipalWorksWithoutShiroSession() throws Exception {
        ThreadContext.unbindSubject();
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AiAccessGuard access = mock(AiAccessGuard.class);
        KnowledgeManager manager = new KnowledgeManager();
        ReflectionTestUtils.setField(manager, "jdbc", jdbc);
        ReflectionTestUtils.setField(manager, "access", access);

        KnowledgeIndexDTO.Hit h = hit("doc-1", "chunk-1", 0.88);
        h.setTitle("Dijkstra");
        h.setHeadingPath("Section 1");
        h.setExcerpt("shortest path");
        h.setContentHash("hash-1");

        Map<String, Object> expected = new HashMap<>();
        expected.put("version", 1);
        expected.put("revision", 2);
        expected.put("content_hash", "hash-1");
        Map<String, Map<String, Object>> versions = Collections.singletonMap("doc-1", expected);

        Map<String, Object> dbRow = new HashMap<>();
        dbRow.put("state", "ACTIVE");
        dbRow.put("visibility", "PUBLIC");
        dbRow.put("revision", 2);
        dbRow.put("published_version", 1);
        dbRow.put("version_state", "INDEXED");
        dbRow.put("content_hash", "hash-1");
        dbRow.put("title", "Dijkstra");
        dbRow.put("content", "intro shortest path outro");
        dbRow.put("format", "markdown");

        when(jdbc.queryForList(contains("FROM knowledge_document d"), eq(1L), eq("doc-1")))
                .thenReturn(Collections.singletonList(dbRow));
        when(jdbc.queryForObject(contains("SELECT COUNT(*) FROM knowledge_document d"), eq(Integer.class),
                eq("doc-1"), eq(2), eq(1), eq("hash-1")))
                .thenReturn(1);

        Constructor<KnowledgeManager.Context> ctor = KnowledgeManager.Context.class
                .getDeclaredConstructor(String.class, String.class, List.class, Map.class);
        ctor.setAccessible(true);
        KnowledgeManager.Context ctx = ctor.newInstance(
                "user-1", "dijkstra", Collections.singletonList(h), versions);

        Map<String, Object> out = manager.viewForTrustedPrincipal(ctx, false);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) out.get("items");
        assertEquals(1, items.size());
        assertEquals("K1", items.get(0).get("citationId"));
        assertEquals("doc-1", items.get(0).get("documentId"));
        verify(access, times(2)).requireChat("user-1");
    }
}
