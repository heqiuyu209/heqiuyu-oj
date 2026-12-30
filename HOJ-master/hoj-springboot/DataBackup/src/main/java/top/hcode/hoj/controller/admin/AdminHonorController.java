package top.hcode.hoj.controller.admin;

import org.apache.shiro.authz.annotation.Logical;
import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.apache.shiro.authz.annotation.RequiresRoles;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.common.result.ResultStatus;
import top.hcode.hoj.controller.oj.UserTitleController;
import top.hcode.hoj.manager.oj.HonorConfigManager;
import top.hcode.hoj.manager.oj.UserTitleManager;
import top.hcode.hoj.manager.oj.UserTitleRankManager;
import top.hcode.hoj.utils.ShiroUtils;

import java.util.Map;

@RestController
@RequestMapping("/api/admin/honor")
public class AdminHonorController {

    @Autowired private HonorConfigManager honorConfigManager;
    @Autowired private UserTitleRankManager userTitleRankManager;
    @Autowired private UserTitleManager userTitleManager;
    @Autowired private UserTitleController userTitleController;

    @GetMapping("/config")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> getConfig() {
        return CommonResult.successResponse(honorConfigManager.getConfig());
    }

    @PutMapping("/config")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> saveConfig(@RequestBody Map<String, Object> body) {
        try {
            String operator = ShiroUtils.getProfile().getUsername();
            Map<String, Object> saved = honorConfigManager.saveConfig(body, operator);
            userTitleController.clearCache();
            return CommonResult.successResponse(saved);
        } catch (IllegalArgumentException e) {
            return CommonResult.errorResponse(e.getMessage(), ResultStatus.FAIL);
        }
    }

    @PostMapping("/rebuild")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> rebuild() {
        Map<String, Object> summary = userTitleRankManager.rebuild();
        userTitleManager.markInitialized();
        userTitleController.clearCache();
        return CommonResult.successResponse(summary);
    }
}
