package top.hcode.hoj.controller.admin;

import org.apache.shiro.authz.annotation.Logical;
import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.apache.shiro.authz.annotation.RequiresRoles;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.service.admin.datascreen.DataScreenService;

import java.util.Map;

@RestController
@RequestMapping("/api/admin/data-screen")
public class DataScreenController {

    @Autowired
    private DataScreenService dataScreenService;

    @GetMapping("/get-data-screen-info")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> getDataScreenInfo(
            @RequestParam(value = "days", required = false) Integer days,
            @RequestParam(value = "grade", required = false) Integer grade) {
        return dataScreenService.getDataScreenInfo(days, grade);
    }

    @GetMapping("/compare-grades")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> compareGrades(
            @RequestParam(value = "grades", required = false) String grades,
            @RequestParam(value = "gradeA", required = false) Integer gradeA,
            @RequestParam(value = "gradeB", required = false) Integer gradeB,
            @RequestParam(value = "includeSiteAvg", required = false, defaultValue = "false") boolean includeSiteAvg,
            @RequestParam(value = "days", required = false) Integer days) {
        return dataScreenService.compareGrades(grades, gradeA, gradeB, includeSiteAvg, days);
    }
}
