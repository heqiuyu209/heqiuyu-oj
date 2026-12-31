package top.hcode.hoj.controller.oj;

import org.apache.shiro.SecurityUtils;
import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import top.hcode.hoj.annotation.AnonApi;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.SiteRatingManager;
import top.hcode.hoj.manager.oj.SiteRatingPredictionManager;
import top.hcode.hoj.shiro.AccountProfile;

import javax.servlet.http.HttpServletResponse;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/rating")
public class SiteRatingController {
    @Autowired private SiteRatingManager ratings;
    @Autowired private SiteRatingPredictionManager predictions;

    @GetMapping("/rank")
    @AnonApi
    public CommonResult<Map<String, Object>> rank(@RequestParam(defaultValue = "contest") String type,
            @RequestParam(required = false) Integer currentPage, @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String searchUser) {
        if (!"contest".equals(type)) return CommonResult.errorResponse("平时 Rating 已取消，仅支持比赛 Rating");
        Object principal = SecurityUtils.getSubject() != null ? SecurityUtils.getSubject().getPrincipal() : null;
        String myUid = principal instanceof AccountProfile ? ((AccountProfile) principal).getUid() : null;
        if (myUid == null) {
            return CommonResult.successResponse(ratings.rank(type, currentPage, limit, searchUser));
        }
        return CommonResult.successResponse(ratings.rank(type, currentPage, limit, searchUser, myUid));
    }

    @GetMapping("/users/{uid}")
    @AnonApi
    public CommonResult<Map<String, Object>> profile(@PathVariable String uid, @RequestParam(required = false) String type) {
        if (type != null && !"contest".equals(type)) return CommonResult.errorResponse("平时 Rating 已取消，仅支持比赛 Rating");
        return CommonResult.successResponse(ratings.profile(uid, type));
    }

    @GetMapping("/contests/{cid}/predict")
    @RequiresAuthentication
    public CommonResult<Map<String, Object>> predictContest(@PathVariable Long cid,
            @RequestParam(required = false, defaultValue = "false") Boolean forceRefresh,
            @RequestParam(required = false) String uids,
            HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        List<String> requested = uids == null || uids.trim().isEmpty()
                ? Collections.<String>emptyList()
                : Arrays.asList(uids.split(","));
        try {
            return CommonResult.successResponse(predictions.predictContest(cid, forceRefresh, requested));
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }
}
