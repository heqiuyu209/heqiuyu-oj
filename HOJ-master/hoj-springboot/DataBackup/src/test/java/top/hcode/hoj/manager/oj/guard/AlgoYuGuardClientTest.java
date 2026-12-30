package top.hcode.hoj.manager.oj.guard;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import top.hcode.hoj.common.exception.ObjectiveException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class AlgoYuGuardClientTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String KEY_ID = "oj-caller-test-k1";
    private static final String SECRET = "test-secret-0123456789";

    private HttpServer server;
    private String baseUrl;
    private AlgoYuGuardProperties props;
    private AlgoYuGuardClient client;
    private final AtomicInteger hitCount = new AtomicInteger(0);
    private final AtomicInteger responseStatus = new AtomicInteger(200);
    private final AtomicLong sleepMs = new AtomicLong(0L);
    private final AtomicReference<String> responseBody = new AtomicReference<>("{\"verdict\":\"ALLOW\"}");
    private final AtomicReference<byte[]> lastRawBody = new AtomicReference<>();
    private final AtomicReference<String> lastSig = new AtomicReference<>();
    private final AtomicReference<String> lastTs = new AtomicReference<>();
    private final AtomicReference<String> lastIdem = new AtomicReference<>();
    private final AtomicReference<String> lastKeyId = new AtomicReference<>();

    @BeforeEach
    void setUp() throws IOException {
        hitCount.set(0);
        responseStatus.set(200);
        sleepMs.set(0L);
        responseBody.set("{\"verdict\":\"ALLOW\"}");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/check", this::handleCheck);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();

        props = new AlgoYuGuardProperties();
        props.setEnabled(true);
        props.setBaseUrl(baseUrl);
        props.setKeyId(KEY_ID);
        props.setKeySecret(SECRET);
        props.setTenantId("hoj-test");
        props.setSubmitTimeoutMs(1000);
        props.setAiTimeoutMs(1000);
        client = new AlgoYuGuardClient(props);
        client.checkSubmit("warmup", "127.0.0.1", "P0", 0L, false, "cpp", "int main(){}");
        hitCount.set(0);
        props.setSubmitTimeoutMs(60);
        props.setAiTimeoutMs(80);
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
        if (client != null) client.shutdown();
        if (server != null) server.stop(0);
    }

    private void handleCheck(HttpExchange ex) throws IOException {
        hitCount.incrementAndGet();
        lastKeyId.set(ex.getRequestHeaders().getFirst("X-Guard-Key-Id"));
        lastTs.set(ex.getRequestHeaders().getFirst("X-Guard-Timestamp"));
        lastIdem.set(ex.getRequestHeaders().getFirst("X-Idempotency-Key"));
        lastSig.set(ex.getRequestHeaders().getFirst("X-Guard-Signature"));
        lastRawBody.set(readAll(ex.getRequestBody()));
        long delay = sleepMs.get();
        if (delay > 0) {
            try { Thread.sleep(delay); } catch (InterruptedException ignored) { }
        }
        byte[] out = responseBody.get().getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(responseStatus.get(), out.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(out);
        }
    }

    private static byte[] readAll(InputStream is) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[1024];
        int n;
        while ((n = is.read(chunk)) != -1) buf.write(chunk, 0, n);
        return buf.toByteArray();
    }

    @Test
    void disabledModeSendsNoRequests() {
        props.setEnabled(false);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        client.checkSubmit("u1", "10.0.0.1", "P1000", 0L, false, "C++ 17 With O2", "int main(){}");
        client.checkAiChatOnce("u1", true);
        assertEquals(0, hitCount.get());
    }

    @Test
    void signsCanonicalRequestAndNormalizesLanguage() throws Exception {
        client.checkSubmit("u1", "10.0.0.1", "P1000", 0L, false, "C++ 17 With O2", "int main(){return 0;}");
        assertEquals(1, hitCount.get());
        assertEquals(KEY_ID, lastKeyId.get());
        String canonical = "POST\n/v1/check\n" + lastTs.get() + "\n" + lastIdem.get() + "\n"
                + AlgoYuGuardClient.sha256Hex(lastRawBody.get());
        String expected = "v1=" + AlgoYuGuardClient.hmacSha256Hex(SECRET, canonical);
        assertEquals(expected, lastSig.get());
        JsonNode body = JSON.readTree(lastRawBody.get());
        assertEquals("cpp", body.path("payload").path("language").asText());
        assertEquals(false, body.path("options").path("sync_code_scan").asBoolean());

        assertEquals("cpp", AlgoYuGuardClient.normalizeLanguage("C++ 17 With O2"));
        assertEquals("cpp", AlgoYuGuardClient.normalizeLanguage("G++"));
        assertEquals("python", AlgoYuGuardClient.normalizeLanguage("PyPy3"));
        assertEquals("python", AlgoYuGuardClient.normalizeLanguage("Python3"));
        assertEquals("java", AlgoYuGuardClient.normalizeLanguage("Java"));
        assertEquals("c", AlgoYuGuardClient.normalizeLanguage("GCC"));
        assertEquals("c", AlgoYuGuardClient.normalizeLanguage("C With O2"));
        assertEquals("javascript", AlgoYuGuardClient.normalizeLanguage("JavaScript"));
    }

    @Test
    void throttleAndRejectVerdictsMapToHttpStatuses() {
        responseBody.set("{\"verdict\":\"THROTTLE\",\"reason_code\":\"RATE_LIMITED\",\"retry_after_ms\":2300}");
        ObjectiveException throttled = assertThrows(ObjectiveException.class,
                () -> client.checkSubmit("u1", "10.0.0.1", "P1000", 0L, false, "C++", "int main(){}"));
        assertEquals(429, throttled.getStatus());
        assertTrue(throttled.getMessage().contains("retry_after_ms=2300"));

        responseBody.set("{\"verdict\":\"REJECT\",\"reason_code\":\"CONTEST_AI_DISABLED\"}");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        ObjectiveException rejected = assertThrows(ObjectiveException.class, () -> client.checkAiChatOnce("u1", true));
        assertEquals(403, rejected.getStatus());
        assertTrue(rejected.getMessage().contains("CONTEST_AI_DISABLED"));
    }

    @Test
    void timeoutAppliesGradedDegradation() {
        sleepMs.set(220L);
        long t0 = System.currentTimeMillis();
        assertDoesNotThrow(() -> client.checkSubmit("u1", "10.0.0.1", "P1000", 0L, false, "C++", "int main(){}"));
        long submitElapsed = System.currentTimeMillis() - t0;
        assertTrue(submitElapsed < 180L, "submit_code should abort before 220ms sleep, elapsed=" + submitElapsed);

        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        ObjectiveException contestErr = assertThrows(ObjectiveException.class,
                () -> client.checkAiChatOnce("u1", true));
        assertEquals(403, contestErr.getStatus());

        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        assertDoesNotThrow(() -> client.checkAiChatOnce("u1", false));
    }

    @Test
    void server5xxAppliesGradedDegradation() {
        responseStatus.set(503);
        assertDoesNotThrow(() -> client.checkSubmit("u1", "10.0.0.1", "P1000", 0L, false, "C++", "int main(){}"));

        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        ObjectiveException contestErr = assertThrows(ObjectiveException.class,
                () -> client.checkAiChatOnce("u1", true));
        assertEquals(403, contestErr.getStatus());

        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        assertDoesNotThrow(() -> client.checkAiChatOnce("u1", false));
    }

    @Test
    void aiChatDeduplicatesPerRequestAndSkipsAsyncThreads() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));
        client.checkAiChatOnce("u1", false);
        client.checkAiChatOnce("u1", false);
        client.checkAiChatOnce("u1", false);
        assertEquals(1, hitCount.get());

        RequestContextHolder.resetRequestAttributes();
        client.checkAiChatOnce("u1", true);
        assertEquals(1, hitCount.get());
    }

    @Test
    void oversizedSourceSendsHashOnlyAndAvoidsInlineCode() throws Exception {
        char[] buf = new char[200 * 1024];
        Arrays.fill(buf, 'a');
        String huge = new String(buf);
        String expectedSha = AlgoYuGuardClient.sha256Hex(huge.getBytes(StandardCharsets.UTF_8));
        client.checkSubmit("u1", "10.0.0.1", "P1000", 0L, false, "C++", huge);
        assertEquals(1, hitCount.get());
        assertTrue(lastRawBody.get().length < 4096, "payload must omit oversized code");
        JsonNode body = JSON.readTree(lastRawBody.get());
        assertEquals(expectedSha, body.path("payload").path("code_sha256").asText());
        assertTrue(body.path("payload").path("code").isMissingNode());
    }

    @Test
    void tagOnlyVerdictLogsNonEmptyRequestId() {
        Logger logger = (Logger) LoggerFactory.getLogger(AlgoYuGuardClient.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            responseBody.set("{\"verdict\":\"TAG_ONLY\",\"request_id\":\"req_test_001\",\"tags\":[\"PLAGIARISM_SUSPECT\"]}");
            assertDoesNotThrow(() -> client.checkSubmit("u1", "10.0.0.1", "P1000", 0L, false, "C++", "int main(){}"));
            String joined = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .reduce("", (a, b) -> a + "\n" + b);
            assertTrue(joined.contains("request_id=req_test_001"), "expected request_id=req_test_001 in logs: " + joined);
            assertTrue(joined.contains("PLAGIARISM_SUSPECT"), "expected tag in logs: " + joined);
            assertFalse(joined.contains("decision_id="), "should not log obsolete decision_id=: " + joined);
        } finally {
            logger.detachAppender(appender);
        }
    }
}
