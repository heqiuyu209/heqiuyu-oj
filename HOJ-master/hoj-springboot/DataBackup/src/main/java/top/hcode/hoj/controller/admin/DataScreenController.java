package top.hcode.hoj.controller.admin;

import org.apache.shiro.authz.annotation.Logical;
import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.apache.shiro.authz.annotation.RequiresRoles;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.service.admin.datascreen.DataScreenService;

import java.util.Map;

/**
 * @Description: 数据大屏 - 仅管理员可见
 */
@RestController
@RequestMapping("/api/admin/data-screen")
public class DataScreenController {

    @Autowired
    private DataScreenService dataScreenService;

    @GetMapping("/get-data-screen-info")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> getDataScreenInfo() {
        return dataScreenService.getDataScreenInfo();
    }
}
