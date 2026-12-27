package top.hcode.hoj.service.admin.datascreen.impl;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.admin.datascreen.DataScreenManager;
import top.hcode.hoj.service.admin.datascreen.DataScreenService;

import java.util.Map;

@Service
public class DataScreenServiceImpl implements DataScreenService {

    @Autowired
    private DataScreenManager dataScreenManager;

    @Override
    public CommonResult<Map<String, Object>> getDataScreenInfo(Integer days, Integer grade) {
        return CommonResult.successResponse(dataScreenManager.getDataScreenInfo(days, grade));
    }

    @Override
    public CommonResult<Map<String, Object>> getOpsMetrics(Integer days, boolean fresh) {
        return CommonResult.successResponse(dataScreenManager.getOpsMetrics(days, fresh));
    }

    @Override
    public CommonResult<Map<String, Object>> compareGrades(String grades, Integer gradeA, Integer gradeB,
                                                           boolean includeSiteAvg, Integer days) {
        try {
            return CommonResult.successResponse(
                    dataScreenManager.compareGrades(grades, gradeA, gradeB, includeSiteAvg, days));
        } catch (StatusFailException e) {
            return CommonResult.errorResponse(e.getMessage());
        }
    }
}
