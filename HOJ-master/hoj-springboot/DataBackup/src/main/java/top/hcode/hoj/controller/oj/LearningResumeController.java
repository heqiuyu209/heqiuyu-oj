package top.hcode.hoj.controller.oj;

import lombok.RequiredArgsConstructor;
import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.LearningResumeManager;
import top.hcode.hoj.utils.ShiroUtils;

import javax.servlet.http.HttpServletResponse;
import java.util.Map;
import java.util.function.Supplier;

@RestController
@RequestMapping("/api/learning/resume")
@RequiredArgsConstructor
public class LearningResumeController {
    private final LearningResumeManager resumes;

    @ModelAttribute
    public void noCache(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    @PostMapping
    @RequiresAuthentication
    @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String, Object>>> resume(
            @RequestBody(required = false) LearningResumeManager.TargetQuery query) {
        return execute(() -> resumes.resume(ShiroUtils.getProfile().getUid(), query));
    }

    @GetMapping("/state")
    @RequiresAuthentication
    @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String, Object>>> state() {
        return execute(() -> resumes.state(ShiroUtils.getProfile().getUid()));
    }

    @PutMapping("/target")
    @RequiresAuthentication
    @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String, Object>>> switchTarget(
            @RequestBody LearningResumeManager.TargetChange change) {
        return execute(() -> resumes.switchTarget(ShiroUtils.getProfile().getUid(), change));
    }

    @DeleteMapping("/target")
    @RequiresAuthentication
    @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String, Object>>> clear(@RequestParam Long resumeEpoch) {
        return execute(() -> resumes.clear(ShiroUtils.getProfile().getUid(), resumeEpoch));
    }

    @PutMapping("/action")
    @RequiresAuthentication
    @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String, Object>>> recordAction(
            @RequestBody LearningResumeManager.ActionChange change) {
        return execute(() -> resumes.recordAction(ShiroUtils.getProfile().getUid(), change));
    }

    private ResponseEntity<CommonResult<Map<String, Object>>> execute(Supplier<Map<String, Object>> action) {
        try {
            return ResponseEntity.ok(CommonResult.successResponse(action.get()));
        } catch (ObjectiveException e) {
            return ResponseEntity.status(e.getStatus()).body(CommonResult.errorResponse(e.getMessage(), e.getStatus()));
        }
    }
}
