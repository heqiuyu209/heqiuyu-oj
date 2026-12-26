package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.StreamUtils;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.pojo.dto.AiDTO;
import top.hcode.hoj.pojo.dto.KnowledgeDTO;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.utils.RedisUtils;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Timestamp;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class KnowledgePhase3Test {
    @TempDir Path mediaDir;
    private DriverManagerDataSource source;
    private JdbcTemplate jdbc;
    private KnowledgeManager manager;
    private KnowledgePdfManager pdf;
    private KnowledgeJobManager jobs;
    private RagServiceClient index;
    private AiAccessGuard access;
    private RedisUtils redis;
    @Mock private RedisTemplate<String, Object> redisTemplate;
    @Mock private ValueOperations<String, Object> valueOps;
    private Map<String, Object> redisStore;
    private boolean administrator;

    @BeforeEach
    void setUp() throws Exception {
        MockitoAnnotations.initMocks(this);
        source = new DriverManagerDataSource("jdbc:h2:mem:phase3_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE user_info(uuid VARCHAR(32) PRIMARY KEY,status INT,username VARCHAR(255))");
        jdbc.update("INSERT INTO user_info VALUES('alice',0,'Alice')");
        jdbc.execute("CREATE TABLE knowledge_learning_path_config(id INT PRIMARY KEY,content_json TEXT,updated_by VARCHAR(64),gmt_modified TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbc.execute("CREATE TABLE knowledge_video_source(document_id CHAR(32) NOT NULL,version INT NOT NULL,asset_id CHAR(32) NOT NULL,source_name VARCHAR(200) NOT NULL,source_url VARCHAR(2048),source_hash CHAR(64) NOT NULL,byte_length BIGINT NOT NULL,duration_ms BIGINT NOT NULL,mime VARCHAR(32) NOT NULL,language VARCHAR(16) NOT NULL,engine VARCHAR(64) NOT NULL,model_hash CHAR(64) NOT NULL,extraction_mode VARCHAR(16) NOT NULL,PRIMARY KEY(document_id,version))");
        String schema = StreamUtils.copyToString(new ClassPathResource("knowledge-base.sql").getInputStream(), StandardCharsets.UTF_8)
                .replace(" COLLATE=utf8mb4_bin", "");
        try (Connection c = source.getConnection()) {
            ScriptUtils.executeSqlScript(c, new ByteArrayResource(schema.getBytes(StandardCharsets.UTF_8)));
        }
        administrator = true;
        index = mock(RagServiceClient.class);
        access = mock(AiAccessGuard.class);
        when(index.configured()).thenReturn(true);
        when(index.ingest(any())).thenReturn(1);

        redisStore = new HashMap<>();
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(any())).thenAnswer(inv -> redisStore.get(inv.getArgument(0)));
        doAnswer(inv -> {
            redisStore.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(valueOps).set(anyString(), any(), anyLong(), any());
        when(valueOps.increment(anyString(), anyLong())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            long delta = inv.getArgument(1);
            long next = ((Number) redisStore.getOrDefault(key, 0L)).longValue() + delta;
            redisStore.put(key, next);
            return next;
        });
        when(redisTemplate.delete(anyString())).thenAnswer(inv -> redisStore.remove(inv.getArgument(0)) != null);
        redis = new RedisUtils();
        redis.setRedisTemplate(redisTemplate);

        manager = new KnowledgeManager() {
            @Override protected String uid() { return "alice"; }
            @Override protected boolean maintainer() { return administrator; }
        };
        jobs = new KnowledgeJobManager();
        pdf = new KnowledgePdfManager();
        DataSourceTransactionManager txManager = new DataSourceTransactionManager(source);
        for (Object bean : Arrays.asList(manager, jobs)) {
            ReflectionTestUtils.setField(bean, "jdbc", jdbc);
            ReflectionTestUtils.setField(bean, "transactions", txManager);
            ReflectionTestUtils.setField(bean, "index", index);
            ReflectionTestUtils.setField(bean, "mediaDirectory", mediaDir.toString());
        }
        ReflectionTestUtils.setField(manager, "access", access);
        ReflectionTestUtils.setField(manager, "redisUtils", redis);
        ReflectionTestUtils.setField(pdf, "knowledge", manager);
        ReflectionTestUtils.setField(pdf, "parser", index);
        ReflectionTestUtils.setField(pdf, "jdbc", jdbc);
        ReflectionTestUtils.setField(pdf, "mediaDirectory", mediaDir.toString());
    }

    @AfterEach
    void tearDown() {
        jobs.close();
        ThreadContext.remove();
    }

    private void insertPublishedDoc(String docId, String visibility, String content) {
        String hash = RagServiceClient.hash(content);
        Timestamp now = new Timestamp(System.currentTimeMillis());
        jdbc.update("INSERT INTO knowledge_document(id,title,visibility,state,latest_version,published_version,revision,created_by,request_id,creation_hash,created_at,updated_at) VALUES(?,?,?,'ACTIVE',1,1,1,'alice',?,?,?,?)",
                docId, "讲义-" + docId.substring(0, 6), visibility, "req_" + docId, hash, now, now);
        jdbc.update("INSERT INTO knowledge_version(document_id,version,title,format,content_hash,content,state,chunks,created_by,created_at,indexed_at) VALUES(?,1,?,'markdown',?,?,'INDEXED',1,'alice',?,?)",
                docId, "讲义-" + docId.substring(0, 6), hash, content, now, now);
    }

    private KnowledgeIndexDTO.Hit makeHit(String docId, String content) {
        KnowledgeIndexDTO.Hit hit = new KnowledgeIndexDTO.Hit();
        hit.setDocumentId(docId);
        hit.setVersion(1);
        hit.setContentHash(RagServiceClient.hash(content));
        hit.setTitle("讲义-" + docId.substring(0, 6));
        hit.setExcerpt(content);
        hit.setChunkId(String.format("%064x", Integer.parseInt(docId.substring(24), 16)));
        hit.setChunkHash(RagServiceClient.hash(content));
        hit.setChunkIndex(0);
        hit.setHeadingPath("概念");
        hit.setScore(0.85);
        return hit;
    }

    @Test
    void over500PublishedDocsRouteToScopeRetrievalWithAuthoritativeMysqlFiltering() {
        String publicContent = "公开讲义内容";
        String adminContent = "仅管理员讲义内容";
        for (int i = 1; i <= 515; i++) {
            insertPublishedDoc(String.format("%032x", i), "PUBLIC", publicContent);
        }
        String adminId = String.format("%032x", 516);
        insertPublishedDoc(adminId, "ADMIN", adminContent);

        KnowledgeIndexDTO.Hit pubHit = makeHit(String.format("%032x", 10), publicContent);
        KnowledgeIndexDTO.Hit adminHit = makeHit(adminId, adminContent);
        when(index.retrieveByScope(eq("什么是前缀和"), any(), eq(10)))
                .thenReturn(Arrays.asList(pubHit, adminHit));

        administrator = false;
        KnowledgeDTO.Search search = new KnowledgeDTO.Search();
        search.setQuery("什么是前缀和");
        search.setTopK(5);
        KnowledgeManager.Context ctx = manager.retrieve("alice", search);
        assertEquals(1, ctx.hits.size());
        assertEquals(String.format("%032x", 10), ctx.hits.get(0).getDocumentId());
        verify(index).retrieveByScope(eq("什么是前缀和"), argThat(f -> "PUBLIC".equals(f.getVisibilityScope())), eq(10));
        verify(index, never()).retrieve(anyString(), anyList(), anyInt());

        KnowledgeManager.Context cached = manager.retrieve("alice", search);
        assertEquals(1, cached.hits.size());
        verify(index, times(1)).retrieveByScope(anyString(), any(), anyInt());
    }

    @Test
    void pdfBinaryOffloadsToPrivateMediaDiskAndStillReadsLegacyBlobs() throws Exception {
        byte[] bytes = "%PDF-1.7-disk-offload-content".getBytes(StandardCharsets.UTF_8);
        String text = "第一页前缀和讲解。";
        KnowledgeDTO.PdfText parsed = new KnowledgeDTO.PdfText();
        parsed.setContent(text);
        parsed.setPages(1);
        parsed.setEmptyPages(Collections.emptyList());
        when(index.extractPdf(any())).thenReturn(parsed);

        KnowledgeDTO.Upload meta = new KnowledgeDTO.Upload();
        meta.setTitle("磁盘 PDF");
        meta.setVisibility("PUBLIC");
        meta.setRequestId("pdf_disk_nonce_001");
        String docId = (String) pdf.upload(null, meta, "notes.pdf", new ByteArrayInputStream(bytes), bytes.length).get("id");

        Map<String, Object> row = jdbc.queryForMap("SELECT storage_path,source_data FROM knowledge_source WHERE document_id=?", docId);
        assertNull(row.get("source_data"));
        String storagePath = (String) row.get("storage_path");
        assertNotNull(storagePath);
        assertTrue(storagePath.matches("pdfs/[a-f0-9]{32}\\.pdf"));
        assertArrayEquals(bytes, Files.readAllBytes(mediaDir.resolve(storagePath)));

        List<byte[]> captured = new ArrayList<>();
        pdf.adminOriginal(docId, 1, (name, data) -> captured.add(data));
        assertEquals(1, captured.size());
        assertArrayEquals(bytes, captured.get(0));

        jdbc.update("UPDATE knowledge_source SET storage_path=NULL, source_data=? WHERE document_id=?", bytes, docId);
        captured.clear();
        pdf.adminOriginal(docId, 1, (name, data) -> captured.add(data));
        assertEquals(1, captured.size());
        assertArrayEquals(bytes, captured.get(0));

        Map<String, Object> badRow = new HashMap<>();
        badRow.put("storage_path", "../etc/passwd");
        badRow.put("source_hash", RagServiceClient.hash(bytes));
        badRow.put("byte_length", bytes.length);
        assertEquals(503, assertThrows(ObjectiveException.class,
                () -> KnowledgePdfManager.readStoredBytes(mediaDir.toString(), badRow)).getStatus());
    }

    @Test
    void publishAndVisibilityBumpRedisEpochAndSyncDocumentStatus() {
        KnowledgeDTO.Upload dto = new KnowledgeDTO.Upload();
        dto.setRequestId("status_sync_nonce_1");
        dto.setTitle("状态同步测试");
        dto.setFormat("markdown");
        dto.setContent("# 概念\n\n测试正文");
        dto.setVisibility("ADMIN");
        dto.setDifficultyTier("L2_CONTEST_BASIC");
        dto.setCanonicalTopicId("graph.shortest_path.dijkstra");
        String docId = (String) manager.create(dto).get("id");
        assertTrue(jobs.processOne());

        KnowledgeDTO.Change pub = new KnowledgeDTO.Change();
        pub.setVersion(1);
        pub.setExpectedRevision(((Number) manager.detail(docId).get("revision")).longValue());
        manager.publish(docId, pub);

        verify(index).syncDocumentStatus(eq(docId), argThat(s ->
                "ADMIN".equals(s.getVisibility()) && "ACTIVE".equals(s.getDocState())
                        && Integer.valueOf(1).equals(s.getActiveVersion())));
        assertEquals(1L, redisStore.get("hoj:kb:ret:epoch"));

        KnowledgeDTO.Change vis = new KnowledgeDTO.Change();
        vis.setVisibility("PUBLIC");
        vis.setExpectedRevision(((Number) manager.detail(docId).get("revision")).longValue());
        manager.changeVisibility(docId, vis);
        assertEquals(2L, redisStore.get("hoj:kb:ret:epoch"));
    }

    @Test
    void canonicalTopicRegistryLinksTutoringToLearningPathLessons() throws Exception {
        CanonicalTopicRegistry registry = new CanonicalTopicRegistry();
        assertEquals("graph.shortest_path.dijkstra", registry.resolve("dijkstra"));
        assertEquals("dp.knapsack.01", registry.resolve("dp.knapsack"));
        assertEquals("basics.binary_search", registry.resolve("algo-binary-search"));

        KnowledgeLearningManager learning = new KnowledgeLearningManager(jdbc, new ObjectMapper(), access);
        learning.setRedisUtils(redis);
        learning.setCanonicalTopics(registry);

        List<Map<String, Object>> lessons = learning.lessonsForCanonicalTopic("basics.binary_search");
        assertFalse(lessons.isEmpty());
        assertEquals("algo-binary-search", lessons.get(0).get("lessonId"));
        assertTrue(redisStore.containsKey(KnowledgeLearningManager.LEARNING_PATH_CACHE_KEY));

        AccountProfile profile = new AccountProfile();
        profile.setUid("alice");
        profile.setUsername("Alice");
        Subject subject = mock(Subject.class);
        when(subject.getPrincipal()).thenReturn(profile);
        ThreadContext.bind(subject);

        List<KnowledgeLearningManager.Stage> stages = new ArrayList<>();
        for (Object item : (List<?>) learning.adminGet().get("stages")) {
            stages.add((KnowledgeLearningManager.Stage) item);
        }
        learning.adminSave(stages);
        verify(redisTemplate).delete(KnowledgeLearningManager.LEARNING_PATH_CACHE_KEY);
    }

    @Test
    void longVideoLectureUsesTimeWindowMapReduceInsteadOfStrideSampling() {
        List<Map<String, Object>> segments = new ArrayList<>();
        for (int i = 0; i < 24; i++) {
            long start = i * 110_000L;
            StringBuilder cue = new StringBuilder();
            for (int j = 0; j < 45; j++) {
                cue.append("第").append(i + 1).append("段第").append(j + 1)
                        .append("句讲解动态规划状态转移与前缀和优化边界。");
            }
            Map<String, Object> seg = new LinkedHashMap<>();
            seg.put("startMs", start);
            seg.put("endMs", start + 100_000L);
            seg.put("text", cue.toString());
            segments.add(seg);
        }
        String transcriptJson;
        try {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", 1);
            doc.put("durationMs", 2_700_000L);
            doc.put("segments", segments);
            transcriptJson = new ObjectMapper().writeValueAsString(doc);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }

        assertTrue(KnowledgeLectureManager.needsMapReduce(transcriptJson, 28000));
        List<KnowledgeLectureManager.TranscriptWindow> windows =
                KnowledgeLectureManager.splitTranscriptWindows(VideoTranscript.parse(transcriptJson), 20L * 60_000L, 14000);
        assertTrue(windows.size() >= 3);

        KnowledgeDTO.Upload upload = new KnowledgeDTO.Upload();
        upload.setRequestId("long_video_nonce_1");
        upload.setTitle("长视频讲义测试");
        upload.setFormat("text");
        upload.setContent("placeholder");
        upload.setVisibility("ADMIN");
        String videoId = String.format("%032x", 999);
        Timestamp now = new Timestamp(System.currentTimeMillis());
        jdbc.update("INSERT INTO knowledge_document(id,title,visibility,state,latest_version,revision,created_by,request_id,creation_hash,created_at,updated_at) VALUES(?,?,?,'ACTIVE',1,1,'alice','req_vid',?,?,?)",
                videoId, "长视频课程", "ADMIN", RagServiceClient.hash(transcriptJson), now, now);
        jdbc.update("INSERT INTO knowledge_version(document_id,version,title,format,content_hash,content,state,chunks,created_by,created_at) VALUES(?,1,?,'video',?,?,'INDEXED',1,'alice',?)",
                videoId, "长视频课程", RagServiceClient.hash(transcriptJson), transcriptJson, now);

        KnowledgeLectureManager lecture = new KnowledgeLectureManager();
        AiAssistantManager assistant = mock(AiAssistantManager.class);
        KnowledgeManager adminManager = new KnowledgeManager() {
            @Override protected String uid() { return "alice"; }
            @Override protected boolean maintainer() { return true; }
            @Override void requireActiveAdmin(String uid) { }
        };
        ReflectionTestUtils.setField(adminManager, "jdbc", jdbc);
        ReflectionTestUtils.setField(adminManager, "transactions", new DataSourceTransactionManager(source));
        ReflectionTestUtils.setField(adminManager, "index", index);
        ReflectionTestUtils.setField(adminManager, "access", access);
        ReflectionTestUtils.setField(lecture, "knowledge", adminManager);
        ReflectionTestUtils.setField(lecture, "assistant", assistant);
        ReflectionTestUtils.setField(lecture, "access", access);
        ReflectionTestUtils.setField(lecture, "json", new ObjectMapper());

        AtomicInteger mapCalls = new AtomicInteger();
        when(assistant.generateFromMaterialForActor(eq("alice"), anyList(), anyString(), any()))
                .thenAnswer(inv -> {
                    List<Map<String, String>> msgs = inv.getArgument(1);
                    String sys = msgs.get(0).get("content");
                    if (sys.contains("时间窗口")) {
                        int n = mapCalls.incrementAndGet();
                        return Collections.singletonMap("content", "窗口" + n + "要点 [00:00] 推导定义");
                    }
                    return Collections.singletonMap("content", "## 1. 教学方式与讲解脉络\n完整讲义");
                });

        KnowledgeDTO.LectureDraft draft = new KnowledgeDTO.LectureDraft();
        draft.setRequestId("lecture_mr_nonce_1");
        draft.setTitle("MapReduce 生成讲义");
        draft.setWholeVideo(true);
        draft.setCodeLanguages(Collections.emptyList());
        draft.setAllowModelExcerpts(true);
        draft.setModelFingerprint(String.join("", Collections.nCopies(64, "a")));

        Map<String, Object> created = lecture.generateForActor("alice", videoId, 1, draft, null);
        assertNotNull(created.get("id"));
        assertEquals(windows.size(), mapCalls.get());
    }
}
