package top.hcode.hoj.controller.admin;

import org.apache.shiro.authz.annotation.Logical;
import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.apache.shiro.authz.annotation.RequiresRoles;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.external.QojCatalogManager;
import top.hcode.hoj.manager.oj.external.RemoteStatementManager;
import top.hcode.hoj.pojo.dto.RemoteStatementDTO;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/remote-sources/qoj")
public class QojRemoteSourceController {

    @Autowired
    private QojCatalogManager qojCatalogManager;

    @Autowired
    private RemoteStatementManager remoteStatementManager;

    @GetMapping("")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Boolean importedOnly) {
        return CommonResult.successResponse(qojCatalogManager.list(page, keyword, importedOnly));
    }

    @PostMapping("/register")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    @SuppressWarnings("unchecked")
    public CommonResult<Map<String, Object>> register(@RequestBody Map<String, Object> body) {
        String input = body == null ? null : (String) body.get("input");
        String title = body == null ? null : (String) body.get("title");
        List<String> tags = body == null ? null : (List<String>) body.get("tags");
        return CommonResult.successResponse(qojCatalogManager.register(input, title, tags));
    }

    @PostMapping("/preview-html")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> previewHtml(@RequestBody Map<String, Object> body) {
        String problemKey = body == null ? null : (String) body.get("problemKey");
        String html = body == null ? null : (String) body.get("html");
        return CommonResult.successResponse(qojCatalogManager.previewHtml(problemKey, html));
    }

    @PostMapping("/import-training")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    @SuppressWarnings("unchecked")
    public CommonResult<Map<String, Object>> importTraining(@RequestBody Map<String, Object> body) {
        Long contestId = null;
        if (body != null && body.get("contestId") instanceof Number) {
            contestId = ((Number) body.get("contestId")).longValue();
        } else if (body != null && body.get("contestId") instanceof String && !((String) body.get("contestId")).trim().isEmpty()) {
            contestId = Long.parseLong(((String) body.get("contestId")).trim());
        }
        String title = body == null ? null : (String) body.get("title");
        String description = body == null ? null : (String) body.get("description");
        List<String> problems = body == null ? null : (List<String>) body.get("problems");
        return CommonResult.successResponse(qojCatalogManager.importTraining(contestId, title, description, problems));
    }

    @GetMapping("/statements")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> statements(@RequestParam String problemKey) {
        return CommonResult.successResponse(remoteStatementManager.adminView(problemKey));
    }

    @PostMapping("/statements/en")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> saveEnglish(@RequestBody RemoteStatementDTO dto) {
        return CommonResult.successResponse(remoteStatementManager.save(dto, false));
    }

    @PostMapping("/statements/zh")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> saveChinese(@RequestBody RemoteStatementDTO dto) {
        return CommonResult.successResponse(remoteStatementManager.save(dto, true));
    }
}
