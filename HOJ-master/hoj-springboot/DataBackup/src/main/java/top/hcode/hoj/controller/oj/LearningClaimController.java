package top.hcode.hoj.controller.oj;

import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.judge.learning.DiagnosticReplay;
import top.hcode.hoj.judge.learning.LearningClaimProgress;
import top.hcode.hoj.judge.learning.LearningClaims;
import top.hcode.hoj.utils.ShiroUtils;

import javax.servlet.http.HttpServletResponse;
import java.util.Map;
import java.util.function.Supplier;

@RestController
@RequestMapping("/api/learning/claim")
public class LearningClaimController {
    private final LearningClaims claims;
    private final DiagnosticReplay replay;
    private final LearningClaimProgress progress;

    public LearningClaimController(LearningClaims claims, DiagnosticReplay replay, LearningClaimProgress progress) {
        this.claims = claims;
        this.replay = replay;
        this.progress = progress;
    }

    @ModelAttribute
    public void noCache(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    @PostMapping("/submission/{submitId}/extract")
    @RequiresAuthentication
    @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String, Object>>> extract(@PathVariable("submitId") long submitId) {
        return execute(() -> claims.extract(ShiroUtils.getProfile().getUid(), submitId));
    }

    @PostMapping("/submission/{submitId}/replay")
    @RequiresAuthentication
    @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String, Object>>> replay(@PathVariable("submitId") long submitId,
                                                                   @RequestParam("pid") long pid) {
        return execute(() -> replay.replay(ShiroUtils.getProfile().getUid(), submitId, pid));
    }

    @GetMapping("/{claimId}/variants")
    @RequiresAuthentication
    @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String, Object>>> variants(@PathVariable("claimId") long claimId) {
        return execute(() -> progress.variants(ShiroUtils.getProfile().getUid(), claimId));
    }

    @PostMapping("/{claimId}/review")
    @RequiresAuthentication
    @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String, Object>>> review(@PathVariable("claimId") long claimId) {
        return execute(() -> progress.review(ShiroUtils.getProfile().getUid(), claimId));
    }

    private ResponseEntity<CommonResult<Map<String, Object>>> execute(Supplier<Map<String, Object>> operation) {
        try {
            return ResponseEntity.ok(CommonResult.successResponse(operation.get()));
        } catch (ObjectiveException e) {
            return ResponseEntity.status(e.getStatus()).body(CommonResult.errorResponse(e.getMessage(), e.getStatus()));
        }
    }
}
