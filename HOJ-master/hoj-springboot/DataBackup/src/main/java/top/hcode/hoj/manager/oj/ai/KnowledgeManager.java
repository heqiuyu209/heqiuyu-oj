package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.shiro.SecurityUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationAdapter;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.pojo.dto.KnowledgeDTO;
import top.hcode.hoj.utils.RedisUtils;
import top.hcode.hoj.utils.ShiroUtils;

import java.sql.Timestamp;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** Authoritative documents/publication. Every retrieval is authorized again after indexing. */
@Component
public class KnowledgeManager {
    private static final Logger log = LoggerFactory.getLogger(KnowledgeManager.class);
    private static final Set<String> DIFFICULTY_TIERS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList("L1_COURSE", "L2_CONTEST_BASIC", "L3_ADVANCED")));
    private static final Set<String> CHUNK_TYPES = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList("concept", "pitfall", "code_template", "timeline", "general")));
    private static final String RAG_CACHE_EPOCH_KEY = "hoj:kb:ret:epoch";
    private static final String RAG_CACHE_PREFIX = "hoj:kb:ret:";
    private static final String RAG_STATUS_DIGEST_PREFIX = "ai:knowledge-status-digest:";
    private static final long RAG_CACHE_TTL_SECONDS = 45L;
    private static final Set<String> TITLE_STOPWORDS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList("教学讲义", "算法", "全文", "基础", "模板", "与", "问题")));
    private static final List<String> TITLE_SUB_STOPWORDS = Collections.unmodifiableList(
            Arrays.asList("与", "算法", "教学", "讲义"));
    private static final double TITLE_BOOST_PER_MATCH = 0.025;
    private static final double TITLE_BOOST_MAX = 0.10;
    private static final int BACKFILL_MAX_ATTEMPTS = 4;
    private static final long BACKFILL_RETRY_DELAY_MS = 15_000L;

    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private RagServiceClient index;
    @Autowired private AiAccessGuard access;
    @Autowired(required = false) private AiTraceService traceService;
    @Autowired(required = false) private RedisUtils redisUtils;
    @Autowired(required = false)
    @org.springframework.beans.factory.annotation.Qualifier("hojTaskScheduler")
    private org.springframework.scheduling.TaskScheduler taskScheduler;
    @Value("${hoj.knowledge.media-dir:}") private String mediaDirectory="";
    private final Semaphore capacity = new Semaphore(4);
    private static final ObjectMapper CLEAN_JSON = new ObjectMapper();

    protected long now() { return System.currentTimeMillis(); }
    protected String uid() { if (ShiroUtils.getProfile() == null) throw new ObjectiveException(401, "请先登录"); return ShiroUtils.getProfile().getUid(); }
    protected boolean maintainer() { return SecurityUtils.getSubject().hasRole("root") || SecurityUtils.getSubject().hasRole("admin"); }
    protected String admin() { String uid = uid(); access.requireActiveUser(uid); if (!maintainer()) throw new ObjectiveException(403, "仅管理员可维护知识库"); return uid; }
    void requireActiveAdmin(String uid) {
        if (uid == null || uid.trim().isEmpty()) throw new ObjectiveException(401, "请先登录");
        access.requireActiveUser(uid);
        List<Map<String,Object>> rows = jdbc.queryForList(
                "SELECT u.uuid FROM user_info u JOIN user_role ur ON ur.uid=u.uuid JOIN role r ON r.id=ur.role_id "
                + "WHERE u.uuid=? AND u.status=0 AND r.role IN ('root','admin')", uid);
        if (rows.isEmpty()) throw new ObjectiveException(403, "仅管理员可维护知识库");
    }
    private <T> T tx(Supplier<T> action) { return new TransactionTemplate(transactions).execute(status -> action.get()); }
    private Timestamp time() { return new Timestamp(now()); }
    private int length(String value) { return value.codePointCount(0, value.length()); }
    private long number(Object value) { return ((Number) value).longValue(); }
    private void id(String id) { if (id == null || !id.matches("[a-f0-9]{32}")) throw new ObjectiveException(400, "资料标识无效"); }
    private Map<String,Object> document(String id, boolean lock) {
        id(id); List<Map<String,Object>> rows = jdbc.queryForList("SELECT * FROM knowledge_document WHERE id=?" + (lock ? " FOR UPDATE" : ""), id);
        if (rows.isEmpty()) throw new ObjectiveException(404, "资料不存在或已撤回"); return rows.get(0);
    }
    private void active(Map<String,Object> doc) { if (!"ACTIVE".equals(doc.get("state"))) throw new ObjectiveException(404, "资料不存在或已撤回"); }
    private void revision(Map<String,Object> doc, Long expected) { if (expected == null || expected != number(doc.get("revision"))) throw new ObjectiveException(409, "资料已更新，请刷新后重试"); }
    private void visibility(String value) { if (!Arrays.asList("PUBLIC", "ADMIN").contains(value)) throw new ObjectiveException(400, "请选择全站可见或仅管理员可见"); }
    protected void validateMetadata(KnowledgeDTO.Upload dto) {
        if (dto == null || dto.getRequestId() == null || !dto.getRequestId().matches("[A-Za-z0-9_-]{8,64}")) throw new ObjectiveException(400, "上传请求标识无效");
        visibility(dto.getVisibility());
        if (dto.getTitle() == null || dto.getTitle().trim().isEmpty() || length(dto.getTitle().trim()) > 200 || dto.getTitle().indexOf('\0') >= 0)
            throw new ObjectiveException(400, "请填写 200 字以内的资料标题");
        dto.setTitle(dto.getTitle().trim());
        dto.setDifficultyTier(normalizeDifficultyTier(dto.getDifficultyTier()));
        dto.setTopicTags(normalizeTopicTags(dto.getTopicTags()));
        dto.setCanonicalTopicId(normalizeCanonicalTopicId(dto.getCanonicalTopicId()));
    }

    static String normalizeDifficultyTier(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        String value = raw.trim();
        if (!DIFFICULTY_TIERS.contains(value)) throw new ObjectiveException(400, "难度分层无效");
        return value;
    }

    static String normalizeCanonicalTopicId(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        String value = raw.trim();
        if (!CanonicalTopicRegistry.isValidCanonicalId(value)) throw new ObjectiveException(400, "规范知识点 ID 无效");
        return value;
    }

    static List<String> normalizeTopicTags(List<String> raw) {
        if (raw == null || raw.isEmpty()) return Collections.emptyList();
        if (raw.size() > 20) throw new ObjectiveException(400, "知识点标签最多 20 个");
        List<String> cleaned = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String item : raw) {
            if (item == null) continue;
            String tag = item.trim();
            if (tag.isEmpty()) continue;
            if (tag.codePointCount(0, tag.length()) > 64 || tag.indexOf('\0') >= 0) {
                throw new ObjectiveException(400, "知识点标签长度不能超过 64 字");
            }
            if (seen.add(tag)) cleaned.add(tag);
        }
        return cleaned;
    }

    static String serializeTopicTags(List<String> tags) {
        if (tags == null || tags.isEmpty()) return null;
        try {
            String raw = CLEAN_JSON.writeValueAsString(tags);
            if (raw.length() > 512) throw new ObjectiveException(400, "知识点标签总长度超出限制");
            return raw;
        } catch (ObjectiveException e) {
            throw e;
        } catch (Exception e) {
            throw new ObjectiveException(400, "知识点标签序列化失败");
        }
    }

    static List<String> parseTopicTags(String raw) {
        if (raw == null || raw.trim().isEmpty()) return Collections.emptyList();
        try {
            List<String> parsed = CLEAN_JSON.readValue(raw, new TypeReference<List<String>>() {});
            return parsed == null ? Collections.emptyList() : parsed;
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }
    private void validate(KnowledgeDTO.Upload dto) {
        validateMetadata(dto);
        boolean pdf = dto instanceof KnowledgePdfUpload && "pdf".equals(dto.getFormat());
        boolean asyncPdf = pdf && ((KnowledgePdfUpload) dto).isAsyncStaging();
        boolean video = dto instanceof KnowledgeVideoUpload && "video".equals(dto.getFormat());
        if (asyncPdf) {
            if (dto.getContent() == null) dto.setContent("");
            return;
        }
        if (dto.getContent() == null || dto.getContent().trim().isEmpty() || length(dto.getContent()) > (pdf ? KnowledgeLimits.PDF_CHARACTERS : KnowledgeLimits.TEXT_CHARACTERS) || dto.getContent().indexOf('\0') >= 0
                || !("markdown".equals(dto.getFormat()) || "text".equals(dto.getFormat()) || pdf || video))
            throw new ObjectiveException(400, "Markdown / TXT / 视频正文最多 20 万字；PDF 请上传文件，提取文字最多 100 万字");
        dto.setTitle(dto.getTitle().trim()); dto.setContent(dto.getContent().replace("\r\n", "\n").replace('\r', '\n'));
        if (dto.isAutoClean() && ("markdown".equals(dto.getFormat()) || "text".equals(dto.getFormat()))) {
            String cleaned = KnowledgeTextCleaner.cleanMarkdown(dto.getContent());
            if (cleaned.trim().isEmpty()) {
                throw new ObjectiveException(400, "正文清洗后为空，请检查内容");
            }
            dto.setContent(cleaned);
        }
    }
    protected String fingerprint(KnowledgeDTO.Upload dto) {
        // Length prefixes avoid ambiguity; expectedRevision isn't part of content identity.
        StringBuilder value = new StringBuilder();
        List<String> fields;
        if (dto instanceof KnowledgePdfUpload) {
            KnowledgePdfUpload pdf = (KnowledgePdfUpload) dto;
            // Parser output can change after an upgrade. A replay identifies
            // the submitted immutable bytes, never a new extraction result.
            fields = Arrays.asList(dto.getTitle(), "pdf", pdf.sourceName, pdf.sourceHash, dto.getVisibility());
            if (pdf.isOcr()) fields = Arrays.asList(dto.getTitle(), "pdf", pdf.sourceName, pdf.sourceHash, dto.getVisibility(), "OCR");
            if (pdf.isReviewedPdf()) fields = Arrays.asList(dto.getTitle(), "pdf", pdf.sourceName, pdf.sourceHash, dto.getVisibility(), pdf.extractionMode(), RagServiceClient.hash(dto.getContent()));
        } else if(dto instanceof KnowledgeVideoUpload){
            KnowledgeVideoUpload video=(KnowledgeVideoUpload)dto;
            fields=Arrays.asList(dto.getTitle(),"video",video.assetId,video.sourceName,video.sourceHash,video.modelHash,video.engine,video.language,video.mode,RagServiceClient.hash(dto.getContent()),dto.getVisibility());
        } else fields = Arrays.asList(dto.getTitle(), dto.getFormat(), dto.getContent(), dto.getVisibility());
        for (String field : fields) value.append(field.length()).append(':').append(field);
        return RagServiceClient.hash(value.toString());
    }
    private void queue(String id, int version, String operation) {
        jdbc.update("INSERT INTO knowledge_job(document_id,version,operation,state,next_run_at,updated_at) VALUES(?,?,?,'QUEUED',?,?)", id, version, operation, time(), time());
    }
    private void version(String id, int version, String actor, KnowledgeDTO.Upload dto) {
        boolean asyncPdf = dto instanceof KnowledgePdfUpload && ((KnowledgePdfUpload) dto).isAsyncStaging();
        String initialState = asyncPdf ? "EXTRACTING" : (dto.isReviewFirst() ? "PENDING_REVIEW" : "QUEUED");
        jdbc.update("INSERT INTO knowledge_version(document_id,version,title,format,content_hash,content,state,created_by,created_at) VALUES(?,?,?,?,?,?,?,?,?)",
                id, version, dto.getTitle(), dto.getFormat(), RagServiceClient.hash(dto.getContent()), dto.getContent(), initialState, actor, time());
        if (dto instanceof KnowledgePdfUpload) {
            KnowledgePdfUpload pdf = (KnowledgePdfUpload) dto;
            String storagePath = KnowledgePdfManager.storePdfToDisk(mediaDirectory, pdf.source);
            if (storagePath != null && TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronizationAdapter() {
                    @Override
                    public void afterCompletion(int status) {
                        if (status != STATUS_COMMITTED) {
                            KnowledgePdfManager.deleteStoredPdfQuietly(mediaDirectory, storagePath);
                        }
                    }
                });
            }
            try {
                jdbc.update("INSERT INTO knowledge_source(document_id,version,source_name,source_hash,byte_length,pages,empty_pages,storage_path,source_data,extraction_mode) VALUES(?,?,?,?,?,?,?,?,?,?)",
                        id, version, pdf.sourceName, pdf.sourceHash, pdf.source.length, pdf.pages, pdf.emptyPagesValue(),
                        storagePath, storagePath == null ? pdf.source : null, pdf.extractionMode());
            } catch (RuntimeException ex) {
                if (storagePath != null && !TransactionSynchronizationManager.isSynchronizationActive()) {
                    KnowledgePdfManager.deleteStoredPdfQuietly(mediaDirectory, storagePath);
                }
                throw ex;
            }
            if (pdf.layout != null) {
                jdbc.update("INSERT INTO knowledge_pdf_layout(document_id,version,layout_json) VALUES(?,?,?)", id, version, pdf.layout);
            }
        }
        if(dto instanceof KnowledgeVideoUpload){
            KnowledgeVideoUpload video=(KnowledgeVideoUpload)dto;
            jdbc.update("INSERT INTO knowledge_video_source(document_id,version,asset_id,source_name,source_url,source_hash,byte_length,duration_ms,mime,language,engine,model_hash,extraction_mode) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    id,version,video.assetId,video.sourceName,video.sourceUrl,video.sourceHash,video.byteLength,video.duration,video.mime,video.language,video.engine,video.modelHash,video.mode);
        }
        if (asyncPdf) {
            queue(id, version, "EXTRACT");
        } else if (!dto.isReviewFirst()) {
            queue(id, version, "INGEST");
        }
    }
    private void command(String id, String actor, KnowledgeDTO.Upload dto, int version) {
        jdbc.update("INSERT INTO knowledge_command(document_id,uid,request_id,input_hash,version) VALUES(?,?,?,?,?)", id, actor, dto.getRequestId(), fingerprint(dto), version);
    }
    public Map<String,Object> create(KnowledgeDTO.Upload dto) {
        String actor = admin();
        validate(dto);
        return create(dto, actor, fingerprint(dto), null, null);
    }

    private Map<String,Object> create(KnowledgeDTO.Upload dto, String actor, String inputHash, LectureSource source, Runnable verifySource) {
        return tx(() -> {
            // Serialize idempotency for this administrator before establishing a snapshot.
            List<Map<String,Object>> users = jdbc.queryForList("SELECT uuid,status FROM user_info WHERE uuid=? FOR UPDATE", actor);
            if (users.isEmpty() || number(users.get(0).get("status")) != 0) throw new ObjectiveException(403, "当前账号无法维护资料");
            Map<String,Object> prior = created(actor, dto.getRequestId(), inputHash);
            if (prior != null) return prior;
            if (source != null) {
                active(document(source.id, true));
                verifySource.run();
            }
            String id = UUID.randomUUID().toString().replace("-", "");
            jdbc.update("INSERT INTO knowledge_document(id,title,visibility,difficulty_tier,topic_tags,canonical_topic_id,state,latest_version,revision,created_by,request_id,creation_hash,created_at,updated_at) VALUES(?,?,?,?,?,?,'ACTIVE',1,1,?,?,?,?,?)",
                    id, dto.getTitle(), dto.getVisibility(), dto.getDifficultyTier(), serializeTopicTags(dto.getTopicTags()), dto.getCanonicalTopicId(), actor, dto.getRequestId(), inputHash, time(), time());
            version(id, 1, actor, dto);
            if (source != null) {
                jdbc.update("INSERT INTO knowledge_lecture_source(document_id,version,source_document_id,source_version,source_title,source_uploader_name,source_url)"
                        + " VALUES(?,1,?,?,?,?,?)", id, source.id, source.version, source.title, source.uploader, source.sourceUrl);
            }
            command(id, actor, dto, 1);
            return detailBody(id);
        });
    }
    private Map<String,Object> created(String actor, String requestId, String inputHash) {
        List<Map<String,Object>> rows = jdbc.queryForList(
                "SELECT id,creation_hash,state FROM knowledge_document WHERE created_by=? AND request_id=?", actor, requestId);
        if (rows.isEmpty()) return null;
        Map<String,Object> row = rows.get(0);
        if (!inputHash.equals(row.get("creation_hash"))) throw new ObjectiveException(409, "请求标识已用于其他资料内容");
        active(row);
        return detailBody((String) row.get("id"));
    }

    static final class LectureSource {
        final String id, hash, title, format, content, uploader, sourceUrl;
        final int version;
        final com.fasterxml.jackson.databind.JsonNode layout;

        LectureSource(String id, int version, Map<String,Object> row) {
            this.id = id;
            this.version = version;
            this.hash = (String) row.get("content_hash");
            this.title = (String) row.get("title");
            this.format = (String) row.get("format");
            this.content = (String) row.get("content");
            this.uploader = (String) row.get("uploader");
            this.sourceUrl = KnowledgeLectureManager.normalizeVideoSourceUrl((String) row.get("source_url"));
            this.layout = row.get("pages") == null ? null
                    : PdfLayout.read((String) row.get("layout_json"), ((Number) row.get("pages")).intValue());
        }
    }

    LectureSource lectureSource(String id, int version) {
        admin();
        return loadLectureSource(id, version);
    }

    LectureSource lectureSourceForAdmin(String actor, String id, int version) {
        requireActiveAdmin(actor);
        return loadLectureSource(id, version);
    }

    private LectureSource loadLectureSource(String id, int version) {
        id(id);
        List<Map<String,Object>> rows = jdbc.queryForList(
                "SELECT v.title,v.format,v.content_hash,v.content,u.username AS uploader,s.pages,l.layout_json,vs.source_url AS source_url "
                + "FROM knowledge_version v JOIN knowledge_document d ON d.id=v.document_id "
                + "LEFT JOIN user_info u ON u.uuid=v.created_by "
                + "LEFT JOIN knowledge_source s ON s.document_id=v.document_id AND s.version=v.version "
                + "LEFT JOIN knowledge_pdf_layout l ON l.document_id=v.document_id AND l.version=v.version "
                + "LEFT JOIN knowledge_video_source vs ON vs.document_id=v.document_id AND vs.version=v.version "
                + "WHERE d.id=? AND d.state='ACTIVE' AND v.version=? AND v.state<>'DELETED'", id, version);
        if (rows.isEmpty()) throw new ObjectiveException(404, "来源资料或版本不存在");
        return new LectureSource(id, version, rows.get(0));
    }

    void verifyLectureSource(LectureSource source) {
        admin();
        checkLectureSourceRow(source);
    }

    void verifyLectureSourceForAdmin(String actor, LectureSource source) {
        requireActiveAdmin(actor);
        checkLectureSourceRow(source);
    }

    private void checkLectureSourceRow(LectureSource source) {
        Integer present = jdbc.queryForObject("SELECT COUNT(*) FROM knowledge_version v JOIN knowledge_document d ON d.id=v.document_id "
                + "WHERE d.id=? AND d.state='ACTIVE' AND v.version=? AND v.state<>'DELETED' AND v.content_hash=?",
                Integer.class, source.id, source.version, source.hash);
        if (!Integer.valueOf(1).equals(present)) throw new ObjectiveException(409, "来源资料已变更，请重新选取片段");
    }

    Map<String,Object> replayLecture(String requestId, String inputHash) {
        return created(admin(), requestId, inputHash);
    }

    Map<String,Object> replayLectureForAdmin(String actor, String requestId, String inputHash) {
        requireActiveAdmin(actor);
        return created(actor, requestId, inputHash);
    }

    Map<String,Object> createLecture(LectureSource source, String requestId, String inputHash, String title, String content) {
        String actor = admin();
        KnowledgeDTO.Upload dto = buildLectureUpload(requestId, title, content);
        return create(dto, actor, inputHash, source, () -> verifyLectureSource(source));
    }

    Map<String,Object> createLectureForAdmin(String actor, LectureSource source, String requestId, String inputHash, String title, String content) {
        requireActiveAdmin(actor);
        KnowledgeDTO.Upload dto = buildLectureUpload(requestId, title, content);
        return create(dto, actor, inputHash, source, () -> verifyLectureSourceForAdmin(actor, source));
    }

    private KnowledgeDTO.Upload buildLectureUpload(String requestId, String title, String content) {
        KnowledgeDTO.Upload dto = new KnowledgeDTO.Upload();
        dto.setRequestId(requestId);
        dto.setTitle(title);
        dto.setContent(content);
        dto.setFormat("markdown");
        dto.setVisibility("ADMIN");
        validate(dto);
        return dto;
    }

    private boolean isLecture(String id, int version) {
        return Integer.valueOf(1).equals(jdbc.queryForObject(
                "SELECT COUNT(*) FROM knowledge_lecture_source WHERE document_id=? AND version=?", Integer.class, id, version));
    }

    public Map<String,Object> upload(String id, KnowledgeDTO.Upload dto) {
        String actor = admin(); validate(dto);
        return tx(() -> {
            Map<String,Object> doc = document(id, true); active(doc);
            List<Map<String,Object>> duplicates = jdbc.queryForList("SELECT input_hash,version FROM knowledge_command WHERE document_id=? AND uid=? AND request_id=?", id, actor, dto.getRequestId());
            if (!duplicates.isEmpty()) {
                if (!fingerprint(dto).equals(duplicates.get(0).get("input_hash"))) throw new ObjectiveException(409, "请求标识已用于其他资料内容");
                Map<String,Object> result = detail(id); result.put("requestedVersion", duplicates.get(0).get("version")); return result;
            }
            revision(doc, dto.getExpectedRevision()); int latest = ((Number) doc.get("latest_version")).intValue();
            Map<String,Object> previous = jdbc.queryForMap("SELECT title,format,content_hash,state FROM knowledge_version WHERE document_id=? AND version=?", id, latest);
            boolean same = !"FAILED".equals(previous.get("state")) && dto.getTitle().equals(previous.get("title")) && dto.getFormat().equals(previous.get("format")) && RagServiceClient.hash(dto.getContent()).equals(previous.get("content_hash"));
            if (dto instanceof KnowledgePdfUpload) {
                KnowledgePdfUpload pdf = (KnowledgePdfUpload) dto;
                List<Map<String,Object>> sources = jdbc.queryForList("SELECT s.source_name,s.source_hash,s.extraction_mode,l.layout_json FROM knowledge_source s LEFT JOIN knowledge_pdf_layout l USING(document_id,version) WHERE s.document_id=? AND s.version=?", id, latest);
                same = same && !sources.isEmpty() && pdf.sourceName.equals(sources.get(0).get("source_name")) && pdf.sourceHash.equals(sources.get(0).get("source_hash"));
                same = same && pdf.extractionMode().equals(sources.get(0).get("extraction_mode"))
                        && Objects.equals(pdf.layout, sources.get(0).get("layout_json"));
            }
            if(dto instanceof KnowledgeVideoUpload){
                KnowledgeVideoUpload video=(KnowledgeVideoUpload)dto;
                List<Map<String,Object>> sources=jdbc.queryForList("SELECT asset_id,source_name,source_hash,model_hash,extraction_mode FROM knowledge_video_source WHERE document_id=? AND version=?",id,latest);
                same=same&&!sources.isEmpty()&&video.assetId.equals(sources.get(0).get("asset_id"))&&video.sourceName.equals(sources.get(0).get("source_name"))
                        &&video.sourceHash.equals(sources.get(0).get("source_hash"))&&video.modelHash.equals(sources.get(0).get("model_hash"))&&video.mode.equals(sources.get(0).get("extraction_mode"));
            }
            boolean isLecture = isLecture(id, latest);
            if (isLecture && !"markdown".equals(dto.getFormat()))
                throw new ObjectiveException(400, "讲义校订请使用 Markdown");
            int target = latest;
            if (!same) {
                if (latest == Integer.MAX_VALUE) throw new ObjectiveException(400, "资料版本数已达上限");
                target++;
                version(id, target, actor, dto);
                if (isLecture) {
                    jdbc.update("INSERT INTO knowledge_lecture_source(document_id,version,source_document_id,source_version,source_title,source_uploader_name,source_url) "
                            + "SELECT document_id,?,source_document_id,source_version,source_title,source_uploader_name,source_url "
                            + "FROM knowledge_lecture_source WHERE document_id=? AND version=?", target, id, latest);
                }
            }
            boolean metaChanged = (dto.getDifficultyTier() != null && !Objects.equals(dto.getDifficultyTier(), doc.get("difficulty_tier")))
                    || (dto.getTopicTags() != null && !dto.getTopicTags().isEmpty() && !Objects.equals(serializeTopicTags(dto.getTopicTags()), doc.get("topic_tags")))
                    || (dto.getCanonicalTopicId() != null && !Objects.equals(dto.getCanonicalTopicId(), doc.get("canonical_topic_id")));
            if (!same || !dto.getVisibility().equals(doc.get("visibility")) || metaChanged) {
                String nextTier = dto.getDifficultyTier() != null ? dto.getDifficultyTier() : (String) doc.get("difficulty_tier");
                String nextTags = dto.getTopicTags() != null && !dto.getTopicTags().isEmpty() ? serializeTopicTags(dto.getTopicTags()) : (String) doc.get("topic_tags");
                String nextCanonical = dto.getCanonicalTopicId() != null ? dto.getCanonicalTopicId() : (String) doc.get("canonical_topic_id");
                jdbc.update("UPDATE knowledge_document SET title=?,visibility=?,difficulty_tier=?,topic_tags=?,canonical_topic_id=?,latest_version=?,revision=revision+1,updated_at=? WHERE id=?",
                        dto.getTitle(), dto.getVisibility(), nextTier, nextTags, nextCanonical, target, time(), id);
            }
            command(id, actor, dto, target); Map<String,Object> result = detail(id); result.put("requestedVersion", target); return result;
        });
    }
    public Map<String,Object> publish(String id, KnowledgeDTO.Change dto) {
        admin(); if (dto == null || dto.getVersion() == null || dto.getVersion() < 1) throw new ObjectiveException(400, "请选择待发布的版本");
        Map<String,Object> result = tx(() -> {
            Map<String,Object> doc = document(id, true); active(doc); revision(doc, dto.getExpectedRevision());
            List<Map<String,Object>> versions = jdbc.queryForList("SELECT state FROM knowledge_version WHERE document_id=? AND version=?", id, dto.getVersion());
            if (versions.isEmpty() || !"INDEXED".equals(versions.get(0).get("state"))) throw new ObjectiveException(409, "该版本尚未完成入库，不能发布");
            if (isLecture(id, dto.getVersion()) && !dto.isReviewedLecture())
                throw new ObjectiveException(400, "请校订讲义正文，并确认审核后再发布");
            jdbc.update("UPDATE knowledge_document SET published_version=?,revision=revision+1,updated_at=? WHERE id=?", dto.getVersion(), time(), id); return detail(id);
        });
        bumpRagCacheEpoch();
        syncStatusBestEffort(id, false);
        return result;
    }
    public Map<String,Object> changeVisibility(String id, KnowledgeDTO.Change dto) {
        admin(); if (dto == null) throw new ObjectiveException(400, "请选择可见范围"); visibility(dto.getVisibility());
        String nextTier = dto.getDifficultyTier() != null ? normalizeDifficultyTier(dto.getDifficultyTier()) : null;
        List<String> nextTagsList = dto.getTopicTags() != null ? normalizeTopicTags(dto.getTopicTags()) : null;
        String nextCanonical = dto.getCanonicalTopicId() != null ? normalizeCanonicalTopicId(dto.getCanonicalTopicId()) : null;
        boolean updateMeta = dto.getDifficultyTier() != null || dto.getTopicTags() != null || dto.getCanonicalTopicId() != null;
        Map<String,Object> result = tx(() -> { Map<String,Object> doc = document(id, true); active(doc); revision(doc, dto.getExpectedRevision());
            String tier = dto.getDifficultyTier() != null ? nextTier : (String) doc.get("difficulty_tier");
            String tags = dto.getTopicTags() != null ? serializeTopicTags(nextTagsList) : (String) doc.get("topic_tags");
            String canonical = dto.getCanonicalTopicId() != null ? nextCanonical : (String) doc.get("canonical_topic_id");
            jdbc.update("UPDATE knowledge_document SET visibility=?,difficulty_tier=?,topic_tags=?,canonical_topic_id=?,revision=revision+1,updated_at=? WHERE id=?",
                    dto.getVisibility(), tier, tags, canonical, time(), id); return detail(id); });
        bumpRagCacheEpoch();
        syncStatusBestEffort(id, updateMeta);
        return result;
    }
    public Map<String,Object> unpublish(String id, KnowledgeDTO.Change dto) {
        admin(); Map<String,Object> result = tx(() -> { Map<String,Object> doc = document(id, true); active(doc); revision(doc, dto == null ? null : dto.getExpectedRevision());
            jdbc.update("UPDATE knowledge_document SET published_version=NULL,revision=revision+1,updated_at=? WHERE id=?", time(), id); return detail(id); });
        bumpRagCacheEpoch();
        syncStatusBestEffort(id, false);
        return result;
    }
    public Map<String,Object> remove(String id, KnowledgeDTO.Change dto) {
        admin(); Map<String,Object> result = tx(() -> { Map<String,Object> doc = document(id, true); active(doc); revision(doc, dto == null ? null : dto.getExpectedRevision());
            jdbc.update("UPDATE knowledge_document SET state='DELETED',published_version=NULL,revision=revision+1,updated_at=? WHERE id=?", time(), id);
            jdbc.update("UPDATE knowledge_version SET state='DELETED' WHERE document_id=?", id);
            jdbc.update("UPDATE knowledge_job SET state='CANCELLED',lease_token=NULL,lease_until=NULL,updated_at=? WHERE document_id=? AND operation IN ('EXTRACT','INGEST') AND state IN ('QUEUED','RUNNING','FAILED')", time(), id);
            for (Integer v : jdbc.queryForList("SELECT version FROM knowledge_version WHERE document_id=?", Integer.class, id)) queue(id, v, "DELETE");
            return detail(id); });
        bumpRagCacheEpoch();
        syncStatusBestEffort(id, false);
        return result;
    }

    private void bumpRagCacheEpoch() {
        if (redisUtils == null) return;
        try {
            redisUtils.incr(RAG_CACHE_EPOCH_KEY, 1);
        } catch (Exception e) {
            log.warn("Failed to bump RAG cache epoch ({})", e.getClass().getSimpleName());
        }
    }

    private String currentRagCacheEpoch() {
        if (redisUtils == null) return "0";
        try {
            Object val = redisUtils.get(RAG_CACHE_EPOCH_KEY);
            return val == null ? "0" : String.valueOf(val);
        } catch (Exception e) {
            return "0";
        }
    }

    private enum SyncOutcome { SYNCED, SKIPPED, FAILED }

    private static String statusValue(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    static String statusDigest(Map<String, Object> row) {
        String material = String.join("|",
                statusValue(row.get("state")),
                statusValue(row.get("visibility")),
                statusValue(row.get("published_version")),
                statusValue(row.get("difficulty_tier")),
                statusValue(row.get("topic_tags")),
                statusValue(row.get("canonical_topic_id")));
        return RagServiceClient.hash(material);
    }

    private boolean syncStatusBestEffort(String docId, boolean updateMetadata) {
        return syncStatusWithDigest(docId, updateMetadata, true) == SyncOutcome.SYNCED;
    }

    private SyncOutcome syncStatusWithDigest(String docId, boolean updateMetadata, boolean force) {
        if (index == null || !index.configured()) return SyncOutcome.FAILED;
        try {
            List<Map<String,Object>> rows = jdbc.queryForList(
                    "SELECT visibility,state,published_version,difficulty_tier,topic_tags,canonical_topic_id FROM knowledge_document WHERE id=?",
                    docId);
            if (rows.isEmpty()) return SyncOutcome.FAILED;
            Map<String,Object> row = rows.get(0);
            String digest = statusDigest(row);
            String cacheKey = RAG_STATUS_DIGEST_PREFIX + docId;
            if (!force && redisUtils != null) {
                try {
                    Object cached = redisUtils.get(cacheKey);
                    if (digest.equals(cached)) return SyncOutcome.SKIPPED;
                } catch (Exception e) {
                    log.warn("Failed to read RAG status digest for document {} ({})", docId, e.getClass().getSimpleName());
                }
            }
            KnowledgeIndexDTO.DocumentStatus status = new KnowledgeIndexDTO.DocumentStatus();
            status.setVisibility((String) row.get("visibility"));
            status.setDocState((String) row.get("state"));
            Object pub = row.get("published_version");
            status.setActiveVersion(pub == null ? null : ((Number) pub).intValue());
            status.setUpdateMetadata(updateMetadata);
            if (updateMetadata) {
                status.setDifficultyTier((String) row.get("difficulty_tier"));
                status.setTopicTags(parseTopicTags((String) row.get("topic_tags")));
                status.setCanonicalTopicId((String) row.get("canonical_topic_id"));
            }
            index.syncDocumentStatus(docId, status);
            if (redisUtils != null) {
                try {
                    redisUtils.set(cacheKey, digest);
                } catch (Exception e) {
                    log.warn("Failed to store RAG status digest for document {} ({})", docId, e.getClass().getSimpleName());
                }
            }
            return SyncOutcome.SYNCED;
        } catch (Exception e) {
            log.warn("Deferred RAG status sync for document {} ({})", docId, e.getClass().getSimpleName());
            return SyncOutcome.FAILED;
        }
    }

    public Map<String,Object> syncAllDocumentStatuses() {
        admin();
        return syncAllDocumentStatusesInternal(true);
    }

    Map<String,Object> syncAllDocumentStatusesInternal() {
        return syncAllDocumentStatusesInternal(true);
    }

    Map<String,Object> syncAllDocumentStatusesInternal(boolean force) {
        Map<String,Object> result = new LinkedHashMap<>();
        if (index == null || !index.configured()) {
            result.put("total", 0);
            result.put("synced", 0);
            result.put("skipped", 0);
            result.put("failed", 0);
            return result;
        }
        List<Map<String,Object>> rows = jdbc.queryForList(
                "SELECT id FROM knowledge_document WHERE state='ACTIVE' AND published_version IS NOT NULL ORDER BY id");
        int synced = 0;
        int skipped = 0;
        int failed = 0;
        for (Map<String,Object> row : rows) {
            String docId = (String) row.get("id");
            SyncOutcome outcome = syncStatusWithDigest(docId, true, force);
            if (outcome == SyncOutcome.SYNCED) {
                synced++;
            } else if (outcome == SyncOutcome.SKIPPED) {
                skipped++;
            } else {
                failed++;
            }
        }
        result.put("total", rows.size());
        result.put("synced", synced);
        result.put("skipped", skipped);
        result.put("failed", failed);
        return result;
    }

    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void scheduleInitialStatusBackfill() {
        scheduleBackfillAttempt(1, 0L);
    }

    private void scheduleBackfillAttempt(int attempt, long delayMs) {
        Runnable task = () -> {
            try {
                Map<String,Object> summary = syncAllDocumentStatusesInternal(false);
                log.info("Knowledge document_status backfill attempt {}: {}", attempt, summary);
                int total = ((Number) summary.get("total")).intValue();
                int synced = ((Number) summary.get("synced")).intValue();
                int skipped = ((Number) summary.get("skipped")).intValue();
                int failed = ((Number) summary.get("failed")).intValue();
                if (total == 0 || (failed == 0 && (synced + skipped) > 0)) return;
            } catch (Exception e) {
                log.warn("Knowledge document_status backfill attempt {} failed ({})", attempt, e.getClass().getSimpleName());
            }
            if (attempt < BACKFILL_MAX_ATTEMPTS) {
                scheduleBackfillAttempt(attempt + 1, BACKFILL_RETRY_DELAY_MS);
            }
        };
        if (taskScheduler != null) {
            taskScheduler.schedule(task, new Date(System.currentTimeMillis() + delayMs));
        } else if (delayMs == 0L) {
            task.run();
        }
    }
    public Map<String,Object> retry(String id, int version, KnowledgeDTO.Change dto) {
        admin(); return tx(() -> { Map<String,Object> doc = document(id, true); active(doc); revision(doc, dto == null ? null : dto.getExpectedRevision());
            String operation = "INGEST";
            List<Map<String,Object>> jobs = jdbc.queryForList("SELECT state,lease_until FROM knowledge_job WHERE document_id=? AND version=? AND operation='INGEST' FOR UPDATE", id, version);
            if (jobs.isEmpty()) {
                operation = "EXTRACT";
                jobs = jdbc.queryForList("SELECT state,lease_until FROM knowledge_job WHERE document_id=? AND version=? AND operation='EXTRACT' FOR UPDATE", id, version);
            }
            if (jobs.isEmpty()) throw new ObjectiveException(404, "资料版本不存在");
            Map<String,Object> job = jobs.get(0);
            if ("RUNNING".equals(job.get("state")) && job.get("lease_until") != null && ((Timestamp)job.get("lease_until")).getTime() > now()) throw new ObjectiveException(409, "该版本正在处理中，请稍后再试");
            jdbc.update("UPDATE knowledge_job SET state='QUEUED',attempts=0,next_run_at=?,lease_token=NULL,lease_until=NULL,last_error=NULL,updated_at=? WHERE document_id=? AND version=? AND operation=?", time(), time(), id, version, operation);
            String targetState = "EXTRACT".equals(operation) ? "EXTRACTING" : "QUEUED";
            jdbc.update("UPDATE knowledge_version SET state=? WHERE document_id=? AND version=? AND state<>'INDEXED'", targetState, id, version);
            jdbc.update("UPDATE knowledge_document SET revision=revision+1,updated_at=? WHERE id=?", time(), id); return detail(id); });
    }
    public Map<String,Object> approveIndex(String id, int version, KnowledgeDTO.Change dto) {
        admin();
        if (version < 1) throw new ObjectiveException(400, "请选择待入库的版本");
        return tx(() -> {
            Map<String,Object> doc = document(id, true); active(doc);
            revision(doc, dto == null ? null : dto.getExpectedRevision());
            List<Map<String,Object>> versions = jdbc.queryForList("SELECT state FROM knowledge_version WHERE document_id=? AND version=?", id, version);
            if (versions.isEmpty()) throw new ObjectiveException(404, "资料版本不存在");
            String vState = (String) versions.get(0).get("state");
            if ("DELETED".equals(vState)) throw new ObjectiveException(404, "资料不存在或已撤回");
            if ("EXTRACTING".equals(vState)) throw new ObjectiveException(409, "PDF 正在后台提取中，请等待提取完成后再入库");
            if ("INDEXED".equals(vState)) throw new ObjectiveException(409, "该版本已完成向量化入库");
            if ("QUEUED".equals(vState)) throw new ObjectiveException(409, "该版本已在向量化队列中");
            jdbc.update("UPDATE knowledge_version SET state='QUEUED' WHERE document_id=? AND version=?", id, version);
            List<Map<String,Object>> existing = jdbc.queryForList("SELECT id FROM knowledge_job WHERE document_id=? AND version=? AND operation='INGEST' FOR UPDATE", id, version);
            if (existing.isEmpty()) {
                queue(id, version, "INGEST");
            } else {
                jdbc.update("UPDATE knowledge_job SET state='QUEUED',attempts=0,next_run_at=?,lease_token=NULL,lease_until=NULL,last_error=NULL,updated_at=? WHERE document_id=? AND version=? AND operation='INGEST'", time(), time(), id, version);
            }
            jdbc.update("UPDATE knowledge_document SET revision=revision+1,updated_at=? WHERE id=?", time(), id);
            return detail(id);
        });
    }
    public Map<String,Object> reviewQueue() {
        admin();
        List<Map<String,Object>> rows = jdbc.queryForList(
                "SELECT d.id,d.title,d.visibility,d.revision,d.published_version AS publishedVersion,"
                + "v.version,v.format,v.state AS versionState,v.created_at AS createdAt,"
                + "COALESCE(ji.state,je.state) AS jobState,"
                + "CASE WHEN ji.id IS NOT NULL THEN 'INGEST' WHEN je.id IS NOT NULL THEN 'EXTRACT' ELSE NULL END AS jobOperation,"
                + "COALESCE(ji.attempts,je.attempts,0) AS attempts,"
                + "COALESCE(ji.last_error,je.last_error) AS lastError,"
                + "COALESCE(ji.updated_at,je.updated_at,v.created_at) AS updatedAt,"
                + "u.username AS createdByName "
                + "FROM knowledge_document d "
                + "JOIN knowledge_version v ON v.document_id=d.id AND v.version=d.latest_version "
                + "LEFT JOIN knowledge_job ji ON ji.document_id=v.document_id AND ji.version=v.version AND ji.operation='INGEST' "
                + "LEFT JOIN knowledge_job je ON je.document_id=v.document_id AND je.version=v.version AND je.operation='EXTRACT' "
                + "LEFT JOIN user_info u ON u.uuid=v.created_by "
                + "WHERE d.state='ACTIVE' AND (v.state IN ('PENDING_REVIEW','EXTRACTING','QUEUED','FAILED') "
                + "OR ji.state IN ('QUEUED','RUNNING','FAILED') OR je.state IN ('QUEUED','RUNNING','FAILED')) "
                + "ORDER BY d.updated_at DESC,d.id LIMIT 100");
        List<Map<String,Object>> pending = new ArrayList<>();
        List<Map<String,Object>> processing = new ArrayList<>();
        for (Map<String,Object> row : rows) {
            if ("PENDING_REVIEW".equals(row.get("versionState"))) {
                pending.add(row);
            } else {
                processing.add(row);
            }
        }
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("pendingDocuments", pending);
        result.put("processingDocuments", processing);
        result.put("pendingCount", pending.size());
        return result;
    }
    public Map<String,Object> cleanText(KnowledgeDTO.CleanText dto) {
        admin();
        if (dto == null || dto.getContent() == null) throw new ObjectiveException(400, "请提供待清洗的正文内容");
        String content = dto.getContent();
        if (length(content) > KnowledgeLimits.PDF_CHARACTERS || content.indexOf('\0') >= 0) {
            throw new ObjectiveException(400, "正文超出长度限制或包含无效字符");
        }
        String format = dto.getFormat() == null ? "markdown" : dto.getFormat().trim().toLowerCase(Locale.ROOT);
        String cleaned;
        if ("pdf".equals(format)) {
            cleaned = KnowledgeTextCleaner.cleanPdfContent(content).content;
        } else if ("video".equals(format)) {
            try {
                cleaned = KnowledgeTextCleaner.cleanVideoTranscriptJson(content, CLEAN_JSON);
            } catch (IllegalArgumentException error) {
                throw new ObjectiveException(400, "视频字幕时间轴无效，无法清洗");
            }
        } else {
            cleaned = KnowledgeTextCleaner.cleanMarkdown(content);
        }
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("content", cleaned);
        result.put("changed", !content.equals(cleaned));
        return result;
    }
    public Map<String,Object> list(int page, String keyword) {
        admin(); if (page < 1 || page > 100000 || keyword != null && length(keyword) > 200) throw new ObjectiveException(400, "分页或搜索条件无效");
        String pattern = "%" + (keyword == null ? "" : keyword.trim()).replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        Map<String,Object> result = new LinkedHashMap<>(); result.put("indexConfigured", index.configured());result.put("videoConfigured",mediaDirectory!=null&&!mediaDirectory.trim().isEmpty());
        result.put("total", jdbc.queryForObject("SELECT COUNT(*) FROM knowledge_document WHERE state='ACTIVE' AND title LIKE ? ESCAPE '!'", Long.class, pattern));
        List<Map<String,Object>> items = jdbc.queryForList("SELECT id,title,visibility,difficulty_tier AS difficultyTier,topic_tags AS topicTags,canonical_topic_id AS canonicalTopicId,state,latest_version AS latestVersion,published_version AS publishedVersion,revision,updated_at AS updatedAt FROM knowledge_document WHERE state='ACTIVE' AND title LIKE ? ESCAPE '!' ORDER BY updated_at DESC,id LIMIT 20 OFFSET ?", pattern, (page-1)*20);
        for (Map<String,Object> item : items) {
            item.put("topicTags", parseTopicTags((String) item.get("topicTags")));
        }
        result.put("items", items); return result;
    }
    public Map<String,Object> detail(String id) {
        admin();
        return detailBody(id);
    }

    private Map<String,Object> detailBody(String id) {
        Map<String,Object> doc = document(id, false); Map<String,Object> result = new LinkedHashMap<>();
        result.put("id", id); for (String key : Arrays.asList("title", "visibility", "state", "revision")) result.put(key, doc.get(key));
        result.put("difficultyTier", doc.get("difficulty_tier"));
        result.put("topicTags", parseTopicTags((String) doc.get("topic_tags")));
        result.put("canonicalTopicId", doc.get("canonical_topic_id"));
        result.put("latestVersion", doc.get("latest_version")); result.put("publishedVersion", doc.get("published_version")); result.put("indexConfigured", index.configured());
        result.put("versions", jdbc.queryForList("SELECT v.version,v.title,v.format,v.content_hash AS contentHash,v.state,v.chunks,v.created_at AS createdAt,v.indexed_at AS indexedAt,COALESCE(ji.state,je.state) AS jobState,CASE WHEN ji.id IS NOT NULL THEN 'INGEST' WHEN je.id IS NOT NULL THEN 'EXTRACT' ELSE NULL END AS jobOperation,COALESCE(ji.attempts,je.attempts) AS attempts,COALESCE(ji.next_run_at,je.next_run_at) AS nextRunAt,COALESCE(ji.last_error,je.last_error) AS lastError FROM knowledge_version v LEFT JOIN knowledge_job ji ON ji.document_id=v.document_id AND ji.version=v.version AND ji.operation='INGEST' LEFT JOIN knowledge_job je ON je.document_id=v.document_id AND je.version=v.version AND je.operation='EXTRACT' WHERE v.document_id=? ORDER BY v.version DESC LIMIT 100", id)); return result;
    }
    public Map<String,Object> indexProgress(String id, int version) {
        admin();
        active(document(id, false));
        List<Map<String,Object>> rows = jdbc.queryForList(
                "SELECT j.operation,v.content_hash,j.state,j.updated_at FROM knowledge_job j "
                + "JOIN knowledge_version v ON v.document_id=j.document_id AND v.version=j.version "
                + "WHERE j.document_id=? AND j.version=? AND j.operation='INGEST'", id, version);
        if (rows.isEmpty()) {
            rows = jdbc.queryForList(
                    "SELECT j.operation,v.content_hash,j.state,j.updated_at FROM knowledge_job j "
                    + "JOIN knowledge_version v ON v.document_id=j.document_id AND v.version=j.version "
                    + "WHERE j.document_id=? AND j.version=? AND j.operation='EXTRACT'", id, version);
        }
        if (rows.isEmpty()) throw new ObjectiveException(404, "入库任务不存在");
        Map<String,Object> job = rows.get(0);
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("state", job.get("state"));
        result.put("operation", job.get("operation"));
        if ("RUNNING".equals(job.get("state")) || "EXTRACT".equals(job.get("operation"))) {
            result.put("elapsedSeconds", Math.max(0, (now() - ((Timestamp) job.get("updated_at")).getTime()) / 1000));
            if ("EXTRACT".equals(job.get("operation"))) {
                result.put("stage", "EXTRACTING");
            } else {
                KnowledgeIndexDTO.VersionRef ref = new KnowledgeIndexDTO.VersionRef();
                ref.setDocumentId(id);
                ref.setVersion(version);
                ref.setContentHash((String) job.get("content_hash"));
                try {
                    result.putAll(index.ingestProgress(ref));
                } catch (ObjectiveException unavailable) {
                    result.put("stage", "WAITING");
                }
            }
        }
        admin();
        return result;
    }

    public Map<String,Object> adminVersion(String id, int version) {
        admin(); document(id, false); List<Map<String,Object>> rows = jdbc.queryForList("SELECT version,title,format,content_hash AS contentHash,content,state FROM knowledge_version WHERE document_id=? AND version=?", id, version);
        if (rows.isEmpty()) throw new ObjectiveException(404, "资料版本不存在"); Map<String,Object> result = rows.get(0);
        if ("pdf".equals(result.get("format"))) result.put("source", sourceMetadata(id, version));
        if ("video".equals(result.get("format"))) result.put("source", videoMetadata(id,version));
        List<Map<String,Object>> origins = jdbc.queryForList("SELECT source_document_id AS sourceId,source_version AS sourceVersion,"
                + "source_title AS sourceTitle,source_uploader_name AS sourceUploaderName,source_url AS sourceUrl "
                + "FROM knowledge_lecture_source WHERE document_id=? AND version=?", id, version);
        if (!origins.isEmpty()) {
            Map<String,Object> origin = origins.get(0);
            String normalized = KnowledgeLectureManager.normalizeVideoSourceUrl((String) origin.get("sourceUrl"));
            if (normalized != null) origin.put("sourceUrl", normalized); else origin.remove("sourceUrl");
            result.put("lecture", origin);
        }
        admin(); return result;
    }

    private Map<String,Object> sourceMetadata(String id, int version) {
        List<Map<String,Object>> rows = jdbc.queryForList("SELECT s.source_name AS name,s.source_hash AS hash,s.byte_length AS byteLength,s.pages,s.empty_pages AS emptyPages,s.extraction_mode AS extractionMode,v.state AS versionState,l.layout_json AS layoutJson FROM knowledge_source s JOIN knowledge_version v USING(document_id,version) LEFT JOIN knowledge_pdf_layout l USING(document_id,version) WHERE s.document_id=? AND s.version=?", id, version);
        if (rows.isEmpty()) throw new ObjectiveException(503, "PDF 原件信息不可用，请联系管理员");
        Map<String,Object> result = rows.get(0);
        Object versionState = result.remove("versionState");
        int pages = ((Number) result.get("pages")).intValue();
        if ("EXTRACTING".equals(versionState) || "FAILED".equals(versionState) && pages == 0) {
            result.put("emptyPages", Collections.emptyList());
            result.put("extracting", "EXTRACTING".equals(versionState));
            result.remove("layoutJson");
            return result;
        }
        result.put("emptyPages", KnowledgePdfManager.emptyPages((String) result.get("emptyPages"), pages));
        com.fasterxml.jackson.databind.JsonNode layout = PdfLayout.read((String) result.remove("layoutJson"), pages);
        if (layout != null) result.put("layout", layout);
        return result;
    }
    private Map<String,Object> videoMetadata(String id,int version){
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT source_name AS name,source_url AS sourceUrl,source_hash AS hash,byte_length AS byteLength,duration_ms AS durationMs,mime,language,extraction_mode AS extractionMode FROM knowledge_video_source WHERE document_id=? AND version=?",id,version);
        if(rows.isEmpty())throw new ObjectiveException(503,"视频原件信息不可用，请联系管理员");
        Map<String,Object> meta=rows.get(0);
        String normalized=KnowledgeLectureManager.normalizeVideoSourceUrl((String)meta.get("sourceUrl"));
        if(normalized!=null)meta.put("sourceUrl",normalized);else meta.remove("sourceUrl");
        return meta;
    }

    public static final class Context {
        public final String uid, query;
        public final List<KnowledgeIndexDTO.Hit> hits;
        private final Map<String,Map<String,Object>> versions;
        private Context(String uid, String query, List<KnowledgeIndexDTO.Hit> hits, Map<String,Map<String,Object>> versions) { this.uid=uid; this.query=query; this.hits=hits; this.versions=versions; }
    }
    public Map<String,Object> directory(int page,String keyword){
        String uid=uid();access.requireChat(uid);
        if(page<1||page>100000||keyword!=null&&length(keyword)>200)throw new ObjectiveException(400,"分页或搜索条件无效");
        String pattern="%"+(keyword==null?"":keyword.trim()).replace("!","!!").replace("%","!%").replace("_","!_")+"%";
        String scope=maintainer()?"":" AND d.visibility='PUBLIC'";
        String from=" FROM knowledge_document d JOIN knowledge_version v ON v.document_id=d.id AND v.version=d.published_version LEFT JOIN user_info u ON u.uuid=v.created_by LEFT JOIN knowledge_lecture_source l ON l.document_id=v.document_id AND l.version=v.version WHERE d.state='ACTIVE' AND v.state='INDEXED'"+scope+" AND v.title LIKE ? ESCAPE '!'";
        long total=jdbc.queryForObject("SELECT COUNT(*)"+from,Long.class,pattern);
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT d.id,d.revision,v.version,v.title,v.format,u.username AS uploaderName,CASE WHEN l.document_id IS NULL THEN 0 ELSE 1 END AS reviewedLecture,l.source_uploader_name AS sourceUploaderName,d.updated_at AS updatedAt"+from+" ORDER BY d.updated_at DESC,d.id LIMIT 20 OFFSET ?",pattern,(page-1)*20);
        if(!rows.isEmpty()){
            List<String> matches=new ArrayList<>();List<Object> args=new ArrayList<>();
            for(Map<String,Object> row:rows){matches.add("(id=? AND revision=? AND published_version=?)");args.add(row.get("id"));args.add(row.get("revision"));args.add(row.get("version"));}
            String allowed=maintainer()?"":" AND visibility='PUBLIC'";
            if(jdbc.queryForObject("SELECT COUNT(*) FROM knowledge_document WHERE state='ACTIVE'"+allowed+" AND ("+String.join(" OR ",matches)+")",Integer.class,args.toArray())!=rows.size())throw changed();
        }
        access.requireChat(uid);for(Map<String,Object> row:rows)row.remove("revision");Map<String,Object> result=new LinkedHashMap<>();result.put("items",rows);result.put("total",total);result.put("indexConfigured",index.configured());return result;
    }
    public Map<String,Object> search(KnowledgeDTO.Search dto) {
        String uid = uid();
        boolean opened = AiTraceContext.current() == null;
        long start = System.currentTimeMillis();
        try (AiTraceContext.Scope ignored = opened ? AiTraceContext.open("KNOWLEDGE", uid) : null) {
            access.allowKnowledgeRead(uid);
            Map<String, Object> result = view(retrieve(uid, dto));
            if (opened && traceService != null) {
                int elapsed = (int) Math.min(Integer.MAX_VALUE, Math.max(0L, System.currentTimeMillis() - start));
                Object items = result.get("items");
                String ruleCode = (items instanceof List && !((List<?>) items).isEmpty()) ? "RAG_HIT" : "RAG_ZERO_HIT";
                traceService.recordNonLlmOk(uid, "KNOWLEDGE", elapsed, AiTraceContext.consumeRagMs(), ruleCode);
            }
            return result;
        }
    }
    public Context retrieve(String uid, KnowledgeDTO.Search dto) {
        return retrieveInternal(uid, dto, maintainer(), true);
    }

    public Context retrieveForTrustedPrincipal(String uid, boolean isMaintainer, KnowledgeDTO.Search dto) {
        return retrieveInternal(uid, dto, isMaintainer, false);
    }

    private Context retrieveInternal(String uid, KnowledgeDTO.Search dto, boolean isMaintainer, boolean requireShiroSession) {
        access.requireChat(uid);
        if (requireShiroSession && !Objects.equals(uid, uid())) throw new ObjectiveException(403, "不能检索其他账号的资料范围");
        if (dto == null || dto.getQuery() == null || dto.getQuery().trim().isEmpty() || length(dto.getQuery()) > 2000 || dto.getQuery().indexOf('\0') >= 0
                || dto.getTopK() == null || dto.getTopK() < 1 || dto.getTopK() > 10 || dto.getDocumentIds() != null && dto.getDocumentIds().size() > 100)
            throw new ObjectiveException(400, "请填写 2000 字以内的问题，最多返回 10 条引用");
        Set<String> filters = new LinkedHashSet<>(); if (dto.getDocumentIds()!=null) for(String id:dto.getDocumentIds()){id(id);filters.add(id);}
        KnowledgeIndexDTO.RetrieveFilter metadataFilter = buildRetrieveFilter(dto, filters);
        boolean acquired;
        try {
            acquired = capacity.tryAcquire(3, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new ObjectiveException(429, "知识库检索繁忙，请稍后再试");
        }
        if (!acquired) throw new ObjectiveException(429, "知识库检索繁忙，请稍后再试");
        try {
            if (dto.getDocumentIds() != null && filters.isEmpty()) {
                Context empty = new Context(uid, dto.getQuery(), Collections.emptyList(), Collections.emptyMap());
                verifyInternal(empty, isMaintainer, requireShiroSession);
                return empty;
            }
            String cacheKey = buildRagCacheKey(isMaintainer, dto, filters, metadataFilter);
            List<KnowledgeIndexDTO.Hit> cachedHits = readRagCache(cacheKey);
            if (cachedHits != null) {
                Map<String,Map<String,Object>> cachedVersions = loadAuthoritativeVersions(cachedHits, isMaintainer);
                List<KnowledgeIndexDTO.Hit> authorized = filterAuthorizedHits(cachedHits, cachedVersions);
                Context cachedContext = new Context(uid, dto.getQuery(), authorized, cachedVersions);
                verifyInternal(cachedContext, isMaintainer, requireShiroSession);
                return cachedContext;
            }

            List<Object> args=new ArrayList<>(); String scope=isMaintainer?"":" AND d.visibility='PUBLIC'";
            if(dto.getDocumentIds()!=null) {
                scope+=" AND d.id IN ("+String.join(",",Collections.nCopies(filters.size(),"?"))+")";args.addAll(filters);}
            List<Map<String,Object>> rows=jdbc.queryForList("SELECT d.id,d.revision,v.version,v.content_hash,v.format FROM knowledge_document d JOIN knowledge_version v ON v.document_id=d.id AND v.version=d.published_version WHERE d.state='ACTIVE' AND v.state='INDEXED'"+scope+" ORDER BY d.id LIMIT 501",args.toArray());
            access.requireChat(uid);
            long ragStart = System.currentTimeMillis();
            List<KnowledgeIndexDTO.Hit> hits;
            Map<String,Map<String,Object>> versions = new LinkedHashMap<>();
            try {
                if (rows.size() > 500) {
                    KnowledgeIndexDTO.RetrieveFilter scopedFilter = new KnowledgeIndexDTO.RetrieveFilter();
                    scopedFilter.setVisibilityScope(isMaintainer ? "ALL" : "PUBLIC");
                    if (dto.getDocumentIds() != null) scopedFilter.setDocumentIds(new ArrayList<>(filters));
                    scopedFilter.setExcludeChunkTypes(metadataFilter.getExcludeChunkTypes());
                    scopedFilter.setDifficultyTiers(metadataFilter.getDifficultyTiers());
                    scopedFilter.setTopicTags(metadataFilter.getTopicTags());
                    scopedFilter.setCanonicalTopicIds(metadataFilter.getCanonicalTopicIds());
                    List<KnowledgeIndexDTO.Hit> rawHits = retrieveEvidenceByScope(uid, dto, scopedFilter);
                    versions = loadAuthoritativeVersions(rawHits, isMaintainer);
                    hits = filterAuthorizedHits(rawHits, versions);
                } else {
                    List<KnowledgeIndexDTO.VersionRef> refs = new ArrayList<>();
                    for(Map<String,Object> row:rows){
                        KnowledgeIndexDTO.VersionRef ref=new KnowledgeIndexDTO.VersionRef();
                        ref.setDocumentId((String)row.get("id"));
                        ref.setVersion(((Number)row.get("version")).intValue());
                        ref.setContentHash((String)row.get("content_hash"));
                        refs.add(ref);
                        versions.put(ref.getDocumentId(),row);
                    }
                    hits = refs.isEmpty() ? Collections.emptyList()
                            : (metadataFilter.hasMetadataFilter()
                                ? retrieveEvidence(uid, dto, refs, metadataFilter)
                                : retrieveEvidence(uid, dto, refs));
                }
            } finally {
                AiTraceContext.addRagMs(System.currentTimeMillis() - ragStart);
            }
            Context result=new Context(uid,dto.getQuery(),hits,versions);
            verifyInternal(result, isMaintainer, requireShiroSession);
            writeRagCache(cacheKey, hits);
            return result;
        } finally {capacity.release();}
    }

    private KnowledgeIndexDTO.RetrieveFilter buildRetrieveFilter(KnowledgeDTO.Search dto, Set<String> filters) {
        KnowledgeIndexDTO.RetrieveFilter filter = new KnowledgeIndexDTO.RetrieveFilter();
        if (dto.getExcludeChunkTypes() != null && !dto.getExcludeChunkTypes().isEmpty()) {
            List<String> excluded = new ArrayList<>();
            for (String type : dto.getExcludeChunkTypes()) {
                if (type == null || !CHUNK_TYPES.contains(type)) throw new ObjectiveException(400, "切片类型过滤无效");
                if (!excluded.contains(type)) excluded.add(type);
            }
            filter.setExcludeChunkTypes(excluded);
        }
        if (dto.getDifficultyTiers() != null && !dto.getDifficultyTiers().isEmpty()) {
            List<String> tiers = new ArrayList<>();
            for (String tier : dto.getDifficultyTiers()) {
                String normalized = normalizeDifficultyTier(tier);
                if (normalized != null && !tiers.contains(normalized)) tiers.add(normalized);
            }
            filter.setDifficultyTiers(tiers);
        }
        if (dto.getTopicTags() != null && !dto.getTopicTags().isEmpty()) {
            filter.setTopicTags(normalizeTopicTags(dto.getTopicTags()));
        }
        if (dto.getCanonicalTopicIds() != null && !dto.getCanonicalTopicIds().isEmpty()) {
            List<String> canonical = new ArrayList<>();
            for (String cid : dto.getCanonicalTopicIds()) {
                String normalized = normalizeCanonicalTopicId(cid);
                if (normalized != null && !canonical.contains(normalized)) canonical.add(normalized);
            }
            filter.setCanonicalTopicIds(canonical);
        }
        if (dto.getDocumentIds() != null) {
            filter.setDocumentIds(new ArrayList<>(filters));
        }
        return filter;
    }

    private String buildRagCacheKey(boolean isMaintainer, KnowledgeDTO.Search dto, Set<String> docFilters,
                                    KnowledgeIndexDTO.RetrieveFilter meta) {
        if (redisUtils == null) return null;
        String normalizedQuery = dto.getQuery().trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        String material = normalizedQuery + "|" + dto.getTopK()
                + "|docs=" + (dto.getDocumentIds() == null ? "*" : String.join(",", new TreeSet<>(docFilters)))
                + "|ex=" + (meta.getExcludeChunkTypes() == null ? "" : String.join(",", new TreeSet<>(meta.getExcludeChunkTypes())))
                + "|tier=" + (meta.getDifficultyTiers() == null ? "" : String.join(",", new TreeSet<>(meta.getDifficultyTiers())))
                + "|tag=" + (meta.getTopicTags() == null ? "" : String.join(",", new TreeSet<>(meta.getTopicTags())))
                + "|canon=" + (meta.getCanonicalTopicIds() == null ? "" : String.join(",", new TreeSet<>(meta.getCanonicalTopicIds())));
        return RAG_CACHE_PREFIX + currentRagCacheEpoch() + ":" + (isMaintainer ? "ADMIN" : "PUBLIC") + ":" + RagServiceClient.hash(material);
    }

    private List<KnowledgeIndexDTO.Hit> readRagCache(String key) {
        if (key == null || redisUtils == null) return null;
        try {
            Object raw = redisUtils.get(key);
            if (!(raw instanceof String) || ((String) raw).isEmpty()) return null;
            return CLEAN_JSON.readValue((String) raw, new TypeReference<List<KnowledgeIndexDTO.Hit>>() {});
        } catch (Exception e) {
            return null;
        }
    }

    private void writeRagCache(String key, List<KnowledgeIndexDTO.Hit> hits) {
        if (key == null || redisUtils == null || hits == null) return;
        try {
            redisUtils.set(key, CLEAN_JSON.writeValueAsString(hits), RAG_CACHE_TTL_SECONDS);
        } catch (Exception e) {
            log.warn("Failed to write RAG short cache ({})", e.getClass().getSimpleName());
        }
    }

    private Map<String,Map<String,Object>> loadAuthoritativeVersions(List<KnowledgeIndexDTO.Hit> hits, boolean isMaintainer) {
        Map<String,Map<String,Object>> versions = new LinkedHashMap<>();
        if (hits == null || hits.isEmpty()) return versions;
        Set<String> ids = new LinkedHashSet<>();
        for (KnowledgeIndexDTO.Hit hit : hits) {
            if (hit != null && hit.getDocumentId() != null && hit.getDocumentId().matches("[a-f0-9]{32}")) {
                ids.add(hit.getDocumentId());
            }
        }
        if (ids.isEmpty()) return versions;
        String scope = isMaintainer ? "" : " AND d.visibility='PUBLIC'";
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        List<Map<String,Object>> rows = jdbc.queryForList(
                "SELECT d.id,d.revision,v.version,v.content_hash,v.format FROM knowledge_document d "
                        + "JOIN knowledge_version v ON v.document_id=d.id AND v.version=d.published_version "
                        + "WHERE d.state='ACTIVE' AND v.state='INDEXED'" + scope
                        + " AND d.id IN (" + placeholders + ")",
                ids.toArray());
        for (Map<String,Object> row : rows) {
            versions.put((String) row.get("id"), row);
        }
        return versions;
    }

    private List<KnowledgeIndexDTO.Hit> filterAuthorizedHits(List<KnowledgeIndexDTO.Hit> rawHits,
                                                             Map<String,Map<String,Object>> versions) {
        if (rawHits == null || rawHits.isEmpty()) return Collections.emptyList();
        List<KnowledgeIndexDTO.Hit> allowed = new ArrayList<>();
        for (KnowledgeIndexDTO.Hit hit : rawHits) {
            if (hit == null) continue;
            Map<String,Object> row = versions.get(hit.getDocumentId());
            if (row == null) continue;
            if (number(row.get("version")) != hit.getVersion()
                    || !Objects.equals(row.get("content_hash"), hit.getContentHash())) {
                continue;
            }
            allowed.add(hit);
        }
        return allowed;
    }

    List<Map<String,Object>> publishedDocumentsForCanonicalTopic(String canonicalTopicId, boolean includeAdmin) {
        if (!CanonicalTopicRegistry.isValidCanonicalId(canonicalTopicId)) return Collections.emptyList();
        String scope = includeAdmin ? "" : " AND d.visibility='PUBLIC'";
        return jdbc.queryForList(
                "SELECT d.id,v.title,v.format,v.version,d.difficulty_tier AS difficultyTier "
                        + "FROM knowledge_document d JOIN knowledge_version v ON v.document_id=d.id AND v.version=d.published_version "
                        + "WHERE d.state='ACTIVE' AND v.state='INDEXED' AND d.canonical_topic_id=?" + scope
                        + " ORDER BY d.updated_at DESC,d.id LIMIT 5",
                canonicalTopicId);
    }

    private List<KnowledgeIndexDTO.Hit> retrieveEvidence(String uid, KnowledgeDTO.Search dto, List<KnowledgeIndexDTO.VersionRef> refs) {
        return retrieveEvidence(uid, dto, refs, null);
    }

    private static final java.util.regex.Pattern QUERY_TOKEN_PATTERN =
            java.util.regex.Pattern.compile("[A-Za-z0-9+#_-]{2,}|[\\u4e00-\\u9fa5]{2,}");

    static double titleMatchBoost(String query, String title) {
        if (query == null || title == null) return 0.0;
        String qLower = query.toLowerCase(Locale.ROOT);
        String tLower = title.toLowerCase(Locale.ROOT);
        int matched = 0;
        java.util.regex.Matcher m = QUERY_TOKEN_PATTERN.matcher(tLower);
        Set<String> seen = new HashSet<>();
        while (m.find()) {
            String token = m.group();
            if (token.matches("[0-9]+") || TITLE_STOPWORDS.contains(token)) {
                continue;
            }
            if (token.length() <= 6 && qLower.contains(token)) {
                if (seen.add(token)) {
                    matched += token.length() >= 3 ? 2 : 1;
                }
            } else if (token.length() > 6) {
                for (int i = 0; i + 3 <= token.length(); i++) {
                    String sub = token.substring(i, i + 3);
                    if (containsAny(sub, TITLE_SUB_STOPWORDS)) {
                        continue;
                    }
                    if (qLower.contains(sub) && seen.add(sub)) {
                        matched += 1;
                    }
                }
            }
        }
        return Math.min(TITLE_BOOST_MAX, matched * TITLE_BOOST_PER_MATCH);
    }

    private static boolean containsAny(String value, List<String> terms) {
        for (String term : terms) {
            if (value.contains(term)) return true;
        }
        return false;
    }

    static List<KnowledgeIndexDTO.Hit> diversifyHits(List<KnowledgeIndexDTO.Hit> raw, int limit, int maxPerDocument) {
        return diversifyHits(null, raw, limit, maxPerDocument);
    }

    static List<KnowledgeIndexDTO.Hit> diversifyHits(String query, List<KnowledgeIndexDTO.Hit> raw, int limit, int maxPerDocument) {
        if (raw == null || raw.isEmpty() || limit <= 0) return Collections.emptyList();
        List<KnowledgeIndexDTO.Hit> ordered = new ArrayList<>(raw);
        if (query != null && !query.trim().isEmpty()) {
            ordered.sort((a, b) -> {
                double sa = a == null ? -1.0 : a.getScore() + titleMatchBoost(query, a.getTitle());
                double sb = b == null ? -1.0 : b.getScore() + titleMatchBoost(query, b.getTitle());
                return Double.compare(sb, sa);
            });
        }
        if (maxPerDocument <= 0) return new ArrayList<>(ordered.subList(0, Math.min(limit, ordered.size())));
        List<KnowledgeIndexDTO.Hit> selected = new ArrayList<>();
        List<KnowledgeIndexDTO.Hit> overflow = new ArrayList<>();
        Map<String, Integer> counts = new HashMap<>();
        for (KnowledgeIndexDTO.Hit hit : ordered) {
            if (hit == null) continue;
            if (selected.size() >= limit) break;
            String docId = hit.getDocumentId();
            int seen = counts.getOrDefault(docId, 0);
            if (seen < maxPerDocument) {
                selected.add(hit);
                counts.put(docId, seen + 1);
            } else {
                overflow.add(hit);
            }
        }
        for (KnowledgeIndexDTO.Hit hit : overflow) {
            if (selected.size() >= limit) break;
            selected.add(hit);
        }
        return selected;
    }

    private List<KnowledgeIndexDTO.Hit> retrieveEvidence(String uid, KnowledgeDTO.Search dto, List<KnowledgeIndexDTO.VersionRef> refs,
                                                         KnowledgeIndexDTO.RetrieveFilter filter) {
        int limit = dto.getTopK();
        boolean singleDoc = dto.getDocumentIds() != null && dto.getDocumentIds().size() == 1;
        int candidateLimit = singleDoc ? limit : Math.min(10, Math.max(limit * 2, limit));
        boolean useFilter = filter != null && filter.hasMetadataFilter();
        String retrievalQuery = KnowledgeQueryNormalizer.expandForRetrieval(dto.getQuery());
        List<KnowledgeIndexDTO.Hit> fetched = useFilter
                ? index.retrieve(retrievalQuery, refs, candidateLimit, filter)
                : index.retrieve(retrievalQuery, refs, candidateLimit);
        List<KnowledgeIndexDTO.Hit> primary = singleDoc ? fetched : diversifyHits(retrievalQuery, fetched, limit, 2);
        KnowledgeQuestionPlan plan = KnowledgeQuestionPlan.from(dto.getQuery());
        if (!plan.structured() || limit <= 3) return primary;

        List<KnowledgeIndexDTO.Hit> selected = new ArrayList<>(primary.subList(0, Math.min(3, primary.size())));
        int lookups = 0;
        for (String id : plan.ids()) {
            if (lookups >= 2 || selected.size() >= limit || capacity.availablePermits() == 0) break;
            access.requireChat(uid);
            lookups++;
            try {
                String subQuery = KnowledgeQueryNormalizer.expandForRetrieval(plan.text(id));
                List<KnowledgeIndexDTO.Hit> extra = useFilter
                        ? index.retrieve(subQuery, refs, 3, filter)
                        : index.retrieve(subQuery, refs, 3);
                for (KnowledgeIndexDTO.Hit hit : extra) {
                    if (addDistinct(selected, hit)) break;
                }
            } catch (ObjectiveException e) {
                if (e.getStatus() != 429 && e.getStatus() != 503 && e.getStatus() != 504) throw e;
                break;
            }
        }
        for (KnowledgeIndexDTO.Hit hit : primary) {
            if (selected.size() >= limit) break;
            addDistinct(selected, hit);
        }
        return selected;
    }

    private List<KnowledgeIndexDTO.Hit> retrieveEvidenceByScope(String uid, KnowledgeDTO.Search dto,
                                                                KnowledgeIndexDTO.RetrieveFilter filter) {
        int limit = dto.getTopK();
        boolean singleDoc = dto.getDocumentIds() != null && dto.getDocumentIds().size() == 1;
        int candidateLimit = singleDoc ? limit : Math.min(10, Math.max(limit * 2, limit));
        String retrievalQuery = KnowledgeQueryNormalizer.expandForRetrieval(dto.getQuery());
        List<KnowledgeIndexDTO.Hit> fetched = index.retrieveByScope(retrievalQuery, filter, candidateLimit);
        List<KnowledgeIndexDTO.Hit> primary = singleDoc ? fetched : diversifyHits(retrievalQuery, fetched, limit, 2);
        KnowledgeQuestionPlan plan = KnowledgeQuestionPlan.from(dto.getQuery());
        if (!plan.structured() || limit <= 3) return primary;

        List<KnowledgeIndexDTO.Hit> selected = new ArrayList<>(primary.subList(0, Math.min(3, primary.size())));
        int lookups = 0;
        for (String id : plan.ids()) {
            if (lookups >= 2 || selected.size() >= limit || capacity.availablePermits() == 0) break;
            access.requireChat(uid);
            lookups++;
            try {
                String subQuery = KnowledgeQueryNormalizer.expandForRetrieval(plan.text(id));
                for (KnowledgeIndexDTO.Hit hit : index.retrieveByScope(subQuery, filter, 3)) {
                    if (addDistinct(selected, hit)) break;
                }
            } catch (ObjectiveException e) {
                if (e.getStatus() != 429 && e.getStatus() != 503 && e.getStatus() != 504) throw e;
                break;
            }
        }
        for (KnowledgeIndexDTO.Hit hit : primary) {
            if (selected.size() >= limit) break;
            addDistinct(selected, hit);
        }
        return selected;
    }

    private boolean addDistinct(List<KnowledgeIndexDTO.Hit> selected, KnowledgeIndexDTO.Hit hit) {
        for (KnowledgeIndexDTO.Hit other : selected) {
            if (Objects.equals(other.getDocumentId(), hit.getDocumentId())
                    && Objects.equals(other.getChunkId(), hit.getChunkId())) return false;
        }
        return selected.add(hit);
    }

    public void verify(Context context) {
        verifyInternal(context, maintainer(), true);
    }

    private void verifyInternal(Context context, boolean admin, boolean requireShiroSession) {
        access.requireChat(context.uid);
        if (requireShiroSession && !Objects.equals(context.uid, uid())) {
            throw new ObjectiveException(403, "当前账号已变化，请重新检索");
        }
        Map<String, List<KnowledgeIndexDTO.Hit>> citationsByDocument = new LinkedHashMap<>();
        for (KnowledgeIndexDTO.Hit hit : context.hits) {
            Map<String, Object> expected = context.versions.get(hit.getDocumentId());
            if (expected == null || number(expected.get("version")) != hit.getVersion()
                    || !Objects.equals(expected.get("content_hash"), hit.getContentHash())) {
                throw changed();
            }
            citationsByDocument.computeIfAbsent(hit.getDocumentId(), id -> new ArrayList<>()).add(hit);
        }
        for (Map.Entry<String, List<KnowledgeIndexDTO.Hit>> entry : citationsByDocument.entrySet()) {
            Map<String, Object> expected = context.versions.get(entry.getKey());
            long version = number(expected.get("version"));
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT d.state,d.visibility,d.revision,d.published_version,v.state AS version_state,"
                            + "v.content_hash,v.title,v.content,v.format FROM knowledge_document d "
                            + "JOIN knowledge_version v ON v.document_id=d.id AND v.version=? WHERE d.id=?",
                    version, entry.getKey());
            if (rows.isEmpty()) throw changed();
            Map<String, Object> row = rows.get(0);
            if (!"ACTIVE".equals(row.get("state")) || !"INDEXED".equals(row.get("version_state"))
                    || !admin && !"PUBLIC".equals(row.get("visibility"))
                    || row.get("published_version") == null || number(row.get("published_version")) != version
                    || number(row.get("revision")) != number(expected.get("revision"))
                    || !Objects.equals(row.get("content_hash"), expected.get("content_hash"))) {
                throw changed();
            }
            verifyExcerpts(row, entry.getValue());
        }
        assertCitationSnapshotUnchanged(context, citationsByDocument.keySet(), admin);
        access.requireChat(context.uid);
    }

    private void assertCitationSnapshotUnchanged(Context context, Set<String> documents, boolean admin) {
        if (documents.isEmpty()) return;
        List<String> matches = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        for (String id : documents) {
            Map<String, Object> expected = context.versions.get(id);
            matches.add("(d.id=? AND d.revision=? AND v.version=? AND v.content_hash=?)");
            args.add(id);
            args.add(expected.get("revision"));
            args.add(expected.get("version"));
            args.add(expected.get("content_hash"));
        }
        String scope = admin ? "" : " AND d.visibility='PUBLIC'";
        Integer current = jdbc.queryForObject(
                "SELECT COUNT(*) FROM knowledge_document d JOIN knowledge_version v "
                        + "ON v.document_id=d.id AND v.version=d.published_version "
                        + "WHERE d.state='ACTIVE' AND v.state='INDEXED'" + scope
                        + " AND (" + String.join(" OR ", matches) + ")",
                Integer.class, args.toArray());
        if (current == null || current != documents.size()) throw changed();
    }

    private void verifyExcerpts(Map<String, Object> source, List<KnowledgeIndexDTO.Hit> citations) {
        String content = (String) source.get("content");
        String format = (String) source.get("format");
        String[] pages = "pdf".equals(format) ? content.split("\n\f\n", -1) : null;
        VideoTranscript transcript = null;
        if ("video".equals(format)) {
            try {
                transcript = VideoTranscript.parse(content);
            } catch (IllegalArgumentException error) {
                throw new ObjectiveException(502, "视频引用时间与正文不符，请重新检索");
            }
        }
        for (KnowledgeIndexDTO.Hit hit : citations) {
            String excerpt = hit.getExcerpt();
            if (!Objects.equals(source.get("title"), hit.getTitle()) || excerpt == null || excerpt.trim().isEmpty()) {
                throw new ObjectiveException(502, "知识库引用正文校验失败，请重新检索");
            }
            hit.setStartMs(null);
            hit.setEndMs(null);
            hit.setPage(null);
            hit.setSourceStart(null);
            hit.setSourceEnd(null);
            if (transcript != null) {
                try {
                    long[] bounds = transcript.citation(hit.getHeadingPath(), excerpt);
                    hit.setStartMs(bounds[0]);
                    hit.setEndMs(bounds[1]);
                } catch (IllegalArgumentException error) {
                    throw new ObjectiveException(502, "视频引用时间与正文不符，请重新检索");
                }
            } else if (pages != null) {
                String heading = hit.getHeadingPath();
                if (heading == null || !heading.matches("第 [1-9][0-9]{0,2} 页")) {
                    throw new ObjectiveException(502, "PDF 引用页号无效");
                }
                int page = Integer.parseInt(heading.substring(2, heading.length() - 2));
                if (page > pages.length || page > KnowledgeLimits.PDF_PAGES || !pages[page - 1].contains(excerpt)) {
                    throw new ObjectiveException(502, "PDF 引用页号与正文不符");
                }
                hit.setPage(page);
            } else {
                int start = content.indexOf(excerpt);
                if (start < 0) {
                    throw new ObjectiveException(502, "知识库引用正文校验失败，请重新检索");
                }
                // Java and browser strings share UTF-16 offsets. Repeated excerpts have no unique target.
                if (("markdown".equals(format) || "text".equals(format)) && content.indexOf(excerpt, start + 1) < 0) {
                    hit.setSourceStart(start);
                    hit.setSourceEnd(start + excerpt.length());
                }
            }
        }
    }

    private Map<String, com.fasterxml.jackson.databind.JsonNode> loadPdfLayouts(List<KnowledgeIndexDTO.Hit> hits) {
        Set<String> keys = new LinkedHashSet<>();
        List<String> clauses = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        for (KnowledgeIndexDTO.Hit hit : hits) {
            if (hit.getPage() == null) continue;
            String key = hit.getDocumentId() + ":" + hit.getVersion();
            if (keys.add(key)) {
                clauses.add("(document_id=? AND version=?)");
                args.add(hit.getDocumentId());
                args.add(hit.getVersion());
            }
        }
        if (clauses.isEmpty()) return Collections.emptyMap();
        Map<String, com.fasterxml.jackson.databind.JsonNode> layouts = new HashMap<>();
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT document_id,version,layout_json FROM knowledge_pdf_layout WHERE " + String.join(" OR ", clauses),
                args.toArray());
        for (Map<String, Object> row : rows) {
            String raw = (String) row.get("layout_json");
            if (raw == null || raw.isEmpty()) continue;
            try {
                layouts.put(row.get("document_id") + ":" + row.get("version"), CLEAN_JSON.readTree(raw));
            } catch (Exception ignored) {
            }
        }
        return layouts;
    }

    private ObjectiveException changed(){return new ObjectiveException(409,"资料已更新或撤回，请重新检索");}
    public Map<String,Object> view(Context context) {
        return viewInternal(context, maintainer(), true);
    }

    public Map<String,Object> viewForTrustedPrincipal(Context context, boolean isMaintainer) {
        return viewInternal(context, isMaintainer, false);
    }

    private Map<String,Object> viewInternal(Context context, boolean isMaintainer, boolean requireShiroSession) {
        verifyInternal(context, isMaintainer, requireShiroSession);
        Map<String, com.fasterxml.jackson.databind.JsonNode> pdfLayouts = loadPdfLayouts(context.hits);
        List<Map<String,Object>> items=new ArrayList<>();int i=0;
        for(KnowledgeIndexDTO.Hit hit:context.hits){Map<String,Object> item=new LinkedHashMap<>();item.put("citationId","K"+(++i));item.put("documentId",hit.getDocumentId());item.put("version",hit.getVersion());item.put("chunkId",hit.getChunkId());item.put("title",hit.getTitle());String headingPath=hit.getHeadingPath();if(hit.getPage()!=null){com.fasterxml.jackson.databind.JsonNode layout=pdfLayouts.get(hit.getDocumentId()+":"+hit.getVersion());String section=PdfLayout.sectionTitleForPage(layout,hit.getPage());if(section!=null&&!section.isEmpty())headingPath=section+" · "+headingPath;}item.put("headingPath",headingPath);item.put("excerpt",hit.getExcerpt());item.put("score",hit.getScore());String url="/knowledge/"+hit.getDocumentId()+"?version="+hit.getVersion()+"&chunk="+hit.getChunkId();if(hit.getPage()!=null){item.put("page",hit.getPage());url+="&page="+hit.getPage();}item.put("url",url);items.add(item);}
        for(int position=0;position<items.size();position++){
            Map<String,Object> item=items.get(position);KnowledgeIndexDTO.Hit hit=context.hits.get(position);
            if (hit.getSourceStart() != null) {
                item.put("sourceStart", hit.getSourceStart());
                item.put("sourceEnd", hit.getSourceEnd());
                item.put("url", item.get("url") + "&from=" + hit.getSourceStart() + "&to=" + hit.getSourceEnd());
            }
            if(hit.getStartMs()!=null){item.put("startMs",hit.getStartMs());item.put("endMs",hit.getEndMs());item.put("url",item.get("url")+"&t="+java.math.BigDecimal.valueOf(hit.getStartMs(),3).stripTrailingZeros().toPlainString());}
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", items);
        result.put("modelUsed", false);
        result.put("content", null);
        StringBuilder evidence = new StringBuilder(RagServiceClient.hash(context.query));
        for (KnowledgeIndexDTO.Hit hit : context.hits) {
            evidence.append('\n').append(hit.getDocumentId()).append(':').append(hit.getVersion())
                    .append(':').append(hit.getContentHash()).append(':').append(hit.getChunkId())
                    .append(':').append(RagServiceClient.hash(hit.getExcerpt()));
        }
        result.put("evidenceFingerprint", RagServiceClient.hash(evidence.toString()));
        return result;
    }
    public Map<String,Object> read(String id,Integer version) {
        String uid=uid();access.requireChat(uid);Map<String,Object> doc=document(id,false);active(doc);
        if(doc.get("published_version")==null || !maintainer()&&!"PUBLIC".equals(doc.get("visibility")) || version!=null&&version.longValue()!=number(doc.get("published_version"))) throw new ObjectiveException(404,"资料不存在或已撤回");
        Map<String,Object> row=jdbc.queryForMap("SELECT v.version,v.title,v.format,v.content_hash,v.content,v.state,u.username AS uploaderName,CASE WHEN l.document_id IS NULL THEN 0 ELSE 1 END AS reviewedLecture,l.source_uploader_name AS sourceUploaderName,l.source_url AS sourceVideoUrl "
                + "FROM knowledge_version v LEFT JOIN user_info u ON u.uuid=v.created_by "
                + "LEFT JOIN knowledge_lecture_source l ON l.document_id=v.document_id AND l.version=v.version WHERE v.document_id=? AND v.version=?",id,doc.get("published_version"));
        if(!"INDEXED".equals(row.get("state"))) throw new ObjectiveException(404,"资料不存在或已撤回");
        Map<String,Object> source="pdf".equals(row.get("format"))?sourceMetadata(id,((Number)row.get("version")).intValue()):null;
        if("video".equals(row.get("format")))source=videoMetadata(id,((Number)row.get("version")).intValue());
        Map<String,Object> current=document(id,false);if(!Objects.equals(doc.get("revision"),current.get("revision"))) throw changed();access.requireChat(uid);
        Map<String,Object> result=new LinkedHashMap<>();for(String key:Arrays.asList("version","title","format","content","uploaderName","reviewedLecture","sourceUploaderName"))result.put(key,row.get(key));result.put("id",id);
        String sourceVideoUrl=KnowledgeLectureManager.normalizeVideoSourceUrl((String)row.get("sourceVideoUrl"));
        if(sourceVideoUrl!=null)result.put("sourceVideoUrl",sourceVideoUrl);
        if(source!=null)result.put("source",source);return result;
    }
}
