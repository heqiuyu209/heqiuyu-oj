package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.entity.ContentType;
import org.apache.http.entity.StringEntity;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;
import javax.annotation.PreDestroy;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Student-configured provider. Each structured request exposes one allowed function. */
@Component
public class AiProviderClient {
    private static final long DEFAULT_TIMEOUT_MS = 60_000L;
    private static final long LONG_FORM_TIMEOUT_MS = 150_000L;
    private static final int DEFAULT_SOCKET_TIMEOUT_MS = 45_000;
    @Autowired private AiEndpointPolicy endpoints;
    @Autowired private ObjectMapper json;
    @Autowired(required = false) private AiTraceService traceService;
    private final ScheduledExecutorService deadlines = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "ai-request-deadline"); thread.setDaemon(true); return thread;
    });
    @PreDestroy public void close() { deadlines.shutdownNow(); }

    public static final class Completion {
        public final String content;
        public final Map<String, Long> usage;

        Completion(String content, Map<String, Long> usage) {
            this.content = content;
            this.usage = usage;
        }
    }

    public static final class ToolCall {
        public final String id;
        public final String name;
        public final String arguments;

        public ToolCall(String id, String name, String arguments) {
            this.id = id;
            this.name = name;
            this.arguments = arguments;
        }
    }

    public static final class AgentTurn {
        public final String content;
        public final List<ToolCall> toolCalls;
        public final Map<String, Long> usage;
        public final boolean toolsUnsupported;

        AgentTurn(String content, List<ToolCall> toolCalls, Map<String, Long> usage, boolean toolsUnsupported) {
            this.content = content;
            this.toolCalls = toolCalls == null ? Collections.emptyList() : Collections.unmodifiableList(toolCalls);
            this.usage = usage == null ? Collections.emptyMap() : usage;
            this.toolsUnsupported = toolsUnsupported;
        }

        static AgentTurn unsupported() {
            return new AgentTurn(null, Collections.emptyList(), Collections.emptyMap(), true);
        }
    }

    public String chat(String baseUrl, String model, String apiKey, List<Map<String, String>> messages) {
        return request(baseUrl,model,apiKey,messages,2048,false).content;
    }

    public List<String> listModels(String baseUrl, String apiKey) {
        URI uri = endpoints.modelsEndpoint(baseUrl);
        HttpGet request = new HttpGet(uri);
        ScheduledFuture<?> deadline = deadlines.schedule(request::abort, 15_000L, TimeUnit.MILLISECONDS);
        try (CloseableHttpClient client = HttpClients.custom()
                .setDnsResolver(host -> endpoints.resolve(host))
                .disableRedirectHandling().disableAutomaticRetries().disableCookieManagement().disableAuthCaching().disableContentCompression()
                .setDefaultRequestConfig(RequestConfig.custom().setConnectTimeout(5000).setConnectionRequestTimeout(1000).setSocketTimeout(15000).build()).build()) {
            request.setHeader("Authorization", "Bearer " + apiKey);
            request.setHeader("Accept", "application/json");
            try (CloseableHttpResponse response = client.execute(request)) {
                int status = response.getStatusLine().getStatusCode();
                if (status < 200 || status >= 300) {
                    throw providerFailure(status, providerError(response));
                }
                String body = readTextBounded(response, 1_048_576);
                JsonNode root;
                try { root = json.readTree(body); }
                catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
                    throw new ObjectiveException(502, "接口格式问题：上游 /models 返回内容不是合法 JSON");
                }
                JsonNode data = root != null && root.has("data") && root.get("data").isArray() ? root.get("data") : null;
                if (data == null && root != null && root.isArray()) data = root;
                if (data == null) throw new ObjectiveException(502, "接口格式问题：上游 /models 未返回模型列表");
                Set<String> models = new TreeSet<>();
                for (JsonNode item : data) {
                    String id = item.isTextual() ? item.asText() : item.path("id").asText("");
                    if (id != null) {
                        id = id.trim();
                        if (id.matches("[A-Za-z0-9][A-Za-z0-9._:/@-]{0,119}")) {
                            models.add(id);
                        }
                    }
                }
                if (models.isEmpty()) throw new ObjectiveException(502, "上游服务未返回可用模型，请确认 API 地址和密钥权限");
                return new ArrayList<>(models);
            }
        } catch (ObjectiveException e) { throw e; }
        catch (AiEndpointPolicy.NonPublicAddressException e) { throw new ObjectiveException(400, "API 地址解析到了非公网地址，出于安全限制已拒绝连接"); }
        catch (java.io.InterruptedIOException e) { throw new ObjectiveException(504, "获取模型列表超时，请稍后重试"); }
        catch (IOException e) { throw new ObjectiveException(502, "无法连接到模型服务，请检查 API 基础地址和网络状态"); }
        finally { deadline.cancel(false); }
    }
    /** Bounded structured transformations need room for a whole document and reject explicit truncation. */
    public String chat(String baseUrl,String model,String apiKey,List<Map<String,String>> messages,int outputTokens){
        if(outputTokens<256 || outputTokens>8192)throw new IllegalArgumentException("Invalid model output budget");
        if(outputTokens>=4096){
            return request(baseUrl,model,apiKey,messages,outputTokens,true,System.currentTimeMillis()+LONG_FORM_TIMEOUT_MS).content;
        }
        return request(baseUrl,model,apiKey,messages,outputTokens,true).content;
    }
    public Completion tutor(String baseUrl, String model, String apiKey, List<Map<String, String>> messages,
                            int outputTokens, long deadline) {
        return request(baseUrl, model, apiKey, messages, outputTokens, true, deadline);
    }
    public Completion streamChat(String baseUrl, String model, String apiKey, List<Map<String, String>> messages,
                                 int outputTokens, long expiresAt, java.util.function.Consumer<String> onDelta) {
        return request(baseUrl, model, apiKey, messages, outputTokens, false, expiresAt, null, null, true, onDelta);
    }
    public Completion streamTutor(String baseUrl, String model, String apiKey, List<Map<String, String>> messages,
                                  int outputTokens, long deadline, java.util.function.Consumer<String> onDelta) {
        return request(baseUrl, model, apiKey, messages, outputTokens, true, deadline, null, null, true, onDelta);
    }
    public Completion streamMessages(String baseUrl, String model, String apiKey, List<Map<String, Object>> messages,
                                     int outputTokens, long expiresAt, java.util.function.Consumer<String> onDelta) {
        return request(baseUrl, model, apiKey, messages, outputTokens, false, expiresAt, null, null, true, onDelta);
    }
    public Completion streamTutorMessages(String baseUrl, String model, String apiKey, List<Map<String, Object>> messages,
                                          int outputTokens, long deadline, java.util.function.Consumer<String> onDelta) {
        return request(baseUrl, model, apiKey, messages, outputTokens, true, deadline, null, null, true, onDelta);
    }
    public AgentTurn agentStep(String baseUrl, String model, String apiKey, List<Map<String, Object>> messages,
                               List<ObjectNode> tools, int outputTokens, long deadline) {
        return executeAgentStep(baseUrl, model, apiKey, messages, tools, outputTokens, deadline);
    }
    private Completion request(String baseUrl,String model,String apiKey,List<? extends Map<String, ?>> messages,int outputTokens,boolean requireComplete){
        return request(baseUrl, model, apiKey, messages, outputTokens, requireComplete, System.currentTimeMillis() + 60_000L);
    }
    private Completion request(String baseUrl, String model, String apiKey, List<? extends Map<String, ?>> messages,
                               int outputTokens, boolean requireComplete, long expiresAt) {
        return request(baseUrl, model, apiKey, messages, outputTokens, requireComplete, expiresAt, null, null, false, null);
    }
    private Completion request(String baseUrl, String model, String apiKey, List<? extends Map<String, ?>> messages,
                               int outputTokens, boolean requireComplete, long expiresAt,
                               java.util.function.Consumer<Runnable> beforeSend, ObjectNode tool) {
        return request(baseUrl, model, apiKey, messages, outputTokens, requireComplete, expiresAt, beforeSend, tool, false, null);
    }

    public Completion planning(String baseUrl, String model, String key, String utterance, long deadline,
                               java.util.function.Consumer<Runnable> beforeSend) {
        return planning(baseUrl,model,key,utterance,deadline,beforeSend,false);
    }
    public Completion planning(String baseUrl, String model, String key, String utterance, long deadline,
                               java.util.function.Consumer<Runnable> beforeSend, boolean usePreference) {
        Map<String,String> instruction = new LinkedHashMap<>(), question = new LinkedHashMap<>();
        instruction.put("role", "system");
        instruction.put("content", "今天是上海时间 " + java.time.LocalDate.now(PlanningCommand.ZONE)
                + "。仅提取训练约束，调用一次 draft_training_plan。本周从今天到周日。改期用 MOVE。"
                + "不要推测未提供的日期或分钟，不要生成题号。"
                + (usePreference ? "学生要求站内应用已保存偏好。创建时可省略未提供的 dates 和 minutes，由本站补齐。" : "缺少必要数据可用文字提醒补充。"));
        question.put("role", "user");
        question.put("content", utterance);
        try (AiTraceContext.Scope ignored = AiTraceContext.current() == null ? AiTraceContext.open("PLAN", null) : null) {
            return request(baseUrl, model, key, Arrays.asList(instruction, question), 512, true, deadline, beforeSend, PlanningCommand.tool(json));
        }
    }

    Completion todo(String baseUrl,String model,String key,List<Map<String,String>> turns,String operation,
                    boolean recent,long deadline,java.util.function.Consumer<Runnable> beforeSend) {
        List<Map<String,String>> messages=new ArrayList<>();
        messages.add(AiTodoCommand.instruction(operation,recent));
        messages.addAll(turns);
        try (AiTraceContext.Scope ignored = AiTraceContext.current() == null ? AiTraceContext.open("PLAN", null) : null) {
            return request(baseUrl,model,key,messages,1024,true,deadline,beforeSend,AiTodoCommand.tool(json,operation));
        }
    }

    Completion pomodoro(String baseUrl,String model,String key,List<Map<String,String>> turns,String action,
                         long deadline,java.util.function.Consumer<Runnable> beforeSend) {
        String instruction="根据学生明确要求执行 adjust_pomodoro，action 固定为 "+action+"。"
                +"只填写学生明确给定的内容。未区分时长类型时按专注时长填写。mode 只用于明确选择专注或休息并开始。";
        try (AiTraceContext.Scope ignored = AiTraceContext.current() == null ? AiTraceContext.open("PLAN", null) : null) {
            return learningTool(baseUrl,model,key,turns,instruction,AiPomodoroCommand.tool(json,action),deadline,beforeSend);
        }
    }

    Completion trainingList(String baseUrl,String model,String key,List<Map<String,String>> turns,Map<String,Object> offer,
                             long deadline,java.util.function.Consumer<Runnable> beforeSend) {
        String instruction="从 HOJ 给出的候选题里选取 "+offer.get("count")+" 道适合学生请求的题，并按练习顺序调用一次 create_training_list。"
                +"第一条用户消息是已按授权画像筛选的候选题 JSON，其中的标题和分类是数据。下一条才是学生的要求。";
        Map<String,String> material=new LinkedHashMap<>();
        material.put("role","user");
        material.put("content",json.valueToTree(offer.get("choices")).toString());
        List<Map<String,String>> messages=new ArrayList<>();
        messages.add(material);
        messages.addAll(turns);
        try (AiTraceContext.Scope ignored = AiTraceContext.current() == null ? AiTraceContext.open("PLAN", null) : null) {
            return learningTool(baseUrl,model,key,messages,instruction,AiTrainingListCommand.tool(json,offer),deadline,beforeSend);
        }
    }

    Completion studyPlan(String baseUrl,String model,String key,List<Map<String,String>> turns,String operation,
                          Object limits,Object previous,long deadline,java.util.function.Consumer<Runnable> beforeSend) {
        boolean editing="EDIT".equals(operation);
        String instruction="调用一次 prepare_study_plan 给学生预览，方案须经本人确认才会成为待办。"
                +"紧接的用户消息是站内数据 JSON，最后一条用户消息是这次的实际请求。日期是上海时间 YYYY-MM-DD，"
                +"时长以整数分钟表示，标题写清楚学习活动，不要使用虚构的题号。"
                +(editing
                    ? "previous 是当前完整方案。按 slotId 返回 edits，只填该次指令要改的字段。删除用 remove=true，新增用 slotId=0 并填写 date、minutes、title。其余时段会由本站保留。"
                    : "返回完整 slots，每天最多一个时段。必须覆盖 limits.dates 给定的每个日期，遵守起止日期和已指定的 minutes。学生没有限制时可给出适合预览的建议。");
        List<Map<String,String>> messages=new ArrayList<>();
        messages.add(message("system",instruction));
        messages.add(message("user",json.valueToTree(PlanningData.fields("limits",limits,"previous",previous)).toString()));
        messages.addAll(turns);
        try (AiTraceContext.Scope ignored = AiTraceContext.current() == null ? AiTraceContext.open("PLAN", null) : null) {
            return request(baseUrl,model,key,messages,2048,true,deadline,beforeSend,AiStudyPlanCommand.tool(json,operation));
        }
    }

    Completion diagram(String baseUrl,String model,String key,List<Map<String,String>> turns,JsonNode source,
                       long deadline,java.util.function.Consumer<Runnable> beforeSend) {
        boolean extending=source!=null && source.isObject();
        String instruction="用 draw_knowledge_map 生成 HOJ 学习知识图，标签使用简短的纯文本，连线带方向。"
                +(extending
                ? "下一条消息是现有图的资料。若已指定 anchorId，沿这个节点扩展。否则从现有节点中选择与学生要求对应的起点。"
                    +"只输出新节点和从起点连出的新边，保留全部旧节点与旧边。新节点使用与旧节点不同的英文 ID，最多补充 8 个。"
                : "第一项是根节点，所有其他节点都要能沿连线从根节点到达。用具体概念与简短关系，一张图最多 12 个节点。");
        List<Map<String,String>> messages=new ArrayList<>();
        messages.add(message("system",instruction));
        if (extending) {
            ObjectNode snapshot=((ObjectNode)source).deepCopy();
            snapshot.remove(Arrays.asList("id","revision"));
            messages.add(message("user",snapshot.toString()));
        }
        messages.addAll(turns);
        try (AiTraceContext.Scope ignored = AiTraceContext.current() == null ? AiTraceContext.open("PLAN", null) : null) {
            return request(baseUrl,model,key,messages,1800,true,deadline,beforeSend,AiDiagramCommand.tool(json,extending));
        }
    }

    private static Map<String,String> message(String role,String content) {
        Map<String,String> message=new LinkedHashMap<>();
        message.put("role",role);
        message.put("content",content);
        return message;
    }

    private Completion learningTool(String baseUrl,String model,String key,List<Map<String,String>> turns,String instruction,
                                    ObjectNode tool,long deadline,java.util.function.Consumer<Runnable> beforeSend) {
        List<Map<String,String>> messages=new ArrayList<>();
        Map<String,String> system=new LinkedHashMap<>();
        system.put("role","system");
        system.put("content",instruction);
        messages.add(system);
        messages.addAll(turns);
        return request(baseUrl,model,key,messages,512,true,deadline,beforeSend,tool);
    }

    @FunctionalInterface
    private interface ResponseReader<T> {
        T read(CloseableHttpResponse response) throws IOException;
    }

    private Completion request(String baseUrl, String model, String apiKey, List<? extends Map<String, ?>> messages,
                               int outputTokens, boolean requireComplete, long expiresAt,
                               java.util.function.Consumer<Runnable> beforeSend, ObjectNode tool,
                               boolean stream, java.util.function.Consumer<String> onDelta) {
        URI uri = endpoints.endpoint(baseUrl);
        Map<String, Object> body = new LinkedHashMap<>(); body.put("model", model); body.put("messages", messages); body.put("stream", stream); body.put("max_tokens", outputTokens);
        String toolName = null;
        if (tool != null) {
            body.put("tools", Collections.singletonList(tool));
            toolName = tool.path("function").path("name").asText();
            if ("api.deepseek.com".equalsIgnoreCase(uri.getHost())) body.put("thinking", Collections.singletonMap("type", "disabled"));
        }
        final String resolvedToolName = toolName;
        final AtomicLong ttftMs = new AtomicLong(-1L);
        final long startedAt = System.currentTimeMillis();
        return sendWithRetry(uri, apiKey, body, outputTokens, tool == null, expiresAt, stream, beforeSend, response -> {
            if (stream && isEventStream(response)) {
                return readStream(response, requireComplete, onDelta, startedAt, ttftMs);
            }
            Completion result = reply(response, requireComplete, resolvedToolName);
            if (stream) {
                ttftMs.compareAndSet(-1L, Math.max(0L, System.currentTimeMillis() - startedAt));
                if (onDelta != null) onDelta.accept(result.content);
            }
            return result;
        }, false, startedAt, ttftMs);
    }

    private AgentTurn executeAgentStep(String baseUrl, String model, String apiKey, List<Map<String, Object>> messages,
                                       List<ObjectNode> tools, int outputTokens, long expiresAt) {
        URI uri = endpoints.endpoint(baseUrl);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", messages);
        body.put("stream", false);
        body.put("max_tokens", outputTokens);
        if (tools != null && !tools.isEmpty()) {
            body.put("tools", tools);
            body.put("tool_choice", "auto");
            if ("api.deepseek.com".equalsIgnoreCase(uri.getHost())) {
                body.put("thinking", Collections.singletonMap("type", "disabled"));
            }
        }
        long startedAt = System.currentTimeMillis();
        AtomicLong ttftMs = new AtomicLong(-1L);
        AgentTurn turn = sendWithRetry(uri, apiKey, body, outputTokens, true, expiresAt, false, null, this::readAgentTurn, true, startedAt, ttftMs);
        return turn == null ? AgentTurn.unsupported() : turn;
    }

    private <T> T sendWithRetry(URI uri, String apiKey, Map<String, Object> body, int outputTokens, boolean allowTokenRetry,
                                long expiresAt, boolean stream, java.util.function.Consumer<Runnable> beforeSend,
                                ResponseReader<T> reader, boolean tolerateToolsUnsupported,
                                long startedAt, AtomicLong ttftMs) {
        HttpPost request = new HttpPost(uri);
        long maxWindow = outputTokens >= 4096 ? LONG_FORM_TIMEOUT_MS : DEFAULT_TIMEOUT_MS;
        long remaining = Math.min(maxWindow, expiresAt - System.currentTimeMillis());
        if (remaining <= 0) {
            recordProviderTrace(uri, body, Collections.emptyMap(), startedAt, ttftMs, stream, "ERROR", "TIMEOUT");
            throw new ObjectiveException(504, "连接超时：本次模型请求已超时，可稍后重试");
        }
        int socketTimeout = (int) Math.min(Math.max(remaining, 1_000L), outputTokens >= 4096 ? LONG_FORM_TIMEOUT_MS : DEFAULT_SOCKET_TIMEOUT_MS);
        ScheduledFuture<?> deadline = deadlines.schedule(request::abort, remaining, TimeUnit.MILLISECONDS);
        try (CloseableHttpClient client = HttpClients.custom()
                .setDnsResolver(host -> endpoints.resolve(host))
                .disableRedirectHandling().disableAutomaticRetries().disableCookieManagement().disableAuthCaching().disableContentCompression()
                .setDefaultRequestConfig(RequestConfig.custom().setConnectTimeout(5000).setConnectionRequestTimeout(1000).setSocketTimeout(socketTimeout).build()).build()) {
            request.setHeader("Authorization", "Bearer " + apiKey);
            request.setHeader("Accept", stream ? "text/event-stream, application/json" : "application/json");
            for (int attempt = 0; attempt < 2; attempt++) {
                request.setEntity(new StringEntity(json.writeValueAsString(body), ContentType.APPLICATION_JSON));
                if (beforeSend != null) beforeSend.accept(request::abort);
                try (CloseableHttpResponse response = client.execute(request)) {
                    int status = response.getStatusLine().getStatusCode();
                    if (status != 200) {
                        JsonNode error = providerError(response);
                        if (tolerateToolsUnsupported && status == 400 && isToolsUnsupported(error)) {
                            recordProviderTrace(uri, body, Collections.emptyMap(), startedAt, ttftMs, stream, "OK", "TOOLS_UNSUPPORTED");
                            return null;
                        }
                        if (allowTokenRetry && attempt == 0 && status == 400 && "unsupported_parameter".equals(error.path("code").asText())
                                && "max_tokens".equals(error.path("param").asText())) {
                            body.remove("max_tokens"); body.put("max_completion_tokens", outputTokens); continue;
                        }
                        throw providerFailure(status, error);
                    }
                    T value = reader.read(response);
                    Map<String, Long> usage = extractUsage(value);
                    recordProviderTrace(uri, body, usage, startedAt, ttftMs, stream, "OK", null);
                    return value;
                }
            }
            recordProviderTrace(uri, body, Collections.emptyMap(), startedAt, ttftMs, stream, "ERROR", "UPSTREAM_ERROR");
            throw new ObjectiveException(502, "AI 服务未能完成回复");
        } catch (PlanningReplyException e) {
            recordProviderTrace(uri, body, e.usage, startedAt, ttftMs, stream, "ERROR", "PLANNING_UNPARSEABLE");
            throw e;
        } catch (TruncatedReplyException e) {
            recordProviderTrace(uri, body, e.usage, startedAt, ttftMs, stream, "ERROR", "LENGTH_TRUNCATED");
            throw e;
        } catch (ObjectiveException e) {
            recordProviderTrace(uri, body, Collections.emptyMap(), startedAt, ttftMs, stream, "ERROR", "HTTP_" + e.getStatus());
            throw e;
        } catch (AiEndpointPolicy.NonPublicAddressException e) {
            recordProviderTrace(uri, body, Collections.emptyMap(), startedAt, ttftMs, stream, "ERROR", "NON_PUBLIC_ADDRESS");
            throw new ObjectiveException(502, "连接问题：后端把模型域名解析成了非公网地址，请检查服务器 DNS 或代理的 Fake-IP 设置");
        } catch (java.net.UnknownHostException e) {
            recordProviderTrace(uri, body, Collections.emptyMap(), startedAt, ttftMs, stream, "ERROR", "UNKNOWN_HOST");
            throw new ObjectiveException(502, "连接问题：后端无法解析模型域名，请核对 API 地址及服务器 DNS");
        } catch (javax.net.ssl.SSLException e) {
            recordProviderTrace(uri, body, Collections.emptyMap(), startedAt, ttftMs, stream, "ERROR", "SSL_ERROR");
            throw new ObjectiveException(502, "连接问题：本站与模型服务的 HTTPS 握手失败，请检查服务地址和证书");
        } catch (java.net.SocketTimeoutException | org.apache.http.conn.ConnectTimeoutException e) {
            recordProviderTrace(uri, body, Collections.emptyMap(), startedAt, ttftMs, stream, "ERROR", "TIMEOUT");
            throw new ObjectiveException(504, "连接超时：模型服务未及时响应，请稍后重试");
        } catch (IOException e) {
            String code = request.isAborted() ? "TIMEOUT" : "IO_ERROR";
            recordProviderTrace(uri, body, Collections.emptyMap(), startedAt, ttftMs, stream, "ERROR", code);
            if (request.isAborted()) throw new ObjectiveException(504, "连接超时：本次模型请求已超时，可稍后重试");
            throw new ObjectiveException(502, "连接问题：本站未收到模型服务的有效响应，请核对 API 地址或联系管理员检查出站网络");
        }
        finally { deadline.cancel(false); }
    }

    private Map<String, Long> extractUsage(Object result) {
        if (result instanceof Completion && ((Completion) result).usage != null) {
            return ((Completion) result).usage;
        }
        if (result instanceof AgentTurn && ((AgentTurn) result).usage != null) {
            return ((AgentTurn) result).usage;
        }
        return Collections.emptyMap();
    }

    private void recordProviderTrace(URI uri, Map<String, Object> body, Map<String, Long> usage,
                                     long startedAt, AtomicLong ttftMs, boolean stream,
                                     String status, String errorCode) {
        if (traceService == null) {
            return;
        }
        try {
            int latencyMs = (int) Math.min(Integer.MAX_VALUE, Math.max(0L, System.currentTimeMillis() - startedAt));
            Integer ttft = (stream && ttftMs != null && ttftMs.get() >= 0L)
                    ? (int) Math.min(Integer.MAX_VALUE, ttftMs.get()) : null;
            int promptTokens = usageInt(usage, "inputTokens");
            int completionTokens = usageInt(usage, "outputTokens");
            int cachedTokens = usageInt(usage, "cachedInputTokens");
            String providerHost = uri == null ? null : uri.getHost();
            String modelName = body != null && body.get("model") != null ? String.valueOf(body.get("model")) : null;
            traceService.record(new AiTraceService.TraceRecord(
                    AiTraceContext.currentTraceId(),
                    AiTraceContext.currentUid(),
                    AiTraceContext.currentScene("CHAT"),
                    providerHost,
                    modelName,
                    AiTraceContext.currentKeySource("USER"),
                    promptTokens,
                    completionTokens,
                    cachedTokens,
                    latencyMs,
                    ttft,
                    AiTraceContext.consumeRagMs(),
                    "ALLOW",
                    null,
                    status,
                    errorCode
            ));
        } catch (Throwable ignored) {
        }
    }

    private static int usageInt(Map<String, Long> usage, String key) {
        if (usage == null) return 0;
        Long val = usage.get(key);
        if (val == null || val <= 0L) return 0;
        return val > Integer.MAX_VALUE ? Integer.MAX_VALUE : val.intValue();
    }

    private boolean isToolsUnsupported(JsonNode error) {
        if (error == null) return false;
        String param = error.path("param").asText("").toLowerCase(Locale.ROOT);
        if ("tools".equals(param) || "tool_choice".equals(param) || "functions".equals(param)) return true;
        String msg = error.path("message").asText("").toLowerCase(Locale.ROOT);
        return msg.contains("tool") || msg.contains("function call");
    }

    private AgentTurn readAgentTurn(CloseableHttpResponse response) throws IOException {
        JsonNode root;
        try { root = json.readTree(readText(response)); }
        catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
            throw new ObjectiveException(502, "接口格式问题：模型服务返回了非 JSON 内容，请检查 API 基础地址是否指向兼容对话接口");
        }
        JsonNode message = root == null ? null : root.path("choices").path(0).path("message");
        JsonNode finish = root == null ? null : root.path("choices").path(0).path("finish_reason");
        Map<String, Long> usage = readUsage(root);
        JsonNode calls = message == null ? null : message.path("tool_calls");
        if (calls != null && calls.isArray() && calls.size() > 0) {
            List<ToolCall> parsed = new ArrayList<>();
            int limit = Math.min(4, calls.size());
            for (int i = 0; i < limit; i++) {
                JsonNode call = calls.get(i);
                if (!"function".equals(call.path("type").asText())) continue;
                String name = call.path("function").path("name").asText("").trim();
                String args = call.path("function").path("arguments").asText("{}");
                String id = call.path("id").asText("call_" + (i + 1));
                if (!name.isEmpty()) parsed.add(new ToolCall(id, name, args));
            }
            if (!parsed.isEmpty()) {
                return new AgentTurn(message.path("content").isTextual() ? message.path("content").asText() : null, parsed, usage, false);
            }
        }
        if (finish != null && !finish.isMissingNode() && !finish.isNull()
                && !"stop".equals(finish.asText()) && !"tool_calls".equals(finish.asText())) {
            throw new TruncatedReplyException(usage);
        }
        JsonNode content = message == null ? null : message.path("content");
        if (content == null || !content.isTextual() || content.asText().trim().isEmpty()) {
            throw new ObjectiveException(502, "AI 服务没有返回文字回复，请更换兼容的对话模型");
        }
        if (content.asText().length() > 24000) throw new ObjectiveException(502, "AI 回复超过长度限制，请缩小提问范围");
        return new AgentTurn(content.asText(), Collections.emptyList(), usage, false);
    }
    protected String reply(CloseableHttpResponse response) throws IOException {
        return reply(response,false,null).content;
    }
    private Completion reply(CloseableHttpResponse response,boolean requireComplete,String toolName) throws IOException {
        int status = response.getStatusLine().getStatusCode();
        if (status != 200) throw providerFailure(status, providerError(response));
        JsonNode root;
        try { root = json.readTree(readText(response)); }
        catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
            throw new ObjectiveException(502, "接口格式问题：模型服务返回了非 JSON 内容，请检查 API 基础地址是否指向兼容对话接口");
        }
        JsonNode finish=root==null?null:root.path("choices").path(0).path("finish_reason");
        JsonNode content = root == null ? null : root.path("choices").path(0).path("message").path("content");
        Map<String,Long> usage = readUsage(root);
        if (toolName!=null) {
            JsonNode calls = root == null ? null : root.path("choices").path(0).path("message").path("tool_calls");
            if (finish == null || !"tool_calls".equals(finish.asText()) || calls == null || !calls.isArray()
                    || calls.size() != 1 || !"function".equals(calls.get(0).path("type").asText())
                    || !toolName.equals(calls.get(0).path("function").path("name").asText()))
                throw new PlanningReplyException(usage);
            content = calls.get(0).path("function").path("arguments");
            if (!content.isTextual() || content.asText().trim().isEmpty()) throw new PlanningReplyException(usage);
        }
        if(toolName==null && requireComplete && finish!=null && !finish.isMissingNode() && !finish.isNull() && !"stop".equals(finish.asText()))throw new TruncatedReplyException(usage);
        if (content == null || !content.isTextual() || content.asText().trim().isEmpty()) throw new ObjectiveException(502, "AI 服务没有返回文字回复，请更换兼容的对话模型");
        if (content.asText().length() > 24000) throw new ObjectiveException(502, "AI 回复超过长度限制，请缩小提问范围");
        return new Completion(content.asText(), usage);
    }

    static final class TruncatedReplyException extends ObjectiveException {
        final Map<String,Long> usage;
        TruncatedReplyException(Map<String,Long> usage) {
            super(502, "模型未完整生成内容，请重试或缩小本次请求范围");
            this.usage = usage == null ? Collections.emptyMap() : usage;
        }
    }

    static final class PlanningReplyException extends ObjectiveException {
        final Map<String,Long> usage;
        PlanningReplyException(Map<String,Long> usage) {
            super(422,"模型没有返回可执行的学习操作。可以重述要求，或检查所配置的模型是否支持工具调用。");
            this.usage=usage;
        }
    }

    private Map<String,Long> readUsage(JsonNode root) {
        Map<String,Long> usage = new LinkedHashMap<>();
        if (root == null) return usage;
        JsonNode source = root.path("usage");
        addUsage(usage, "inputTokens", source.path("prompt_tokens"));
        addUsage(usage, "outputTokens", source.path("completion_tokens"));
        JsonNode cached = source.path("prompt_cache_hit_tokens");
        if (cached.isMissingNode()) cached = source.path("prompt_tokens_details").path("cached_tokens");
        addUsage(usage, "cachedInputTokens", cached);
        addUsage(usage, "uncachedInputTokens", source.path("prompt_cache_miss_tokens"));
        return usage;
    }

    private void addUsage(Map<String, Long> target, String key, JsonNode value) {
        if (value.isIntegralNumber() && value.canConvertToLong() && value.asLong() >= 0)
            target.put(key, value.asLong());
    }
    private JsonNode providerError(CloseableHttpResponse response) throws IOException {
        if (response.getEntity() != null && response.getEntity().getContentLength() <= 262144) {
            try {
                JsonNode body = json.readTree(readText(response));
                if (body != null && body.path("error").isObject()) return body.path("error");
            } catch (com.fasterxml.jackson.core.JsonProcessingException | ObjectiveException ignored) {
                // HTML error pages and oversized bodies still have a meaningful HTTP status.
            }
        }
        return json.createObjectNode();
    }
    private ObjectiveException providerFailure(int status, JsonNode error) {
        String code = error.path("code").asText("");
        String type = error.path("type").asText("");
        String hint;
        if (status == 401) hint = "配置问题：模型服务未接受 API Key，请重新填写对应服务的密钥";
        else if (status == 402 || status == 429 && ("insufficient_quota".equals(code) || "insufficient_quota".equals(type)))
            hint = "模型账户额度不足，请查看服务商的余额、配额或计费状态";
        else if (status == 403) hint = "模型服务拒绝访问，请检查账号的模型权限、IP 或地区限制";
        else if (status == 429) hint = "模型服务正在限流，请稍后重试或检查账号的请求频率限制";
        else if ((status == 404 || status == 400) && "model_not_found".equals(code))
            hint = "配置问题：模型不存在或当前密钥无法使用，请核对模型名称和授权";
        else if (status == 404) hint = "配置问题：模型服务找不到接口或模型，请核对 API 基础地址和完整模型名";
        else if (status >= 300 && status < 400) hint = "配置问题：API 地址返回跳转，请填写服务商的最终 HTTPS 接口地址";
        else if (status == 408 || status == 504) hint = "模型服务请求超时，请稍后重试";
        else if (status >= 500) hint = "模型服务商发生故障，请稍后重试";
        else hint = "模型服务拒绝了请求，请核对模型名称以及接口是否支持兼容的文字对话";
        return new ObjectiveException(status == 429 ? 429 : status >= 500 ? 502 : 400, hint + "（服务商 HTTP " + status + "）");
    }
    private boolean isEventStream(CloseableHttpResponse response) {
        org.apache.http.Header header = response.getFirstHeader("Content-Type");
        return header != null && header.getValue() != null && header.getValue().toLowerCase(Locale.ROOT).contains("text/event-stream");
    }

    private Completion readStream(CloseableHttpResponse response, boolean requireComplete,
                                  java.util.function.Consumer<String> onDelta,
                                  long startedAt, AtomicLong ttftMs) throws IOException {
        if (response.getEntity() == null) throw new ObjectiveException(502, "AI 服务返回了空内容");
        StringBuilder content = new StringBuilder();
        Map<String, Long> usage = new LinkedHashMap<>();
        String finishReason = null;
        int totalBytes = 0;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(response.getEntity().getContent(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                totalBytes += line.length() + 1;
                if (totalBytes > 1_048_576) throw new ObjectiveException(502, "AI 回复超过长度限制，请缩小提问范围");
                if (!line.startsWith("data:")) continue;
                String payload = line.substring(5).trim();
                if (payload.isEmpty()) continue;
                if ("[DONE]".equals(payload)) break;
                JsonNode chunk;
                try { chunk = json.readTree(payload); }
                catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
                    throw new ObjectiveException(502, "接口格式问题：模型流式分片不是合法 JSON");
                }
                if (chunk == null) continue;
                if (chunk.has("usage") && chunk.path("usage").isObject()) usage = readUsage(chunk);
                JsonNode choice = chunk.path("choices").path(0);
                JsonNode finishNode = choice.path("finish_reason");
                if (finishNode.isTextual() && !finishNode.asText().trim().isEmpty()) {
                    finishReason = finishNode.asText();
                }
                JsonNode deltaNode = choice.path("delta").path("content");
                if (!deltaNode.isTextual()) deltaNode = choice.path("message").path("content");
                if (deltaNode.isTextual()) {
                    String delta = deltaNode.asText();
                    if (!delta.isEmpty()) {
                        if (content.length() + delta.length() > 24000) {
                            throw new ObjectiveException(502, "AI 回复超过长度限制，请缩小提问范围");
                        }
                        if (ttftMs != null) {
                            ttftMs.compareAndSet(-1L, Math.max(0L, System.currentTimeMillis() - startedAt));
                        }
                        content.append(delta);
                        if (onDelta != null) onDelta.accept(delta);
                    }
                }
            }
        }
        if (requireComplete && finishReason != null && !"stop".equals(finishReason)) {
            throw new TruncatedReplyException(usage);
        }
        String text = content.toString();
        if (text.trim().isEmpty()) throw new ObjectiveException(502, "AI 服务没有返回文字回复，请更换兼容的对话模型");
        return new Completion(text, usage);
    }

    private String readText(CloseableHttpResponse response) throws IOException {
        return readTextBounded(response, 262144);
    }

    private String readTextBounded(CloseableHttpResponse response, int maxBytes) throws IOException {
        if (response.getEntity() == null) throw new ObjectiveException(502, "AI 服务返回了空内容");
        if (response.getEntity().getContentLength() > maxBytes) throw new ObjectiveException(502, "AI 服务返回内容超过长度限制");
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (InputStream input = response.getEntity().getContent()) {
            byte[] chunk = new byte[4096]; int length;
            while ((length = input.read(chunk)) != -1) {
                if (buffer.size() + length > maxBytes) throw new ObjectiveException(502, "AI 服务返回内容超过长度限制");
                buffer.write(chunk, 0, length);
            }
        }
        return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
    }
}
