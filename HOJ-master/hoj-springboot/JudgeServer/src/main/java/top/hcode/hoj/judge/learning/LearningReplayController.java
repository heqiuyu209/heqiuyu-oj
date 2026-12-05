package top.hcode.hoj.judge.learning;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import top.hcode.hoj.common.exception.CompileError;
import top.hcode.hoj.judge.Compiler;
import top.hcode.hoj.judge.JudgeRun;
import top.hcode.hoj.judge.LanguageConfigLoader;
import top.hcode.hoj.judge.SandboxRun;
import top.hcode.hoj.judge.entity.LanguageConfig;
import top.hcode.hoj.pojo.entity.problem.Problem;
import top.hcode.hoj.util.Constants;
import top.hcode.hoj.util.JudgeUtils;

import javax.annotation.PreDestroy;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@RestController
@ConditionalOnProperty(name = "hoj.learning.replay.only", havingValue = "true")
@RequestMapping("/internal/learning/replay")
public class LearningReplayController {
    private static final int DEADLINE_MS = 15000;
    private static final int FINISH_MARGIN_MS = 250;
    private static final int UNVERIFIED = 2;
    private static final int STALE = 3;
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(
            2, 2, 0, TimeUnit.SECONDS, new SynchronousQueue<>());
    private final JudgeRun judgeRun;
    private final LanguageConfigLoader languages;
    private final ObjectMapper mapper;
    private final byte[] token;

    public LearningReplayController(JudgeRun judgeRun, LanguageConfigLoader languages, ObjectMapper mapper,
                                    @Value("${hoj.judge.token:no_judge_token}") String token) {
        this.judgeRun = judgeRun;
        this.languages = languages;
        this.mapper = mapper;
        this.token = token.getBytes(StandardCharsets.UTF_8);
    }

    @GetMapping("/health")
    public String health() {
        return "OK";
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> run(@RequestHeader("X-HOJ-Judge-Token") String supplied,
                                                   @RequestBody Request request) {
        if (token.length == 0 || !MessageDigest.isEqual(token, supplied.getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        if (request.submitId == null || request.submitId <= 0 || request.problem == null
                || request.problem.getId() == null || request.problem.getId() <= 0
                || request.code == null || request.code.length() > 65535
                || request.language == null || !"default".equals(request.problem.getJudgeMode())) {
            return ResponseEntity.badRequest().build();
        }

        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(DEADLINE_MS);
        try {
            Future<Map<String, Object>> future = executor.submit(() -> replay(request, deadline));
            return ResponseEntity.ok(future.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS));
        } catch (RejectedExecutionException busy) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build();
        } catch (TimeoutException expired) {
            // The worker retains its slot until cleanup of the bounded sandbox operation.
            return ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT).build();
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        } catch (ExecutionException failed) {
            HttpStatus status = failed.getCause() instanceof TimeoutException
                    ? HttpStatus.GATEWAY_TIMEOUT : HttpStatus.BAD_GATEWAY;
            return ResponseEntity.status(status).build();
        }
    }

