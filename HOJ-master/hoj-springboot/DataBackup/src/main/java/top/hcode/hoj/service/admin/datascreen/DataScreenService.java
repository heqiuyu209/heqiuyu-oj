package top.hcode.hoj.service.admin.datascreen;

import top.hcode.hoj.common.result.CommonResult;

import java.util.Map;

public interface DataScreenService {

    CommonResult<Map<String, Object>> getDataScreenInfo(Integer days, Integer grade);

    CommonResult<Map<String, Object>> getOpsMetrics(Integer days, boolean fresh);

    CommonResult<Map<String, Object>> compareGrades(String grades, Integer gradeA, Integer gradeB,
                                                    boolean includeSiteAvg, Integer days);
}
