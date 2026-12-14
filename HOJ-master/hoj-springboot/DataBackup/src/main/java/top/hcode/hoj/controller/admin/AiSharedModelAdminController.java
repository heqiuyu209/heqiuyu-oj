package top.hcode.hoj.controller.admin;

import org.apache.shiro.authz.annotation.Logical;
import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.apache.shiro.authz.annotation.RequiresRoles;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.ai.AiSharedModelService;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.utils.ShiroUtils;

import javax.servlet.http.HttpServletResponse;
import java.util.Map;
import java.util.function.Supplier;

@RestController
@RequestMapping("/api/admin/ai/shared-model")
public class AiSharedModelAdminController {
    @Autowired private AiSharedModelService sharedModels;

    @ModelAttribute
    public void noCache(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    @GetMapping
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> get() {
        return run(() -> sharedModels.adminView());
    }

    @PutMapping
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> save(@RequestBody AiSharedModelService.AdminConfigRequest dto) {
        return run(() -> sharedModels.adminSave(adminUid(), dto));
    }

    @PostMapping("/test")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> test() {
        return run(() -> sharedModels.adminTest());
    }

    @PostMapping("/models")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> listModels(@RequestBody AiSharedModelService.AdminConfigRequest dto) {
        return run(() -> sharedModels.adminListModels(dto));
    }

    @DeleteMapping
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> remove() {
        return run(() -> sharedModels.adminDelete(adminUid()));
    }

    private String adminUid() {
        AccountProfile profile = ShiroUtils.getProfile();
        if (profile == null) throw new ObjectiveException(401, "请先登录");
        return profile.getUid();
    }

    private <T> CommonResult<T> run(Supplier<T> action) {
        try {
            return CommonResult.successResponse(action.get());
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }
}
