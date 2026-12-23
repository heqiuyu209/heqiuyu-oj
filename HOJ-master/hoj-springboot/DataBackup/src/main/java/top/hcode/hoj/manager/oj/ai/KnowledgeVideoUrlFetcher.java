package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.http.Header;
import org.apache.http.HttpEntity;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.util.EntityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;

import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class KnowledgeVideoUrlFetcher {

    private static final int MAX_URL_LENGTH = 2048;
    private static final int MAX_REDIRECTS = 5;
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int SOCKET_TIMEOUT_MS = 60_000;
    private static final int MAX_DURATION_SECONDS = 7200;
    private static final String USER_AGENT = "HOJ-Knowledge-Importer/1.0";

    static String userAgent() {
        return USER_AGENT;
    }

    private static final Pattern BVID_PATTERN = Pattern.compile("(BV[0-9A-Za-z]{10})");
    private static final Pattern AID_PATTERN = Pattern.compile("/video/av([0-9]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern PAGE_PATTERN = Pattern.compile("(?:^|&)p=([0-9]{1,4})(?:&|$)");

    @Autowired private AiEndpointPolicy endpoints;
    @Autowired private ObjectMapper json;

    @FunctionalInterface
    public interface StreamConsumer<T> {
        T accept(ResolvedStream stream);
    }

    public static final class ResolvedStream {
        public final String suggestedTitle;
        public final String sourceName;
        public final InputStream input;
        public final long contentLength;

        public ResolvedStream(String suggestedTitle, String sourceName, InputStream input, long contentLength) {
            this.suggestedTitle = suggestedTitle;
            this.sourceName = sourceName;
            this.input = input;
            this.contentLength = contentLength;
        }
    }

    public <T> T fetch(String rawUrl, StreamConsumer<T> consumer) {
        URI initial = parseAndValidateUrl(rawUrl);
        try (CloseableHttpClient client = buildClient()) {
            URI target = initial;
            String host = lowerHost(target);
            if ("b23.tv".equals(host)) {
                target = resolveRedirectTarget(client, target);
                host = lowerHost(target);
            }

            if (isBilibiliVideoHost(host)) {
                return fetchBilibili(client, target, consumer);
            }
            return fetchDirect(client, target, null, null, consumer);
        } catch (ObjectiveException e) {
            throw e;
        } catch (AiEndpointPolicy.NonPublicAddressException e) {
            throw new VideoServiceFailure(400, "禁止抓取内网或本机视频地址", "VIDEO_NON_PUBLIC_URL");
        } catch (IOException e) {
            throw new ObjectiveException(502, "视频链接抓取失败，请检查链接是否可公开访问");
        }
    }

    private <T> T fetchBilibili(CloseableHttpClient client, URI videoUri, StreamConsumer<T> consumer) throws IOException {
        String path = videoUri.getRawPath() == null ? "" : videoUri.getRawPath();
        String bvid = extractGroup(BVID_PATTERN, path);
        String aid = bvid == null ? extractGroup(AID_PATTERN, path) : null;
        if (bvid == null && aid == null) {
            throw new ObjectiveException(400, "无法识别 B 站视频 BV/av 号，请粘贴完整的视频链接");
        }
        int pageNum = extractPageNumber(videoUri.getRawQuery());

        String viewUrl = bvid != null
                ? "https://api.bilibili.com/x/web-interface/view?bvid=" + bvid
                : "https://api.bilibili.com/x/web-interface/view?aid=" + aid;
        JsonNode viewRoot = fetchJson(client, URI.create(viewUrl), "https://www.bilibili.com/");
        int viewCode = viewRoot.path("code").asInt(-1);
        if (viewCode != 0) {
            if (viewCode == -412 || viewCode == -352 || viewCode == -403) {
                throw new VideoServiceFailure(403, "视频平台拒绝直抓（风控或权限限制），请改用本地上传或直链", "VIDEO_PLATFORM_BLOCKED");
            }
            throw new ObjectiveException(400, "B 站视频不存在或不可公开访问");
        }
        JsonNode data = viewRoot.path("data");
        String resolvedBvid = data.path("bvid").asText(bvid == null ? "" : bvid);
        String title = data.path("title").asText("").trim();
        long cid = data.path("cid").asLong(0L);
        long duration = data.path("duration").asLong(0L);

        JsonNode pages = data.path("pages");
        if (pages.isArray() && pages.size() > 0) {
            int idx = Math.max(0, Math.min(pageNum - 1, pages.size() - 1));
            JsonNode pageNode = pages.get(idx);
            long pageCid = pageNode.path("cid").asLong(0L);
            if (pageCid > 0) {
                cid = pageCid;
            }
            long pageDuration = pageNode.path("duration").asLong(0L);
            if (pageDuration > 0) {
                duration = pageDuration;
            }
            String partTitle = pageNode.path("part").asText("").trim();
            if (pages.size() > 1 && !partTitle.isEmpty()) {
                title = title.isEmpty() ? partTitle : title + " - P" + (idx + 1) + " " + partTitle;
            }
        }
        if (cid <= 0) {
            throw new ObjectiveException(400, "未能获取 B 站视频分 P 信息");
        }
        if (duration > MAX_DURATION_SECONDS) {
            throw new ObjectiveException(400, "视频超过 2 小时，请拆分或选择较短分 P");
        }

        String playUrl = "https://api.bilibili.com/x/player/playurl?bvid=" + resolvedBvid
                + "&cid=" + cid + "&qn=64&fnval=1&platform=html5&high_quality=1";
        JsonNode playRoot = fetchJson(client, URI.create(playUrl), "https://www.bilibili.com/video/" + resolvedBvid);
        if (playRoot.path("code").asInt(-1) != 0) {
            throw new ObjectiveException(502, "未能获取 B 站播放流地址，请稍后重试或改用本地上传");
        }
        JsonNode durl = playRoot.path("data").path("durl");
        if (!durl.isArray() || durl.size() == 0) {
            throw new ObjectiveException(502, "该 B 站视频不支持直接抓取（可能是大会员/版权受限视频），请改用本地上传");
        }
        String streamUrl = durl.get(0).path("url").asText("");
        if (streamUrl.isEmpty()) {
            throw new ObjectiveException(502, "未能解析到有效的 B 站视频流地址");
        }

        URI mediaUri = parseAndValidateUrl(streamUrl);
        String safeFileName = sanitizeFileName((resolvedBvid.isEmpty() ? "bilibili-video" : resolvedBvid) + ".mp4", ".mp4");
        return fetchDirect(client, mediaUri, "https://www.bilibili.com/", title, safeFileName, consumer);
    }

    private <T> T fetchDirect(CloseableHttpClient client, URI startUri, String referer,
                              String suggestedTitle, StreamConsumer<T> consumer) throws IOException {
        return fetchDirect(client, startUri, referer, suggestedTitle, null, consumer);
    }

    private <T> T fetchDirect(CloseableHttpClient client, URI startUri, String referer,
                              String suggestedTitle, String forcedFileName, StreamConsumer<T> consumer) throws IOException {
        URI current = startUri;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            HttpGet get = new HttpGet(current);
            get.setHeader("User-Agent", USER_AGENT);
            if (referer != null) {
                get.setHeader("Referer", referer);
            }
            CloseableHttpResponse response = client.execute(get);
            int status = response.getStatusLine().getStatusCode();
            if (isRedirect(status)) {
                Header location = response.getFirstHeader("Location");
                get.abort();
                response.close();
                if (location == null || location.getValue() == null || location.getValue().trim().isEmpty()) {
                    throw new ObjectiveException(502, "视频链接重定向地址无效");
                }
                current = resolveLocation(current, location.getValue().trim());
                continue;
            }
            try {
                if (status == 403 || status == 412 || status == 451) {
                    get.abort();
                    throw new VideoServiceFailure(403, "视频平台拒绝直抓（风控或权限限制），请改用本地上传或直链", "VIDEO_PLATFORM_BLOCKED");
                }
                if (status == 429) {
                    get.abort();
                    throw new VideoServiceFailure(429, "视频平台请求过于频繁，请稍后重试", "VIDEO_DOWNLOAD_FAILED");
                }
                if (status < 200 || status >= 300) {
                    get.abort();
                    throw new ObjectiveException(502, "视频链接返回异常状态码 (" + status + ")");
                }
                HttpEntity entity = response.getEntity();
                if (entity == null) {
                    get.abort();
                    throw new ObjectiveException(502, "视频链接未返回文件内容");
                }
                long contentLength = entity.getContentLength();
                if (contentLength > VideoTranscript.MAX_BYTES) {
                    get.abort();
                    throw new ObjectiveException(413, "视频文件最多 1 GiB");
                }
                String contentType = entity.getContentType() == null ? "" : entity.getContentType().getValue().toLowerCase(Locale.ROOT);
                if (contentType.startsWith("text/html")) {
                    get.abort();
                    throw new ObjectiveException(400, "该链接返回的是网页而非视频文件；目前支持 B 站视频链接或 MP4/WebM 直链");
                }
                String ext = contentType.contains("webm") ? ".webm" : ".mp4";
                String sourceName = forcedFileName != null ? forcedFileName : inferFileName(current, ext);
                String fallbackTitle = suggestedTitle != null && !suggestedTitle.trim().isEmpty()
                        ? suggestedTitle.trim()
                        : stripExtension(sourceName);
                try (InputStream stream = entity.getContent()) {
                    return consumer.accept(new ResolvedStream(fallbackTitle, sourceName, stream, contentLength));
                } catch (RuntimeException | Error e) {
                    get.abort();
                    throw e;
                }
            } finally {
                response.close();
            }
        }
        throw new ObjectiveException(400, "视频链接重定向次数过多");
    }

    private URI resolveRedirectTarget(CloseableHttpClient client, URI shortUri) throws IOException {
        URI current = shortUri;
        for (int hop = 0; hop < MAX_REDIRECTS; hop++) {
            HttpGet get = new HttpGet(current);
            get.setHeader("User-Agent", USER_AGENT);
            try (CloseableHttpResponse response = client.execute(get)) {
                int status = response.getStatusLine().getStatusCode();
                if (isRedirect(status)) {
                    Header location = response.getFirstHeader("Location");
                    get.abort();
                    if (location == null || location.getValue() == null || location.getValue().trim().isEmpty()) {
                        break;
                    }
                    current = resolveLocation(current, location.getValue().trim());
                    if (isBilibiliVideoHost(lowerHost(current))) {
                        return current;
                    }
                    continue;
                }
                get.abort();
                return current;
            }
        }
        return current;
    }

    private JsonNode fetchJson(CloseableHttpClient client, URI uri, String referer) throws IOException {
        parseAndValidateUrl(uri.toString());
        HttpGet get = new HttpGet(uri);
        get.setHeader("User-Agent", USER_AGENT);
        get.setHeader("Accept", "application/json");
        if (referer != null) {
            get.setHeader("Referer", referer);
        }
        try (CloseableHttpResponse response = client.execute(get)) {
            int status = response.getStatusLine().getStatusCode();
            HttpEntity entity = response.getEntity();
            String body = entity == null ? "" : EntityUtils.toString(entity, StandardCharsets.UTF_8);
            if (status == 403 || status == 412 || status == 451) {
                throw new VideoServiceFailure(403, "视频平台拒绝直抓（风控或权限限制），请改用本地上传或直链", "VIDEO_PLATFORM_BLOCKED");
            }
            if (status == 429) {
                throw new VideoServiceFailure(429, "视频平台请求过于频繁，请稍后重试", "VIDEO_DOWNLOAD_FAILED");
            }
            if (status < 200 || status >= 300) {
                throw new ObjectiveException(502, "视频平台元数据请求失败 (" + status + ")");
            }
            return json.readTree(body);
        }
    }

    private CloseableHttpClient buildClient() {
        RequestConfig config = RequestConfig.custom()
                .setConnectTimeout(CONNECT_TIMEOUT_MS)
                .setConnectionRequestTimeout(CONNECT_TIMEOUT_MS)
                .setSocketTimeout(SOCKET_TIMEOUT_MS)
                .setRedirectsEnabled(false)
                .build();
        return HttpClients.custom()
                .setDefaultRequestConfig(config)
                .setDnsResolver(endpoints::resolve)
                .disableRedirectHandling()
                .disableCookieManagement()
                .build();
    }

    static URI parseAndValidateUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty() || rawUrl.trim().length() > MAX_URL_LENGTH) {
            throw new ObjectiveException(400, "请输入有效的 HTTP/HTTPS 视频链接");
        }
        try {
            URI uri = new URI(rawUrl.trim());
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost();
            int port = uri.getPort();
            if ((!"http".equals(scheme) && !"https".equals(scheme))
                    || host == null || host.isEmpty()
                    || uri.getUserInfo() != null
                    || host.endsWith(".")
                    || host.startsWith("[")
                    || host.indexOf(':') >= 0
                    || !host.contains(".")
                    || host.toLowerCase(Locale.ROOT).endsWith(".localhost")
                    || (port != -1 && port != 80 && port != 443)) {
                throw new ObjectiveException(400, "仅支持公网 HTTP/HTTPS 视频链接（标准 80/443 端口）");
            }
            return uri;
        } catch (URISyntaxException e) {
            throw new ObjectiveException(400, "视频链接格式无效，请检查后重试");
        }
    }

    static boolean isBilibiliVideoHost(String host) {
        return "www.bilibili.com".equals(host) || "bilibili.com".equals(host) || "m.bilibili.com".equals(host);
    }

    static int extractPageNumber(String rawQuery) {
        if (rawQuery == null || rawQuery.isEmpty()) {
            return 1;
        }
        String matched = extractGroup(PAGE_PATTERN, rawQuery);
        if (matched == null) {
            return 1;
        }
        try {
            int p = Integer.parseInt(matched);
            return p >= 1 ? p : 1;
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    static String inferFileName(URI uri, String defaultExt) {
        String rawPath = uri.getRawPath();
        String base = "";
        if (rawPath != null && !rawPath.isEmpty()) {
            int slash = rawPath.lastIndexOf('/');
            String tail = slash >= 0 ? rawPath.substring(slash + 1) : rawPath;
            try {
                base = URLDecoder.decode(tail, "UTF-8");
            } catch (IllegalArgumentException | UnsupportedEncodingException ignored) {
                base = tail;
            }
        }
        return sanitizeFileName(base, defaultExt);
    }

    private static URI resolveLocation(URI current, String location) {
        try {
            return parseAndValidateUrl(current.resolve(location).toString());
        } catch (IllegalArgumentException e) {
            throw new ObjectiveException(502, "视频链接重定向地址无效");
        }
    }

    static String truncateCodePoints(String text, int maxCodePoints) {
        if (text == null || maxCodePoints <= 0) {
            return "";
        }
        if (text.codePointCount(0, text.length()) <= maxCodePoints) {
            return text;
        }
        int endIndex = text.offsetByCodePoints(0, maxCodePoints);
        return text.substring(0, endIndex);
    }

    static String sanitizeFileName(String candidate, String defaultExt) {
        String ext = ".webm".equalsIgnoreCase(defaultExt) ? ".webm" : ".mp4";
        String cleaned = candidate == null ? "" : candidate.replaceAll("[\\p{Cntrl}/\\\\]", "_").trim();
        if (cleaned.toLowerCase(Locale.ROOT).endsWith(".mp4")) {
            ext = ".mp4";
            cleaned = cleaned.substring(0, cleaned.length() - 4);
        } else if (cleaned.toLowerCase(Locale.ROOT).endsWith(".webm")) {
            ext = ".webm";
            cleaned = cleaned.substring(0, cleaned.length() - 5);
        }
        if (cleaned.isEmpty()) {
            cleaned = "remote-video";
        }
        int maxStem = 200 - ext.length();
        cleaned = truncateCodePoints(cleaned, maxStem);
        return cleaned + ext;
    }

    private static String stripExtension(String fileName) {
        if (fileName == null) {
            return "";
        }
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".mp4")) {
            return fileName.substring(0, fileName.length() - 4);
        }
        if (lower.endsWith(".webm")) {
            return fileName.substring(0, fileName.length() - 5);
        }
        return fileName;
    }

    private static boolean isRedirect(int status) {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    private static String lowerHost(URI uri) {
        return uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
    }

    private static String extractGroup(Pattern pattern, String input) {
        if (input == null) {
            return null;
        }
        Matcher m = pattern.matcher(input);
        return m.find() ? m.group(1) : null;
    }
}
