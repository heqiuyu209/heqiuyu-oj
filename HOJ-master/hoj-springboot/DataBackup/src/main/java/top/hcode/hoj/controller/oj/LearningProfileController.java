package top.hcode.hoj.controller.oj;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import top.hcode.hoj.annotation.AnonApi;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.AlgorithmCatalog;
import top.hcode.hoj.manager.oj.LearningProfileManager;
import top.hcode.hoj.manager.oj.LearningEvidenceManager;
import top.hcode.hoj.manager.oj.LearningCompareManager;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import javax.servlet.http.HttpServletResponse;

@RestController
@RequestMapping("/api/learning")
@AnonApi
public class LearningProfileController {
    @Autowired private AlgorithmCatalog catalog;
    @Autowired private LearningProfileManager profiles;
    @Autowired private LearningEvidenceManager evidence;
    @Autowired private LearningCompareManager compareManager;
    @GetMapping("/topics")
    public CommonResult<Map<String, Object>> topics() { return CommonResult.successResponse(catalog.view()); }
    @GetMapping("/users/{uid}/profile")
    public CommonResult<Map<String, Object>> profile(@PathVariable String uid) {
        try { return CommonResult.successResponse(profiles.profile(uid)); }
        catch (ObjectiveException e) { return CommonResult.errorResponse(e.getMessage(), e.getStatus()); }
    }
    @GetMapping("/users/{uid}/evidence")
    public CommonResult<Map<String, Object>> evidence(@PathVariable String uid, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        try { return CommonResult.successResponse(evidence.profile(uid)); }
        catch (ObjectiveException e) { return CommonResult.errorResponse(e.getMessage(), e.getStatus()); }
    }
    @GetMapping("/compare/users")
    public CommonResult<List<Map<String, Object>>> searchCompareUsers(@RequestParam(value = "keyword", required = false) String keyword) {
        try { return CommonResult.successResponse(compareManager.searchUsers(keyword)); }
        catch (ObjectiveException e) { return CommonResult.errorResponse(e.getMessage(), e.getStatus()); }
    }
    @GetMapping("/compare")
    public CommonResult<Map<String, Object>> compare(@RequestParam(value = "users", required = false) String users, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        List<String> list = users == null || users.trim().isEmpty()
                ? Collections.<String>emptyList()
                : Arrays.asList(users.split(","));
        try { return CommonResult.successResponse(compareManager.compare(list)); }
        catch (ObjectiveException e) { return CommonResult.errorResponse(e.getMessage(), e.getStatus()); }
    }
}
