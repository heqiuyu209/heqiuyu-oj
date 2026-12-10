package top.hcode.hoj.service.admin.datascreen.impl;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.admin.datascreen.DataScreenManager;
import top.hcode.hoj.service.admin.datascreen.DataScreenService;

import java.util.Map;

/**
 * @Description: 数据大屏服务实现
 */
@Service
public class DataScreenServiceImpl implements DataScreenService {

    @Autowired
    private DataScreenManager dataScreenManager;

    @Override
    public CommonResult<Map<String, Object>> getDataScreenInfo() {
        return CommonResult.successResponse(dataScreenManager.getDataScreenInfo());
    }
}
