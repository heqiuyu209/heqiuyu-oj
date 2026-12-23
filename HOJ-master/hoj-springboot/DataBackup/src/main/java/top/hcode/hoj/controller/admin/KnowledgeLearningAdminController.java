package top.hcode.hoj.controller.admin;

import org.apache.shiro.authz.annotation.Logical;
import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.apache.shiro.authz.annotation.RequiresRoles;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.ai.KnowledgeLearningManager;

import javax.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/knowledge/learning-path")
public class KnowledgeLearningAdminController {

    @Autowired private KnowledgeLearningManager manager;

    @ModelAttribute
    public void noCache(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    @GetMapping
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> getLearningPath() {
        try {
            return CommonResult.successResponse(manager.adminGet());
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    @PutMapping
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> saveLearningPath(@RequestBody SaveRequest req) {
        try {
            return CommonResult.successResponse(manager.adminSave(req == null ? null : req.stages));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    @PostMapping("/attach-material")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> attachMaterial(@RequestBody AttachRequest req) {
        try {
            if (req == null) {
                throw new ObjectiveException(400, "请选择学习小节和资料");
            }
            return CommonResult.successResponse(manager.attachMaterial(req.lessonId, req.documentId, req.heading));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    public static class SaveRequest {
        public List<KnowledgeLearningManager.Stage> stages;
    }

    public static class AttachRequest {
        public String lessonId;
        public String documentId;
        public String heading;
    }
}
