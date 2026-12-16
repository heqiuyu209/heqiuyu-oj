package top.hcode.hoj.controller.oj;

import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import top.hcode.hoj.annotation.AnonApi;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.ContestProctorManager;
import top.hcode.hoj.pojo.dto.ContestProctorDTO;
import top.hcode.hoj.utils.IpUtils;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.util.Map;
import java.util.function.Supplier;

@RestController
@RequestMapping("/api/contest/proctor")
public class ContestProctorController {
    @Autowired private ContestProctorManager manager;

    @ModelAttribute
    public void noCache(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    @PostMapping("/session")
    @RequiresAuthentication
    public CommonResult<Map<String, Object>> session(@RequestBody ContestProctorDTO.SessionReq req, HttpServletRequest request) {
        return run(() -> manager.initSession(req, IpUtils.getUserIpAddr(request), request.getHeader("User-Agent")));
    }

    @PostMapping("/events")
    @RequiresAuthentication
    public CommonResult<Map<String, Object>> events(@RequestBody ContestProctorDTO.EventsReq req, HttpServletRequest request) {
        return run(() -> manager.reportEvents(req, IpUtils.getUserIpAddr(request), request.getHeader("User-Agent")));
    }

    @PostMapping("/snapshot")
    @RequiresAuthentication
    public CommonResult<Map<String, Object>> snapshot(@RequestBody ContestProctorDTO.SnapshotReq req, HttpServletRequest request) {
        return run(() -> manager.reportSnapshot(req, IpUtils.getUserIpAddr(request), request.getHeader("User-Agent")));
    }

    @PostMapping("/bind")
    @AnonApi
    public CommonResult<Map<String, Object>> bind(
            @RequestHeader(value = "X-HOJ-Proctor-Claim", required = false) String claimToken,
            @RequestBody(required = false) ContestProctorDTO.BindReq req,
            HttpServletRequest request) {
        return run(() -> manager.bindExtension(claimToken, req, IpUtils.getUserIpAddr(request)));
    }

    @PostMapping("/heartbeat")
    @AnonApi
    public CommonResult<Map<String, Object>> heartbeat(
            @RequestHeader(value = "X-HOJ-Proctor-Token", required = false) String hbToken,
            @RequestBody(required = false) ContestProctorDTO.HeartbeatReq req,
            HttpServletRequest request) {
        return run(() -> manager.heartbeat(hbToken, req, IpUtils.getUserIpAddr(request)));
    }

    @GetMapping("/admin/summary")
    @RequiresAuthentication
    public CommonResult<Map<String, Object>> adminSummary(@RequestParam("cid") Long cid) {
        return run(() -> manager.adminSummary(cid));
    }

    @GetMapping("/admin/detail")
    @RequiresAuthentication
    public CommonResult<Map<String, Object>> adminDetail(@RequestParam("cid") Long cid, @RequestParam("uid") String uid) {
        return run(() -> manager.adminDetail(cid, uid));
    }

    @PutMapping("/admin/review")
    @RequiresAuthentication
    public CommonResult<Map<String, Object>> adminReview(@RequestBody ContestProctorDTO.ReviewReq req) {
        return run(() -> manager.adminReview(req));
    }

    private CommonResult<Map<String, Object>> run(Supplier<Map<String, Object>> action) {
        try {
            return CommonResult.successResponse(action.get());
        } catch (ObjectiveException e) {
            return CommonResult.errorResponse(e.getMessage(), e.getStatus());
        }
    }
}
