package top.hcode.hoj.controller.oj;

import org.apache.shiro.SecurityUtils;
import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.UserApiTokenManager;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.utils.ShiroUtils;

import javax.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/mcp-tokens")
public class UserApiTokenController {
    @Autowired
    private UserApiTokenManager tokenManager;

    @RequiresAuthentication
    @GetMapping("")
    public CommonResult<List<Map<String, Object>>> list(HttpServletResponse response) {
        noStore(response);
        try {
            return CommonResult.successResponse(tokenManager.listTokens(currentUid()));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    @RequiresAuthentication
    @PostMapping("")
    public CommonResult<Map<String, Object>> create(@RequestBody Map<String, Object> body, HttpServletResponse response) {
        noStore(response);
        try {
            return CommonResult.successResponse(tokenManager.createToken(currentUid(), isAdmin(), body));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    @RequiresAuthentication
    @DeleteMapping("/{id}")
    public CommonResult<Void> revoke(@PathVariable("id") long id, HttpServletResponse response) {
        noStore(response);
        try {
            tokenManager.revokeToken(currentUid(), id);
            return CommonResult.successResponse(null);
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    private String currentUid() {
        AccountProfile profile = ShiroUtils.getProfile();
        return profile == null ? "" : profile.getUid();
    }

    private boolean isAdmin() {
        try {
            return SecurityUtils.getSubject().hasRole("root") || SecurityUtils.getSubject().hasRole("admin");
        } catch (Exception ignored) {
            return false;
        }
    }

    private void noStore(HttpServletResponse response) {
        if (response != null) {
            response.setHeader("Cache-Control", "no-store");
        }
    }
}
