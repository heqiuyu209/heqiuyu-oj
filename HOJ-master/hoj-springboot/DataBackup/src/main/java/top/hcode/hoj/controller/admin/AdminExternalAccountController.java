package top.hcode.hoj.controller.admin;

import org.apache.shiro.authz.annotation.Logical;
import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.apache.shiro.authz.annotation.RequiresRoles;
import org.springframework.web.bind.annotation.*;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.external.ExternalAccountManager;

import javax.servlet.http.HttpServletResponse;
import java.util.Map;
import java.util.function.Supplier;

@RestController
@RequestMapping("/api/admin/external-accounts")
public class AdminExternalAccountController {
    private final ExternalAccountManager manager;

    public AdminExternalAccountController(ExternalAccountManager manager) {
        this.manager = manager;
    }

    @ModelAttribute
    public void noCache(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    @GetMapping
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> list(@RequestParam(defaultValue = "1") int page,
                                                  @RequestParam(defaultValue = "20") int limit,
                                                  @RequestParam(required = false) String keyword,
                                                  @RequestParam(required = false) String platform,
                                                  @RequestParam(required = false) Boolean verified) {
        return call(() -> manager.adminList(page, limit, keyword, platform, verified));
    }

    @PostMapping("/{id}/verify")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> verify(@PathVariable long id) {
        return call(() -> manager.adminVerifyOwnership(id));
    }

    private static CommonResult<Map<String, Object>> call(Supplier<Map<String, Object>> action) {
        try {
            return CommonResult.successResponse(action.get());
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }
}
