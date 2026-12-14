package top.hcode.hoj.controller.oj;

import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.UpsolveReviewManager;

import javax.servlet.http.HttpServletResponse;
import java.util.Map;
import java.util.function.Supplier;

@RestController
@RequestMapping("/api/learning/upsolve-review")
public class UpsolveReviewController {
    @Autowired private UpsolveReviewManager upsolveReview;

    @ModelAttribute
    public void noCache(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    @GetMapping("/contest/{cid}")
    @RequiresAuthentication
    @RequiresPermissions("submit")
    public CommonResult<Map<String, Object>> contest(@PathVariable long cid) {
        return run(() -> upsolveReview.contestReview(cid));
    }

    @GetMapping("/vp/{runId}")
    @RequiresAuthentication
    @RequiresPermissions("submit")
    public CommonResult<Map<String, Object>> vp(@PathVariable long runId) {
        return run(() -> upsolveReview.vpReview(runId));
    }

    @PostMapping("/todos")
    @RequiresAuthentication
    @RequiresPermissions("submit")
    public CommonResult<Map<String, Object>> addTodos(@RequestBody UpsolveReviewManager.AddTodosRequest req) {
        return run(() -> upsolveReview.addUpsolveTodos(req));
    }

    private <T> CommonResult<T> run(Supplier<T> action) {
        try {
            return CommonResult.successResponse(action.get());
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }
}
