package top.hcode.hoj.judge;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import top.hcode.hoj.common.exception.CompileError;
import top.hcode.hoj.common.exception.SubmitError;
import top.hcode.hoj.common.exception.SystemError;
import top.hcode.hoj.judge.entity.LanguageConfig;
import top.hcode.hoj.pojo.dto.AuthorBatchReq;
import top.hcode.hoj.pojo.dto.AuthorBatchRes;
import top.hcode.hoj.util.Constants;
import top.hcode.hoj.util.JudgeUtils;

import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Bounded compile-once / run-many sandbox executor for admin problem authoring (V2).
 */
@Component
@Slf4j(topic = "hoj")
public class AuthorBatchRunner {
    private static final int MAX_CASES = 30;
    private static final long MAX_TIME_MS = 5000L;
    private static final long MAX_MEMORY_MB = 512L;
    private static final int MAX_STACK_MB = 256;
    private static final long DEFAULT_MAX_CASE_BYTES = 2L * 1024 * 1024;
    private static final long DEFAULT_MAX_TOTAL_BYTES = 20L * 1024 * 1024;
    private static final long BATCH_WALL_BUDGET_MS = 45_000L;

    @Autowired
    private LanguageConfigLoader languageConfigLoader;

    public AuthorBatchRes execute(AuthorBatchReq req) {
        AuthorBatchRes res = new AuthorBatchRes();
        if (req == null || StringUtils.isEmpty(req.getMode()) || StringUtils.isEmpty(req.getLanguage())
                || StringUtils.isEmpty(req.getGenCode()) || StringUtils.isEmpty(req.getStdCode())
                || req.getCases() == null || req.getCases().isEmpty()) {
            res.setOk(false);
            res.setMessage("批量验题参数不完整");
            return res;
        }
        boolean stressMode = "STRESS".equalsIgnoreCase(req.getMode());
        if (stressMode && StringUtils.isEmpty(req.getBruteCode())) {
            res.setOk(false);
            res.setMessage("对拍模式缺少暴力代码 (bruteCode)");
            return res;
        }
        List<AuthorBatchReq.CaseInput> cases = req.getCases();
        if (cases.size() > MAX_CASES) {
            res.setOk(false);
            res.setMessage("单批最多允许运行 " + MAX_CASES + " 组数据");
            return res;
        }

        LanguageConfig lang = languageConfigLoader.getLanguageConfigByName(req.getLanguage());
        if (lang == null) {
            res.setOk(false);
            res.setMessage("不支持的语言：" + req.getLanguage());
            return res;
        }

        long timeLimitMs = clamp(req.getTimeLimitMs() == null ? 1000L : req.getTimeLimitMs(), 200L, MAX_TIME_MS);
        long memoryLimitMb = clamp(req.getMemoryLimitMb() == null ? 256L : req.getMemoryLimitMb(), 64L, MAX_MEMORY_MB);
        int stackLimitMb = (int) clamp(req.getStackLimitMb() == null ? 128L : req.getStackLimitMb(), 32L, MAX_STACK_MB);
        long maxCaseBytes = clamp(req.getMaxCaseOutputBytes() == null ? DEFAULT_MAX_CASE_BYTES : req.getMaxCaseOutputBytes(), 65536L, DEFAULT_MAX_CASE_BYTES);
        long maxTotalBytes = clamp(req.getMaxTotalBytes() == null ? DEFAULT_MAX_TOTAL_BYTES : req.getMaxTotalBytes(), 262144L, DEFAULT_MAX_TOTAL_BYTES);

        String genFileId = null;
        String stdFileId = null;
        String bruteFileId = null;
        long deadline = System.currentTimeMillis() + BATCH_WALL_BUDGET_MS;

        try {
            genFileId = compileOnce(lang, req.getGenCode(), req.getLanguage(), "生成器 (gen)");
            stdFileId = compileOnce(lang, req.getStdCode(), req.getLanguage(), "标程 (std)");
            if (stressMode) {
                bruteFileId = compileOnce(lang, req.getBruteCode(), req.getLanguage(), "暴力 (brute)");
            }

            List<String> runArgs = JudgeUtils.translateCommandline(lang.getRunCommand());
            List<String> runEnvs = lang.getRunEnvs();
            long maxStdTimeMs = 0L;
            long maxStdMemoryKb = 0L;
            long totalBytes = 0L;
            int passed = 0;
            List<AuthorBatchRes.GeneratedCase> generated = stressMode ? null : new ArrayList<AuthorBatchRes.GeneratedCase>();

            for (int i = 0; i < cases.size(); i++) {
                if (System.currentTimeMillis() > deadline) {
                    res.setOk(false);
                    res.setPassed(passed);
                    res.setTotal(cases.size());
                    res.setMessage("批量沙箱执行超过 45 秒总时限，已中止（已完成 " + passed + "/" + cases.size() + " 组）");
                    return res;
                }
                AuthorBatchReq.CaseInput item = cases.get(i);
                String caseName = StringUtils.isEmpty(item.getName()) ? String.valueOf(i + 1) : item.getName();
                String genStdin = item.getGenStdin() == null ? "" : item.getGenStdin();
                if (!genStdin.endsWith("\n")) genStdin = genStdin + "\n";

                RunOutcome genRun = runOnce(runArgs, runEnvs, genStdin, 3000L, memoryLimitMb, maxCaseBytes, stackLimitMb, lang.getExeName(), genFileId, req.getGenCode());
                if (!genRun.accepted) {
                    res.setOk(false);
                    res.setPassed(passed);
                    res.setTotal(cases.size());
                    res.setMessage("生成器在第 " + caseName + " 组运行失败：" + genRun.status);
                    res.setCompileErrors(truncate(genRun.stderr, 2000));
                    return res;
                }
                String caseInput = genRun.stdout;

                RunOutcome stdRun = runOnce(runArgs, runEnvs, caseInput, timeLimitMs + 200L, memoryLimitMb, maxCaseBytes, stackLimitMb, lang.getExeName(), stdFileId, req.getStdCode());
                if (!stdRun.accepted) {
                    res.setOk(false);
                    res.setPassed(passed);
                    res.setTotal(cases.size());
                    res.setMessage("标程 (std) 在第 " + caseName + " 组运行失败：" + stdRun.status + "（耗时 " + stdRun.timeMs + "ms）");
                    res.setCompileErrors(truncate(stdRun.stderr, 2000));
                    AuthorBatchRes.Mismatch mm = new AuthorBatchRes.Mismatch();
                    mm.setSeed(genStdin.trim());
                    mm.setInput(truncate(caseInput, 4000));
                    mm.setStdOutput("[" + stdRun.status + "] " + truncate(stdRun.stderr, 1000));
                    res.setMismatch(mm);
                    return res;
                }
                if (stdRun.timeMs > maxStdTimeMs) maxStdTimeMs = stdRun.timeMs;
                if (stdRun.memoryKb > maxStdMemoryKb) maxStdMemoryKb = stdRun.memoryKb;

                if (stressMode) {
                    RunOutcome bruteRun = runOnce(runArgs, runEnvs, caseInput, Math.max(timeLimitMs, 3000L), memoryLimitMb, maxCaseBytes, stackLimitMb, lang.getExeName(), bruteFileId, req.getBruteCode());
                    if (!bruteRun.accepted) {
                        res.setOk(false);
                        res.setPassed(passed);
                        res.setTotal(cases.size());
                        res.setMessage("暴力 (brute) 在第 " + caseName + " 组运行失败：" + bruteRun.status);
                        res.setCompileErrors(truncate(bruteRun.stderr, 2000));
                        AuthorBatchRes.Mismatch mm = new AuthorBatchRes.Mismatch();
                        mm.setSeed(genStdin.trim());
                        mm.setInput(truncate(caseInput, 4000));
                        mm.setBruteOutput("[" + bruteRun.status + "] " + truncate(bruteRun.stderr, 1000));
                        mm.setStdOutput(truncate(stdRun.stdout, 2000));
                        res.setMismatch(mm);
                        return res;
                    }
                    if (!normalizeOutput(bruteRun.stdout).equals(normalizeOutput(stdRun.stdout))) {
                        res.setOk(false);
                        res.setPassed(passed);
                        res.setTotal(cases.size());
                        res.setMaxStdTimeMs(maxStdTimeMs);
                        res.setMaxStdMemoryKb(maxStdMemoryKb);
                        res.setMessage("第 " + caseName + " 组对拍输出不一致");
                        AuthorBatchRes.Mismatch mm = new AuthorBatchRes.Mismatch();
                        mm.setSeed(genStdin.trim());
                        mm.setInput(truncate(caseInput, 4000));
                        mm.setBruteOutput(truncate(bruteRun.stdout, 2000));
                        mm.setStdOutput(truncate(stdRun.stdout, 2000));
                        res.setMismatch(mm);
                        return res;
                    }
                    passed++;
                } else {
                    long pairBytes = caseInput.getBytes(StandardCharsets.UTF_8).length
                            + stdRun.stdout.getBytes(StandardCharsets.UTF_8).length;
                    totalBytes += pairBytes;
                    if (totalBytes > maxTotalBytes) {
                        res.setOk(false);
                        res.setPassed(passed);
                        res.setTotal(cases.size());
                        res.setMessage("生成测试点总体积超过上限（20 MB），请适当调小数据规模或组数");
                        return res;
                    }
                    AuthorBatchRes.GeneratedCase gc = new AuthorBatchRes.GeneratedCase();
                    gc.setName(caseName);
                    gc.setInput(caseInput);
                    gc.setOutput(stdRun.stdout);
                    gc.setSample(Boolean.TRUE.equals(item.getIsSample()));
                    gc.setStdTimeMs(stdRun.timeMs);
                    gc.setStdMemoryKb(stdRun.memoryKb);
                    generated.add(gc);
                    passed++;
                }
            }

            res.setOk(true);
            res.setPassed(passed);
            res.setTotal(cases.size());
            res.setMaxStdTimeMs(maxStdTimeMs);
            res.setMaxStdMemoryKb(maxStdMemoryKb);
            res.setGeneratedCases(generated);
            res.setMessage(stressMode ? "对拍全部通过" : "测试点生成成功");
            return res;
        } catch (CompileError e) {
            res.setOk(false);
            res.setMessage(e.getMessage());
            res.setCompileErrors(truncate(mergeNonEmpty(e.getStdout(), e.getStderr()), 3000));
            return res;
        } catch (SubmitError e) {
            res.setOk(false);
            res.setMessage("代码提交或编译参数异常");
            res.setCompileErrors(truncate(mergeNonEmpty(e.getMessage(), e.getStderr()), 3000));
            return res;
        } catch (SystemError e) {
            log.error("[AuthorBatch] SystemError: {}", e.toString());
            res.setOk(false);
            res.setMessage("判题沙箱内部错误，请稍后重试");
            return res;
        } finally {
            safeDel(genFileId);
            safeDel(stdFileId);
            safeDel(bruteFileId);
        }
    }

