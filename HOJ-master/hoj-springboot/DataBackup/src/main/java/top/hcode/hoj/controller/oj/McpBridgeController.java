package top.hcode.hoj.controller.oj;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import top.hcode.hoj.annotation.AnonApi;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.McpBridgeManager;
import top.hcode.hoj.manager.oj.UserApiTokenManager;
import top.hcode.hoj.manager.oj.UserApiTokenManager.TokenPrincipal;

import javax.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/mcp-bridge")
public class McpBridgeController {
    private static final String HEADER_MCP = "X-HOJ-MCP-Token";

    @Autowired private UserApiTokenManager tokenManager;
    @Autowired private McpBridgeManager bridge;

    @AnonApi
    @GetMapping("/whoami")
    public CommonResult<Map<String, Object>> whoami(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestHeader(value = HEADER_MCP, required = false) String mcpHeader,
            HttpServletResponse response) {
        noStore(response);
        try {
            TokenPrincipal p = tokenManager.authenticate(pickHeader(authHeader, mcpHeader), false, true);
            return CommonResult.successResponse(bridge.whoami(p));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    @AnonApi
    @GetMapping("/problems/{problemId}")
    public CommonResult<Map<String, Object>> getProblem(
            @PathVariable("problemId") String problemId,
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestHeader(value = HEADER_MCP, required = false) String mcpHeader,
            HttpServletResponse response) {
        noStore(response);
        try {
            TokenPrincipal p = tokenManager.authenticate(pickHeader(authHeader, mcpHeader), false, true);
            return CommonResult.successResponse(bridge.getProblem(p, problemId));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    @AnonApi
    @GetMapping("/submissions")
    public CommonResult<List<Map<String, Object>>> submissions(
            @RequestParam(value = "problemId", required = false) String problemId,
            @RequestParam(value = "limit", required = false, defaultValue = "10") int limit,
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestHeader(value = HEADER_MCP, required = false) String mcpHeader,
            HttpServletResponse response) {
        noStore(response);
        try {
            TokenPrincipal p = tokenManager.authenticate(pickHeader(authHeader, mcpHeader), false, true);
            return CommonResult.successResponse(bridge.listMySubmissions(p, problemId, limit));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    @AnonApi
    @GetMapping("/skill-tree")
    public CommonResult<Map<String, Object>> skillTree(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestHeader(value = HEADER_MCP, required = false) String mcpHeader,
            HttpServletResponse response) {
        noStore(response);
        try {
            TokenPrincipal p = tokenManager.authenticate(pickHeader(authHeader, mcpHeader), false, true);
            return CommonResult.successResponse(bridge.getSkillTree(p));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    @AnonApi
    @PostMapping("/knowledge/search")
    public CommonResult<Map<String, Object>> searchKnowledge(
            @RequestBody Map<String, Object> body,
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestHeader(value = HEADER_MCP, required = false) String mcpHeader,
            HttpServletResponse response) {
        noStore(response);
        try {
            TokenPrincipal p = tokenManager.authenticate(pickHeader(authHeader, mcpHeader), false, true);
            String query = body == null || body.get("query") == null ? "" : String.valueOf(body.get("query"));
            int topK = 5;
            if (body != null && body.get("topK") instanceof Number) {
                topK = ((Number) body.get("topK")).intValue();
            }
            return CommonResult.successResponse(bridge.searchKnowledge(p, query, topK));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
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
        noStore(response);
        try {
            TokenPrincipal p = tokenManager.authenticate(pickHeader(authHeader, mcpHeader), false, true);
            return CommonResult.successResponse(bridge.listReviewNotes(p, keyword, tag, linkType, limit));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    @AnonApi
    @PostMapping("/review-notes")
    public CommonResult<Map<String, Object>> createReviewNote(
            @RequestBody Map<String, Object> body,
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestHeader(value = HEADER_MCP, required = false) String mcpHeader,
            HttpServletResponse response) {
        noStore(response);
        try {
            TokenPrincipal p = tokenManager.authenticate(pickHeader(authHeader, mcpHeader), false, true);
            return CommonResult.successResponse(bridge.createReviewNote(p, body));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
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
        noStore(response);
        try {
            TokenPrincipal p = tokenManager.authenticate(pickHeader(authHeader, mcpHeader), false, true);
            return CommonResult.successResponse(bridge.listTrd(p, scope, domainCode, language, keyword));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    @AnonApi
    @PostMapping("/trd")
    public CommonResult<Map<String, Object>> createTrd(
            @RequestBody Map<String, Object> body,
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestHeader(value = HEADER_MCP, required = false) String mcpHeader,
            HttpServletResponse response) {
        noStore(response);
        try {
            TokenPrincipal p = tokenManager.authenticate(pickHeader(authHeader, mcpHeader), false, true);
            return CommonResult.successResponse(bridge.createTrd(p, body));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    @AnonApi
    @GetMapping("/admin/cohort-weakness")
    public CommonResult<Map<String, Object>> cohortWeakness(
            @RequestParam(value = "days", required = false) Integer days,
            @RequestParam(value = "grade", required = false) Integer grade,
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestHeader(value = HEADER_MCP, required = false) String mcpHeader,
            HttpServletResponse response) {
        noStore(response);
        try {
            TokenPrincipal p = tokenManager.authenticate(pickHeader(authHeader, mcpHeader), true, false);
            return CommonResult.successResponse(bridge.adminCohortWeakness(p, days, grade));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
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
