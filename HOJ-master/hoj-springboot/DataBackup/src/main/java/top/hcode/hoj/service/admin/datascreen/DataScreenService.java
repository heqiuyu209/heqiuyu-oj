package top.hcode.hoj.service.admin.datascreen;

import top.hcode.hoj.common.result.CommonResult;

import java.util.Map;

/**
 * @Description: 数据大屏服务
 */
public interface DataScreenService {

    CommonResult<Map<String, Object>> getDataScreenInfo();
}
