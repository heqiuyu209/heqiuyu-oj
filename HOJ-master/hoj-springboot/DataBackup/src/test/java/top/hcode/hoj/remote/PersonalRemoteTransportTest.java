package top.hcode.hoj.remote;

import com.sun.net.httpserver.*;
import org.junit.jupiter.api.*;
import org.springframework.http.MediaType;
import org.springframework.util.StreamUtils;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.regex.Pattern;
import static org.junit.jupiter.api.Assertions.*;

/** Real local HTTP; no source platform requests, passwords, or browser sessions. */
class PersonalRemoteTransportTest {
    HttpServer server;
    PersonalRemoteTransport http;
    AtomicInteger requests;
    List<String> order;
    List<ch.qos.logback.classic.Level> levels;
    final List<String> quiet = Arrays.asList("org.apache.http.wire", "org.apache.http.headers");
    @BeforeEach void setup() throws Exception {
        levels = new ArrayList<>();
        for (String name : quiet) {
            ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(name);
            levels.add(logger.getLevel()); logger.setLevel(ch.qos.logback.classic.Level.OFF);
        }
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        requests = new AtomicInteger(); order = Collections.synchronizedList(new ArrayList<>()); server.start();
        http = new PersonalRemoteTransport(URI.create("http://127.0.0.1:" + server.getAddress().getPort()), RemoteSession.parse("CODEFORCES", "JSESSIONID=synthetic-initial"), () -> order.add("authorize"));
    }
    @AfterEach void close() {
        if (http != null) http.close(); if (server != null) server.stop(0);
        for (int i = 0; i < quiet.size(); i++) ((ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(quiet.get(i))).setLevel(levels.get(i));
    }
    void reply(HttpExchange exchange, int status, String text) throws java.io.IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8); exchange.sendResponseHeaders(status, bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
    }
    @Test void postBarrierPrecedesRealIoAndA200ErrorPageIsNotRetried() {
        server.createContext("/submit", exchange -> { requests.incrementAndGet(); order.add("io"); assertEquals("POST", exchange.getRequestMethod()); reply(exchange, 200, "synthetic rejected submission"); });
        PersonalRemoteTransport.Reply result = http.postCode("/submit", Collections.singletonMap("source", "synthetic code"), () -> order.add("barrier"));
        assertEquals(200, result.status); assertEquals(Arrays.asList("authorize", "barrier", "io"), order); assertEquals(1, requests.get());
        assertFalse(result.toString().contains("synthetic"));
    }

    @Test void codeforcesUsesTheNativeMultipartFormAndSendsOnlyOnce() {
        String code = "// synthetic 多语言 & + %\nint main() {}\n";
        AtomicReference<String> contentType = new AtomicReference<>();
        AtomicReference<String> sentBody = new AtomicReference<>();
        server.createContext("/contest/4/submit", exchange -> {
            if ("GET".equals(exchange.getRequestMethod())) {
                reply(exchange, 200, "<div id='header'><div class='lang-chooser'><a href='/profile/Fixture'>Fixture</a></div></div>"
                        + "<form class='submit-form' method='post' enctype='multipart/form-data' action='?csrf_token=fixture'>"
                        + "<input type='hidden' name='csrf_token' value='fixture'>"
                        + "<input type='hidden' name='contestId' value='4'>"
                        + "<input type='hidden' name='sourceCodeConfirmed' value='false'>"
                        + "<select name='submittedProblemIndex'><option value='A'>A</option></select>"
                        + "<select name='programTypeId'><option value='54'>C++</option></select>"
                        + "<input type='file' name='sourceFile'></form>");
                return;
            }
            requests.incrementAndGet();
            order.add("io");
            contentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            sentBody.set(StreamUtils.copyToString(exchange.getRequestBody(), StandardCharsets.UTF_8));
            reply(exchange, 200, "<form class='submit-form'><span class='error for__source'>Synthetic error</span></form>");
        });
        PersonalRemoteSource source = new PersonalRemoteSource(new RemoteProblemRef("CF-4A", null), "Fixture", http);
        PersonalRemoteTransport.Reply result = source.post(source.form(), "54", code, () -> order.add("barrier"));
        assertEquals(Arrays.asList("authorize", "authorize", "barrier", "io"), order);
        assertEquals(1, requests.get());
        MediaType type = MediaType.parseMediaType(contentType.get());
        assertTrue(MediaType.MULTIPART_FORM_DATA.isCompatibleWith(type));
        String boundary = Objects.requireNonNull(type.getParameter("boundary"));
        String[] parts = sentBody.get().split(Pattern.quote("--" + boundary));
        assertTrue(part(parts, "source").contains("\r\n\r\n" + code + "\r\n"));
        assertTrue(part(parts, "programTypeId").contains("\r\n\r\n54\r\n"));
        assertTrue(part(parts, "submittedProblemIndex").contains("\r\n\r\nA\r\n"));
        assertTrue(part(parts, "contestId").contains("\r\n\r\n4\r\n"));
        assertTrue(part(parts, "sourceCodeConfirmed").contains("\r\n\r\nfalse\r\n"));
        assertTrue(part(parts, "sourceFile").contains("filename=\"\""));
        assertEquals(PersonalRemoteTaskStore.Error.SOURCE_REJECTED, PersonalRemoteTaskRunner.codeforcesPostRejection(result));
    }

