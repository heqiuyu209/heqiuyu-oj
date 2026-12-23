package top.hcode.hoj.controller.oj;

import org.apache.shiro.authz.annotation.Logical;
import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.apache.shiro.authz.annotation.RequiresRoles;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.SkillTreeManager;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.utils.ShiroUtils;

import javax.servlet.http.HttpServletResponse;
import java.util.Map;

@RestController
@RequestMapping("/api/learning/skill-tree")
public class SkillTreeController {
    @Autowired
    private SkillTreeManager skillTreeManager;

    @RequiresAuthentication
    @GetMapping("")
    public CommonResult<Map<String, Object>> skillTree(
            @RequestParam(value = "uid", required = false) String uid,
            HttpServletResponse response) {
        if (response != null) {
            response.setHeader("Cache-Control", "no-store");
        }
        AccountProfile profile = ShiroUtils.getProfile();
        String targetUid = (uid == null || uid.trim().isEmpty())
                ? (profile == null ? "" : profile.getUid())
                : uid.trim();
        try {
            return CommonResult.successResponse(skillTreeManager.skillTree(targetUid));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin"}, logical = Logical.OR)
    @GetMapping("/config")
    public CommonResult<Map<String, Object>> getConfig(HttpServletResponse response) {
        if (response != null) {
            response.setHeader("Cache-Control", "no-store");
        }
        try {
            return CommonResult.successResponse(skillTreeManager.getConfig());
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin"}, logical = Logical.OR)
    @PutMapping("/config")
    public CommonResult<Map<String, Object>> saveConfig(@RequestBody Map<String, Object> body) {
        AccountProfile profile = ShiroUtils.getProfile();
        String operator = profile == null ? "" : profile.getUsername();
        try {
            return CommonResult.successResponse(skillTreeManager.saveConfig(body, operator));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin"}, logical = Logical.OR)
    @DeleteMapping("/config")
    public CommonResult<Map<String, Object>> resetConfig() {
        try {
            return CommonResult.successResponse(skillTreeManager.resetConfig());
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }
}
