package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.apache.http.entity.ContentType;
import org.apache.http.impl.client.CloseableHttpClient;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.common.exception.ObjectiveException;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class RagServiceClientPoolTest {
    @Test
    void reusesPooledHttpClientAcrossRequestsAndHonorsTimeout() throws Exception {
        Path keyFile = Files.createTempFile("hoj-rag-test-", ".key");
        Files.write(keyFile, "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
                .getBytes(StandardCharsets.US_ASCII));
        AtomicInteger hits = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/v1/ok", exchange -> {
            hits.incrementAndGet();
            byte[] resp = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(resp);
            }
        });
        server.createContext("/internal/v1/slow", exchange -> {
            try {
                Thread.sleep(600);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            byte[] resp = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(resp);
            }
        });
        server.start();

        RagServiceClient client = new RagServiceClient();
        try {
            int port = server.getAddress().getPort();
            ReflectionTestUtils.setField(client, "json", new ObjectMapper());
            ReflectionTestUtils.setField(client, "baseUrl", "http://127.0.0.1:" + port);
            ReflectionTestUtils.setField(client, "keyFile", keyFile.toString());

            CloseableHttpClient firstRef = client.httpClient();
            JsonNode r1 = client.exchange("ok", "{}".getBytes(StandardCharsets.UTF_8),
                    ContentType.APPLICATION_JSON, 3000, 1024, 1024);
            JsonNode r2 = client.exchange("ok", "{}".getBytes(StandardCharsets.UTF_8),
                    ContentType.APPLICATION_JSON, 3000, 1024, 1024);
            assertTrue(r1.path("ok").asBoolean());
            assertTrue(r2.path("ok").asBoolean());
            assertEquals(2, hits.get());
            assertSame(firstRef, client.httpClient());
            assertEquals(64, client.poolManager().getMaxTotal());
            assertEquals(32, client.poolManager().getDefaultMaxPerRoute());
            assertEquals(1000, client.poolManager().getValidateAfterInactivity());

            ObjectiveException timeout = assertThrows(ObjectiveException.class, () ->
                    client.exchange("slow", "{}".getBytes(StandardCharsets.UTF_8),
                            ContentType.APPLICATION_JSON, 120, 1024, 1024));
            assertEquals(503, timeout.getStatus());
        } finally {
            assertDoesNotThrow(client::close);
            server.stop(0);
            Files.deleteIfExists(keyFile);
        }
    }
}
