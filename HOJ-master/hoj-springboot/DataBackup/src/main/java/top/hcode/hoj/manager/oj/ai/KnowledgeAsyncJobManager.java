package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.pojo.dto.KnowledgeDTO;
import top.hcode.hoj.pojo.dto.KnowledgeVideoDTO;

import javax.annotation.PreDestroy;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Durable async job runner for long-running admin LLM operations:
 * video subtitle proofreading, lecture draft generation, and multi-language code templates.
 * Runs off the HTTP request thread to prevent Nginx 504 timeouts while preserving actor checks.
 */
@Component
public class KnowledgeAsyncJobManager {
    private static final Logger LOG = LoggerFactory.getLogger(KnowledgeAsyncJobManager.class);
    static final String TYPE_VIDEO_PROOFREAD = "VIDEO_PROOFREAD";
    static final String TYPE_LECTURE_DRAFT = "LECTURE_DRAFT";
    static final String TYPE_CODE_TEMPLATES = "CODE_TEMPLATES";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    @Autowired private KnowledgeManager knowledge;
    @Autowired private AiAccessGuard access;
    @Autowired private KnowledgeVideoProofreader proofreader;
    @Autowired private KnowledgeLectureManager lectures;

    private final ExecutorService executor = Executors.newFixedThreadPool(2, task -> {
        Thread thread = new Thread(task, "knowledge-async-llm-worker");
        thread.setDaemon(true);
        return thread;
    });

    @PreDestroy
    public void close() {
        executor.shutdownNow();
    }

    protected long now() {
        return System.currentTimeMillis();
    }

    private Timestamp time() {
        return new Timestamp(now());
    }

    private String newId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private String sanitizeRequestId(String candidate) {
        if (candidate != null && candidate.matches("[A-Za-z0-9_-]{8,64}")) {
            return candidate;
        }
        return newId();
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (Exception error) {
            throw new ObjectiveException(503, "异步任务数据序列化失败");
        }
    }