    private String compileOnce(LanguageConfig lang, String code, String langName, String roleLabel)
            throws SystemError, CompileError, SubmitError {
        if (lang.getCompileCommand() == null) return null;
        try {
            return Compiler.compile(lang, code, langName, null);
        } catch (CompileError e) {
            throw new CompileError(roleLabel + " 编译失败", e.getStdout(), e.getStderr());
        }
    }

    private RunOutcome runOnce(List<String> args, List<String> envs, String stdin, long maxTimeMs,
                               long maxMemoryMb, long maxOutputBytes, int maxStackMb,
                               String exeName, String fileId, String sourceCode) throws SystemError {
        JSONArray result = SandboxRun.testCase(
                args,
                envs,
                null,
                stdin,
                maxTimeMs,
                maxMemoryMb,
                maxOutputBytes,
                maxStackMb,
                exeName,
                fileId,
                fileId == null ? sourceCode : null,
                false,
                null,
                null
        );
        JSONObject item = (JSONObject) result.get(0);
        Integer statusCode = item.getInt("status");
        String status = item.getStr("originalStatus", statusCode == null ? "System Error" : String.valueOf(statusCode));
        long timeMs = item.getLong("time", 0L) / 1_000_000L;
        long memoryKb = item.getLong("memory", 0L) / 1024L;
        JSONObject files = item.getJSONObject("files");
        String stdout = files == null ? "" : files.getStr("stdout", "");
        String stderr = files == null ? "" : files.getStr("stderr", "");
        boolean accepted = Objects.equals(statusCode, Constants.Judge.STATUS_ACCEPTED.getStatus());
        if (accepted && timeMs > maxTimeMs) {
            accepted = false;
            status = "Time Limit Exceeded";
        } else if (accepted && memoryKb > maxMemoryMb * 1024L) {
            accepted = false;
            status = "Memory Limit Exceeded";
        }
        return new RunOutcome(accepted, status, timeMs, memoryKb, stdout, stderr);
    }

