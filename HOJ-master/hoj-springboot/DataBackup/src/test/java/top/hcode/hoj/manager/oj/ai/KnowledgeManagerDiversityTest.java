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
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import top.hcode.hoj.utils.RedisUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class KnowledgeManagerDiversityTest {
    @AfterEach
    void tearDown() {
        ThreadContext.unbindSubject();
        new RedisUtils().setRedisTemplate(null);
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
        List<?> items = (List<?>) out.get("items");
        assertEquals(1, items.size());
        Map<?, ?> first = (Map<?, ?>) items.get(0);
        assertEquals("K1", first.get("citationId"));
        assertEquals("doc-1", first.get("documentId"));
        verify(access, times(2)).requireChat("user-1");
    }

    @SuppressWarnings("unchecked")
    private static ValueOperations<String, Object> mockValueOps() {
        return mock(ValueOperations.class);
    }

    @SuppressWarnings("unchecked")
    private static RedisUtils fakeRedis(ValueOperations<String, Object> valueOps) {
        RedisTemplate<String, Object> template = mock(RedisTemplate.class);
        when(template.opsForValue()).thenReturn(valueOps);
        RedisUtils redis = new RedisUtils();
        redis.setRedisTemplate(template);
        return redis;
    }

    @Test
    void startupBackfillSkipsUnchangedDocumentsViaRedisDigest() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        RagServiceClient index = mock(RagServiceClient.class);
        ValueOperations<String, Object> valueOps = mockValueOps();
        RedisUtils redis = fakeRedis(valueOps);
        when(index.configured()).thenReturn(true);

        Map<String, Object> docRow = new HashMap<>();
        docRow.put("state", "ACTIVE");
        docRow.put("visibility", "PUBLIC");
        docRow.put("published_version", 1);
        docRow.put("difficulty_tier", "BASIC");
        docRow.put("topic_tags", "[\"dp\"]");
        docRow.put("canonical_topic_id", "dp-intro");
        String digest = KnowledgeManager.statusDigest(docRow);

        when(jdbc.queryForList(contains("WHERE state='ACTIVE' AND published_version IS NOT NULL")))
                .thenReturn(Collections.singletonList(Collections.singletonMap("id", "doc-a")));
        when(jdbc.queryForList(contains("FROM knowledge_document WHERE id=?"), eq("doc-a")))
                .thenReturn(Collections.singletonList(docRow));
        when(valueOps.get("ai:knowledge-status-digest:doc-a")).thenReturn(digest);

        KnowledgeManager manager = new KnowledgeManager();
        ReflectionTestUtils.setField(manager, "jdbc", jdbc);
        ReflectionTestUtils.setField(manager, "index", index);
        ReflectionTestUtils.setField(manager, "redisUtils", redis);

        Map<String, Object> summary = manager.syncAllDocumentStatusesInternal(false);
        assertEquals(1, summary.get("total"));
        assertEquals(0, summary.get("synced"));
        assertEquals(1, summary.get("skipped"));
        assertEquals(0, summary.get("failed"));
        verify(index, never()).syncDocumentStatus(anyString(), any(KnowledgeIndexDTO.DocumentStatus.class));
    }

    @Test
    void startupBackfillSyncsChangedDigestAndManualResyncForcesAll() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        RagServiceClient index = mock(RagServiceClient.class);
        ValueOperations<String, Object> valueOps = mockValueOps();
        RedisUtils redis = fakeRedis(valueOps);
        when(index.configured()).thenReturn(true);

        Map<String, Object> docRow = new HashMap<>();
        docRow.put("state", "ACTIVE");
        docRow.put("visibility", "PUBLIC");
        docRow.put("published_version", 2);
        docRow.put("difficulty_tier", "INTERMEDIATE");
        docRow.put("topic_tags", "[\"graph\"]");
        docRow.put("canonical_topic_id", "dijkstra");
        String digest = KnowledgeManager.statusDigest(docRow);

        when(jdbc.queryForList(contains("WHERE state='ACTIVE' AND published_version IS NOT NULL")))
                .thenReturn(Collections.singletonList(Collections.singletonMap("id", "doc-b")));
        when(jdbc.queryForList(contains("FROM knowledge_document WHERE id=?"), eq("doc-b")))
                .thenReturn(Collections.singletonList(docRow));
        when(valueOps.get("ai:knowledge-status-digest:doc-b")).thenReturn("stale-digest");

        KnowledgeManager manager = new KnowledgeManager();
        ReflectionTestUtils.setField(manager, "jdbc", jdbc);
        ReflectionTestUtils.setField(manager, "index", index);
        ReflectionTestUtils.setField(manager, "redisUtils", redis);

        Map<String, Object> startup = manager.syncAllDocumentStatusesInternal(false);
        assertEquals(1, startup.get("synced"));
        assertEquals(0, startup.get("skipped"));
        assertEquals(0, startup.get("failed"));
        verify(index, times(1)).syncDocumentStatus(eq("doc-b"), any(KnowledgeIndexDTO.DocumentStatus.class));
        verify(valueOps, times(1)).set("ai:knowledge-status-digest:doc-b", digest);

        when(valueOps.get("ai:knowledge-status-digest:doc-b")).thenReturn(digest);
        Map<String, Object> forced = manager.syncAllDocumentStatusesInternal(true);
        assertEquals(1, forced.get("synced"));
        assertEquals(0, forced.get("skipped"));
        assertEquals(0, forced.get("failed"));
        verify(index, times(2)).syncDocumentStatus(eq("doc-b"), any(KnowledgeIndexDTO.DocumentStatus.class));
    }

    @Test
    void sharedSubquestionLoopDiversifiesAndDeduplicatesAcrossBothRetrievalPaths() {
        AiAccessGuard access = mock(AiAccessGuard.class);
        RagServiceClient index = mock(RagServiceClient.class);
        KnowledgeManager manager = new KnowledgeManager();
        ReflectionTestUtils.setField(manager, "access", access);
        ReflectionTestUtils.setField(manager, "index", index);

        top.hcode.hoj.pojo.dto.KnowledgeDTO.Search dto = new top.hcode.hoj.pojo.dto.KnowledgeDTO.Search();
        dto.setQuery("1. 前缀和怎么写？\n2. 二分查找边界怎么定？");
        dto.setTopK(5);

        KnowledgeIndexDTO.Hit p1 = hit("pdf", "c1", 0.72);
        KnowledgeIndexDTO.Hit p2 = hit("pdf", "c2", 0.71);
        KnowledgeIndexDTO.Hit p3 = hit("pdf", "c3", 0.70);
        KnowledgeIndexDTO.Hit l1 = hit("lec1", "s1", 0.65);
        KnowledgeIndexDTO.Hit l2 = hit("lec2", "s2", 0.60);
        KnowledgeIndexDTO.Hit subExtra = hit("lec3", "s3", 0.59);
        List<KnowledgeIndexDTO.Hit> primaryRaw = Arrays.asList(p1, p2, p3, l1, l2);

        KnowledgeIndexDTO.VersionRef ref = new KnowledgeIndexDTO.VersionRef();
        ref.setDocumentId("pdf");
        ref.setVersion(1);
        ref.setContentHash(String.join("", Collections.nCopies(64, "a")));
        List<KnowledgeIndexDTO.VersionRef> refs = Collections.singletonList(ref);
        KnowledgeIndexDTO.RetrieveFilter filter = new KnowledgeIndexDTO.RetrieveFilter();
        filter.setVisibilityScope("PUBLIC");

        when(index.retrieve(anyString(), eq(refs), eq(10))).thenReturn(primaryRaw);
        when(index.retrieve(contains("前缀和"), eq(refs), eq(3))).thenReturn(Arrays.asList(p1, subExtra));
        when(index.retrieve(contains("二分查找"), eq(refs), eq(3))).thenReturn(Arrays.asList(l1, hit("lec4", "s4", 0.58)));

        when(index.retrieveByScope(anyString(), eq(filter), eq(10))).thenReturn(primaryRaw);
        when(index.retrieveByScope(contains("前缀和"), eq(filter), eq(3))).thenReturn(Arrays.asList(p1, subExtra));
        when(index.retrieveByScope(contains("二分查找"), eq(filter), eq(3))).thenReturn(Arrays.asList(l1, hit("lec4", "s4", 0.58)));

        List<KnowledgeIndexDTO.Hit> viaRefs = ReflectionTestUtils.invokeMethod(
                manager, "retrieveEvidence", "u1", dto, refs, filter);
        List<KnowledgeIndexDTO.Hit> viaScope = ReflectionTestUtils.invokeMethod(
                manager, "retrieveEvidenceByScope", "u1", dto, filter);

        assertEquals(5, viaRefs.size());
        assertEquals(5, viaScope.size());
        assertEquals(Arrays.asList("c1", "c2", "s1", "s3", "s4"),
                viaRefs.stream().map(KnowledgeIndexDTO.Hit::getChunkId).collect(java.util.stream.Collectors.toList()));
        assertEquals(Arrays.asList("c1", "c2", "s1", "s3", "s4"),
                viaScope.stream().map(KnowledgeIndexDTO.Hit::getChunkId).collect(java.util.stream.Collectors.toList()));
        assertEquals(2L, viaRefs.stream().filter(h -> "pdf".equals(h.getDocumentId())).count());
    }
}
