package top.hcode.hoj.controller.oj;

import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.web.bind.annotation.*;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.ProgrammingVirtualManager;
import top.hcode.hoj.pojo.dto.VirtualContestDTO;

import javax.servlet.http.HttpServletResponse;
import java.util.Map;
import java.util.function.Supplier;

@RestController
@RequestMapping("/api/vp")
public class ProgrammingVirtualController {
    private final ProgrammingVirtualManager manager;

    public ProgrammingVirtualController(ProgrammingVirtualManager manager) { this.manager = manager; }

    @ModelAttribute
    public void noCache(HttpServletResponse response) { response.setHeader("Cache-Control", "no-store"); }

    @GetMapping("/{kind}/{id}")
    @RequiresAuthentication
    public CommonResult<Map<String, Object>> current(@PathVariable String kind, @PathVariable Long id) {
        return response(() -> manager.current(kind, id));
    }

    @PostMapping("/{kind}/{id}")
    @RequiresAuthentication
    @RequiresPermissions("submit")
    public CommonResult<Map<String, Object>> start(@PathVariable String kind, @PathVariable Long id,
                                                   @RequestBody VirtualContestDTO request) {
        return response(() -> manager.start(kind, id, request));
    }

    @GetMapping("/runs/{id}")
    @RequiresAuthentication
    public CommonResult<Map<String, Object>> detail(@PathVariable Long id) {
        return response(() -> manager.detail(id));
    }

    @PostMapping("/runs/{id}/sync")
    @RequiresAuthentication
    @RequiresPermissions("submit")
    public CommonResult<Map<String, Object>> sync(@PathVariable Long id) {
        return response(() -> manager.sync(id));
    }

    private CommonResult<Map<String, Object>> response(Supplier<Map<String, Object>> action) {
        try {
            return CommonResult.successResponse(action.get());
        } catch (ObjectiveException error) {
            return CommonResult.errorResponse(error.getMessage(), error.getStatus());
        }
    }
}
