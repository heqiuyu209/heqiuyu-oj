package top.hcode.hoj.manager.oj.external;

import org.apache.http.Header;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.*;
import org.apache.http.conn.ConnectTimeoutException;
import org.apache.http.impl.client.*;
import org.jsoup.Jsoup;
import org.jsoup.nodes.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.remote.RemoteSession;
import top.hcode.hoj.remote.RemoteSessionIdentity;
import top.hcode.hoj.remote.NowCoderPage;
import top.hcode.hoj.remote.RemoteSourceFailure;

import javax.annotation.PreDestroy;
import javax.net.ssl.SSLException;
import java.io.*;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Read-only authentication check. Never follows a redirect with the imported source cookies. */
@Component
public class RemoteSessionVerifier {
    private static final Logger LOG = LoggerFactory.getLogger(RemoteSessionVerifier.class);
    @Autowired private StringRedisTemplate redis;
    private final ScheduledExecutorService deadlines = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "remote-session-deadline"); thread.setDaemon(true); return thread;
    });

    @PreDestroy public void close() { deadlines.shutdownNow(); }

    protected void rateGate(long accountId) {
        rateGateKey(accountId,RemoteReadRateGate.SHARED_SYNC_KEY);
    }
    protected void rateGate(long accountId,String platform) {
        if("NOWCODER".equals(platform)) rateGateKey(accountId,"external:nowcoder:public-http");else rateGate(accountId);
    }
    private void rateGateKey(long accountId,String sourceKey) {
        RemoteReadRateGate.acquire(redis, sourceKey, "external:session-check:" + accountId, "身份核对较频繁，请稍后重试");
    }

    public void verify(long accountId, String platform, String expectedHandle, RemoteSession session) {
        if(session==null || !session.belongsTo(platform))throw new ObjectiveException(400,"会话与所选平台不匹配");
        String url;
        if ("CODEFORCES".equals(platform)) url = "https://codeforces.com/settings/general?locale=en";
        else if ("ATCODER".equals(platform)) url = "https://atcoder.jp/settings?lang=en";
        else if ("NOWCODER".equals(platform)) {NowCoderDataClient.handle(expectedHandle);url="https://ac.nowcoder.com/";}
        else throw new ObjectiveException(400, "该平台暂不支持会话授权");
        rateGate(accountId,platform);
        identity(platform, expectedHandle, read(url, session));
    }

    protected String read(String url, RemoteSession session) {
        HttpGet request = new HttpGet(url);
        request.setHeader("Cookie", session.cookieHeader());
        request.setHeader("Accept", "text/html");
        request.setHeader("Accept-Language", "en");
        request.setHeader("User-Agent", "HOJ-Personal-Remote/1.0");
        boolean codeforces = session.belongsTo("CODEFORCES");
        boolean nowcoder = session.belongsTo("NOWCODER");
        RequestConfig config = RequestConfig.custom().setConnectTimeout(nowcoder ? 12000 : 5000)
                .setSocketTimeout(8000).setConnectionRequestTimeout(5000).build();
        long started = System.nanoTime();
        boolean responseStarted = false;
        ScheduledFuture<?> deadline = deadlines.schedule(request::abort, nowcoder ? 25 : 15, TimeUnit.SECONDS);
        try (CloseableHttpClient client = HttpClients.custom().disableAutomaticRetries().disableRedirectHandling().disableCookieManagement()
                .setDefaultRequestConfig(config).build();
             CloseableHttpResponse response = client.execute(request)) {
            responseStarted = true;
            int status = response.getStatusLine().getStatusCode();
            if (codeforces) {
                Header mitigation = response.getFirstHeader("cf-mitigated");
                boolean challenge = mitigation != null && "challenge".equalsIgnoreCase(mitigation.getValue());
                LOG.info("Codeforces session check response: httpStatus={} challenge={}", status, challenge);
                if (status == 429) {
                    throw new ObjectiveException(503, "Codeforces 暂时限制了访问，请稍后再授权");
                }
                if (challenge) {
                    throw new ObjectiveException(503, "Codeforces 返回了访问验证页，HOJ 暂时无法核对登录会话");
                }
            }
            if (status >= 300 && status < 400 || status == 401)
                throw new ObjectiveException(401, "源站会话已失效，请在浏览器重新登录后授权");
            if (status == 403 || status == 429)
                throw new ObjectiveException(503, "源站要求验证或暂不接受服务器访问，请在源站完成验证后重试");
            if (status != 200 || response.getEntity() == null)
                throw new ObjectiveException(502, "源站暂时不可用，原授权已保留");
            String type = response.getFirstHeader("Content-Type") == null ? "" : response.getFirstHeader("Content-Type").getValue();
            if (!type.toLowerCase(Locale.ROOT).startsWith("text/html"))
                throw new ObjectiveException(502, "源站页面格式变化，暂时无法核对登录身份");
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            try (InputStream input = response.getEntity().getContent()) {
                byte[] bytes = new byte[8192]; int count;
                while ((count = input.read(bytes)) != -1) {
                    if (output.size() + count > 2 * 1024 * 1024)
                        throw new ObjectiveException(502, "源站身份核对页面超过 2 MiB，暂时无法读取");
                    output.write(bytes, 0, count);
                }
            }
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        } catch (ObjectiveException e) {
            throw e;
        } catch (IOException e) {
            boolean expired = request.isAborted();
            LOG.warn("Remote identity check failed: host={} type={} responseStarted={} deadlineExpired={} elapsedMs={}",
                    request.getURI().getHost(), e.getClass().getSimpleName(), responseStarted, expired,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            throw networkFailure(e, expired, responseStarted);
        } catch (RuntimeException e) {
            LOG.warn("Remote identity check internal failure: host={} type={}",
                    request.getURI().getHost(), e.getClass().getSimpleName());
            throw new ObjectiveException(502, "本站核对源站身份时发生错误，请稍后重试");
        } finally {
            deadline.cancel(false);
        }
    }

    static ObjectiveException networkFailure(IOException error, boolean deadlineExpired, boolean responseStarted) {
        if (deadlineExpired) return new ObjectiveException(504, "源站身份核对超过等待时间，请稍后重试");
        if (error instanceof UnknownHostException) return new ObjectiveException(502, "本站无法解析源站域名，请检查后端的 DNS 连接");
        if (error instanceof ConnectTimeoutException) return new ObjectiveException(504, "连接源站超时，请稍后重试");
        if (error instanceof SocketTimeoutException) return new ObjectiveException(504, "等待源站响应超时，请稍后重试");
        if (error instanceof SSLException) return new ObjectiveException(502, "源站 HTTPS 连接失败，请检查后端的网络连接");
        return new ObjectiveException(502, responseStarted ? "读取源站响应时连接中断，请稍后重试" : "本站无法连接源站，请稍后重试");
    }

    void identity(String platform, String expected, String html) {
        Document document = Jsoup.parse(html);
        if("NOWCODER".equals(platform)){
            String owner;
            try{owner=NowCoderPage.authenticatedOwner(document);}
            catch(RemoteSourceFailure e){
                if(e.kind==RemoteSourceFailure.Kind.AUTH_REQUIRED)throw new ObjectiveException(401,"源站会话已失效或无法确认登录，请重新登录并授权");
                throw new ObjectiveException(502,"源站身份标记格式变化，原授权已保留");
            }
            if(!Objects.equals(expected,owner))throw new ObjectiveException(403,"会话登录账号与绑定账号不一致，请切换到绑定账号后重新授权");
            return;
        }
        if ("CODEFORCES".equals(platform)) {
            RemoteSessionIdentity.CodeforcesNavigation navigation = RemoteSessionIdentity.codeforcesNavigation(document);
            if (navigation.owner == null) {
                LOG.warn("Codeforces session identity check failed: page={} logoutLink={} profileLinks={} recognizedHandles={} headerProfile={}",
                        navigation.signedOut ? "signed-out" : "unrecognized", navigation.logoutLink, navigation.profileLinks,
                        navigation.recognizedHandles, navigation.headerProfile);
                throw new ObjectiveException(401, navigation.signedOut
                        ? "Codeforces 返回了未登录页面，HOJ 无法核对这次会话"
                        : "Codeforces 返回的页面缺少可核对的登录身份标记，请联系管理员检查");
            }
            if (!navigation.owner.equalsIgnoreCase(expected))
                throw new ObjectiveException(403, "会话登录账号与绑定账号不一致，请切换到绑定账号后重新授权");
            return;
        }
        if (!"ATCODER".equals(platform)) throw new ObjectiveException(400, "该平台暂不支持会话授权");
        Set<String> handles = new HashSet<>();
        boolean logout = !document.select("form[action=/logout][method=post], form[action=/logout][method=POST]").isEmpty();
        for (Element name : document.select("#navbar-collapse .navbar-right .username")) {
            String handle = name.text().trim();
            if (handle.matches("[A-Za-z0-9_]{1,32}")) handles.add(handle.toLowerCase(Locale.ROOT));
        }
        if (!logout || handles.size() != 1)
            throw new ObjectiveException(401, "无法确认源站登录身份，请重新登录；如源站要求验证，请先完成验证");
        if (expected == null || !handles.contains(expected.toLowerCase(Locale.ROOT)))
            throw new ObjectiveException(403, "会话登录账号与绑定账号不一致，请切换到绑定账号后重新授权");
    }
}
