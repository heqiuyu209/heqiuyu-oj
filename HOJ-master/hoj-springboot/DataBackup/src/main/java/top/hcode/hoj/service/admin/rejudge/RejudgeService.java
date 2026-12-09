package top.hcode.hoj.service.admin.rejudge;

import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.pojo.entity.judge.Judge;
import top.hcode.hoj.pojo.vo.ManualJudgeBaselineVO;

public interface RejudgeService {

    CommonResult<Judge> rejudge(Long submitId);

    CommonResult<Void> rejudgeContestProblem(Long cid, Long pid);

    /**
     * 人工改判。operationId 由管理端为一次操作生成、重试复用；
     * expectedRevision 与 expectedJudgeVersion 来自改判弹窗打开时读取的前置版本，三项必填。
     */
    CommonResult<Judge> manualJudge(Long submitId, Integer status, Integer score, String operationId,
                                    Long expectedRevision, Integer expectedJudgeVersion);

    /** 读取人工改判前置版本：提交级修订号与 judge.version */
    CommonResult<ManualJudgeBaselineVO> manualJudgeBaseline(Long submitId);

    /**
     * 取消（撤回）提交的判题结果。operationId 由管理端为一次操作生成、重试复用；
     * expectedRevision、expectedAttemptId、expectedJudgeVersion 来自提交列表的前置版本，四项必填。
     * expectedAttemptId 传空串表示基线明确显示无已登记尝试，服务端按该状态校验。
     */
    CommonResult<Judge> cancelJudge(Long submitId, String operationId, Long expectedRevision,
                                    String expectedAttemptId, Integer expectedJudgeVersion);
}