    private String part(String[] parts, String name) {
        return Arrays.stream(parts).filter(part -> part.contains("name=\"" + name + "\"")).findFirst().orElseThrow(AssertionError::new);
    }

    @Test void codeforcesPostDiagnosticsDoNotTreatARedirectOrGenericPageAsAcceptance() {
        assertNull(PersonalRemoteTaskRunner.codeforcesPostRejection(new PersonalRemoteTransport.Reply(302, "redirect")));
        assertNull(PersonalRemoteTaskRunner.codeforcesPostRejection(new PersonalRemoteTransport.Reply(200, "generic")));
        assertEquals(PersonalRemoteTaskStore.Error.SOURCE_BLOCKED, PersonalRemoteTaskRunner.codeforcesPostRejection(new PersonalRemoteTransport.Reply(200, "challenge", true)));
        assertEquals(PersonalRemoteTaskStore.Error.SOURCE_DUPLICATE, PersonalRemoteTaskRunner.codeforcesPostRejection(
                new PersonalRemoteTransport.Reply(200, "<form class='submit-form'><span class='error for__source'>You have submitted exactly the same code before</span></form>")));
        assertEquals(PersonalRemoteTaskStore.Error.SOURCE_CONFIRMATION_REQUIRED, PersonalRemoteTaskRunner.codeforcesPostRejection(
                new PersonalRemoteTransport.Reply(200, "<form class='submit-form'><span class='error for__sourceCodeConfirmed'>Please confirm</span></form>")));
    }
    @Test void failedBarrierPreventsPhysicalRequest() {
        server.createContext("/submit", exchange -> { requests.incrementAndGet(); reply(exchange, 200, "unexpected"); });
        assertThrows(IllegalStateException.class, () -> http.postCode("/submit", Collections.singletonMap("source", "synthetic"), () -> { throw new IllegalStateException("stale"); }));
        assertEquals(0, requests.get());
    }
    @Test void codePostRedirectIsReturnedWithoutFollowingItOrReposting() {
        server.createContext("/submit", exchange -> { requests.incrementAndGet(); exchange.getResponseHeaders().add("Location", "/other"); reply(exchange, 302, "redirect"); });
        server.createContext("/other", exchange -> { requests.addAndGet(100); reply(exchange, 200, "unexpected"); });
        assertEquals(302, http.postCode("/submit", Collections.singletonMap("source", "synthetic"), () -> {}).status); assertEquals(1, requests.get());
        assertEquals(RemoteSourceFailure.Kind.AUTH_REQUIRED, assertThrows(RemoteSourceFailure.class, () -> http.get("/submit")).kind); assertEquals(2, requests.get());
    }

