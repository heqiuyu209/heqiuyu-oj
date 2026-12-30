package top.hcode.hoj.controller.admin;

import org.apache.shiro.authz.annotation.Logical;
import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.apache.shiro.authz.annotation.RequiresRoles;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.external.NowCoderStatementClient;
import top.hcode.hoj.manager.oj.external.ProblemIdentity;
import top.hcode.hoj.manager.oj.external.RemoteStatementManager;
import top.hcode.hoj.pojo.dto.RemoteStatementDTO;

import javax.servlet.http.HttpServletResponse;
import java.util.Map;
import java.util.function.Supplier;

@RestController
@RequestMapping("/api/admin/remote-sources/statements")
public class AdminRemoteStatementController {
    @Autowired
    private RemoteStatementManager statements;

    @ModelAttribute
    public void noCache(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    private CommonResult<Map<String, Object>> call(Supplier<Map<String, Object>> action) {
        try {
            return CommonResult.successResponse(action.get());
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }

    private boolean isNowCoder(String key) {
        return key != null && key.startsWith("nowcoder:");
    }

    private String requireDirectFetchKey(String key) {
        if (key != null && key.startsWith("atcoder:task:")) {
            try {
                if (key.equals(ProblemIdentity.atcoder(key.substring("atcoder:task:".length())))) {
                    return key;
                }
            } catch (RuntimeException ignored) {
            }
            throw new ObjectiveException(400, "AtCoder 题源编号无效");
        }
        if (isNowCoder(key)) {
            NowCoderStatementClient.ref(key);
            return key;
        }
        throw new ObjectiveException(400, "该平台不支持后端直连抓取，请使用 CDUTETC Kit 采集或导入网页 HTML");
    }

    @GetMapping("")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> statement(@RequestParam String problemKey) {
        return call(() -> statements.adminView(problemKey));
    }

    @PostMapping("/en")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> english(@RequestBody RemoteStatementDTO dto) {
        return call(() -> {
            String key = dto == null ? null : dto.getProblemKey();
            return statements.save(dto, isNowCoder(key));
        });
    }

    @PostMapping("/zh")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> chinese(@RequestBody RemoteStatementDTO dto) {
        return call(() -> {
            String key = dto == null ? null : dto.getProblemKey();
            return statements.save(dto, !isNowCoder(key));
        });
    }

    @PostMapping("/imports")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> request(@RequestBody RemoteStatementDTO dto) {
        return call(() -> statements.request(requireDirectFetchKey(dto == null ? null : dto.getProblemKey())));
    }

    @PostMapping("/refresh")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> refresh(@RequestBody RemoteStatementDTO dto) {
        return call(() -> statements.refresh(
                requireDirectFetchKey(dto == null ? null : dto.getProblemKey()),
                dto == null ? null : dto.getAutoRefresh()));
    }
}
