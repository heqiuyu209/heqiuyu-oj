package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.entity.ContentType;
import org.apache.http.entity.StringEntity;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.pojo.dto.AiDTO;

import javax.annotation.PreDestroy;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.concurrent.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class AiIntentRouter {
    private static final Logger LOG = LoggerFactory.getLogger(AiIntentRouter.class);
    private static final int TIMEOUT_MS = 12000;
    private static final int MAX_REPLY_BYTES = 16384;
    private static final Pattern NEGATE_CODE = Pattern.compile("(?:不要|先不|别|不用|暂不).{0,6}(?:看|分析|读|查).{0,6}(?:代码|提交)");
    private static final Pattern SUBMISSION_CUE = Pattern.compile("上次交|刚提交|刚才交|提交\\s*(?:编号|ID|[#＃])|超时|TLE|WA|RE|MLE|CE|判题|评测|Wrong Answer|Time Limit", Pattern.CASE_INSENSITIVE);
    private static final Pattern KNOWLEDGE_CUE = Pattern.compile("讲义|知识库|课程资料|课件|站内资料|资料里|教程");
    private static final Pattern KNOWLEDGE_TOPIC = Pattern.compile("(?:讲过|介绍过|关于|查找|查一下|搜一下)\\s*([\\p{L}\\p{N} +._-]{1,80})");
    private static final Pattern LEARNING_CUE = Pattern.compile("先学什么|先掌握|补学|补知识|学习顺序|前置知识|先修|需要哪些知识|从哪开始学|先看什么");
    private static final Pattern EDITOR_CUE = Pattern.compile("代码|写法|报错|不对|对不上|差了一点|哪里漏|哪错|为什么错|只打印|跑出|帮我看|看看我|bug|调试|试跑|写完了|哪里有问题", Pattern.CASE_INSENSITIVE);
    private static final Pattern HINT_CUE = Pattern.compile("提示|下一步思路|给个思路|点拨|卡住");
    private static final Pattern STATEMENT_CUE = Pattern.compile("题意|读题|理解题|输入|输出|样例|题目意思|什么意思|第二个数|第[一二三四五1-5]个");
    private static final Pattern COMPARE_CUE = Pattern.compile("比较|对比|区别|优缺点|哪个更好|两种解法");
    private static final Pattern START_CUE = Pattern.compile("怎么做|怎么入手|怎么写|开始解题|如何做|思路是什么");
    private static final Pattern EXPLANATION_CUE = Pattern.compile("为什么能|原理|复杂度|解释|证明|算法");
    private static final String INSTRUCTION =
            "你是在线编程题助教的请求分流器。根据当前用户请求选择一个任务。明确要求复盘交上去的评测才选诊断本人提交。"
            + "分析写法、报错、输出或结果不符都属于诊断当前代码，有代码时短问题也可指向当前代码。理解输入输出和样例是理解题意。"
            + "想知道学习顺序是补学知识。lookupTopic 仅给查找讲义使用，其他任务填写空字符串。";

    private final ObjectMapper json;
    private final URI endpoint;
    private final String model;
    private final Semaphore capacity = new Semaphore(2);
    private final ScheduledExecutorService deadlines = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "ai-intent-deadline");
        thread.setDaemon(true);
        return thread;
    });
    private final CloseableHttpClient client = HttpClients.custom().setMaxConnTotal(2)
            .setMaxConnPerRoute(2).disableAutomaticRetries().disableRedirectHandling().disableCookieManagement()
            .setDefaultRequestConfig(RequestConfig.custom().setConnectionRequestTimeout(200)
                    .setConnectTimeout(1000).setSocketTimeout(TIMEOUT_MS).build()).build();

    @Autowired public AiIntentRouter(ObjectMapper json, @Value("${hoj.ai.intent.url:}") String origin,
                                    @Value("${hoj.ai.intent.model:qwen2.5:1.5b}") String model) {
        this.json = json;
        this.endpoint = origin.trim().isEmpty() ? null : endpoint(origin.trim());
        if (!model.matches("[A-Za-z0-9][A-Za-z0-9._:/-]{0,119}"))
            throw new IllegalArgumentException("Invalid site intent model");
        this.model = model;
    }

    boolean configured() { return endpoint != null; }

    static final class Decision {
        final AiTutoringIntent intent;
        final String lookupTopic;
        final boolean fallback;
        Decision(AiTutoringIntent intent, String lookupTopic) {
            this(intent, lookupTopic, false);
        }
        Decision(AiTutoringIntent intent, String lookupTopic, boolean fallback) {
            this.intent = intent;
            this.lookupTopic = lookupTopic;
            this.fallback = fallback;
        }
    }

    Decision classify(AiDTO.Chat chat) {
        if (!configured()) return classifyByRule(chat);
        try {
            return classifyRemote(chat);
        } catch (ObjectiveException e) {
            LOG.warn("Site intent model unavailable (status {}), falling back to deterministic rule router", e.getStatus());
            return classifyByRule(chat);
        }
    }

    private Decision classifyRemote(AiDTO.Chat chat) {
        if (!capacity.tryAcquire()) throw new ObjectiveException(429, "助教意图判断繁忙，请稍后重试");
        HttpPost request = new HttpPost(endpoint);
        ScheduledFuture<?> deadline = deadlines.schedule(request::abort, TIMEOUT_MS, TimeUnit.MILLISECONDS);
        try {
            request.setEntity(new StringEntity(json.writeValueAsString(payload(chat)), ContentType.APPLICATION_JSON));
            try (CloseableHttpResponse response = client.execute(request)) {
                int status = response.getStatusLine().getStatusCode();
                if (status == 429) throw new ObjectiveException(429, "助教意图判断繁忙，请稍后重试");
                if (status != 200 || response.getEntity() == null) throw unavailable();
                JsonNode root;
                try (InputStream input = response.getEntity().getContent()) {
                    root = json.readTree(read(input));
                }
                if (root == null || !root.path("done").asBoolean(false)
                        || "length".equals(root.path("done_reason").asText()) || !root.path("message").path("content").isTextual())
                    throw unavailable();
                return decision(root.path("message").path("content").asText());
            }
        } catch (SocketTimeoutException e) {
            throw new ObjectiveException(504, "意图判断超时，请重新发送");
        } catch (IOException e) {
            if (request.isAborted()) throw new ObjectiveException(504, "意图判断超时，请重新发送");
            throw unavailable();
        } finally {
            deadline.cancel(false);
            capacity.release();
        }
    }

    Decision classifyByRule(AiDTO.Chat chat) {
        List<AiDTO.Message> messages = chat == null ? null : chat.getMessages();
        String raw = (messages == null || messages.isEmpty() || messages.get(messages.size() - 1).getContent() == null)
                ? "" : messages.get(messages.size() - 1).getContent();
        String text = AiTutoringIntent.prose(raw);
        boolean negateCode = NEGATE_CODE.matcher(text).find();
        if (!negateCode && SUBMISSION_CUE.matcher(text).find()) {
            return new Decision(AiTutoringIntent.SUBMISSION, "", true);
        }
        if (KNOWLEDGE_CUE.matcher(text).find()) {
            return new Decision(AiTutoringIntent.KNOWLEDGE, extractKnowledgeTopic(text), true);
        }
        if (AiTutoringIntent.STUDY_PROGRESS.matcher(text).find() || LEARNING_CUE.matcher(text).find()) {
            return new Decision(AiTutoringIntent.LEARNING, "", true);
        }
        if (!negateCode && (chat != null && chat.isEditorHasCode() || raw.contains("```"))
                && (EDITOR_CUE.matcher(text).find() || raw.contains("```"))) {
            return new Decision(AiTutoringIntent.EDITOR, "", true);
        }
        if (HINT_CUE.matcher(text).find()) {
            return new Decision(AiTutoringIntent.HINT, "", true);
        }
        if (STATEMENT_CUE.matcher(text).find()) {
            return new Decision(AiTutoringIntent.STATEMENT, "", true);
        }
        if (COMPARE_CUE.matcher(text).find()) {
            return new Decision(AiTutoringIntent.COMPARE, "", true);
        }
        if (START_CUE.matcher(text).find()) {
            return new Decision(AiTutoringIntent.START, "", true);
        }
        if (EXPLANATION_CUE.matcher(text).find()) {
            return new Decision(AiTutoringIntent.EXPLANATION, "", true);
        }
        return new Decision(AiTutoringIntent.GENERAL, "", true);
    }

    private static String extractKnowledgeTopic(String text) {
        Matcher matcher = KNOWLEDGE_TOPIC.matcher(text);
        if (!matcher.find()) return "";
        String candidate = matcher.group(1).replaceAll("[吗呢啊吧呀？?！!。，,]+$", "").trim();
        if (candidate.length() > 80 || !candidate.matches("[\\p{L}\\p{N} +._-]*")) return "";
        return candidate;
    }

    ObjectNode payload(AiDTO.Chat chat) throws IOException {
        ObjectNode body = json.createObjectNode().put("model", model).put("stream", false).put("keep_alive", "15m");
        body.putObject("options").put("temperature", 0).put("num_ctx", 2048).put("num_predict", 96).put("num_thread", 4);
        ObjectNode schema = body.putObject("format").put("type", "object").put("additionalProperties", false);
        ObjectNode props = schema.putObject("properties");
        ArrayNode intents = props.putObject("intent").put("type", "string").putArray("enum");
        for (AiTutoringIntent value : AiTutoringIntent.values()) intents.add(value.label);
        props.putObject("lookupTopic").put("type", "string").put("maxLength", 80);
        schema.putArray("required").add("intent").add("lookupTopic");

        List<AiDTO.Message> messages = chat.getMessages();
        String question = messages.get(messages.size() - 1).getContent();
        ArrayNode recent = json.createArrayNode();
        for (int i = Math.max(0, messages.size() - 3); i < messages.size() - 1; i++) {
            AiDTO.Message message = messages.get(i);
            recent.addObject().put("role", message.getRole()).put("text", excerpt(message.getContent(), 180));
        }
        ArrayNode dialogue = body.putArray("messages");
        dialogue.addObject().put("role", "system").put("content", INSTRUCTION);
        example(dialogue, "我写的这段运行后只打印了一行，帮我看一下", true, AiTutoringIntent.EDITOR, "");
        example(dialogue, "这样还是不行，哪里漏了？", true, AiTutoringIntent.EDITOR, "");
        example(dialogue, "我上次交的那份显示超时", true, AiTutoringIntent.SUBMISSION, "");
        example(dialogue, "读入的第二个数表示什么", true, AiTutoringIntent.STATEMENT, "");
        example(dialogue, "我要先掌握哪些东西", false, AiTutoringIntent.LEARNING, "");
        example(dialogue, "咱们的课程资料哪里介绍过背包", false, AiTutoringIntent.KNOWLEDGE, "背包");
        String current = formatQuestion(excerpt(question, 700), chat.isEditorHasCode());
        if (question.contains("```")) current = "消息内有粘贴的代码。\n" + current;
        if (!recent.isEmpty()) current = "近期对话：" + json.writeValueAsString(recent) + "\n" + current;
        dialogue.addObject().put("role", "user").put("content", current);
        return body;
    }

    private void example(ArrayNode dialogue, String question, boolean hasCode, AiTutoringIntent intent, String topic) throws IOException {
        dialogue.addObject().put("role", "user").put("content", formatQuestion(question, hasCode));
        dialogue.addObject().put("role", "assistant").put("content",
                json.writeValueAsString(json.createObjectNode().put("intent", intent.label).put("lookupTopic", topic)));
    }

    private String formatQuestion(String text, boolean hasCode) {
        return "编辑器：" + (hasCode ? "有现成代码" : "空") + "\n学生问：" + text;
    }

    Decision decision(String response) throws IOException {
        JsonNode value = json.readerFor(JsonNode.class).with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readValue(response);
        if (value == null || !value.isObject() || value.size() != 2 || !value.path("intent").isTextual()
                || !value.path("lookupTopic").isTextual()) throw unavailable();
        String topic = value.path("lookupTopic").asText().trim();
        String label = value.path("intent").asText();
        for (AiTutoringIntent intent : AiTutoringIntent.values()) {
            if (!intent.label.equals(label)) continue;
            boolean usable = intent == AiTutoringIntent.KNOWLEDGE && topic.length() <= 80 && topic.matches("[\\p{L}\\p{N} +._-]*");
            return new Decision(intent, usable ? topic : "");
        }
        throw unavailable();
    }

    private String excerpt(String text, int budget) {
        String value = AiTutoringIntent.prose(text);
        if (value.length() <= budget) return value;
        int end = Character.isHighSurrogate(value.charAt(budget - 1)) ? budget - 1 : budget;
        return value.substring(0, end);
    }

    private byte[] read(InputStream input) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[2048];
        for (int length; (length = input.read(buffer)) != -1; ) {
            if (out.size() + length > MAX_REPLY_BYTES) throw unavailable();
            out.write(buffer, 0, length);
        }
        return out.toByteArray();
    }

    private static URI endpoint(String origin) {
        URI uri = URI.create(origin);
        if (!("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())) || uri.getHost() == null
                || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || !(uri.getPath().isEmpty() || "/".equals(uri.getPath())))
            throw new IllegalArgumentException("Intent service must use a fixed operator-configured origin");
        return uri.resolve("/api/chat");
    }

    private ObjectiveException unavailable() {
        return new ObjectiveException(503, "站内意图判断暂不可用，请稍后重试");
    }

    @PreDestroy public void close() throws IOException {
        deadlines.shutdownNow();
        client.close();
    }
}
