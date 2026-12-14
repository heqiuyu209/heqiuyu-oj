package top.hcode.hoj.manager.oj.ai;

import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.IdUtil;
import cn.hutool.json.JSONObject;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.ResultStatus;
import top.hcode.hoj.judge.ChooseUtils;
import top.hcode.hoj.judge.Dispatcher;
import top.hcode.hoj.pojo.dto.AiAuthorDTO;
import top.hcode.hoj.pojo.dto.AuthorBatchReq;
import top.hcode.hoj.pojo.dto.AuthorBatchRes;
import top.hcode.hoj.pojo.entity.judge.JudgeServer;
import top.hcode.hoj.utils.Constants;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Controlled sandbox runner for admin problem authoring (V2: stress test & testcase generation).
 */
@Component
@Slf4j(topic = "hoj")
public class AiAuthorSandboxRunner {
    private static final int MAX_CODE_BYTES = 32 * 1024;
    private static final int MAX_STRESS_ROUNDS = 30;
    private static final int MAX_GENERATE_CASES = 20;
    private static final int MAX_RUNS_PER_MINUTE = 4;
    private static final long TMP_DIR_TTL_MS = 6L * 3600 * 1000;
    private static final Set<String> ALLOWED_LANGUAGES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "C++ 17 With O2", "C++ 20 With O2", "C++ With O2", "C++", "Python3"
    )));

    private static final DefaultRedisScript<Long> ADMIT = new DefaultRedisScript<>(
            "if redis.call('LLEN', KEYS[1]) > 0 or redis.call('LLEN', KEYS[2]) > 0 then return -2 end\n"
                    + "redis.call('ZREMRANGEBYSCORE', KEYS[3], '-inf', tonumber(ARGV[1]))\n"
                    + "if redis.call('ZCARD', KEYS[3]) >= tonumber(ARGV[2]) then return -1 end\n"
                    + "local count = tonumber(redis.call('GET', KEYS[4]) or '0')\n"
                    + "if count >= tonumber(ARGV[3]) then return -3 end\n"
                    + "count = redis.call('INCR', KEYS[4]); if count == 1 then redis.call('EXPIRE', KEYS[4], 60) end\n"
                    + "redis.call('ZADD', KEYS[3], tonumber(ARGV[1]) + 60000, ARGV[4])\n"
                    + "redis.call('EXPIRE', KEYS[3], 70)\n"
                    + "return 1",
            Long.class
    );

    @Autowired private RedisTemplate<String, Object> redisTemplate;
    @Autowired private ChooseUtils chooseUtils;
    @Autowired private Dispatcher dispatcher;
    @Autowired private RestTemplate restTemplate;

    @Value("${hoj.judge.token:}")
    private String judgeToken;

    @Value("${hoj.ai.author.concurrent:1}")
    private int maxConcurrent;

    public Map<String, Object> stress(String uid, AiAuthorDTO.StressReq req) {
        if (req == null) throw new ObjectiveException(400, "缺少对拍参数");
        String lang = validateLanguage(req.getLanguage());
        validateCode(req.getGenCode(), "生成器 (gen)");
        validateCode(req.getStdCode(), "标程 (std)");
        validateCode(req.getBruteCode(), "暴力 (brute)");

        int rounds = clamp(req.getRounds() == null ? 15 : req.getRounds(), 1, MAX_STRESS_ROUNDS);
        int startSeed = req.getStartSeed() == null ? 1001 : req.getStartSeed();
        long timeLimitMs = clamp(req.getTimeLimitMs() == null ? 1000 : req.getTimeLimitMs(), 200, 5000);
        long memoryLimitMb = clamp(req.getMemoryLimitMb() == null ? 256 : req.getMemoryLimitMb(), 64, 512);

        List<AuthorBatchReq.CaseInput> cases = new ArrayList<>();
        for (int i = 0; i < rounds; i++) {
            AuthorBatchReq.CaseInput c = new AuthorBatchReq.CaseInput();
            c.setName(String.valueOf(i + 1));
            int maxN = i < 3 ? 5 : (i < 8 ? 12 : 20);
            int mode = i % 3 == 1 ? 1 : 0;
            c.setGenStdin((startSeed + i) + " " + maxN + " " + mode);
            c.setIsSample(false);
            cases.add(c);
        }

        AuthorBatchReq batch = new AuthorBatchReq();
        batch.setToken(judgeToken);
        batch.setMode("STRESS");
        batch.setLanguage(lang);
        batch.setGenCode(req.getGenCode());
        batch.setStdCode(req.getStdCode());
        batch.setBruteCode(req.getBruteCode());
        batch.setCases(cases);
        batch.setTimeLimitMs(timeLimitMs);
        batch.setMemoryLimitMb(memoryLimitMb);
        batch.setStackLimitMb(128);

        AuthorBatchRes res = invokeJudgeServer(uid, batch);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", res.isOk());
        out.put("message", res.getMessage());
        out.put("compileErrors", res.getCompileErrors());
        out.put("passed", res.getPassed());
        out.put("total", res.getTotal());
        out.put("maxStdTimeMs", res.getMaxStdTimeMs());
        out.put("maxStdMemoryKb", res.getMaxStdMemoryKb());
        out.put("mismatch", res.getMismatch());
        return out;
    }

    public Map<String, Object> generateCases(String uid, AiAuthorDTO.GenerateCasesReq req) {
        if (req == null) throw new ObjectiveException(400, "缺少测试点生成参数");
        String lang = validateLanguage(req.getLanguage());
        validateCode(req.getGenCode(), "生成器 (gen)");
        validateCode(req.getStdCode(), "标程 (std)");

        List<AiAuthorDTO.CaseSpec> specs = req.getCaseSpecs();
        if (specs == null || specs.isEmpty()) {
            throw new ObjectiveException(400, "请至少配置 1 组数据梯度方案");
        }
        if (specs.size() > MAX_GENERATE_CASES) {
            throw new ObjectiveException(400, "单次最多生成 " + MAX_GENERATE_CASES + " 组测试点");
        }

        long timeLimitMs = clamp(req.getTimeLimitMs() == null ? 1000 : req.getTimeLimitMs(), 200, 5000);
        long memoryLimitMb = clamp(req.getMemoryLimitMb() == null ? 256 : req.getMemoryLimitMb(), 64, 512);

        List<AuthorBatchReq.CaseInput> cases = new ArrayList<>();
        for (int i = 0; i < specs.size(); i++) {
            AiAuthorDTO.CaseSpec spec = specs.get(i);
            AuthorBatchReq.CaseInput c = new AuthorBatchReq.CaseInput();
            c.setName(String.valueOf(i + 1));
            c.setGenStdin(spec.getArgs() == null || spec.getArgs().trim().isEmpty()
                    ? ((200 + i) + " 100 0")
                    : spec.getArgs().trim());
            c.setIsSample(Boolean.TRUE.equals(spec.getIsSample()));
            cases.add(c);
        }

        AuthorBatchReq batch = new AuthorBatchReq();
        batch.setToken(judgeToken);
        batch.setMode("GENERATE");
        batch.setLanguage(lang);
        batch.setGenCode(req.getGenCode());
        batch.setStdCode(req.getStdCode());
        batch.setCases(cases);
        batch.setTimeLimitMs(timeLimitMs);
        batch.setMemoryLimitMb(memoryLimitMb);
        batch.setStackLimitMb(128);

        AuthorBatchRes res = invokeJudgeServer(uid, batch);
        if (!res.isOk() || res.getGeneratedCases() == null || res.getGeneratedCases().isEmpty()) {
            String detail = res.getCompileErrors() != null && !res.getCompileErrors().isEmpty()
                    ? res.getMessage() + "\n" + res.getCompileErrors()
                    : (res.getMessage() == null ? "测试点生成失败" : res.getMessage());
            throw new ObjectiveException(400, detail);
        }

        String dirName = "ai_author_" + IdUtil.simpleUUID();
        String tmpDir = Constants.File.TESTCASE_TMP_FOLDER.getPath() + File.separator + dirName;
        List<Map<String, Object>> fileList = new ArrayList<>();
        List<Map<String, String>> samples = new ArrayList<>();
        try {
            FileUtil.mkdir(tmpDir);
            int idx = 1;
            for (AuthorBatchRes.GeneratedCase gc : res.getGeneratedCases()) {
                String inName = idx + ".in";
                String outName = idx + ".out";
                String inContent = gc.getInput() == null ? "" : gc.getInput();
                String outContent = gc.getOutput() == null ? "" : gc.getOutput();
                FileUtil.writeString(inContent, tmpDir + File.separator + inName, StandardCharsets.UTF_8);
                FileUtil.writeString(outContent, tmpDir + File.separator + outName, StandardCharsets.UTF_8);

                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("input", inName);
                entry.put("output", outName);
                fileList.add(entry);

                if (gc.isSample() && samples.size() < 3 && inContent.length() <= 2000 && outContent.length() <= 2000) {
                    Map<String, String> sample = new LinkedHashMap<>();
                    sample.put("input", inContent);
                    sample.put("output", outContent);
                    samples.add(sample);
                }
                idx++;
            }
        } catch (Exception e) {
            FileUtil.del(tmpDir);
            throw new ObjectiveException(500, "写入临时测试点文件失败，请稍后重试");
        }

        long maxTimeMs = res.getMaxStdTimeMs();
        long recommendedTimeLimitMs = clamp(((long) Math.ceil((maxTimeMs * 2.5) / 500.0)) * 500L, 1000L, 5000L);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("fileList", fileList);
        out.put("fileListDir", tmpDir);
        out.put("samples", samples);
        out.put("maxTimeMs", maxTimeMs);
        out.put("maxMemoryKb", res.getMaxStdMemoryKb());
        out.put("recommendedTimeLimitMs", recommendedTimeLimitMs);
        return out;
    }

    private AuthorBatchRes invokeJudgeServer(String uid, AuthorBatchReq req) {
        String slotToken = uid + ":" + UUID.randomUUID().toString();
        admitSlot(uid, slotToken);
        JudgeServer judgeServer = null;
        try {
            judgeServer = chooseUtils.chooseServer(false);
            if (judgeServer == null) {
                throw new ObjectiveException(503, "当前没有可用的本地判题机，请稍后重试");
            }
            String url = "http://" + judgeServer.getUrl() + "/author-batch";
            JSONObject body = restTemplate.postForObject(url, req, JSONObject.class);
            if (body == null) {
                throw new ObjectiveException(502, "判题沙箱返回了空响应");
            }
            if (!Objects.equals(body.getInt("status"), ResultStatus.SUCCESS.getStatus())) {
                throw new ObjectiveException(502, body.getStr("msg", "判题沙箱执行失败"));
            }
            AuthorBatchRes data = body.getBean("data", AuthorBatchRes.class);
            if (data == null) {
                throw new ObjectiveException(502, "判题沙箱未返回有效结果");
            }
            return data;
        } catch (ObjectiveException e) {
            throw e;
        } catch (Exception e) {
            log.warn("[AiAuthorSandboxRunner] failed calling JudgeServer: {}", e.getMessage());
            throw new ObjectiveException(502, "调用判题沙箱失败，请确认本地判题服务正常运行");
        } finally {
            if (judgeServer != null) {
                dispatcher.releaseJudgeServer(judgeServer.getId());
            }
            releaseSlot(slotToken);
        }
    }

    private void admitSlot(String uid, String slotToken) {
        int limit = Math.max(1, maxConcurrent);
        Long decision = redisTemplate.execute(
                ADMIT,
                Arrays.asList(
                        Constants.Queue.CONTEST_JUDGE_WAITING.getName(),
                        Constants.Queue.GENERAL_JUDGE_WAITING.getName(),
                        "ai:author-batch-slots",
                        "ai:author-batch-minute:" + uid
                ),
                String.valueOf(System.currentTimeMillis()),
                String.valueOf(limit),
                String.valueOf(MAX_RUNS_PER_MINUTE),
                slotToken
        );
        if (decision == null || decision == -2L) {
            throw new ObjectiveException(429, "当前正式判题队列繁忙，AI 验题已自动让路，请稍后再试");
        }
        if (decision == -1L) {
            throw new ObjectiveException(429, "当前已有验题任务正在执行，请稍后再试");
        }
        if (decision == -3L) {
            throw new ObjectiveException(429, "每分钟最多执行 " + MAX_RUNS_PER_MINUTE + " 次沙箱验题，请稍后再试");
        }
    }

    private void releaseSlot(String slotToken) {
        try {
            redisTemplate.opsForZSet().remove("ai:author-batch-slots", slotToken);
        } catch (Exception ignored) {}
    }

    @Scheduled(fixedDelay = 3600_000L)
    public void cleanupExpiredAuthorDirs() {
        File base = new File(Constants.File.TESTCASE_TMP_FOLDER.getPath());
        if (!base.exists() || !base.isDirectory()) return;
        File[] children = base.listFiles();
        if (children == null) return;
        long cutoff = System.currentTimeMillis() - TMP_DIR_TTL_MS;
        for (File child : children) {
            if (child.isDirectory() && child.getName().startsWith("ai_author_") && child.lastModified() < cutoff) {
                FileUtil.del(child);
            }
        }
    }

    private static String validateLanguage(String lang) {
        String normalized = lang == null || lang.trim().isEmpty() ? "C++ 17 With O2" : lang.trim();
        if (!ALLOWED_LANGUAGES.contains(normalized)) {
            throw new ObjectiveException(400, "验题沙箱当前仅支持：" + String.join(" / ", ALLOWED_LANGUAGES));
        }
        return normalized;
    }

    private static void validateCode(String code, String label) {
        if (code == null || code.trim().isEmpty()) {
            throw new ObjectiveException(400, "缺少 " + label + " 代码");
        }
        if (code.getBytes(StandardCharsets.UTF_8).length > MAX_CODE_BYTES) {
            throw new ObjectiveException(400, label + " 代码超过 32 KB 上限");
        }
    }

    private static int clamp(int v, int min, int max) { return Math.max(min, Math.min(max, v)); }
    private static long clamp(long v, long min, long max) { return Math.max(min, Math.min(max, v)); }
}
