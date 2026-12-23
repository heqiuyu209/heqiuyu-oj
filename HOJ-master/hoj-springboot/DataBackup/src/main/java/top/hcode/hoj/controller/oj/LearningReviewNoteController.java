package top.hcode.hoj.controller.oj;

import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.LearningReviewNoteManager;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.utils.ShiroUtils;

import javax.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/learning/review-notes")
public class LearningReviewNoteController {
    @Autowired
    private LearningReviewNoteManager notes;

    @RequiresAuthentication
    @GetMapping("")
    public CommonResult<Map<String, Object>> list(
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "tag", required = false) String tag,
            @RequestParam(value = "linkType", required = false) String linkType,
            @RequestParam(value = "linkRef", required = false) String linkRef,
            @RequestParam(value = "page", required = false, defaultValue = "1") int page,
            @RequestParam(value = "limit", required = false, defaultValue = "20") int limit,
            HttpServletResponse response) {
        noStore(response);
        try {
            return CommonResult.successResponse(notes.list(currentUid(), keyword, tag, linkType, linkRef, page, limit));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    @RequiresAuthentication
    @GetMapping("/backlinks")
    public CommonResult<List<Map<String, Object>>> backlinks(
            @RequestParam("linkType") String linkType,
            @RequestParam("linkRef") String linkRef,
            HttpServletResponse response) {
        noStore(response);
        try {
            return CommonResult.successResponse(notes.backlinks(currentUid(), linkType, linkRef));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    @RequiresAuthentication
    @GetMapping("/proactive")
    public CommonResult<Map<String, Object>> proactive(HttpServletResponse response) {
        noStore(response);
        try {
            return CommonResult.successResponse(notes.proactiveSuggestions(currentUid()));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    @RequiresAuthentication
    @PostMapping("")
    public CommonResult<Map<String, Object>> create(@RequestBody Map<String, Object> body, HttpServletResponse response) {
        noStore(response);
        try {
            return CommonResult.successResponse(notes.create(currentUid(), body));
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
            return CommonResult.successResponse(notes.update(currentUid(), id, body));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    @RequiresAuthentication
    @DeleteMapping("/{id}")
    public CommonResult<Void> delete(@PathVariable("id") long id, HttpServletResponse response) {
        noStore(response);
        try {
            notes.delete(currentUid(), id);
            return CommonResult.successResponse(null);
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    private String currentUid() {
        AccountProfile profile = ShiroUtils.getProfile();
        return profile == null ? "" : profile.getUid();
    }

    private void noStore(HttpServletResponse response) {
        if (response != null) {
            response.setHeader("Cache-Control", "no-store");
        }
    }
}
