package top.hcode.hoj.judge.learning;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.dao.problem.ProblemEntityService;
import top.hcode.hoj.pojo.entity.problem.Problem;
import top.hcode.hoj.utils.Constants;
import top.hcode.hoj.utils.RedisUtils;

import java.net.SocketTimeoutException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static top.hcode.hoj.utils.Constants.Judge.STATUS_PRESENTATION_ERROR;
import static top.hcode.hoj.utils.Constants.Judge.STATUS_RUNTIME_ERROR;
import static top.hcode.hoj.utils.Constants.Judge.STATUS_WRONG_ANSWER;

@Service
public class DiagnosticReplay {
    private static final Logger LOG = LoggerFactory.getLogger(DiagnosticReplay.class);
    private static final int UNVERIFIED = 2;
    private static final int STALE = 3;
    private static final int FAILED = 4;
    private static final int TIMEOUT = 5;
    private static final int MAX_ATTEMPTS = 2;
    private static final int DETAIL_BYTES = 256 * 1024;
    private static final String LOCK_PREFIX = "hoj:learning:replay:";

    private final JdbcTemplate jdbc;
    private final LearningClaims claims;
    private final ProblemEntityService problems;
    private final RedisUtils redis;
    private final ObjectMapper mapper;
    private final TransactionTemplate transaction;
    private final RestTemplate http;
    private final String endpoint;
    private final String token;

    public DiagnosticReplay(JdbcTemplate jdbc, LearningClaims claims, ProblemEntityService problems,
                            RedisUtils redis, ObjectMapper mapper, PlatformTransactionManager transactions,
                            @Value("${hoj.learning.replay.url:http://hoj-judge-replay:8088}") String baseUrl,
                            @Value("${hoj.judge.token:no_judge_token}") String token) {
        this.jdbc = jdbc;
        this.claims = claims;
        this.problems = problems;
        this.redis = redis;
        this.mapper = mapper;
        this.transaction = new TransactionTemplate(transactions);
        this.endpoint = baseUrl + "/internal/learning/replay";
        this.token = token;
        SimpleClientHttpRequestFactory requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(750);
        requests.setReadTimeout(15000);
        this.http = new RestTemplate(requests);
    }

    public Map<String, Object> replay(String uid, long submitId, long targetPid) {
        LearningClaims.Submission submission = claims.submission(uid, submitId, false);
        if (submission.pid != targetPid || !eligible(submission.status)) {
            throw new ObjectiveException(400, "请选择与这条 WA、PE 或 RE 练习提交对应的题目");
        }
        Problem problem = availableProblem(targetPid);
        Map<String, Object> cached = cached(uid, submitId);
        if (isFinal(cached)) {
            return response(cached, true);
        }

        return jdbc.execute((ConnectionCallback<Map<String, Object>>) connection -> {
            try (Locks locks = new Locks(connection)) {
                if (!locks.acquire("submit:" + submitId)) {
                    throw new ObjectiveException(409, "这条提交的诊断重跑正在进行");
                }
                Map<String, Object> current = cached(uid, submitId);
                if (isFinal(current)) {
                    return response(current, true);
                }
                if (mainQueueBusy() || (!locks.acquire("slot:0") && !locks.acquire("slot:1")) || mainQueueBusy()) {
                    throw new ObjectiveException(429, "主判题繁忙或诊断名额已满，请稍后重试");
                }
                Map<String, Object> source = jdbc.queryForMap(
                        "SELECT code,language FROM judge WHERE uid=? AND pid=? AND submit_id=?",
                        uid, targetPid, submitId);
                int attempts = current == null ? 1 : details(current).path("attempts").asInt(1) + 1;
                JsonNode worker = requestWorker(submitId, problem, source, attempts);
                return transaction.execute(status -> persist(uid, targetPid, submitId, submission.status, problem, worker));
            }
        });
    }

