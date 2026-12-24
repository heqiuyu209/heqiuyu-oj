package top.hcode.hoj.controller.admin;

import org.apache.shiro.authz.annotation.Logical;
import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.apache.shiro.authz.annotation.RequiresRoles;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.ai.AiPolicyRegistry;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.utils.ShiroUtils;

import javax.servlet.http.HttpServletResponse;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/ai/policy")
public class AiPolicyAdminController {
    @Autowired private AiPolicyRegistry policyRegistry;

    @ModelAttribute
    public void noCache(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    public static class UpdateRuleRequest {
        public Map<String, Object> value;
        public Boolean enabled;
        public String reason;
    }

    @GetMapping("/rules")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> listRules() {
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("rules", policyRegistry.listRules());
            return CommonResult.successResponse(data);
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    @PutMapping("/rules/{ruleKey:.+}")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> updateRule(@PathVariable("ruleKey") String ruleKey,
                                                        @RequestBody UpdateRuleRequest body) {
        try {
            AccountProfile profile = ShiroUtils.getProfile();
            if (profile == null || profile.getUid() == null) {
                return CommonResult.errorResponse("请先登录", 401);
            }
            if (body == null) {
                return CommonResult.errorResponse("请填写策略内容", 400);
            }
            return CommonResult.successResponse(
                    policyRegistry.updateRule(profile.getUid(), ruleKey, body.value, body.enabled, body.reason));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    @GetMapping("/audit")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> audit(@RequestParam(defaultValue = "30") int days) {
        try {
            return CommonResult.successResponse(policyRegistry.listAuditLogs(days));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }
}
