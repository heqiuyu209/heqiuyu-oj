package top.hcode.hoj.controller.admin;

import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.apache.shiro.authz.annotation.RequiresRoles;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.pojo.entity.judge.Judge;
import top.hcode.hoj.pojo.vo.ManualJudgeBaselineVO;
import top.hcode.hoj.service.admin.rejudge.RejudgeService;


import javax.annotation.Resource;

/**
 * @Author: Himit_ZH
 * @Date: 2021/1/3 14:09
 * @Description: 超管重判提交
 */

@RestController
@RequestMapping("/api/admin/judge")
public class AdminJudgeController {

    @Resource
    private RejudgeService rejudgeService;

    @GetMapping("/rejudge")
    @RequiresAuthentication
    @RequiresRoles("root")  // 只有超级管理员能操作
    @RequiresPermissions("rejudge")
    public CommonResult<Judge> rejudge(@RequestParam("submitId") Long submitId) {
        return rejudgeService.rejudge(submitId);
    }

    @GetMapping("/rejudge-contest-problem")
    @RequiresAuthentication
    @RequiresRoles("root")  // 只有超级管理员能操作
    @RequiresPermissions("rejudge")
    public CommonResult<Void> rejudgeContestProblem(@RequestParam("cid") Long cid, @RequestParam("pid") Long pid) {
        return rejudgeService.rejudgeContestProblem(cid, pid);
    }


    /**
     * 读取人工改判的前置版本：提交级 revision 与 judge.version。
     * 打开改判弹窗时调用，前端随改判请求原样提交，服务端不隐式补值。
     */
    @GetMapping("/manual-judge-baseline")
    @RequiresAuthentication
    @RequiresRoles("root")  // 只有超级管理员能操作
    @RequiresPermissions("rejudge")
    public CommonResult<ManualJudgeBaselineVO> manualJudgeBaseline(@RequestParam("submitId") Long submitId) {
        return rejudgeService.manualJudgeBaseline(submitId);
    }

    /**
     * 人工改判。operationId、expectedRevision、expectedJudgeVersion 三项必填：
     * operationId 由前端为一次改判生成并在重试时复用，缺参的旧调用直接返回 400。
     */
    @GetMapping("/manual-judge")
    @RequiresAuthentication
    @RequiresRoles("root")  // 只有超级管理员能操作
    @RequiresPermissions("rejudge")
    public CommonResult<Judge> manualJudge(@RequestParam("submitId") Long submitId,
                                           @RequestParam("status") Integer status,
                                           @RequestParam(value = "score", required = false) Integer score,
                                           @RequestParam("operationId") String operationId,
                                           @RequestParam("expectedRevision") Long expectedRevision,
                                           @RequestParam("expectedJudgeVersion") Integer expectedJudgeVersion) {
        return rejudgeService.manualJudge(submitId, status, score, operationId, expectedRevision, expectedJudgeVersion);
    }

    /**
     * 取消（撤回）提交的判题结果。operationId、expectedRevision、expectedAttemptId、
     * expectedJudgeVersion 四项必填：operationId 由前端为一次取消生成并在重试时复用，
     * expectedAttemptId 传空串表示基线明确显示该提交无已登记尝试。
     */
    @GetMapping("/cancel-judge")
    @RequiresAuthentication
    @RequiresRoles("root")  // 只有超级管理员能操作
    @RequiresPermissions("rejudge")
    public CommonResult<Judge> cancelJudge(@RequestParam("submitId") Long submitId,
                                           @RequestParam("operationId") String operationId,
                                           @RequestParam("expectedRevision") Long expectedRevision,
                                           @RequestParam("expectedAttemptId") String expectedAttemptId,
                                           @RequestParam("expectedJudgeVersion") Integer expectedJudgeVersion) {
        return rejudgeService.cancelJudge(submitId, operationId, expectedRevision,
                expectedAttemptId, expectedJudgeVersion);
    }
}