    @Test void codeforcesHomeReadUsesTheRotatedSessionAndDoesNotFollowFurtherRedirects() {
        AtomicReference<String> method = new AtomicReference<>(), cookie = new AtomicReference<>(), body = new AtomicReference<>();
        server.createContext("/contest/4/submit", exchange -> {
            requests.incrementAndGet();
            exchange.getResponseHeaders().add("Set-Cookie", "JSESSIONID=synthetic-rotated; Path=/; HttpOnly");
            exchange.getResponseHeaders().add("Location", "/");
            reply(exchange, 302, "");
        });
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            method.set(exchange.getRequestMethod());
            cookie.set(exchange.getRequestHeaders().getFirst("Cookie"));
            body.set(StreamUtils.copyToString(exchange.getRequestBody(), StandardCharsets.UTF_8));
            exchange.getResponseHeaders().add("Location", "/other");
            reply(exchange, 302, "");
        });
        server.createContext("/other", exchange -> { requests.addAndGet(100); reply(exchange, 200, "unexpected"); });
        assertEquals(PersonalRemoteTransport.RedirectTarget.HOME,
                http.postCode("/contest/4/submit", Collections.singletonMap("source", "synthetic"), () -> {}).redirectTarget);
        assertEquals(1, requests.get());
        assertEquals(302, http.codeforcesSubmissionHome().status);
        assertEquals("GET", method.get());
        assertEquals("JSESSIONID=synthetic-rotated", cookie.get());
        assertEquals("", body.get());
        assertEquals(2, requests.get());
    }

    @Test void codeforcesRedirectReportsOnlyADestinationCategoryAndSendsOneRequest() {
        String path = "/contest/4/submit";
        Map<String, PersonalRemoteTransport.RedirectTarget> cases = new LinkedHashMap<>();
        cases.put("/enter?back=synthetic-private", PersonalRemoteTransport.RedirectTarget.SIGN_IN);
        cases.put("/", PersonalRemoteTransport.RedirectTarget.HOME);
        cases.put("?csrf_token=synthetic-private", PersonalRemoteTransport.RedirectTarget.SUBMIT_FORM);
        cases.put("my", PersonalRemoteTransport.RedirectTarget.SUBMISSIONS);
        cases.put("https://unrelated.invalid/", PersonalRemoteTransport.RedirectTarget.OTHER_ORIGIN);
        AtomicReference<String> location = new AtomicReference<>();
        server.createContext(path, exchange -> {
            requests.incrementAndGet();
            exchange.getResponseHeaders().set("Location", location.get());
            reply(exchange, 302, "");
        });
        for (Map.Entry<String, PersonalRemoteTransport.RedirectTarget> entry : cases.entrySet()) {
            location.set(entry.getKey());
            PersonalRemoteTransport.Reply response = http.postCode(path, Collections.singletonMap("source","synthetic"), () -> {});
            assertEquals(entry.getValue(), response.redirectTarget);
            assertFalse(response.toString().contains("synthetic-private"));
            if (entry.getValue() == PersonalRemoteTransport.RedirectTarget.SIGN_IN)
                assertEquals(PersonalRemoteTaskStore.Error.AUTH_REQUIRED, PersonalRemoteTaskRunner.codeforcesPostRejection(response));
            else assertNull(PersonalRemoteTaskRunner.codeforcesPostRejection(response));
        }
        assertEquals(cases.size(), requests.get());
    }
    @Test void lostPostResponseDoesNotTriggerHttpClientAutomaticRetry() {
        server.createContext("/submit", exchange -> { requests.incrementAndGet(); exchange.getRequestBody().close(); exchange.close(); });
        assertEquals(RemoteSourceFailure.Kind.UNAVAILABLE, assertThrows(RemoteSourceFailure.class, () -> http.postCode("/submit", Collections.singletonMap("source", "synthetic"), () -> {})).kind); assertEquals(1, requests.get());
    }
    @Test void responseCapAndSourceChallengeFailClosed() {
        server.createContext("/large", exchange -> reply(exchange, 200, String.join("", Collections.nCopies(2100, String.join("", Collections.nCopies(1024, "x"))))));
        server.createContext("/blocked", exchange -> reply(exchange, 429, "synthetic challenge"));
        assertEquals(RemoteSourceFailure.Kind.UNAVAILABLE, assertThrows(RemoteSourceFailure.class, () -> http.get("/large")).kind);
        assertEquals(RemoteSourceFailure.Kind.CHALLENGE, assertThrows(RemoteSourceFailure.class, () -> http.get("/blocked")).kind);
    }
    @Test void fixedOriginRejectsAlternateHostsAndInvalidPathsBeforeSendingCookies() {
        for (String path : Arrays.asList("https://other.invalid/", "//other.invalid/", "/\\other.invalid/", "/ok\r\nX:1", "/ok#secret")) assertThrows(IllegalArgumentException.class, () -> http.get(path));
        assertTrue(order.isEmpty());
    }
    @Test void sourceCookieRotationIsScopedAndPersistedBeforeTheNextRequest() {
        AtomicReference<RemoteSession> saved = new AtomicReference<>(); http.onSessionUpdate(saved::set);
        server.createContext("/rotate", exchange -> { exchange.getResponseHeaders().add("Set-Cookie", "JSESSIONID=synthetic-rotated; Path=/; HttpOnly"); exchange.getResponseHeaders().add("Set-Cookie", "unrelated=discard; Path=/"); reply(exchange, 200, "ok"); });
        server.createContext("/check", exchange -> { assertEquals("JSESSIONID=synthetic-rotated", exchange.getRequestHeaders().getFirst("Cookie")); reply(exchange, 200, "ok"); });
        assertEquals("ok", http.get("/rotate")); assertEquals("JSESSIONID=synthetic-rotated", saved.get().cookieHeader()); assertEquals("ok", http.get("/check"));
    }
    @Test void cookieDeletionOrForeignDomainDoesNotSilentlyBecomeAnotherAuthorizedSession() {
        server.createContext("/delete", exchange -> { exchange.getResponseHeaders().add("Set-Cookie", "JSESSIONID=gone; Path=/; Max-Age=0"); reply(exchange, 200, "ok"); });
        server.createContext("/foreign", exchange -> { exchange.getResponseHeaders().add("Set-Cookie", "JSESSIONID=foreign; Domain=other.invalid; Path=/"); reply(exchange, 200, "ok"); });
        assertEquals(RemoteSourceFailure.Kind.AUTH_REQUIRED, assertThrows(RemoteSourceFailure.class, () -> http.get("/delete")).kind);
        assertEquals(RemoteSourceFailure.Kind.AUTH_REQUIRED, assertThrows(RemoteSourceFailure.class, () -> http.get("/foreign")).kind);
    }
}
