package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Autowired;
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
    private static final DefaultRedisScript<Long> RATE_SCRIPT = new DefaultRedisScript<>(
            "local n=redis.call('incr',KEYS[1]);if n==1 then redis.call('expire',KEYS[1],60) end "
                    + "if n>tonumber(ARGV[1]) then return -1 end return n", Long.class);

    @Autowired private JudgeManager judge;
    @Autowired private AiAccessGuard access;
    @Autowired(required = false) private StringRedisTemplate redis;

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
        props.putObject("label").put("type", "string").put("description", "样例名称，如 样例 1 或 边界测试");
        props.putObject("input").put("type", "string").put("description", "喂给标准输入的测试数据（不超过 2048 字符）");
        props.putObject("expectedOutput").put("type", "string").put("description", "可选的预期输出，用于对比是否一致");
        return wrapper;
    }

    public Map<String, Object> run(String uid, Long pid, String language, String code, String input,
                                   String expectedOutput, String label, long deadline) {
        access.requireChat(uid);
        AiTutoringTurns.checkDeadline(deadline);
        if (pid == null) throw new ObjectiveException(400, "当前题目不支持沙箱试跑");
        if (code == null || code.trim().isEmpty() || code.getBytes(StandardCharsets.UTF_8).length > MAX_CODE_BYTES) {
            throw new ObjectiveException(400, "当前代码为空或超过 12KB，无法在沙箱中试跑");
        }
        if (language == null || language.trim().isEmpty() || language.length() > 120) {
            throw new ObjectiveException(400, "编程语言无效");
        }
        String safeInput = input == null ? "" : input;
        if (safeInput.length() > MAX_IO_CHARS) {
            throw new ObjectiveException(400, "试跑输入不能超过 2048 字符");
        }
        if (expectedOutput != null && expectedOutput.length() > MAX_IO_CHARS) {
            throw new ObjectiveException(400, "预期输出不能超过 2048 字符");
        }
        String safeLabel = (label == null || label.trim().isEmpty()) ? "样例试跑" : limit(label.trim(), 60);
        enforceRateLimit(uid);

        String testKey;
        try {
            testKey = judge.submitAiTestJudge(pid, language, code, safeInput, expectedOutput);
        } catch (StatusFailException e) {
            throw new ObjectiveException(400, e.getMessage());
        } catch (top.hcode.hoj.common.exception.StatusSystemErrorException e) {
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
                access.requireChat(uid);
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("label", safeLabel);
                result.put("status", vo.getStatus());
                result.put("verdict", verdictName(vo.getStatus()));
                result.put("timeMs", vo.getTime());
                result.put("memoryKb", vo.getMemory());
                result.put("input", limit(safeInput, 512));
                if (expectedOutput != null) result.put("expectedOutput", limit(expectedOutput, 512));
                result.put("actualOutput", limit(vo.getUserOutput(), 1024));
                result.put("stderr", limit(vo.getStderr(), 1024));
                result.put("matched", isMatched(vo, expectedOutput));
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

    private void enforceRateLimit(String uid) {
        if (redis == null) return;
        try {
            Long count = redis.execute(RATE_SCRIPT, Collections.singletonList("ai:sample-run-minute:" + uid),
                    Integer.toString(MAX_RUNS_PER_MINUTE));
            if (count == null || count < 0) {
                throw new ObjectiveException(429, "沙箱试跑较频繁，每分钟最多试跑 6 次");
            }
        } catch (ObjectiveException e) {
            throw e;
        } catch (Exception e) {
            throw new ObjectiveException(503, "试跑频率控制暂不可用，请稍后重试");
        }
    }

    private static boolean isMatched(TestJudgeVO vo, String expectedOutput) {
        if (Constants.Judge.STATUS_ACCEPTED.getStatus().equals(vo.getStatus())) return true;
        if (expectedOutput == null || vo.getUserOutput() == null) return false;
        if (!Constants.Judge.STATUS_PRESENTATION_ERROR.getStatus().equals(vo.getStatus())
                && !Integer.valueOf(0).equals(vo.getStatus())) return false;
        return normalizeLines(expectedOutput).equals(normalizeLines(vo.getUserOutput()));
    }

    private static String normalizeLines(String text) {
        return text.replace("\r\n", "\n").trim();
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
