package top.hcode.hoj.controller.oj;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import top.hcode.hoj.annotation.AnonApi;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.UserTitleManager;

import java.util.Map;

/**
 * Public read endpoint for the converged algorithm title shown next to a username.
 * Returns data=null when the user has no AC yet — the front end hides the tag then.
 */
@RestController
@RequestMapping("/api/user-title")
@AnonApi
public class UserTitleController {

    @Autowired private UserTitleManager userTitleManager;

    @GetMapping("/users/{uid}/display-title")
    @AnonApi
    public CommonResult<Map<String, Object>> displayTitle(@PathVariable String uid) {
        return CommonResult.successResponse(userTitleManager.displayTitleOf(uid));
    }
}
