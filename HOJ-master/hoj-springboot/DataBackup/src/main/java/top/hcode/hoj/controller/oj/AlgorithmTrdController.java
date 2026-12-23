package top.hcode.hoj.controller.oj;

import org.apache.shiro.SecurityUtils;
import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.AlgorithmTrdManager;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.utils.ShiroUtils;

import javax.servlet.http.HttpServletResponse;
import java.util.Map;

@RestController
@RequestMapping("/api/learning/trd")
public class AlgorithmTrdController {
    @Autowired
    private AlgorithmTrdManager trdManager;

    @RequiresAuthentication
    @GetMapping("")
    public CommonResult<Map<String, Object>> list(
            @RequestParam(value = "scope", required = false, defaultValue = "ALL") String scope,
            @RequestParam(value = "domainCode", required = false) String domainCode,
            @RequestParam(value = "language", required = false) String language,
            @RequestParam(value = "keyword", required = false) String keyword,
            HttpServletResponse response) {
        noStore(response);
        try {
            return CommonResult.successResponse(trdManager.list(currentUid(), scope, domainCode, language, keyword));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    @RequiresAuthentication
    @PostMapping("")
    public CommonResult<Map<String, Object>> create(@RequestBody Map<String, Object> body, HttpServletResponse response) {
        noStore(response);
        try {
            return CommonResult.successResponse(trdManager.create(currentUid(), currentUsername(), body));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    @RequiresAuthentication
    @PutMapping("/{id}")
    public CommonResult<Map<String, Object>> update(
            @PathVariable("id") long id,
            @RequestBody Map<String, Object> body,
            HttpServletResponse response) {
        noStore(response);
        try {
            return CommonResult.successResponse(trdManager.update(currentUid(), isAdmin(), id, body));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    @RequiresAuthentication
    @DeleteMapping("/{id}")
    public CommonResult<Void> delete(@PathVariable("id") long id, HttpServletResponse response) {
        noStore(response);
        try {
            trdManager.delete(currentUid(), isAdmin(), id);
            return CommonResult.successResponse(null);
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    @RequiresAuthentication
    @PostMapping("/{id}/fork")
    public CommonResult<Map<String, Object>> fork(@PathVariable("id") long id, HttpServletResponse response) {
        noStore(response);
        try {
            return CommonResult.successResponse(trdManager.forkToMine(currentUid(), currentUsername(), id));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    private String currentUid() {
        AccountProfile profile = ShiroUtils.getProfile();
        return profile == null ? "" : profile.getUid();
    }

    private String currentUsername() {
        AccountProfile profile = ShiroUtils.getProfile();
        return profile == null || profile.getUsername() == null ? currentUid() : profile.getUsername();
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
