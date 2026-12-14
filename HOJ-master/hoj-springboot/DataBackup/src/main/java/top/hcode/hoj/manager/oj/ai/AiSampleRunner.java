package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.manager.oj.JudgeManager;
import top.hcode.hoj.pojo.vo.TestJudgeVO;
import top.hcode.hoj.utils.Constants;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class AiSampleRunner {
    private static final int MAX_CODE_BYTES = 12 * 1024;
    private static final int MAX_IO_CHARS = 2048;
    private static final int MAX_RUNS_PER_MINUTE = 6;
    private static final Pattern SAMPLE_PAIR = Pattern.compile("<input>([\\s\\S]*?)</input>\\s*<output>([\\s\\S]*?)</output>");
    private static final String SLOTS = "ai:sample-slots";
    private static final DefaultRedisScript<Long> ADMIT = new DefaultRedisScript<>(
            "if redis.call('llen',KEYS[3])>0 or redis.call('llen',KEYS[4])>0 then return -2 end "
            + "redis.call('zremrangebyscore',KEYS[2],'-inf',ARGV[1]);"
            + "if redis.call('zcard',KEYS[2])>=tonumber(ARGV[2]) then return -2 end "
            + "local n=redis.call('incr',KEYS[1]);if n==1 then redis.call('expire',KEYS[1],60) end "
            + "if n>tonumber(ARGV[3]) then return -1 end "
            + "redis.call('zadd',KEYS[2],tonumber(ARGV[1])+70000,ARGV[4]);"
            + "redis.call('expire',KEYS[2],75);return 1", Long.class);

    @Autowired private JudgeManager judge;
    @Autowired private AiAccessGuard access;
    @Autowired private StringRedisTemplate redis;
    @Value("${hoj.ai.sample.concurrent:1}") private int sampleLimit = 1;

    public static final class SampleCase {
        public final String label;
        public final String input;
        public final String expectedOutput;

        public SampleCase(String label, String input, String expectedOutput) {
            this.label = label;
            this.input = input;
            this.expectedOutput = expectedOutput;
        }
    }

    protected long pollIntervalMs() {
        return 250L;
    }

    public static List<SampleCase> extractPublicExamples(String examplesXml) {
        if (examplesXml == null || examplesXml.trim().isEmpty()) return Collections.emptyList();
        List<SampleCase> cases = new ArrayList<>();
        Matcher matcher = SAMPLE_PAIR.matcher(examplesXml);
        int idx = 1;
        while (matcher.find() && cases.size() < 3) {
            String input = matcher.group(1).replace("\r\n", "\n");
            String output = matcher.group(2).replace("\r\n", "\n");
            cases.add(new SampleCase("样例 " + (idx++), input, output));
        }
        return cases;
    }

    static ObjectNode toolSchema(ObjectMapper json) {
        ObjectNode wrapper = json.createObjectNode().put("type", "function");
        ObjectNode fn = wrapper.putObject("function").put("name", "run_sample")
                .put("description", "在 HOJ 沙箱中用当前代码实跑一组输入样例，返回真实输出、报错信息与耗时。每次对话最多调用 2 次。");
        ObjectNode schema = fn.putObject("parameters").put("type", "object").put("additionalProperties", false);
        schema.putArray("required").add("input");
        ObjectNode props = schema.putObject("properties");
        props.putObject("input").put("type", "string").put("description", "喂给标准输入的测试数据（不超过 2048 字符）");
        props.putObject("expectedOutput").put("type", "string").put("description", "可选的未核验推测。题面样例由服务器核对。");
        return wrapper;
    }

    public Map<String, Object> run(String uid, Long pid, String language, String code, String input,
                                   String prediction, String examplesXml, long deadline) {
        access.requireChat(uid);
        AiTutoringTurns.checkDeadline(deadline);
        if (pid == null) throw new ObjectiveException(400, "当前题目不支持沙箱试跑");
        if (code == null || code.trim().isEmpty() || code.getBytes(StandardCharsets.UTF_8).length > MAX_CODE_BYTES) {
            throw new ObjectiveException(400, "当前代码为空或超过 12KB，无法在沙箱中试跑");
        }
        if (language == null || language.trim().isEmpty() || language.length() > 120) {
            throw new ObjectiveException(400, "编程语言无效");
        }
        String safeInput = input == null ? "" : input.replace("\r\n", "\n");
        if (safeInput.length() > MAX_IO_CHARS) {
            throw new ObjectiveException(400, "试跑输入不能超过 2048 字符");
        }
        SampleCase sample = extractPublicExamples(examplesXml).stream()
                .filter(item -> item.input.equals(safeInput)).findFirst().orElse(null);
        String expectedOutput = sample == null ? null : sample.expectedOutput;
        if (expectedOutput != null && expectedOutput.length() > MAX_IO_CHARS) {
            throw new ObjectiveException(400, "预期输出不能超过 2048 字符");
        }
        String slot = UUID.randomUUID().toString();
        acquireSlot(uid, slot);

        String testKey;
        try {
            testKey = judge.submitAiTestJudge(pid, language, code, safeInput, expectedOutput);
        } catch (StatusFailException e) {
            releaseSlot(slot);
            throw new ObjectiveException(400, e.getMessage());
        } catch (top.hcode.hoj.common.exception.StatusSystemErrorException e) {
            releaseSlot(slot);
            throw new ObjectiveException(503, e.getMessage());
        } catch (RuntimeException e) {
            throw new ObjectiveException(503, "评测机当前不可用，无法执行沙箱试跑");
        }

        long until = Math.min(System.currentTimeMillis() + 12_000L, Math.max(System.currentTimeMillis() + 1_000L, deadline - 3_000L));
        while (System.currentTimeMillis() <= until) {
            TestJudgeVO vo;
            try {
                vo = judge.getTestJudgeResult(testKey);
            } catch (StatusFailException e) {
                throw new ObjectiveException(502, e.getMessage());
            }
            if (vo != null && vo.getStatus() != null && !Constants.Judge.STATUS_PENDING.getStatus().equals(vo.getStatus())) {
                releaseSlot(slot);
                access.requireChat(uid);
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("label", sample == null ? "自定义输入" : "题面" + sample.label);
                result.put("expectedSource", sample != null ? "statement" : prediction == null ? "none" : "model");
                result.put("status", vo.getStatus());
                boolean executionOnly = sample == null && Constants.Judge.STATUS_ACCEPTED.getStatus().equals(vo.getStatus());
                result.put("verdict", executionOnly ? "运行完成，正确性待核验" : verdictName(vo.getStatus()));
                result.put("timeMs", vo.getTime());
                result.put("memoryKb", vo.getMemory());
                result.put("input", limit(safeInput, 512));
                if (expectedOutput != null) result.put("expectedOutput", limit(expectedOutput, 512));
                result.put("actualOutput", limit(vo.getUserOutput(), 1024));
                result.put("stderr", limit(vo.getStderr(), 1024));
                if (sample != null) {
                    result.put("matched", Constants.Judge.STATUS_ACCEPTED.getStatus().equals(vo.getStatus()));
                } else if (prediction != null) {
                    result.put("modelPrediction", limit(prediction, 512));
                }
                return result;
            }
            try {
                long sleepMs = pollIntervalMs();
                if (sleepMs > 0) Thread.sleep(sleepMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ObjectiveException(504, "沙箱试跑被中断");
            }
        }
        throw new ObjectiveException(504, "沙箱试跑等待超时，可先按静态代码分析排查");
    }

    // On timeout or disconnect the judge may still be running. Let its lease expire.
    private void releaseSlot(String slot) {
        try {
            redis.opsForZSet().remove(SLOTS, slot);
        } catch (RuntimeException ignored) {
            // The lease expires independently of the result.
        }
    }

    private void acquireSlot(String uid, String slot) {
        try {
            Long admitted = redis.execute(ADMIT, Arrays.asList("ai:sample-run-minute:" + uid, SLOTS,
                    Constants.Queue.CONTEST_JUDGE_WAITING.getName(), Constants.Queue.GENERAL_JUDGE_WAITING.getName()),
                    Long.toString(System.currentTimeMillis()), Integer.toString(sampleLimit),
                    Integer.toString(MAX_RUNS_PER_MINUTE), slot);
            if (Long.valueOf(-1).equals(admitted)) {
                throw new ObjectiveException(429, "沙箱试跑较频繁，每分钟最多试跑 6 次");
            }
            if (!Long.valueOf(1).equals(admitted)) {
                throw new ObjectiveException(429, "优先处理正式提交，暂跳过试跑，改用静态分析");
            }
        } catch (ObjectiveException e) {
            throw e;
        } catch (Exception e) {
            throw new ObjectiveException(503, "试跑频率控制暂不可用，请稍后重试");
        }
    }

    private static String verdictName(Integer status) {
        if (status == null) return "Unknown";
        for (Constants.Judge value : Constants.Judge.values()) {
            if (value.getStatus().equals(status)) return value.getName();
        }
        return "Status " + status;
    }

    private static String limit(String text, int max) {
        if (text == null) return "";
        return text.length() <= max ? text : text.substring(0, max) + "\n...(truncated)";
    }
}