    private Map<String, Object> replay(Request request, long deadline) throws Exception {
        Problem problem = request.problem;
        Path directory = Paths.get(Constants.JudgeDir.TEST_CASE_DIR.getContent(), "problem_" + problem.getId()).toRealPath();
        Path infoPath = caseFile(directory, "info");
        byte[] rawInfo = Files.readAllBytes(infoPath);
        JSONObject info = JSONUtil.parseObj(new String(rawInfo, StandardCharsets.UTF_8));
        String version = info.getStr("version");
        Long caseVersion = numericVersion(version);
        if (caseVersion == null || !Objects.equals(problem.getCaseVersion(), version)) {
            return result(caseVersion, STALE, 0, 0, Collections.singletonMap("reason", "case_version_mismatch"));
        }
        JSONArray cases = info.getJSONArray("testCases");
        if (cases == null || cases.size() == 0) {
            throw new IOException("No diagnostic testcases");
        }
        LanguageConfig config = languages.getLanguageConfigByName(request.language);
        if (config == null) {
            throw new IllegalArgumentException("Unsupported diagnostic language");
        }

        long compileTime = 0;
        long runTime = 0;
        String fileId = null;
        try {
            if (config.getCompileCommand() != null) {
                long started = System.nanoTime();
                fileId = compile(request, config, deadline);
                compileTime = System.nanoTime() - started;
            }
            ReplayDiff diff = new ReplayDiff(mapper);
            for (int i = 0; i < cases.size(); i++) {
                JSONObject test = cases.getJSONObject(i);
                caseFile(directory, test.getStr("inputName"));
                Path expected = caseFile(directory, test.getStr("outputName"));
                long started = System.nanoTime();
                JSONObject result = runCase(request, fileId, directory, test, deadline);
                runTime += System.nanoTime() - started;
                diff.add(i + 1, test.getLong("caseId"), result, expected, test.getStr("outputMd5"));
            }
            remaining(deadline);
            if (!Arrays.equals(rawInfo, Files.readAllBytes(infoPath))) {
                throw new ReplayDiff.Stale("case_version_changed_during_replay");
            }
            return result(caseVersion, UNVERIFIED, compileTime, runTime, diff.detail());
        } catch (ReplayDiff.Stale stale) {
            return result(caseVersion, STALE, compileTime, runTime, Collections.singletonMap("reason", stale.getMessage()));
        } finally {
            if (fileId != null) {
                SandboxRun.delFile(fileId);
            }
        }
    }

    private String compile(Request request, LanguageConfig original, long deadline) throws Exception {
        long budget = remaining(deadline);
        LanguageConfig config = new LanguageConfig();
        BeanUtils.copyProperties(original, config);
        config.setMaxRealTime(Math.min(original.getMaxRealTime(), budget));
        config.setMaxCpuTime(Math.min(original.getMaxCpuTime(), budget));
        long started = System.nanoTime();
        try {
            return Compiler.compile(config, request.code, request.language,
                    JudgeUtils.getProblemExtraFileMap(request.problem, "user"));
        } catch (CompileError failed) {
            if (budget < original.getMaxRealTime()
                    && TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) >= budget) {
                throw new TimeoutException();
            }
            throw failed;
        }
    }

    private JSONObject runCase(Request request, String fileId, Path directory, JSONObject test, long deadline)
            throws Exception {
        JSONArray selected = new JSONArray();
        selected.add(test);
        JSONObject single = new JSONObject();
        single.set("testCases", selected);
        Problem problem = request.problem;
        int configured = problem.getTimeLimit();
        int allowed = (int) Math.min(configured, remaining(deadline) / 3 - 200);
        if (allowed <= 0) {
            throw new TimeoutException();
        }
        problem.setTimeLimit(allowed);
        try {
            JSONObject result = judgeRun.judgeAllCase(request.submitId, problem, request.language, directory.toString(),
                    single, fileId, request.code, true, "default").get(0);
            if (allowed < configured && Constants.Judge.STATUS_TIME_LIMIT_EXCEEDED.getStatus()
                    .equals(result.getInt("status"))) {
                throw new TimeoutException();
            }
            return result;
        } finally {
            problem.setTimeLimit(configured);
        }
    }

    private static long remaining(long deadline) throws TimeoutException {
        long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()) - FINISH_MARGIN_MS;
        if (remaining <= 0) {
            throw new TimeoutException();
        }
        return remaining;
    }

    private static Path caseFile(Path root, String name) throws IOException {
        if (name == null) {
            throw new IOException("Missing diagnostic testcase path");
        }
        Path path = root.resolve(name).toRealPath();
        if (!path.startsWith(root) || !Files.isRegularFile(path)) {
            throw new IOException("Invalid diagnostic testcase path");
        }
        return path;
    }

    private static Long numericVersion(String text) {
        try {
            return Long.valueOf(text);
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    private static Map<String, Object> result(Long version, int state, long compile, long run, Map<String, Object> detail) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("caseVersion", version);
        response.put("evidenceState", state);
        response.put("compileMs", TimeUnit.NANOSECONDS.toMillis(compile));
        response.put("runMs", TimeUnit.NANOSECONDS.toMillis(run));
        response.put("totalMs", TimeUnit.NANOSECONDS.toMillis(compile + run));
        response.put("detail", detail);
        return response;
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdown();
    }

    public static final class Request {
        public Long submitId;
        public String code;
        public String language;
        public Problem problem;
    }
}
