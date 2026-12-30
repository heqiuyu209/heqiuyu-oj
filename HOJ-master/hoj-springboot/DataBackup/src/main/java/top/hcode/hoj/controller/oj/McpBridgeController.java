package top.hcode.hoj.controller.oj;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import top.hcode.hoj.annotation.AnonApi;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.McpBridgeManager;
import top.hcode.hoj.manager.oj.UserApiTokenManager;
import top.hcode.hoj.manager.oj.UserApiTokenManager.TokenPrincipal;
import top.hcode.hoj.manager.oj.ai.AiTraceContext;
import top.hcode.hoj.manager.oj.ai.AiTraceService;

import javax.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

@RestController
@RequestMapping("/api/mcp-bridge")
public class McpBridgeController {
    private static final String HEADER_MCP = "X-HOJ-MCP-Token";

    @Autowired private UserApiTokenManager tokenManager;
    @Autowired private McpBridgeManager bridge;
    @Autowired(required = false) private AiTraceService traceService;
    @Autowired(required = false) private top.hcode.hoj.manager.oj.external.RemoteContestImportManager contestImporter;

    private <T> CommonResult<T> traced(String authHeader, String mcpHeader,
                                       boolean requireAdmin, boolean enforceContestFence,
                                       HttpServletResponse response,
                                       Function<TokenPrincipal, T> action) {
        noStore(response);
        long start = System.currentTimeMillis();
        try (AiTraceContext.Scope ignored = AiTraceContext.open("MCP", null)) {
            TokenPrincipal p = tokenManager.authenticate(pickHeader(authHeader, mcpHeader), requireAdmin, enforceContestFence);
            AiTraceContext.setUid(p.uid);
            T data = action.apply(p);
            if (traceService != null) {
                int elapsed = (int) Math.min(Integer.MAX_VALUE, Math.max(0L, System.currentTimeMillis() - start));
                traceService.recordNonLlmOk(p.uid, "MCP", elapsed, AiTraceContext.consumeRagMs());
            }
            return CommonResult.successResponse(data);
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    @AnonApi
    @GetMapping("/whoami")
    public CommonResult<Map<String, Object>> whoami(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestHeader(value = HEADER_MCP, required = false) String mcpHeader,
            HttpServletResponse response) {
        return traced(authHeader, mcpHeader, false, true, response, bridge::whoami);
    }

    @AnonApi
    @GetMapping("/problems/{problemId}")
    public CommonResult<Map<String, Object>> getProblem(
            @PathVariable("problemId") String problemId,
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestHeader(value = HEADER_MCP, required = false) String mcpHeader,
            HttpServletResponse response) {
        return traced(authHeader, mcpHeader, false, true, response, p -> bridge.getProblem(p, problemId));
    }

    @AnonApi
    @GetMapping("/submissions")
    public CommonResult<List<Map<String, Object>>> submissions(
            @RequestParam(value = "problemId", required = false) String problemId,
            @RequestParam(value = "limit", required = false, defaultValue = "10") int limit,
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestHeader(value = HEADER_MCP, required = false) String mcpHeader,
            HttpServletResponse response) {
        return traced(authHeader, mcpHeader, false, true, response, p -> bridge.listMySubmissions(p, problemId, limit));
    }

    @AnonApi
    @GetMapping("/skill-tree")
    public CommonResult<Map<String, Object>> skillTree(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestHeader(value = HEADER_MCP, required = false) String mcpHeader,
            HttpServletResponse response) {
        return traced(authHeader, mcpHeader, false, true, response, bridge::getSkillTree);
    }

    @AnonApi
    @PostMapping("/knowledge/search")
    public CommonResult<Map<String, Object>> searchKnowledge(
            @RequestBody Map<String, Object> body,
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestHeader(value = HEADER_MCP, required = false) String mcpHeader,
            HttpServletResponse response) {
        return traced(authHeader, mcpHeader, false, true, response, p -> {
            String query = body == null || body.get("query") == null ? "" : String.valueOf(body.get("query"));
            int topK = 5;
            if (body != null && body.get("topK") instanceof Number) {
                topK = ((Number) body.get("topK")).intValue();
            }
            return bridge.searchKnowledge(p, query, topK);
        });
    }

    @AnonApi
    @GetMapping("/review-notes")
    public CommonResult<Map<String, Object>> listReviewNotes(
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "tag", required = false) String tag,
            @RequestParam(value = "linkType", required = false) String linkType,
            @RequestParam(value = "limit", required = false, defaultValue = "20") int limit,
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestHeader(value = HEADER_MCP, required = false) String mcpHeader,
            HttpServletResponse response) {
        return traced(authHeader, mcpHeader, false, true, response, p -> bridge.listReviewNotes(p, keyword, tag, linkType, limit));
    }

    @AnonApi
    @PostMapping("/review-notes")
    public CommonResult<Map<String, Object>> createReviewNote(
            @RequestBody Map<String, Object> body,
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestHeader(value = HEADER_MCP, required = false) String mcpHeader,
            HttpServletResponse response) {
        return traced(authHeader, mcpHeader, false, true, response, p -> bridge.createReviewNote(p, body));
    }

    @AnonApi
    @GetMapping("/trd")
    public CommonResult<Map<String, Object>> listTrd(
            @RequestParam(value = "scope", required = false, defaultValue = "ALL") String scope,
            @RequestParam(value = "domainCode", required = false) String domainCode,
            @RequestParam(value = "language", required = false) String language,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestHeader(value = HEADER_MCP, required = false) String mcpHeader,
            HttpServletResponse response) {
        return traced(authHeader, mcpHeader, false, true, response, p -> bridge.listTrd(p, scope, domainCode, language, keyword));
    }

    @AnonApi
    @PostMapping("/trd")
    public CommonResult<Map<String, Object>> createTrd(
            @RequestBody Map<String, Object> body,
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestHeader(value = HEADER_MCP, required = false) String mcpHeader,
            HttpServletResponse response) {
        return traced(authHeader, mcpHeader, false, true, response, p -> bridge.createTrd(p, body));
    }

    @AnonApi
    @GetMapping("/admin/cohort-weakness")
    public CommonResult<Map<String, Object>> cohortWeakness(
            @RequestParam(value = "days", required = false) Integer days,
            @RequestParam(value = "grade", required = false) Integer grade,
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestHeader(value = HEADER_MCP, required = false) String mcpHeader,
            HttpServletResponse response) {
        return traced(authHeader, mcpHeader, true, false, response, p -> bridge.adminCohortWeakness(p, days, grade));
    }

    @AnonApi
    @GetMapping("/admin/remote-contests/search")
    public CommonResult<Map<String, Object>> searchRemoteContests(
            @RequestParam("source") String source,
            @RequestParam(value = "keyword", required = false, defaultValue = "") String keyword,
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestHeader(value = HEADER_MCP, required = false) String mcpHeader,
            HttpServletResponse response) {
        return traced(authHeader, mcpHeader, true, false, response, p -> {
            if (contestImporter == null) throw new ObjectiveException(503, "导入服务未就绪");
            return contestImporter.search(source, keyword);
        });
    }

    @AnonApi
    @PostMapping("/admin/remote-contests/preview")
    public CommonResult<Map<String, Object>> previewRemoteContest(
            @RequestBody Map<String, Object> body,
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestHeader(value = HEADER_MCP, required = false) String mcpHeader,
            HttpServletResponse response) {
        return traced(authHeader, mcpHeader, true, false, response, p -> {
            if (contestImporter == null) throw new ObjectiveException(503, "导入服务未就绪");
            return contestImporter.preview(body == null ? java.util.Collections.emptyMap() : body);
        });
    }

    @AnonApi
    @PostMapping("/admin/remote-contests/import")
    public CommonResult<Map<String, Object>> importRemoteContest(
            @RequestBody Map<String, Object> body,
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestHeader(value = HEADER_MCP, required = false) String mcpHeader,
            HttpServletResponse response) {
        return traced(authHeader, mcpHeader, true, false, response, p -> {
            if (contestImporter == null) throw new ObjectiveException(503, "导入服务未就绪");
            return contestImporter.importContestOrTraining(
                    body == null ? java.util.Collections.emptyMap() : body, p.uid, p.username);
        });
    }

    private String pickHeader(String authHeader, String mcpHeader) {
        if (mcpHeader != null && !mcpHeader.trim().isEmpty()) return mcpHeader;
        return authHeader;
    }

    private void noStore(HttpServletResponse response) {
        if (response != null) {
            response.setHeader("Cache-Control", "no-store");
        }
    }
}
