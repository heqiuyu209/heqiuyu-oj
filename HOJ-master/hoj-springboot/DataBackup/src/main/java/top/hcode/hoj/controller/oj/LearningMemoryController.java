package top.hcode.hoj.controller.oj;

import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.judge.learning.SemanticClaimStore;
import top.hcode.hoj.judge.learning.SemanticGrouping;
import top.hcode.hoj.utils.ShiroUtils;

import javax.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.ModelAttribute;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 语义记忆接口。
 *
 * 与 /api/learning/claim（U5 实验链路）并列，不动原有接口。
 * 本组接口全部落在正式表（learning_claim 系列），v0 仅作为升级来源被读取。
 */
@RestController
@RequestMapping("/api/learning/memory")
public class LearningMemoryController {

    private final SemanticClaimStore store;
    private final SemanticGrouping grouping;

    public LearningMemoryController(SemanticClaimStore store, SemanticGrouping grouping) {
        this.store = store;
        this.grouping = grouping;
    }

    @ModelAttribute
    public void noCache(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    /** 把该提交在 v0 中抽出的卡点升级为正式卡点 */
    @PostMapping("/submission/{submitId}/upgrade")
    @RequiresAuthentication
    @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String, Object>>> upgrade(@PathVariable("submitId") long submitId) {
        return execute(() -> store.upgradeFromV0(ShiroUtils.getProfile().getUid(), submitId));
    }

    /** 列当前账号的卡点，可按状态筛选 */
    @GetMapping("/claims")
    @RequiresAuthentication
    @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String, Object>>> claims(
            @RequestParam(value = "status", required = false) Integer status,
            @RequestParam(value = "limit", required = false, defaultValue = "20") int limit) {
        return execute(() -> store.list(ShiroUtils.getProfile().getUid(), status, limit));
    }

    @PostMapping("/claims")
    @RequiresAuthentication
    @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String, Object>>> createClaim(@RequestBody CreateClaimRequest request) {
        return execute(() -> {
            if (request == null || request.title == null || request.title.trim().isEmpty()) {
                throw new ObjectiveException(400, "请填写学习卡点内容");
            }
            return store.createManual(ShiroUtils.getProfile().getUid(),
                    request.title, request.scopeKind, request.scopeRef, request.scopeNote, request.sourceRef);
        });
    }

    /** 单条卡点详情，含全部证据 */
    @GetMapping("/claims/{claimId}")
    @RequiresAuthentication
    @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String, Object>>> claim(@PathVariable("claimId") long claimId) {
        return execute(() -> store.detail(ShiroUtils.getProfile().getUid(), claimId));
    }

    /** 手工挂证据，主要用于补录和错误纠正 */
    @PostMapping("/claims/{claimId}/evidence")
    @RequiresAuthentication
    @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String, Object>>> evidence(@PathVariable("claimId") long claimId,
                                                                     @RequestBody EvidenceRequest request) {
        return execute(() -> {
            if (request == null || request.kind == null || request.supports == null) {
                throw new ObjectiveException(400, "缺少必要的证据参数：kind、ref、supports");
            }
            return store.attachEvidence(ShiroUtils.getProfile().getUid(), claimId,
                    request.kind, request.ref, request.revision, request.supports, request.scopeNote);
        });
    }

    /** 转已解决，校验 D19 关闭条件 */
    @PostMapping("/claims/{claimId}/resolve")
    @RequiresAuthentication
    @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String, Object>>> resolve(@PathVariable("claimId") long claimId) {
        return execute(() -> store.resolve(ShiroUtils.getProfile().getUid(), claimId));
    }

    /** 手工建组 */
    @PostMapping("/groups")
    @RequiresAuthentication
    @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String, Object>>> createGroup(@RequestBody GroupRequest request) {
        return execute(() -> {
            if (request == null) {
                throw new ObjectiveException(400, "缺少请求体");
            }
            return grouping.createGroup(ShiroUtils.getProfile().getUid(), request.claimIds);
        });
    }

    /** 列全部分组 */
    @GetMapping("/groups")
    @RequiresAuthentication
    @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String, Object>>> groups() {
        return execute(() -> grouping.groups(ShiroUtils.getProfile().getUid()));
    }

    /** 从分组中拆出一条卡点 */
    @PostMapping("/groups/{groupId}/claims/{claimId}/remove")
    @RequiresAuthentication
    @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String, Object>>> remove(@PathVariable("groupId") long groupId,
                                                                  @PathVariable("claimId") long claimId) {
        return execute(() -> grouping.remove(ShiroUtils.getProfile().getUid(), groupId, claimId));
    }

    /** 提合并建议 */
    @PostMapping("/merge-proposals")
    @RequiresAuthentication
    @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String, Object>>> propose(@RequestBody GroupRequest request) {
        return execute(() -> {
            if (request == null) {
                throw new ObjectiveException(400, "缺少请求体");
            }
            return grouping.propose(ShiroUtils.getProfile().getUid(), request.claimIds, request.reason);
        });
    }

    /** 列合并提案 */
    @GetMapping("/merge-proposals")
    @RequiresAuthentication
    @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String, Object>>> proposals(
            @RequestParam(value = "status", required = false) Integer status) {
        return execute(() -> grouping.proposals(ShiroUtils.getProfile().getUid(), status));
    }

    /** 审核合并提案，接受即建组 */
    @PostMapping("/merge-proposals/{proposalId}/review")
    @RequiresAuthentication
    @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String, Object>>> reviewProposal(@PathVariable("proposalId") long proposalId,
                                                                          @RequestBody ReviewRequest request) {
        return execute(() -> {
            if (request == null || request.accept == null) {
                throw new ObjectiveException(400, "缺少 accept 参数");
            }
            return grouping.reviewProposal(ShiroUtils.getProfile().getUid(), proposalId, request.accept, request.note);
        });
    }

    private ResponseEntity<CommonResult<Map<String, Object>>> execute(Supplier<Map<String, Object>> operation) {
        try {
            return ResponseEntity.ok(CommonResult.successResponse(operation.get()));
        } catch (ObjectiveException e) {
            return ResponseEntity.status(e.getStatus()).body(CommonResult.errorResponse(e.getMessage(), e.getStatus()));
        }
    }

    public static final class GroupRequest {
        public List<Long> claimIds;
        public String reason;
    }

    public static final class EvidenceRequest {
        public Integer kind;
        public String ref;
        public Long revision;
        public Integer supports;
        public String scopeNote;
    }

    public static final class ReviewRequest {
        public Boolean accept;
        public String note;
    }

    public static final class CreateClaimRequest {
        public String title;
        public Integer scopeKind;
        public Long scopeRef;
        public String scopeNote;
        public String sourceRef;
    }
}