    private static String normalizeOutput(String s) {
        if (s == null) return "";
        String normalized = s.replace("\r\n", "\n").replace("\r", "\n");
        String[] lines = normalized.split("\n", -1);
        StringBuilder sb = new StringBuilder();
        int end = lines.length;
        while (end > 0 && lines[end - 1].trim().isEmpty()) end--;
        for (int i = 0; i < end; i++) {
            if (i > 0) sb.append('\n');
            sb.append(lines[i].replaceAll("[ \\t]+$", ""));
        }
        return sb.toString();
    }

    private static void safeDel(String fileId) {
        if (!StringUtils.isEmpty(fileId)) {
            try {
                SandboxRun.delFile(fileId);
            } catch (Exception ignored) {}
        }
    }

    private static long clamp(long v, long min, long max) { return Math.max(min, Math.min(max, v)); }
    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "\n...(truncated)";
    }
    private static String mergeNonEmpty(String a, String b) {
        StringBuilder sb = new StringBuilder();
        if (!StringUtils.isEmpty(a)) sb.append(a.trim());
        if (!StringUtils.isEmpty(b)) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(b.trim());
        }
        return sb.toString();
    }

    private static final class RunOutcome {
        final boolean accepted;
        final String status;
        final long timeMs;
        final long memoryKb;
        final String stdout;
        final String stderr;

        RunOutcome(boolean accepted, String status, long timeMs, long memoryKb, String stdout, String stderr) {
            this.accepted = accepted;
            this.status = status;
            this.timeMs = timeMs;
            this.memoryKb = memoryKb;
            this.stdout = stdout;
            this.stderr = stderr;
        }
    }
}
