package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.http.Header;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Import a public subtitle track from the selected part of a Bilibili video. */
@Component
public class BilibiliLectureManager {
    private static final Pattern VIDEO = Pattern.compile("^/video/(BV[0-9A-Za-z]{10}|av[1-9][0-9]{0,15})/?$");
    private static final String API = "https://api.bilibili.com";
    private final ObjectMapper json = new ObjectMapper();

    private static ObjectiveException invalidLink() {
        return new ObjectiveException(400, "请输入 B 站视频页链接或 b23.tv 分享链接");
    }

    private static URI https(String value) {
        if (value == null || value.length() > 2048) throw invalidLink();
        try {
            URI uri = URI.create(value.trim());
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                    || uri.getRawUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 443)) throw invalidLink();
            return uri;
        } catch (IllegalArgumentException e) { throw invalidLink(); }
    }

    private static ObjectiveException unavailable() {
        return new ObjectiveException(502, "B 站暂未提供可读取的公开字幕。可以附上这节课的 SRT / VTT 字幕，或上传视频进行本地转写。");
    }

    // All request destinations below are derived from fixed platform endpoints or verified hosts.
    protected byte[] read(URI uri, boolean redirectOnly) {
        RequestConfig config = RequestConfig.custom().setConnectTimeout(5000).setSocketTimeout(8000).setConnectionRequestTimeout(2000).build();
        HttpGet get = new HttpGet(uri);
        get.setHeader("Referer", "https://www.bilibili.com/");
        try (CloseableHttpClient client = HttpClients.custom().disableRedirectHandling().disableCookieManagement()
                     .disableAutomaticRetries().setDefaultRequestConfig(config).setUserAgent("CDUTETC-OJ/1.0").build();
             CloseableHttpResponse response = client.execute(get)) {
            int status = response.getStatusLine().getStatusCode();
            if (redirectOnly) {
                Header target = response.getFirstHeader("Location");
                if (status < 300 || status >= 400 || target == null || target.getValue().length() > 2048) throw invalidLink();
                return target.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            }
            if (status != 200 || response.getEntity() == null) throw unavailable();
            try (InputStream in = response.getEntity().getContent(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    if (out.size() + n > 4 * 1024 * 1024) throw new ObjectiveException(413, "视频字幕太长，请按分 P 导入");
                    out.write(buffer, 0, n);
                }
                return out.toByteArray();
            }
        } catch (IOException e) { throw unavailable(); }
    }

    private JsonNode readJson(URI uri) {
        try {
            JsonNode obj = json.readTree(read(uri, false));
            if (obj == null || !obj.isObject()) throw unavailable();
            return obj;
        } catch (IOException e) { throw unavailable(); }
    }

    private JsonNode apiData(String path) {
        JsonNode obj = readJson(URI.create(API + path));
        if (!obj.path("code").isIntegralNumber() || obj.path("code").asInt() != 0 || !obj.path("data").isObject()) throw unavailable();
        return obj.get("data");
    }

    private int part(URI url) {
        int part = 1;
        boolean seen = false;
        for (String parameter : Optional.ofNullable(url.getRawQuery()).orElse("").split("&")) {
            if (!parameter.startsWith("p=")) continue;
            String value = parameter.substring(2);
            if (seen || !value.matches("[1-9][0-9]{0,3}")) throw invalidLink();
            part = Integer.parseInt(value);
            seen = true;
        }
        return part;
    }

    private URI subtitle(JsonNode tracks) {
        URI best = null;
        int bestPriority = Integer.MAX_VALUE;
        for (JsonNode track : tracks) {
            String link = track.path("subtitle_url").asText("");
            if (link.startsWith("//")) link = "https:" + link;
            if (link.isEmpty()) continue;
            URI uri;
            try { uri = https(link); } catch (ObjectiveException e) { continue; }
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            if (!(host.equals("aisubtitle.hdslb.com") || host.matches("i[0-9]+\\.hdslb\\.com"))) continue;
            String lang = track.path("lan").asText("");
            int priority = lang.startsWith("zh") ? 0 : lang.equals("ai-zh") ? 1 : 2;
            if (priority < bestPriority) { best = uri; bestPriority = priority; }
        }
        return best;
    }

    public Map<String, Object> preview(String link) {
        URI uri = https(link);
        if ("b23.tv".equalsIgnoreCase(uri.getHost())) {
            if (!uri.getRawPath().matches("/[0-9A-Za-z]{1,24}/?")) throw invalidLink();
            uri = https(new String(read(URI.create("https://b23.tv" + uri.getRawPath()), true), java.nio.charset.StandardCharsets.UTF_8));
        }
        if (!Arrays.asList("www.bilibili.com", "bilibili.com", "m.bilibili.com").contains(uri.getHost().toLowerCase(Locale.ROOT))) throw invalidLink();
        Matcher video = VIDEO.matcher(uri.getRawPath());
        if (!video.matches()) throw invalidLink();
        String id = video.group(1);
        int part = part(uri);
        JsonNode view = apiData("/x/web-interface/view?" + (id.startsWith("av") ? "aid=" + id.substring(2) : "bvid=" + id));
        String bvid = view.path("bvid").asText("");
        if (!bvid.matches("BV[0-9A-Za-z]{10}") || (id.startsWith("BV") ? !id.equals(bvid) : !id.substring(2).equals(view.path("aid").asText()))) throw unavailable();
        JsonNode pages = view.path("pages");
        if (!pages.isArray() || part > pages.size()) throw new ObjectiveException(400, "这个视频没有所选分 P");
        JsonNode page = pages.get(part - 1);
        long cid = page.path("cid").asLong(0);
        if (page.path("page").asInt() != part || cid <= 0) throw unavailable();
        URI captions = part == 1 ? subtitle(view.path("subtitle").path("list")) : null;
        if (captions == null) {
            JsonNode player = apiData("/x/player/wbi/v2?bvid=" + bvid + "&cid=" + cid);
            if (player.path("cid").asLong(0) != cid || !bvid.equals(player.path("bvid").asText())) throw unavailable();
            captions = subtitle(player.path("subtitle").path("subtitles"));
        }
        if (captions == null) throw unavailable();
        JsonNode cues = readJson(captions).path("body");
        if (!cues.isArray() || cues.size() == 0 || cues.size() > 20000) throw unavailable();
        List<Map<String,Object>> segments = new ArrayList<>();
        int length = 0;
        for (JsonNode cue : cues) {
            String words = cue.path("content").asText("").trim();
            if (!cue.path("from").isNumber() || !cue.path("to").isNumber() || words.isEmpty()) continue;
            double start = cue.get("from").asDouble(), end = cue.get("to").asDouble();
            if (!Double.isFinite(start) || !Double.isFinite(end) || start < 0 || end < start || end > 86400) throw unavailable();
            length += words.codePointCount(0,words.length());
            if (length > KnowledgeLimits.TEXT_CHARACTERS) throw new ObjectiveException(413, "字幕超过 20 万字，请按分 P 导入");
            Map<String,Object> segment = new LinkedHashMap<>();
            segment.put("start", start); segment.put("text", words); segments.add(segment);
        }
        if (segments.isEmpty()) throw unavailable();
        String title = view.path("title").asText("");
        if (pages.size() > 1) title += " · P" + part + " " + page.path("part").asText("");
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("title", title); result.put("url", "https://www.bilibili.com/video/" + bvid + "/" + (part == 1 ? "" : "?p=" + part));
        result.put("segments", segments);
        return result;
    }
}
