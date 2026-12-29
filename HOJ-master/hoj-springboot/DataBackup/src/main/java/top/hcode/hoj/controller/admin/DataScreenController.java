package top.hcode.hoj.controller.admin;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.shiro.authz.annotation.Logical;
import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.apache.shiro.authz.annotation.RequiresRoles;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.ai.AiAssistantManager;
import top.hcode.hoj.manager.oj.ai.AiStreamSink;
import top.hcode.hoj.pojo.dto.AiDTO;
import top.hcode.hoj.service.admin.datascreen.DataScreenService;

import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/data-screen")
public class DataScreenController {

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(DataScreenController.class);

    @Autowired
    private DataScreenService dataScreenService;

    @Autowired
    private AiAssistantManager aiAssistantManager;

    private final ObjectMapper json = new ObjectMapper();

    @GetMapping("/get-data-screen-info")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> getDataScreenInfo(
            @RequestParam(value = "days", required = false) Integer days,
            @RequestParam(value = "grade", required = false) Integer grade) {
        return dataScreenService.getDataScreenInfo(days, grade);
    }

    @GetMapping("/ops-metrics")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> getOpsMetrics(
            @RequestParam(value = "days", required = false) Integer days,
            @RequestParam(value = "fresh", required = false, defaultValue = "false") boolean fresh) {
        return dataScreenService.getOpsMetrics(days, fresh);
    }

    @GetMapping("/compare-grades")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> compareGrades(
            @RequestParam(value = "grades", required = false) String grades,
            @RequestParam(value = "gradeA", required = false) Integer gradeA,
            @RequestParam(value = "gradeB", required = false) Integer gradeB,
            @RequestParam(value = "includeSiteAvg", required = false, defaultValue = "false") boolean includeSiteAvg,
            @RequestParam(value = "days", required = false) Integer days) {
        return dataScreenService.compareGrades(grades, gradeA, gradeB, includeSiteAvg, days);
    }

    @PostMapping(value = "/ai-analyze/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin"}, logical = Logical.OR)
    public void aiAnalyzeStream(@RequestBody AiDTO.DataScreenAnalysis dto, HttpServletResponse response) throws IOException {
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
            Map<String, Object> reply = aiAssistantManager.analyzeDataScreen(dto, sink);
            writeSse(writer, "done", CommonResult.successResponse(reply));
        } catch (ObjectiveException e) {
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("status", e.getStatus());
            error.put("message", e.getMessage());
            writeSse(writer, "error", error);
        } catch (RuntimeException e) {
            LOG.warn("DataScreen AI stream failed unexpectedly ({})", e.getClass().getSimpleName());
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("status", 500);
            error.put("message", "数据大屏 AI 分析服务处理请求时出错，请稍后重试");
            writeSse(writer, "error", error);
        }
    }

    private void writeSse(PrintWriter writer, String event, Object payload) {
        String encoded;
        try {
            encoded = json.writeValueAsString(payload);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            LOG.warn("DataScreen SSE serialization failed for event {}", event);
            return;
        }
        synchronized (writer) {
            if (writer.checkError()) {
                return;
            }
            writer.write("event: " + event + "\ndata: " + encoded + "\n\n");
            writer.flush();
        }
    }
}
