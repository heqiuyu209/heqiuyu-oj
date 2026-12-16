package top.hcode.hoj.controller.oj;

import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import top.hcode.hoj.annotation.AnonApi;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.UserFollowManager;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.utils.ShiroUtils;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/user-follow")
public class UserFollowController {

    @Autowired
    private UserFollowManager userFollowManager;

    @PostMapping("/{targetUid}")
    @RequiresAuthentication
    public CommonResult<Map<String, Object>> follow(@PathVariable("targetUid") String targetUid) {
        try {
            return CommonResult.successResponse(userFollowManager.follow(ShiroUtils.getProfile().getUid(), targetUid));
        } catch (StatusFailException e) {
            return CommonResult.errorResponse(e.getMessage());
        }
    }

    @DeleteMapping("/{targetUid}")
    @RequiresAuthentication
    public CommonResult<Map<String, Object>> unfollow(@PathVariable("targetUid") String targetUid) {
        try {
            return CommonResult.successResponse(userFollowManager.unfollow(ShiroUtils.getProfile().getUid(), targetUid));
        } catch (StatusFailException e) {
            return CommonResult.errorResponse(e.getMessage());
        }
    }

    @GetMapping("/status/{targetUid}")
    @AnonApi
    public CommonResult<Map<String, Object>> status(@PathVariable("targetUid") String targetUid) {
        AccountProfile profile = ShiroUtils.getProfile();
        String viewerUid = profile == null ? null : profile.getUid();
        return CommonResult.successResponse(userFollowManager.status(viewerUid, targetUid));
    }

    @GetMapping("/following")
    @RequiresAuthentication
    public CommonResult<List<Map<String, Object>>> following() {
        return CommonResult.successResponse(userFollowManager.followingActivity(ShiroUtils.getProfile().getUid()));
    }

    @GetMapping("/feed")
    @RequiresAuthentication
    public CommonResult<List<Map<String, Object>>> feed(
            @RequestParam(value = "limit", required = false) Integer limit) {
        return CommonResult.successResponse(userFollowManager.followingFeed(ShiroUtils.getProfile().getUid(), limit));
    }
}
