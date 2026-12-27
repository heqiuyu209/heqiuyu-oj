package top.hcode.hoj.manager.oj.ai;

import org.junit.jupiter.api.*;
import org.springframework.core.io.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.StreamUtils;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.pojo.dto.KnowledgeDTO;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import org.mockito.ArgumentCaptor;

class KnowledgeManagerTest {
    JdbcTemplate jdbc;KnowledgeManager manager;KnowledgeJobManager jobs;RagServiceClient index;AiAccessGuard access;
    AtomicLong clock;boolean administrator;String actor;int nonce;
    @BeforeEach void setup() throws Exception {
        DriverManagerDataSource source=new DriverManagerDataSource("jdbc:h2:mem:knowledge_"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa","");
        jdbc=new JdbcTemplate(source);jdbc.execute("CREATE TABLE user_info(uuid VARCHAR(32) PRIMARY KEY,status INT,username VARCHAR(255))");jdbc.update("INSERT INTO user_info VALUES('alice',0,'Alice'),('bob',0,'Bob')");
        String schema=StreamUtils.copyToString(new ClassPathResource("knowledge-base.sql").getInputStream(),StandardCharsets.UTF_8).replace(" COLLATE=utf8mb4_bin","");
        try(Connection c=source.getConnection()){ScriptUtils.executeSqlScript(c,new ByteArrayResource(schema.getBytes(StandardCharsets.UTF_8)));}
        administrator=true;actor="alice";clock=new AtomicLong(1000000);index=mock(RagServiceClient.class);access=mock(AiAccessGuard.class);
        when(index.configured()).thenReturn(true);when(index.ingest(any())).thenReturn(1);when(index.retrieve(anyString(),anyList(),anyInt())).thenReturn(Collections.emptyList());
        manager=new KnowledgeManager(){@Override protected String uid(){return actor;}@Override protected boolean maintainer(){return administrator;}@Override protected long now(){return clock.get();}};
        jobs=new KnowledgeJobManager(){@Override protected long now(){return clock.get();}};
        for(Object bean:Arrays.asList(manager,jobs)){ReflectionTestUtils.setField(bean,"jdbc",jdbc);ReflectionTestUtils.setField(bean,"transactions",new DataSourceTransactionManager(source));ReflectionTestUtils.setField(bean,"index",index);}
        ReflectionTestUtils.setField(manager,"access",access);
    }
    @AfterEach void cleanup(){jobs.close();}
    KnowledgeDTO.Upload upload(String text){KnowledgeDTO.Upload dto=new KnowledgeDTO.Upload();dto.setRequestId("knowledge_nonce_"+(++nonce));dto.setTitle("算法讲义");dto.setFormat("markdown");dto.setContent(text);dto.setVisibility("PUBLIC");return dto;}
    String create(){return (String)manager.create(upload("# 前缀和\n\n区间和等于两个前缀和之差。")).get("id");}
    long revision(String id){return ((Number)manager.detail(id).get("revision")).longValue();}
    KnowledgeDTO.Change change(String id,int version){KnowledgeDTO.Change dto=new KnowledgeDTO.Change();dto.setExpectedRevision(revision(id));dto.setVersion(version);return dto;}
    void publish(String id){jobs.processOne();manager.publish(id,change(id,1));}
    void fail(Runnable action,int status){assertEquals(status,assertThrows(ObjectiveException.class,action::run).getStatus());}
    KnowledgeDTO.Search search(){KnowledgeDTO.Search dto=new KnowledgeDTO.Search();dto.setQuery("怎么求区间和");return dto;}
    KnowledgeIndexDTO.Hit hit(String id,int version){Map<String,Object> row=jdbc.queryForMap("SELECT * FROM knowledge_version WHERE document_id=? AND version=?",id,version);KnowledgeIndexDTO.Hit hit=new KnowledgeIndexDTO.Hit();hit.setDocumentId(id);hit.setVersion(version);hit.setContentHash((String)row.get("content_hash"));hit.setTitle((String)row.get("title"));hit.setExcerpt((String)row.get("content"));hit.setChunkId(String.join("",Collections.nCopies(64,"a")));hit.setChunkHash(RagServiceClient.hash(hit.getExcerpt()));hit.setChunkIndex(0);hit.setHeadingPath("前缀和");hit.setScore(.8);return hit;}

    @Test void onlyAdministratorsMaintainDocumentsIncludingTeamAndProblemManagers(){
        String id=create();administrator=false;fail(()->manager.create(upload("x")),403);fail(()->manager.upload(id,upload("x")),403);
        fail(()->manager.detail(id),403);fail(()->manager.list(1,null),403);fail(()->manager.adminVersion(id,1),403);
        fail(()->manager.publish(id,null),403);fail(()->manager.unpublish(id,null),403);fail(()->manager.remove(id,null),403);fail(()->manager.retry(id,1,null),403);
    }
    @Test void createIsIdempotentAndDifferentDocumentsNeverMergeIdenticalBytes(){
        KnowledgeDTO.Upload dto=upload("same");String id=(String)manager.create(dto).get("id");assertEquals(id,manager.create(dto).get("id"));
        dto.setContent("changed");fail(()->manager.create(dto),409);assertNotEquals(id,manager.create(upload("same")).get("id"));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM knowledge_document",Integer.class));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM knowledge_job",Integer.class));
    }
    @Test void failedQueueInsertionRollsBackDocumentVersionAndNonce(){
        jdbc.execute("ALTER TABLE knowledge_job ADD CONSTRAINT reject_job CHECK (operation<>'INGEST')");
        assertThrows(RuntimeException.class,()->manager.create(upload("text")));
        for(String table:Arrays.asList("knowledge_document","knowledge_version","knowledge_command"))assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM "+table,Integer.class));
    }
    @Test void uploadCanonicalizesLineEndingsAndDoesNotTrustFrontmatterForScope(){
        KnowledgeDTO.Upload dto=upload("---\nvisibility: PUBLIC\n---\n正文\r\n第二行\r第三行");dto.setVisibility("ADMIN");String id=(String)manager.create(dto).get("id");
        assertEquals("ADMIN",manager.detail(id).get("visibility"));assertEquals(RagServiceClient.hash(dto.getContent()),jdbc.queryForObject("SELECT content_hash FROM knowledge_version",String.class));assertFalse(dto.getContent().contains("\r"));
        administrator=false;assertEquals(0,((List<?>)manager.search(search()).get("items")).size());verify(index,never()).retrieve(anyString(),anyList(),anyInt());
    }
    @Test void unchangedReuploadRecordsNonceWithoutNewVersionAndOldRetriesCannotOverwriteNewerEdit(){
        KnowledgeDTO.Upload first=upload("one");String id=(String)manager.create(first).get("id");
        KnowledgeDTO.Upload same=upload("one");same.setExpectedRevision(revision(id));manager.upload(id,same);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM knowledge_version",Integer.class));
        KnowledgeDTO.Upload next=upload("two");next.setExpectedRevision(revision(id));manager.upload(id,next);
        assertEquals(1,((Number)manager.upload(id,same).get("requestedVersion")).intValue());assertEquals(2,((Number)manager.detail(id).get("latestVersion")).intValue());
        same.setContent("three");fail(()->manager.upload(id,same),409);KnowledgeDTO.Upload stale=upload("three");stale.setExpectedRevision(1L);fail(()->manager.upload(id,stale),409);
    }
    @Test void indexCompletionDoesNotPublishAndOnlyIndexedVersionsCanPublish(){
        String id=create();fail(()->manager.publish(id,change(id,1)),409);assertNull(manager.detail(id).get("publishedVersion"));
        assertTrue(jobs.processOne());assertNull(manager.detail(id).get("publishedVersion"));manager.publish(id,change(id,1));
        administrator=false;assertEquals(1,manager.read(id,1).get("version"));fail(()->manager.read(id,2),404);
    }
    @Test void failedNewVersionPreservesPublishedOldVersionAndCanBeRetried(){
        String id=create();publish(id);KnowledgeDTO.Upload newer=upload("第二版");newer.setExpectedRevision(revision(id));manager.upload(id,newer);
        when(index.ingest(any())).thenThrow(new ObjectiveException(503,"private provider error must not be persisted"));
        for(int i=0;i<3;i++){assertTrue(jobs.processOne());clock.addAndGet(60000);}
        assertEquals("FAILED",jdbc.queryForObject("SELECT state FROM knowledge_version WHERE version=2",String.class));
        assertEquals("INDEX_UNAVAILABLE",jdbc.queryForObject("SELECT last_error FROM knowledge_job WHERE version=2",String.class));
        administrator=false;assertEquals(1,manager.read(id,null).get("version"));fail(()->manager.read(id,2),404);administrator=true;
        manager.retry(id,2,change(id,2));doReturn(1).when(index).ingest(any());assertTrue(jobs.processOne());
        assertEquals("INDEXED",jdbc.queryForObject("SELECT state FROM knowledge_version WHERE version=2",String.class));assertEquals(1,((Number)manager.detail(id).get("publishedVersion")).intValue());
    }
    @Test void deleteRevokesImmediatelyCancelsIngestAndFencesLateCompletion(){
        String id=create();Map<String,Object> lease=jobs.claim();manager.remove(id,change(id,1));jobs.succeeded(lease,1);jobs.failed(lease,"INDEX_UNAVAILABLE");
        assertEquals("DELETED",jdbc.queryForObject("SELECT state FROM knowledge_version",String.class));assertNull(manager.detail(id).get("publishedVersion"));
        administrator=false;fail(()->manager.read(id,null),404);assertEquals(0,((List<?>)manager.search(search()).get("items")).size());
        assertTrue(jobs.processOne());verify(index).delete(any());verify(index,never()).ingest(any());assertFalse(jobs.processOne());
    }
    @Test void leasesSurviveRestartAndExpiredCallbacksCannotWinOverReclaimedJob(){
        create();Map<String,Object> old=jobs.claim();assertNull(jobs.claim());clock.addAndGet(180001);Map<String,Object> current=jobs.claim();
        assertNotEquals(old.get("lease_token"),current.get("lease_token"));jobs.succeeded(old,1);jobs.failed(old,"INDEX_UNAVAILABLE");
        assertEquals("RUNNING",jdbc.queryForObject("SELECT state FROM knowledge_job",String.class));jobs.succeeded(current,1);
        assertEquals("DONE",jdbc.queryForObject("SELECT state FROM knowledge_job",String.class));assertNull(jobs.claim());
    }
    @Test void expiredLeaseCannotCompleteEvenBeforeAnotherWorkerClaims(){
        create();Map<String,Object> old=jobs.claim();clock.addAndGet(180000);jobs.succeeded(old,1);
        assertEquals("QUEUED",jdbc.queryForObject("SELECT state FROM knowledge_version",String.class));assertEquals("RUNNING",jdbc.queryForObject("SELECT state FROM knowledge_job",String.class));
    }
    @Test void unconfiguredIndexLeavesDurableJobsQueued(){create();when(index.configured()).thenReturn(false);assertFalse(jobs.processOne());assertEquals("QUEUED",jdbc.queryForObject("SELECT state FROM knowledge_job",String.class));}
    @Test void invalidContentStopsAutomaticRetriesAndDoesNotPublish(){create();when(index.ingest(any())).thenThrow(new ObjectiveException(400,"content rejected"));assertTrue(jobs.processOne());assertEquals("FAILED",jdbc.queryForObject("SELECT state FROM knowledge_job",String.class));assertEquals("INVALID_CONTENT",jdbc.queryForObject("SELECT last_error FROM knowledge_job",String.class));assertFalse(jobs.processOne());}
    @Test void publicSearchUsesOnlyCurrentPublishedAuthorizedVersionsAndNoModel(){
        String publicId=create();publish(publicId);KnowledgeDTO.Upload hidden=upload("hidden");hidden.setVisibility("ADMIN");String adminId=(String)manager.create(hidden).get("id");publish(adminId);create();
        when(index.retrieve(anyString(),anyList(),anyInt())).thenReturn(Collections.singletonList(hit(publicId,1)));administrator=false;
        Map<String,Object> result=manager.search(search());assertEquals(false,result.get("modelUsed"));assertNull(result.get("content"));
        @SuppressWarnings("unchecked") ArgumentCaptor<List<KnowledgeIndexDTO.VersionRef>> refs=ArgumentCaptor.forClass(List.class);verify(index).retrieve(anyString(),refs.capture(),eq(10));
        assertEquals(1,refs.getValue().size());assertEquals(publicId,refs.getValue().get(0).getDocumentId());
        Map<?,?> item=(Map<?,?>)((List<?>)result.get("items")).get(0);assertEquals("K1",item.get("citationId"));assertTrue(((String)item.get("url")).startsWith("/knowledge/"+publicId));assertFalse(item.containsKey("contentHash"));
    }
    @Test void multiQuestionSearchSupplementsThePrimaryResultsWithoutRepeatingChunks() {
        String first = create();
        publish(first);
        String second = create();
        publish(second);
        KnowledgeDTO.Search query = search();
        query.setQuery("怎么求区间和？前缀和如何初始化？");
        when(index.retrieve(anyString(), anyList(), anyInt())).thenReturn(Collections.singletonList(hit(first, 1)));
        when(index.retrieve(eq("前缀和如何初始化？"), anyList(), eq(3))).thenReturn(Collections.singletonList(hit(second, 1)));
        List<?> items = (List<?>) manager.search(query).get("items");
        assertEquals(2, items.size());
        assertEquals(second, ((Map<?, ?>) items.get(1)).get("documentId"));
    }

    @Test void uniqueTextAndMarkdownCitationsCarryUtf16OffsetsForThePublishedOriginal() {
        String excerpt = "使用前缀和回答静态区间查询。";
        String content = "# 开场 🚀\n\n## 区间查询\n\n" + excerpt + "\n\n结束。";
        int start = content.indexOf(excerpt);
        for (String format : Arrays.asList("text", "markdown")) {
            KnowledgeDTO.Upload draft = upload(content);
            draft.setFormat(format);
            String id = (String) manager.create(draft).get("id");
            publish(id);
            KnowledgeIndexDTO.Hit citation = hit(id, 1);
            citation.setExcerpt(excerpt);
            citation.setChunkHash(RagServiceClient.hash(excerpt));
            when(index.retrieve(anyString(), anyList(), anyInt())).thenReturn(Collections.singletonList(citation));

            Map<?,?> item = (Map<?,?>) ((List<?>) manager.search(search()).get("items")).get(0);
            assertEquals(start, item.get("sourceStart"));
            assertEquals(start + excerpt.length(), item.get("sourceEnd"));
            assertTrue(item.get("url").toString().endsWith("&from=" + start + "&to=" + (start + excerpt.length())));
            assertFalse(item.get("url").toString().contains(excerpt));
        }
    }

    @Test void ambiguousExcerptKeepsTheDocumentLinkWithoutInventingAReadLocation() {
        String excerpt = "重复的提醒";
        String id = (String) manager.create(upload("# 第一节\n\n" + excerpt + "\n\n# 第二节\n\n" + excerpt)).get("id");
        publish(id);
        KnowledgeIndexDTO.Hit citation = hit(id, 1);
        citation.setExcerpt(excerpt);
        citation.setChunkHash(RagServiceClient.hash(excerpt));
        citation.setHeadingPath("第二节");
        when(index.retrieve(anyString(), anyList(), anyInt())).thenReturn(Collections.singletonList(citation));

        Map<?,?> item = (Map<?,?>) ((List<?>) manager.search(search()).get("items")).get(0);
        assertEquals("第二节", item.get("headingPath"));
        assertFalse(item.containsKey("sourceStart"));
        assertFalse(item.containsKey("sourceEnd"));
        assertFalse(item.get("url").toString().contains("&from="));
    }

    @Test void explicitEmptyOrInvisibleDocumentSelectionNeverQueriesAll(){
        KnowledgeDTO.Upload hidden=upload("private");hidden.setVisibility("ADMIN");String id=(String)manager.create(hidden).get("id");publish(id);administrator=false;
        KnowledgeDTO.Search dto=search();dto.setDocumentIds(Collections.emptyList());assertEquals(0,((List<?>)manager.search(dto).get("items")).size());
        dto.setDocumentIds(Collections.singletonList(id));assertEquals(0,((List<?>)manager.search(dto).get("items")).size());verify(index,never()).retrieve(anyString(),anyList(),anyInt());
    }
    @Test void visibilityChangeDuringRetrievalSuppressesExcerpts(){
        String id=create();publish(id);KnowledgeIndexDTO.Hit hit=hit(id,1);administrator=false;
        when(index.retrieve(anyString(),anyList(),anyInt())).thenAnswer(call->{jdbc.update("UPDATE knowledge_document SET visibility='ADMIN',revision=revision+1 WHERE id=?",id);return Collections.singletonList(hit);});
        fail(()->manager.search(search()),409);fail(()->manager.read(id,1),404);
    }
    @Test void rejectsWithdrawalOfAnEarlierSourceDuringTheFinalExcerptCheck() {
        String earlier = create();
        String later = create();
        publish(earlier);
        publish(later);
        KnowledgeIndexDTO.Hit first = hit(earlier, 1);
        KnowledgeIndexDTO.Hit second = hit(later, 1);
        second.setChunkId(String.join("", Collections.nCopies(64, "b")));
        when(index.retrieve(anyString(), anyList(), anyInt())).thenReturn(Arrays.asList(first, second));
        administrator = false;

        AtomicInteger readsOfLaterSource = new AtomicInteger();
        JdbcTemplate verifyingJdbc = new JdbcTemplate(jdbc.getDataSource()) {
            @Override public List<Map<String,Object>> queryForList(String sql, Object... args) {
                List<Map<String,Object>> rows = super.queryForList(sql, args);
                if (sql.contains("AS version_state") && sql.contains("v.content,")
                        && later.equals(args[1]) && readsOfLaterSource.incrementAndGet() == 2) {
                    // An independent connection commits a withdrawal after validation read the earlier source.
                    assertEquals(1, jdbc.update("UPDATE knowledge_document "
                            + "SET published_version=NULL,revision=revision+1 WHERE id=?", earlier));
                }
                return rows;
            }
        };
        ReflectionTestUtils.setField(manager, "jdbc", verifyingJdbc);
        fail(() -> manager.search(search()), 409);
        assertEquals(2, readsOfLaterSource.get());
    }

    @Test void unpublishOrPublishRoundTripInvalidatesAlreadyRetrievedContext(){
        String id=create();publish(id);when(index.retrieve(anyString(),anyList(),anyInt())).thenReturn(Collections.singletonList(hit(id,1)));
        KnowledgeManager.Context context=manager.retrieve(actor,search());manager.unpublish(id,change(id,1));manager.publish(id,change(id,1));fail(()->manager.verify(context),409);
    }
    @Test void corruptExcerptOrTitleCannotBecomeAServerCitation(){
        String id=create();publish(id);KnowledgeIndexDTO.Hit hit=hit(id,1);hit.setExcerpt("not present in authoritative original");when(index.retrieve(anyString(),anyList(),anyInt())).thenReturn(Collections.singletonList(hit));fail(()->manager.search(search()),502);
        hit.setExcerpt("前缀和");hit.setTitle("wrong title");fail(()->manager.search(search()),502);
    }
    @Test void contestStartingDuringRetrievalSuppressesAllResults(){
        String id=create();publish(id);when(index.retrieve(anyString(),anyList(),anyInt())).thenAnswer(call->{doThrow(new ObjectiveException(403,"contest")).when(access).requireChat(actor);return Collections.singletonList(hit(id,1));});
        fail(()->manager.search(search()),403);fail(()->manager.read(id,1),403);
    }
    @Test void invalidInputAndSourceSelectorsCannotReachIndex(){
        KnowledgeDTO.Search dto=search();dto.setDocumentIds(Collections.singletonList("../../private"));fail(()->manager.search(dto),400);
        dto.setDocumentIds(null);dto.setTopK(11);fail(()->manager.search(dto),400);dto.setTopK(5);dto.setQuery(" ");fail(()->manager.search(dto),400);verify(index,never()).retrieve(anyString(),anyList(),anyInt());
    }
    @Test void staleMetadataAndReindexCommandsCannotOverwriteCurrentPublication(){
        String id=create();publish(id);KnowledgeDTO.Change stale=change(id,1);manager.unpublish(id,change(id,1));fail(()->manager.publish(id,stale),409);fail(()->manager.remove(id,stale),409);
        manager.retry(id,1,change(id,1));assertEquals("INDEXED",jdbc.queryForObject("SELECT state FROM knowledge_version",String.class));
    }
    @Test void lectureDraftKeepsPrivateVersionProvenanceAcrossReviewAndPublication() {
        String privateExcerpt = "仅后台可见的原文片段";
        KnowledgeDTO.Upload original = upload(privateExcerpt);
        original.setTitle("私有原资料标题");
        original.setVisibility("ADMIN");
        String sourceId = (String) manager.create(original).get("id");
        KnowledgeLectureManager lectures = new KnowledgeLectureManager();
        AiAssistantManager assistant = mock(AiAssistantManager.class);
        ReflectionTestUtils.setField(lectures, "knowledge", manager);
        ReflectionTestUtils.setField(lectures, "assistant", assistant);
        ReflectionTestUtils.setField(lectures, "access", access);
        ReflectionTestUtils.setField(lectures, "json", new com.fasterxml.jackson.databind.ObjectMapper());

        actor = "bob";
        assertEquals(privateExcerpt, lectures.preview(sourceId, 1, 1).get("excerpt"));
        KnowledgeDTO.LectureDraft command = new KnowledgeDTO.LectureDraft();
        command.setRequestId("obj_lecture_test");
        command.setTitle("公开讲义");
        command.setSections(Collections.singletonList(1));
        command.setModelFingerprint(String.join("", Collections.nCopies(64,"a")));
        fail(() -> lectures.generate(sourceId, 1, command), 400);
        verifyNoInteractions(assistant);

        command.setAllowModelExcerpts(true);
        when(assistant.generateFromMaterial(anyList(), eq(command.getModelFingerprint()), any(Runnable.class)))
                .thenAnswer(call -> {
                    List<Map<String,String>> messages = call.getArgument(0);
                    assertTrue(messages.get(1).get("content").contains(privateExcerpt));
                    assertFalse(messages.get(1).get("content").contains(sourceId));
                    assertFalse(messages.get(1).get("content").contains(original.getTitle()));
                    assertFalse(messages.get(1).get("content").contains("Alice"));
                    call.<Runnable>getArgument(2).run();
                    return Collections.singletonMap("content", "# 草稿\n\n模型整理的讲义");
                });
        Map<String,Object> created = lectures.generate(sourceId, 1, command);
        String id = (String) created.get("id");
        assertEquals(id, lectures.generate(sourceId, 1, command).get("id"));
        verify(assistant, times(1)).generateFromMaterial(anyList(), anyString(), any(Runnable.class));
        assertEquals("ADMIN", created.get("visibility"));
        assertNull(created.get("publishedVersion"));

        KnowledgeDTO.Upload edit = upload("# 讲义\n\n管理员校订后的正文");
        edit.setTitle("公开讲义");
        edit.setExpectedRevision(revision(id));
        manager.upload(id, edit);
        assertEquals(1, ((Map<?,?>) manager.adminVersion(id, 2).get("lecture")).get("sourceVersion"));
        jobs.processOne();
        jobs.processOne();
        jobs.processOne();
        fail(() -> manager.publish(id, change(id, 2)), 400);

        administrator = false;
        assertEquals(0L, manager.directory(1, null).get("total"));
        fail(() -> manager.read(id, null), 404);
        fail(() -> lectures.preview(sourceId, 1, 1), 403);
        administrator = true;
        KnowledgeDTO.Change publish = change(id, 2);
        publish.setReviewedLecture(true);
        manager.publish(id, publish);

        jdbc.update("UPDATE user_info SET username='Renamed' WHERE uuid='alice'");
        administrator = false;
        Map<String,Object> reading = manager.read(id, 2);
        assertEquals(edit.getContent(), reading.get("content"));
        assertEquals(1, ((Number) reading.get("reviewedLecture")).intValue());
        assertEquals("Alice", reading.get("sourceUploaderName"));
        assertEquals("Bob", reading.get("uploaderName"));
        assertFalse(reading.toString().contains(sourceId));
        assertFalse(reading.toString().contains(original.getTitle()));
        assertFalse(reading.toString().contains(privateExcerpt));
        assertFalse(reading.containsKey("source"));
        Map<?,?> directory = (Map<?,?>) ((List<?>) manager.directory(1, null).get("items")).get(0);
        assertEquals("Alice", directory.get("sourceUploaderName"));
        assertFalse(directory.toString().contains(sourceId));
        fail(() -> manager.read(sourceId, 1), 404);
    }

    @Test void directoryShowsPublishedTitlesOnlyAndNeverReturnsBodyOrDraftMetadata(){
        String id=create();publish(id);KnowledgeDTO.Upload next=upload("private draft body");next.setTitle("尚未发布的标题");next.setExpectedRevision(revision(id));manager.upload(id,next);
        KnowledgeDTO.Upload hidden=upload("admin content");hidden.setVisibility("ADMIN");String adminId=(String)manager.create(hidden).get("id");jobs.processOne();jobs.processOne();manager.publish(adminId,change(adminId,1));
        administrator=false;Map<String,Object> directory=manager.directory(1,null);assertEquals(1L,directory.get("total"));Map<?,?> row=(Map<?,?>)((List<?>)directory.get("items")).get(0);
        assertEquals("Alice",row.get("uploaderName"));assertEquals("Alice",manager.read(id,1).get("uploaderName"));assertEquals("算法讲义",row.get("title"));assertFalse(row.containsKey("content"));assertFalse(row.containsKey("revision"));assertEquals(0L,manager.directory(1,"尚未发布").get("total"));
    }

    @Test void reviewFirstSkipsVectorQueueUntilExplicitlyApprovedAndCleanTextCleansContent() {
        KnowledgeDTO.Upload dto = upload("# 标题\u200B  \n\n\n正文");
        dto.setReviewFirst(true);
        dto.setAutoClean(true);
        Map<String,Object> created = manager.create(dto);
        String id = (String) created.get("id");
        assertEquals("PENDING_REVIEW", jdbc.queryForObject("SELECT state FROM knowledge_version WHERE document_id=? AND version=1", String.class, id));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM knowledge_job WHERE document_id=?", Integer.class, id));
        assertFalse(jobs.processOne());
        Map<String,Object> queue = manager.reviewQueue();
        assertEquals(1, ((Number) queue.get("pendingCount")).intValue());

        manager.approveIndex(id, 1, change(id, 1));
        assertEquals("QUEUED", jdbc.queryForObject("SELECT state FROM knowledge_version WHERE document_id=? AND version=1", String.class, id));
        assertTrue(jobs.processOne());
        assertEquals("INDEXED", jdbc.queryForObject("SELECT state FROM knowledge_version WHERE document_id=? AND version=1", String.class, id));

        KnowledgeDTO.CleanText cleanReq = new KnowledgeDTO.CleanText();
        cleanReq.setFormat("markdown");
        cleanReq.setContent("测试\u200B  正文\n\n\n\n结尾");
        Map<String,Object> cleaned = manager.cleanText(cleanReq);
        assertEquals(true, cleaned.get("changed"));
        assertEquals("测试 正文\n\n结尾", cleaned.get("content"));
    }

    @Test void searchRecordsRagHitAndZeroHitRuleCodes() {
        AiTraceService trace = mock(AiTraceService.class);
        ReflectionTestUtils.setField(manager, "traceService", trace);

        String id = create();
        publish(id);
        administrator = false;

        when(index.retrieve(anyString(), anyList(), anyInt())).thenReturn(Collections.emptyList());
        manager.search(search());
        verify(trace).recordNonLlmOk(eq("alice"), eq("KNOWLEDGE"), anyInt(), anyInt(), eq("RAG_ZERO_HIT"));

        when(index.retrieve(anyString(), anyList(), anyInt())).thenReturn(Collections.singletonList(hit(id, 1)));
        manager.search(search());
        verify(trace).recordNonLlmOk(eq("alice"), eq("KNOWLEDGE"), anyInt(), anyInt(), eq("RAG_HIT"));
    }
}
