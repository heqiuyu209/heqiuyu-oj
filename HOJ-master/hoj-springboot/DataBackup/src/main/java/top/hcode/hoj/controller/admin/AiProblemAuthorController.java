package top.hcode.hoj.controller.admin;

import org.apache.shiro.authz.annotation.Logical;
import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.apache.shiro.authz.annotation.RequiresRoles;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.ai.AiAuthorSandboxRunner;
import top.hcode.hoj.manager.oj.ai.AiProblemAuthorManager;
import top.hcode.hoj.pojo.dto.AiAuthorDTO;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.utils.ShiroUtils;

import javax.servlet.http.HttpServletResponse;
import java.util.Map;
import java.util.function.Supplier;

@RestController
@RequestMapping("/api/admin/ai/author")
public class AiProblemAuthorController {
    @Autowired private AiProblemAuthorManager authorManager;
    @Autowired private AiAuthorSandboxRunner sandboxRunner;

    @ModelAttribute
    public void noCache(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    @PostMapping("/similar")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> similar(@RequestBody(required = false) AiAuthorDTO.SimilarReq req) {
        return run(() -> authorManager.findSimilar(req));
    }

    @PostMapping("/draft")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> draft(@RequestBody AiAuthorDTO.DraftReq req) {
        return run(() -> authorManager.draft(currentUid(), req));
    }

    @PostMapping("/repair")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> repair(@RequestBody AiAuthorDTO.RepairReq req) {
        return run(() -> authorManager.repair(currentUid(), req));
    }

    @PostMapping("/stress")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> stress(@RequestBody AiAuthorDTO.StressReq req) {
        return run(() -> sandboxRunner.stress(currentUid(), req));
    }

    @PostMapping("/generate-cases")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> generateCases(@RequestBody AiAuthorDTO.GenerateCasesReq req) {
        return run(() -> sandboxRunner.generateCases(currentUid(), req));
    }

    private String currentUid() {
        AccountProfile profile = ShiroUtils.getProfile();
        if (profile == null) throw new ObjectiveException(401, "请先登录");
        return profile.getUid();
    }

    private CommonResult<Map<String, Object>> run(Supplier<Map<String, Object>> action) {
        try {
            return CommonResult.successResponse(action.get());
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }
}