    private Map<String, Object> decodeMap(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            return json.readValue(raw, new TypeReference<Map<String, Object>>() {});
        } catch (Exception error) {
            return null;
        }
    }

    private String truncate(String text, int maxLen) {
        if (text == null) return null;
        return text.length() <= maxLen ? text : text.substring(0, maxLen);
    }

    public Map<String, Object> submitVideoProofread(KnowledgeVideoDTO.Proofread dto) {
        String actor = knowledge.admin();
        VideoTranscript transcript = proofreader.validateProofreadInput(actor, dto);
        int totalBatches = (transcript.segments.size() + KnowledgeVideoProofreader.BATCH_SIZE - 1)
                / KnowledgeVideoProofreader.BATCH_SIZE;
        String reqId = sanitizeRequestId(dto.getRequestId());
        String inputHash = RagServiceClient.hash(encode(Arrays.asList(
                TYPE_VIDEO_PROOFREAD,
                dto.getTitle() == null ? "" : dto.getTitle().trim(),
                dto.getModelFingerprint(),
                RagServiceClient.hash(dto.getContent())
        )));
        Map<String, Object> existing = findExisting(actor, TYPE_VIDEO_PROOFREAD, reqId, inputHash);
        if (existing != null) {
            return existing;
        }
        String jobId = insertQueued(actor, TYPE_VIDEO_PROOFREAD, reqId, inputHash, null, null,
                0, totalBatches, "排队等待字幕校订");
        final KnowledgeVideoDTO.Proofread copy = new KnowledgeVideoDTO.Proofread();
        copy.setRequestId(reqId);
        copy.setTitle(dto.getTitle());
        copy.setContent(dto.getContent());
        copy.setModelFingerprint(dto.getModelFingerprint());
        copy.setAllowModelExcerpts(dto.isAllowModelExcerpts());
        dispatch(jobId, actor, totalBatches, listener -> proofreader.proofreadForActor(actor, copy, listener));
        return readJobView(jobId);
    }

    public Map<String, Object> submitLectureDraft(String documentId, int version, KnowledgeDTO.LectureDraft dto) {
        String actor = knowledge.admin();
        lectures.validateDraftInput(actor, documentId, version, dto);
        List<String> langs = KnowledgeLectureManager.normalizeCodeLanguages(dto.getCodeLanguages(), dto.isWholeVideo());
        int totalSteps = langs.isEmpty() ? 1 : 2;
        String reqId = sanitizeRequestId(dto.getRequestId());
        String inputHash = RagServiceClient.hash(encode(Arrays.asList(
                TYPE_LECTURE_DRAFT, documentId, version, dto.getTitle().trim(),
                dto.isWholeVideo(), dto.getSections(), langs, dto.getModelFingerprint()
        )));
        Map<String, Object> existing = findExisting(actor, TYPE_LECTURE_DRAFT, reqId, inputHash);
        if (existing != null) {
            return existing;
        }
        String jobId = insertQueued(actor, TYPE_LECTURE_DRAFT, reqId, inputHash, documentId, version,
                0, totalSteps, "排队等待讲义生成");
        final KnowledgeDTO.LectureDraft copy = new KnowledgeDTO.LectureDraft();
        copy.setRequestId(reqId);
        copy.setTitle(dto.getTitle());
        copy.setWholeVideo(dto.isWholeVideo());
        copy.setSections(dto.getSections());
        copy.setCodeLanguages(dto.getCodeLanguages());
        copy.setAllowModelExcerpts(dto.isAllowModelExcerpts());
        copy.setModelFingerprint(dto.getModelFingerprint());
        dispatch(jobId, actor, totalSteps, listener -> lectures.generateForActor(actor, documentId, version, copy, listener));
        return readJobView(jobId);
    }

    public Map<String, Object> submitCodeTemplates(String documentId, int version, KnowledgeDTO.CodeTemplates dto) {
        String actor = knowledge.admin();
        lectures.validateCodeTemplatesInput(actor, documentId, version, dto);
        List<String> langs = KnowledgeLectureManager.normalizeCodeLanguages(dto.getLanguages(), true);
        String reqId = sanitizeRequestId(dto.getRequestId());
        String inputHash = RagServiceClient.hash(encode(Arrays.asList(
                TYPE_CODE_TEMPLATES, documentId, version, langs, dto.getModelFingerprint()
        )));
        Map<String, Object> existing = findExisting(actor, TYPE_CODE_TEMPLATES, reqId, inputHash);
        if (existing != null) {
            return existing;
        }
        String jobId = insertQueued(actor, TYPE_CODE_TEMPLATES, reqId, inputHash, documentId, version,
                0, 1, "排队等待代码模板生成");
        final KnowledgeDTO.CodeTemplates copy = new KnowledgeDTO.CodeTemplates();
        copy.setRequestId(reqId);
        copy.setLanguages(dto.getLanguages());
        copy.setAllowModelExcerpts(dto.isAllowModelExcerpts());
        copy.setModelFingerprint(dto.getModelFingerprint());
        dispatch(jobId, actor, 1, listener -> lectures.generateCodeTemplatesForActor(actor, documentId, version, copy, listener));
        return readJobView(jobId);
    }

    public Map<String, Object> getJob(String jobId) {
        knowledge.admin();
        if (jobId == null || !jobId.matches("[a-f0-9]{32}")) {
            throw new ObjectiveException(400, "异步任务标识无效");
        }
        return readJobView(jobId);
    }

    private Map<String, Object> findExisting(String actor, String jobType, String requestId, String inputHash) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM knowledge_async_job WHERE requested_by=? AND job_type=? AND request_id=?",
                actor, jobType, requestId);
        if (rows.isEmpty()) {
            return null;
        }
        Map<String, Object> row = rows.get(0);
        if (!inputHash.equals(row.get("input_hash"))) {
            throw new ObjectiveException(409, "请求标识已用于其他异步任务内容");
        }
        return toView(row);
    }

    private String insertQueued(String actor, String jobType, String requestId, String inputHash,
                                String documentId, Integer version, int done, int total, String stageMessage) {
        String id = newId();
        Timestamp now = time();
        jdbc.update("INSERT INTO knowledge_async_job(id,job_type,requested_by,request_id,input_hash,document_id,version,"
                        + "state,progress_done,progress_total,stage_message,created_at,updated_at) "
                        + "VALUES(?,?,?,?,?,?,?,'QUEUED',?,?,?,?,?)",
                id, jobType, actor, requestId, inputHash, documentId, version, done, total, stageMessage, now, now);
        return id;
    }

    private interface JobTask {
        Map<String, Object> run(KnowledgeVideoProofreader.ProgressListener listener);
    }

    private void dispatch(String jobId, String actor, int totalSteps, JobTask task) {
        executor.submit(() -> {
            try {
                updateProgress(jobId, "RUNNING", 0, totalSteps, "任务处理中");
                knowledge.requireActiveAdmin(actor);
                access.requireChat(actor);
                Map<String, Object> result = task.run((done, total, stage) ->
                        updateProgress(jobId, "RUNNING", done, total, stage));
                Timestamp now = time();
                jdbc.update("UPDATE knowledge_async_job SET state='SUCCEEDED',progress_done=progress_total,"
                                + "stage_message='处理完成',result_json=?,error_status=NULL,error_message=NULL,updated_at=? WHERE id=?",
                        encode(result), now, jobId);
            } catch (ObjectiveException error) {
                markFailed(jobId, error.getStatus(), error.getMessage());
            } catch (Exception error) {
                LOG.warn("Knowledge async job {} failed unexpectedly ({})", jobId, error.getClass().getSimpleName());
                markFailed(jobId, 503, "异步任务执行失败，请稍后重试");
            }
        });
    }

    private void updateProgress(String jobId, String state, int done, int total, String stage) {
        try {
            jdbc.update("UPDATE knowledge_async_job SET state=?,progress_done=?,progress_total=?,stage_message=?,updated_at=? WHERE id=?",
                    state, Math.max(0, done), Math.max(0, total), truncate(stage, 250), time(), jobId);
        } catch (Exception error) {
            LOG.debug("Failed to update async job progress {} ({})", jobId, error.getClass().getSimpleName());
        }
    }

    private void markFailed(String jobId, int status, String message) {
        try {
            jdbc.update("UPDATE knowledge_async_job SET state='FAILED',stage_message='处理失败',error_status=?,error_message=?,updated_at=? WHERE id=?",
                    status, truncate(message == null ? "异步任务执行失败" : message, 480), time(), jobId);
        } catch (Exception error) {
            LOG.warn("Failed to mark async job {} failed ({})", jobId, error.getClass().getSimpleName());
        }
    }

    private Map<String, Object> readJobView(String jobId) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM knowledge_async_job WHERE id=?", jobId);
        if (rows.isEmpty()) {
            throw new ObjectiveException(404, "异步任务不存在");
        }
        return toView(rows.get(0));
    }

    private Map<String, Object> toView(Map<String, Object> row) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("jobId", row.get("id"));
        view.put("jobType", row.get("job_type"));
        view.put("documentId", row.get("document_id"));
        view.put("version", row.get("version"));
        view.put("state", row.get("state"));
        view.put("progressDone", row.get("progress_done"));
        view.put("progressTotal", row.get("progress_total"));
        view.put("stageMessage", row.get("stage_message"));
        view.put("errorStatus", row.get("error_status"));
        view.put("errorMessage", row.get("error_message"));
        view.put("updatedAt", row.get("updated_at"));
        if ("SUCCEEDED".equals(row.get("state"))) {
            view.put("result", decodeMap((String) row.get("result_json")));
        }
        return view;
    }
}
