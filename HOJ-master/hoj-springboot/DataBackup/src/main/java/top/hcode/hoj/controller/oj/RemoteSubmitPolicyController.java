package top.hcode.hoj.controller.oj;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import top.hcode.hoj.annotation.AnonApi;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.external.RemoteSubmitPolicyValidator;

import java.util.Map;

@RestController
@RequestMapping("/api/remote-submit")
public class RemoteSubmitPolicyController {

    @Autowired private RemoteSubmitPolicyValidator policyValidator;

    @GetMapping("/policy")
    @AnonApi
    public CommonResult<Map<String, Object>> getPolicy(
            @RequestParam(value = "cid", required = false) Long cid,
            @RequestParam(value = "tid", required = false) Long tid) {
        return CommonResult.successResponse(policyValidator.describePolicy(cid, tid));
    }
}
