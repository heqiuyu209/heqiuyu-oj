package top.hcode.hoj.controller.admin;

import lombok.Data;
import org.apache.shiro.authz.annotation.Logical;
import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.apache.shiro.authz.annotation.RequiresRoles;
import org.springframework.web.bind.annotation.*;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.external.CodeforcesTrainingImportManager;

import java.util.Map;
import java.util.function.Supplier;

@RestController
@RequestMapping("/api/admin/training/codeforces")
public class CodeforcesTrainingImportController {
    private final CodeforcesTrainingImportManager imports;

    public CodeforcesTrainingImportController(CodeforcesTrainingImportManager imports) {
        this.imports = imports;
    }

    @GetMapping("/contests")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> contests() {
        return call(imports::contests);
    }

    @PostMapping("/preview")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> preview(@RequestBody ImportRequest request) {
        return call(() -> imports.preview(request.contestId, request.html));
    }

    @PostMapping("/import")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> create(@RequestBody ImportRequest request) {
        return call(() -> imports.create(request.contestId, request.categoryId, request.html));
    }

    private static CommonResult<Map<String, Object>> call(Supplier<Map<String, Object>> work) {
        try {
            return CommonResult.successResponse(work.get());
        } catch (ObjectiveException error) {
            return CommonResult.errorResponse(error.getMessage(), error.getStatus());
        }
    }

    @Data
    public static class ImportRequest {
        private Integer contestId;
        private Long categoryId;
        private String html;
    }
}
