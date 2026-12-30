package top.hcode.hoj.controller.admin;

import org.apache.shiro.authz.annotation.Logical;
import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.apache.shiro.authz.annotation.RequiresRoles;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.external.ContestGhostBoardManager;
import top.hcode.hoj.manager.oj.external.RemoteContestImportManager;

import javax.servlet.http.HttpServletResponse;
import java.util.Collections;
import java.util.Map;
import java.util.function.Supplier;

@RestController
@RequestMapping("/api/admin/remote-contests")
public class AdminRemoteContestImportController {
    @Autowired
    private RemoteContestImportManager importer;

    @Autowired
    private ContestGhostBoardManager ghostBoards;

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

    @GetMapping("/search")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> search(
            @RequestParam String source,
            @RequestParam(required = false, defaultValue = "") String keyword) {
        return call(() -> importer.search(source, keyword));
    }

    @PostMapping("/preview")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> preview(@RequestBody Map<String, Object> body) {
        return call(() -> importer.preview(body == null ? Collections.emptyMap() : body));
    }

    @PostMapping("/import")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> importContest(@RequestBody Map<String, Object> body) {
        return call(() -> importer.importContestOrTraining(body == null ? Collections.emptyMap() : body));
    }

    @PostMapping("/ghost-board/{cid}/import")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> importGhostBoard(
            @PathVariable long cid,
            @RequestBody Map<String, Object> body) {
        String path = body == null ? null : (String) body.get("contestKey");
        return call(() -> ghostBoards.importFromXcpcioPath(cid, path));
    }

    @DeleteMapping("/ghost-board/{cid}")
    @RequiresAuthentication
    @RequiresRoles(value = {"root", "admin", "problem_admin"}, logical = Logical.OR)
    public CommonResult<Map<String, Object>> clearGhostBoard(@PathVariable long cid) {
        return call(() -> {
            ghostBoards.clearGhostBoard(cid);
            return ghostBoards.ghostSummary(cid);
        });
    }
}