    private boolean mainQueueBusy() {
        return redis.lGetListSize(Constants.Queue.CONTEST_JUDGE_WAITING.getName()) > 0
                || redis.lGetListSize(Constants.Queue.GENERAL_JUDGE_WAITING.getName()) > 0
                || redis.lGetListSize(Constants.Queue.TEST_JUDGE_WAITING.getName()) > 0
                || Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM judge_server "
                        + "WHERE status=0 AND is_remote=0 AND task_number>0)", Boolean.class));
    }

    private JsonNode requestWorker(long submitId, Problem problem, Map<String, Object> source, int attempts) {
        Map<String, Object> body = new LinkedHashMap<>(source);
        body.put("submitId", submitId);
        body.put("problem", problem);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-HOJ-Judge-Token", token);
        try {
            JsonNode result = http.postForObject(endpoint, new HttpEntity<>(body, headers), JsonNode.class);
            if (result != null && (result.path("evidenceState").asInt() == UNVERIFIED
                    || result.path("evidenceState").asInt() == STALE)) {
                return result;
            }
        } catch (HttpStatusCodeException failure) {
            if (failure.getRawStatusCode() == 429) {
                throw new ObjectiveException(429, "诊断名额已满，请稍后重试");
            }
            if (failure.getRawStatusCode() == 504) {
                return failure(TIMEOUT, attempts);
            }
            LOG.warn("Diagnostic worker returned status {} for submission {}", failure.getRawStatusCode(), submitId);
        } catch (ResourceAccessException failure) {
            if (failure.getMostSpecificCause() instanceof SocketTimeoutException) {
                return failure(TIMEOUT, attempts);
            }
            LOG.warn("Diagnostic worker unavailable for submission {}", submitId);
        }
        return failure(FAILED, attempts);
    }

    private JsonNode failure(int state, int attempts) {
        return mapper.createObjectNode().put("evidenceState", state)
                .set("detail", mapper.createObjectNode().put("attempts", attempts));
    }

    private Map<String, Object> persist(String uid, long pid, long submitId, Integer originalStatus,
                                        Problem before, JsonNode result) {
        LearningClaims.Submission current = claims.submission(uid, submitId, true);
        Problem after = availableProblem(pid);
        if (!Objects.equals(current.status, originalStatus)) {
            throw new ObjectiveException(409, "提交结果已变化，请重新打开诊断");
        }
        int state = result.path("evidenceState").asInt();
        JsonNode detail = result.path("detail");
        if (state == UNVERIFIED && !Objects.equals(before.getCaseVersion(), after.getCaseVersion())) {
            state = STALE;
            detail = mapper.createObjectNode().put("reason", "case_version_changed_during_replay");
        }
        String json = encode(detail);
        jdbc.update("INSERT INTO diag_replay (submit_id,uid,pid,case_version,evidence_state,compile_ms,run_ms,"
                        + "total_ms,detail_json,created_at) VALUES (?,?,?,?,?,?,?,?,?,NOW()) ON DUPLICATE KEY UPDATE "
                        + "case_version=VALUES(case_version),evidence_state=VALUES(evidence_state),"
                        + "compile_ms=VALUES(compile_ms),run_ms=VALUES(run_ms),total_ms=VALUES(total_ms),"
                        + "detail_json=VALUES(detail_json),created_at=VALUES(created_at)",
                submitId, uid, pid, number(result, "caseVersion"), state,
                number(result, "compileMs"), number(result, "runMs"), number(result, "totalMs"), json);
        if ((state == UNVERIFIED || state == STALE) && STATUS_WRONG_ANSWER.getStatus().equals(originalStatus)) {
            LearningClaimExtractor.Claim evidence = new LearningClaimExtractor.Claim(
                    LearningClaimExtractor.WA_EVIDENCE, null, null, null, null, null, null, null);
            claims.save(uid, pid, submitId, evidence, state);
        }
        return response(cached(uid, submitId), false);
    }

    private Problem availableProblem(long pid) {
        Problem problem = problems.getById(pid);
        if (problem == null || !Boolean.TRUE.equals(problem.getOpenCaseResult())
                || !"default".equals(problem.getJudgeMode()) || !Integer.valueOf(1).equals(problem.getAuth())
                || problem.getGid() != null || Boolean.TRUE.equals(problem.getIsGroup()) || Boolean.TRUE.equals(problem.getIsRemote())) {
            throw new ObjectiveException(404, "这道题未开放普通判题诊断");
        }
        return problem;
    }

    private Map<String, Object> cached(String uid, long submitId) {
        List<Map<String, Object>> found = jdbc.queryForList("SELECT * FROM diag_replay WHERE uid=? AND submit_id=?", uid, submitId);
        return found.isEmpty() ? null : found.get(0);
    }

    private boolean isFinal(Map<String, Object> record) {
        return record != null && (((Number) record.get("evidence_state")).intValue() != FAILED
                || details(record).path("attempts").asInt(1) >= MAX_ATTEMPTS);
    }

    private Map<String, Object> response(Map<String, Object> record, boolean cacheHit) {
        Map<String, Object> response = new LinkedHashMap<>(record);
        response.remove("detail_json");
        response.put("detail", details(record));
        response.put("cached", cacheHit);
        return response;
    }

    private JsonNode details(Map<String, Object> record) {
        String json = (String) record.get("detail_json");
        try {
            return json == null ? mapper.createObjectNode() : mapper.readTree(json);
        } catch (JsonProcessingException invalid) {
            throw new IllegalStateException("Invalid stored replay detail", invalid);
        }
    }

    private String encode(JsonNode detail) {
        try {
            byte[] json = mapper.writeValueAsBytes(detail);
            if (json.length > DETAIL_BYTES) {
                return mapper.writeValueAsString(Collections.singletonMap("truncated", true));
            }
            return new String(json, java.nio.charset.StandardCharsets.UTF_8);
        } catch (JsonProcessingException invalid) {
            throw new IllegalStateException("Invalid replay detail", invalid);
        }
    }

    private static Long number(JsonNode response, String field) {
        JsonNode value = response.get(field);
        return value == null || value.isNull() ? null : value.longValue();
    }

    private static boolean eligible(Integer status) {
        return STATUS_WRONG_ANSWER.getStatus().equals(status) || STATUS_PRESENTATION_ERROR.getStatus().equals(status)
                || STATUS_RUNTIME_ERROR.getStatus().equals(status);
    }

    private static final class Locks implements AutoCloseable {
        private final Connection connection;
        private final List<String> held = new ArrayList<>(2);

        Locks(Connection connection) {
            this.connection = connection;
        }

        boolean acquire(String suffix) throws SQLException {
            String name = LOCK_PREFIX + suffix;
            if (execute("SELECT GET_LOCK(?,0)", name)) {
                held.add(name);
                return true;
            }
            return false;
        }

        private boolean execute(String sql, String name) throws SQLException {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, name);
                try (ResultSet rows = statement.executeQuery()) {
                    return rows.next() && rows.getInt(1) == 1;
                }
            }
        }

        @Override
        public void close() {
            for (int i = held.size() - 1; i >= 0; i--) {
                try {
                    execute("SELECT RELEASE_LOCK(?)", held.get(i));
                } catch (SQLException failed) {
                    LOG.warn("Unable to release diagnostic lock {}", held.get(i));
                }
            }
        }
    }
}
