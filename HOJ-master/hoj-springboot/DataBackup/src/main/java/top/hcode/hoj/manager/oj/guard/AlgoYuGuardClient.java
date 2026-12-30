package top.hcode.hoj.manager.oj.guard;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.shiro.SecurityUtils;
import org.apache.shiro.subject.Subject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.utils.IpUtils;

import javax.annotation.PreDestroy;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.servlet.http.HttpServletRequest;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

@Component
public class AlgoYuGuardClient {
    static final String CHECK_PATH = "/v1/check";
    static final String ATTR_AI_CHECKED = "hoj.guard.ai.checked";
    static final int MAX_INLINE_CODE_BYTES = 180 * 1024;
    private static final Logger LOG = LoggerFactory.getLogger(AlgoYuGuardClient.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private final AlgoYuGuardProperties props;
    private final ThreadPoolExecutor executor;

    @Autowired
    public AlgoYuGuardClient(AlgoYuGuardProperties props) {
        this.props = props;
        final AtomicInteger seq = new AtomicInteger(1);
        ThreadFactory factory = r -> {
            Thread t = new Thread(r, "hoj-guard-http-" + seq.getAndIncrement());
            t.setDaemon(true);
            return t;
        };
        this.executor = new ThreadPoolExecutor(4, 16, 60L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(32), factory, new ThreadPoolExecutor.AbortPolicy());
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdown();
        try { if (!executor.awaitTermination(500L, TimeUnit.MILLISECONDS)) executor.shutdownNow(); }
        catch (InterruptedException e) { executor.shutdownNow(); Thread.currentThread().interrupt(); }
    }

    public void checkSubmit(String uid, String clientIp, String pid, Long cid,
                            boolean contestActive, String language, String code) {
        if (!props.isEnabled()) return;
        Map<String, Object> body = baseRequest("sub_", "submit_code", uid, clientIp);
        body.put("resource", mapOf("resource_type", "problem", "resource_id", isBlank(pid) ? "0" : pid.trim(),
                "contest_id", (cid != null && cid != 0L) ? String.valueOf(cid) : "", "contest_active", contestActive));
        byte[] codeBytes = (code != null ? code : "").getBytes(StandardCharsets.UTF_8);
        Map<String, Object> payload = mapOf("language", normalizeLanguage(language), "code_sha256", sha256Hex(codeBytes));
        if (code != null && codeBytes.length <= MAX_INLINE_CODE_BYTES) payload.put("code", code);
        body.put("payload", payload);
        body.put("options", mapOf("sync_code_scan", false, "token_cost", 1));
        JsonNode resp = callWithBudget("submit_code", false, "sub-" + UUID.randomUUID(),
                Math.max(10, props.getSubmitTimeoutMs()), body);
        if (resp != null) handleVerdict(resp, "submit_code", false);
    }

    public void checkAiChatOnce(String uid, boolean contestActive) {
        if (!props.isEnabled()) return;
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (!(attrs instanceof ServletRequestAttributes)) return;
        HttpServletRequest req = ((ServletRequestAttributes) attrs).getRequest();
        if (req == null || Boolean.TRUE.equals(req.getAttribute(ATTR_AI_CHECKED))) return;
        req.setAttribute(ATTR_AI_CHECKED, Boolean.TRUE);
        Map<String, Object> body = baseRequest("ai_", "ai_chat", uid, IpUtils.getUserIpAddr(req));
        body.put("resource", mapOf("resource_type", "ai_assistant", "resource_id", "chat", "contest_active", contestActive));
        body.put("options", mapOf("sync_code_scan", false, "token_cost", 1));
        JsonNode resp = callWithBudget("ai_chat", contestActive, "ai-" + UUID.randomUUID(),
                Math.max(10, props.getAiTimeoutMs()), body);
        if (resp != null) handleVerdict(resp, "ai_chat", contestActive);
    }

    private Map<String, Object> baseRequest(String prefix, String scene, String uid, String clientIp) {
        Map<String, Object> req = mapOf("schema_version", "1.0",
                "event_id", prefix + UUID.randomUUID().toString().replace("-", ""),
                "occurred_at_ms", System.currentTimeMillis(),
                "tenant_id", isBlank(props.getTenantId()) ? "hoj-local" : props.getTenantId().trim(), "scene", scene);
        req.put("actor", mapOf("actor_id", uid != null ? uid : "",
                "role", resolveCurrentRole(), "client_ip", clientIp != null ? clientIp : ""));
        return req;
    }

    private JsonNode callWithBudget(String scene, boolean failClosed, String idemKey,
                                    int budgetMs, Map<String, Object> body) {
        if (isBlank(props.getKeyId()) || isBlank(props.getKeySecret()) || isBlank(props.getBaseUrl())) {
            return degrade(scene, failClosed, "missing_config");
        }
        final AtomicReference<HttpURLConnection> connRef = new AtomicReference<>();
        Future<JsonNode> future = null;
        try {
            final byte[] rawBody = JSON.writeValueAsBytes(body);
            final String ts = String.valueOf(System.currentTimeMillis());
            final String canonical = "POST\n" + CHECK_PATH + "\n" + ts + "\n" + idemKey + "\n" + sha256Hex(rawBody);
            final String sig = "v1=" + hmacSha256Hex(props.getKeySecret(), canonical);
            final String base = props.getBaseUrl().endsWith("/")
                    ? props.getBaseUrl().substring(0, props.getBaseUrl().length() - 1) : props.getBaseUrl();
            future = executor.submit(() -> postCheck(base + CHECK_PATH, rawBody, ts, idemKey, sig, budgetMs, connRef));
            return future.get(budgetMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            if (future != null) future.cancel(true);
            disconnectQuietly(connRef.get());
            return degrade(scene, failClosed, "timeout_" + budgetMs + "ms");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            disconnectQuietly(connRef.get());
            return degrade(scene, failClosed, "interrupted");
        } catch (Exception e) {
            Throwable c = (e instanceof ExecutionException && e.getCause() != null) ? e.getCause() : e;
            String m = c.getMessage() == null ? "" : c.getMessage().replaceAll("[\\r\\n]+", " ");
            return degrade(scene, failClosed, c.getClass().getSimpleName() + ":" + m);
        }
    }

    private JsonNode postCheck(String url, byte[] rawBody, String ts, String idemKey, String sig,
                               int budgetMs, AtomicReference<HttpURLConnection> connRef) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        connRef.set(conn);
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(Math.max(10, budgetMs / 2));
        conn.setReadTimeout(budgetMs);
        conn.setDoOutput(true);
        conn.setUseCaches(false);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("X-Guard-Key-Id", props.getKeyId());
        conn.setRequestProperty("X-Guard-Timestamp", ts);
        conn.setRequestProperty("X-Idempotency-Key", idemKey);
        conn.setRequestProperty("X-Guard-Signature", sig);
        try {
            try (OutputStream os = conn.getOutputStream()) { os.write(rawBody); }
            int code = conn.getResponseCode();
            if (code != 200) throw new IllegalStateException("HTTP_" + code);
            try (InputStream is = conn.getInputStream()) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] chunk = new byte[1024];
                int n;
                while ((n = is.read(chunk)) != -1) buf.write(chunk, 0, n);
                return JSON.readTree(buf.toByteArray());
            }
        } finally { conn.disconnect(); }
    }

    private void handleVerdict(JsonNode resp, String scene, boolean contestActive) {
        String verdict = resp.path("verdict").asText("ALLOW");
        String reason = resp.path("reason_code").asText("POLICY_BLOCK");
        long retryMs = resp.path("retry_after_ms").asLong(0L);
        if ("TAG_ONLY".equals(verdict)) {
            LOG.info("Guard tagged scene={} request_id={} tags={}",
                    scene, resp.path("request_id").asText(""), resp.path("tags").toString());
        } else if ("THROTTLE".equals(verdict)) {
            long sec = Math.max(1L, (retryMs + 999L) / 1000L);
            String prefix = "ai_chat".equals(scene) ? "AI 提问过于频繁，请等待 " : "提交过于频繁，请等待 ";
            throw new ObjectiveException(429, prefix + sec + " 秒后重试 (retry_after_ms=" + retryMs + ")");
        } else if ("CHALLENGE".equals(verdict) || "REJECT".equals(verdict)) {
            String msg = ("ai_chat".equals(scene) && contestActive)
                    ? "你正在参赛，AI 助教请求已被安全风控拦截 (" + reason + ")"
                    : ("ai_chat".equals(scene) ? "当前 AI 请求已被安全风控拦截 (" + reason + ")"
                    : "当前提交已被安全风控拦截 (" + reason + ")");
            throw new ObjectiveException(403, msg);
        }
    }

    private JsonNode degrade(String scene, boolean failClosed, String reason) {
        if (failClosed) {
            LOG.warn("Guard degraded fail-closed scene={} contestActive=true reason={}", scene, reason);
            throw new ObjectiveException(403, "你正在参赛，安全风控不可用时 AI 助教保持安全关闭");
        }
        LOG.warn("Guard degraded fail-open scene={} contestActive=false reason={}", scene, reason);
        return null;
    }

    static String normalizeLanguage(String raw) {
        if (isBlank(raw)) return "unknown";
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (s.contains("c++") || s.contains("cpp") || s.contains("g++") || s.contains("clang++")) return "cpp";
        if (s.contains("python") || s.contains("pypy")) return "python";
        if (s.contains("java") && !s.contains("javascript")) return "java";
        if (s.equals("c") || s.startsWith("c ") || s.startsWith("c(") || s.contains("gcc") || s.contains("clang")) return "c";
        return s;
    }

    private String resolveCurrentRole() {
        try {
            Subject subject = SecurityUtils.getSubject();
            if (subject != null) {
                if (subject.hasRole("root") || subject.hasRole("admin")) return "admin";
                if (subject.hasRole("problem_admin")) return "coach";
            }
        } catch (Exception ignored) { }
        return "student";
    }

    static String sha256Hex(byte[] data) {
        try { return toHex(MessageDigest.getInstance("SHA-256").digest(data)); }
        catch (Exception e) { throw new IllegalStateException("SHA-256 unavailable", e); }
    }

    static String hmacSha256Hex(String secret, String message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return toHex(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) { throw new IllegalStateException("HmacSHA256 unavailable", e); }
    }

    private static String toHex(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = HEX[v >>> 4];
            out[i * 2 + 1] = HEX[v & 0x0F];
        }
        return new String(out);
    }

    private static Map<String, Object> mapOf(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    private static void disconnectQuietly(HttpURLConnection conn) {
        if (conn != null) try { conn.disconnect(); } catch (Exception ignored) { }
    }

    private static boolean isBlank(String s) { return s == null || s.trim().isEmpty(); }
}
