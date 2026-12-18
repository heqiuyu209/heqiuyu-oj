package top.hcode.hoj.controller.oj;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.ai.AiAssistantManager;
import top.hcode.hoj.manager.oj.ai.AiStreamSink;
import top.hcode.hoj.pojo.dto.AiDTO;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import javax.servlet.http.HttpServletResponse;

@RestController
@RequestMapping("/api/ai")
public class AiAssistantController {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(AiAssistantController.class);
    @Autowired private AiAssistantManager manager;
    @Autowired private top.hcode.hoj.manager.oj.ai.AiConversationHistory history;
    @Autowired(required = false) private top.hcode.hoj.manager.oj.ai.AiCbmCloudManager cbmCloudManager;
    private final ObjectMapper json = new ObjectMapper();
    @ModelAttribute public void noCache(HttpServletResponse response) { response.setHeader("Cache-Control", "no-store"); }
    private CommonResult<Map<String, Object>> execute(Supplier<Map<String, Object>> action) {
        try { return CommonResult.successResponse(action.get()); }
        catch (ObjectiveException e) { return CommonResult.errorResponse(e.getMessage(), e.getStatus()); }
    }
    @GetMapping("/settings") @RequiresAuthentication
    public CommonResult<Map<String, Object>> settings() { return execute(manager::settings); }
    @PutMapping("/settings") @RequiresAuthentication
    public CommonResult<Map<String, Object>> save(@RequestBody AiDTO.Settings dto) { return execute(() -> manager.save(dto)); }
    @DeleteMapping("/settings") @RequiresAuthentication
    public CommonResult<Map<String, Object>> remove() { return execute(manager::remove); }
    @PostMapping("/models") @RequiresAuthentication
    public CommonResult<Map<String, Object>> listModels(@RequestBody AiDTO.Settings dto) { return execute(() -> manager.listModels(dto)); }
    @PostMapping("/chat") @RequiresAuthentication @RequiresPermissions("submit")
    public CommonResult<Map<String, Object>> chat(@RequestBody AiDTO.Chat dto) { return execute(() -> history.chat(dto)); }
    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @RequiresAuthentication @RequiresPermissions("submit")
    public void chatStream(@RequestBody AiDTO.Chat dto, HttpServletResponse response) throws IOException {
        response.setContentType("text/event-stream;charset=UTF-8");
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Cache-Control", "no-cache, no-store");
        response.setHeader("X-Accel-Buffering", "no");
        PrintWriter writer = response.getWriter();
        AiStreamSink sink = new AiStreamSink() {
            @Override
            public void onStatus(String text) {
                Map<String, String> payload = new LinkedHashMap<>();
                payload.put("text", text);
                writeSse(writer, "status", payload);
            }
            @Override
            public void onDelta(String content) {
                Map<String, String> payload = new LinkedHashMap<>();
                payload.put("content", content);
                writeSse(writer, "delta", payload);
            }
        };
        try {
            Map<String, Object> reply = history.chat(dto, sink);
            writeSse(writer, "done", CommonResult.successResponse(reply));
        } catch (ObjectiveException e) {
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("status", e.getStatus());
            error.put("message", e.getMessage());
            writeSse(writer, "error", error);
        } catch (RuntimeException e) {
            LOG.warn("AI stream failed unexpectedly ({})", e.getClass().getSimpleName());
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("status", 500);
            error.put("message", "本站服务处理请求时出错，请稍后重试");
            writeSse(writer, "error", error);
        }
    }
    private void writeSse(PrintWriter writer, String event, Object payload) {
        try {
            String encoded = json.writeValueAsString(payload);
            synchronized (writer) {
                writer.write("event: " + event + "\ndata: " + encoded + "\n\n");
                writer.flush();
            }
        } catch (Exception ignored) {
            // Client disconnected or stream already closed; upstream checks still fence completion.
        }
    }
    @DeleteMapping("/chat/history/{token}") @RequiresAuthentication @RequiresPermissions("submit")
    public CommonResult<Map<String,Object>> forgetHistory(@PathVariable String token) {
        return execute(()->{ history.forget(top.hcode.hoj.utils.ShiroUtils.getProfile().getUid(),token); return java.util.Collections.emptyMap(); });
    }
    @PostMapping("/problem-context") @RequiresAuthentication @RequiresPermissions("submit")
    public CommonResult<Map<String,Object>> problemContext(@RequestBody AiDTO.ProblemReference dto) { return execute(() -> manager.problemContext(dto)); }
    @GetMapping("/recommendations") @RequiresAuthentication @RequiresPermissions("submit")
    public CommonResult<Map<String, Object>> recommendations(@ModelAttribute AiDTO.RecommendationFilter filters) { return execute(() -> manager.recommendations(filters)); }
    @PostMapping("/recommendations/explain") @RequiresAuthentication @RequiresPermissions("submit")
    public CommonResult<Map<String, Object>> explain(@RequestBody AiDTO.RecommendationExplanation dto) { return execute(() -> manager.explain(dto)); }
    @PostMapping("/compare/analyze") @RequiresAuthentication @RequiresPermissions("submit")
    public CommonResult<Map<String, Object>> analyzeCompare(@RequestBody AiDTO.CompareAnalysis dto) { return execute(() -> manager.analyzeCompare(dto)); }
    @PostMapping("/problem-cbm-check") @RequiresAuthentication @RequiresPermissions("submit")
    public CommonResult<Map<String, Object>> problemCbmCheck(@RequestBody AiDTO.CbmCheck dto) {
        return execute(() -> cbmCloudManager == null ? java.util.Collections.emptyMap() : cbmCloudManager.check(dto));
    }
    @PostMapping("/proactive-feedback") @RequiresAuthentication @RequiresPermissions("submit")
    public CommonResult<Map<String, Object>> proactiveFeedback(@RequestBody AiDTO.ProactiveFeedback dto) {
        return execute(() -> cbmCloudManager == null ? java.util.Collections.emptyMap() : cbmCloudManager.recordFeedback(dto));
    }
}
