package top.hcode.hoj.controller.oj;

import com.fasterxml.jackson.databind.JsonNode;
import org.apache.shiro.authz.annotation.RequiresAuthentication;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.ResponseEntity;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.ai.*;
import top.hcode.hoj.utils.ShiroUtils;
import javax.servlet.http.HttpServletResponse;
import java.util.*;
import java.util.function.Supplier;

@RestController
@RequestMapping("/api")
public class PlanningController {
    @Autowired private PlanningRunStore runs;
    @Autowired private LearningSchedule schedules;
    @Autowired private LearningAccountTasks tasks;
    @Autowired private PlanningExplanation explanations;
    @Autowired private LearningReview reviews;
    @Autowired private PlanningPreferences preferences;
    @Autowired private AiAccessGuard access;
    private String uid() { return ShiroUtils.getProfile().getUid(); }
    private ResponseEntity<CommonResult<Map<String,Object>>> execute(Supplier<Map<String,Object>> op) {
        try { return ResponseEntity.ok(CommonResult.successResponse(op.get())); }
        catch(ObjectiveException e) { return ResponseEntity.status(e.getStatus()).body(CommonResult.errorResponse(e.getMessage(),e.getStatus())); }
    }
    @ModelAttribute public void noCache(HttpServletResponse res) { res.setHeader("Cache-Control","no-store"); }

    @PostMapping("/ai/agent/runs") @RequiresAuthentication @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String,Object>>> start(@RequestBody PlanningRunStore.Request r) { return execute(()->runs.submit(uid(),r)); }
    @GetMapping("/ai/agent/runs/{id}") @RequiresAuthentication @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String,Object>>> status(@PathVariable String id) { return execute(()->runs.status(uid(),id)); }
    @PostMapping("/ai/agent/runs/{id}/cancel") @RequiresAuthentication @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String,Object>>> cancel(@PathVariable String id) { return execute(()->runs.cancel(uid(),id)); }

    @GetMapping("/learning/schedules") @RequiresAuthentication @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String,Object>>> overview() { return execute(()->schedules.overview(uid())); }
    @GetMapping("/learning/schedules/{id}") @RequiresAuthentication @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String,Object>>> draft(@PathVariable String id) { return execute(()->schedules.draft(uid(),id)); }
    public static class Change { public String draftRef,preferenceVersion; public Integer baseRevision; public JsonNode command; public boolean swapConflictingSlot; }
    @PostMapping("/learning/schedules/{id}/preview") @RequiresAuthentication @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String,Object>>> preview(@PathVariable String id,@RequestBody PlanningExplanation.Request r) { return execute(()->explanations.preview(uid(),id,r)); }
    @PostMapping("/learning/schedules/{id}/explain") @RequiresAuthentication @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String,Object>>> explain(@PathVariable String id,@RequestBody PlanningExplanation.Request r) { return execute(()->explanations.explain(uid(),id,r)); }
    @PostMapping("/learning/schedules") @RequiresAuthentication @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String,Object>>> change(@RequestBody Change r) {
        return execute(()->schedules.changeRule(uid(),r.draftRef,r.baseRevision,r.command,r.preferenceVersion,r.swapConflictingSlot));
    }
    @DeleteMapping("/learning/schedules/{id}") @RequiresAuthentication @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String,Object>>> discard(@PathVariable String id,@RequestParam int revision) { return execute(()->schedules.discard(uid(),id,revision)); }
    @PostMapping("/learning/schedules/{id}/confirm") @RequiresAuthentication @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String,Object>>> confirm(@PathVariable String id,@RequestParam int revision) { return execute(()->schedules.confirm(uid(),id,revision)); }

    @GetMapping("/learning/account-tasks") @RequiresAuthentication @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String,Object>>> tasks(@RequestParam(required=false) String planId,@RequestParam(defaultValue="1") int page,@RequestParam(required=false) String day) { return execute(()->tasks.list(uid(),planId,page,day)); }
    @PostMapping("/learning/account-tasks") @RequiresAuthentication @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String,Object>>> addTodo(@RequestBody LearningAccountTasks.TodoChange input) { return execute(()->tasks.addTodo(uid(),input)); }
    @PatchMapping("/learning/account-tasks/{id}") @RequiresAuthentication @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String,Object>>> updateTodo(@PathVariable String id,@RequestBody LearningAccountTasks.TodoChange input) { return execute(()->tasks.updateTodo(uid(),id,input)); }
    @DeleteMapping("/learning/account-tasks/{id}") @RequiresAuthentication @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String,Object>>> deleteTodo(@PathVariable String id,@RequestParam int revision) { return execute(()->tasks.deleteTodo(uid(),id,revision)); }
    public static class Edit { public Integer revision; public String operation,fromDate,toDate; }
    @PutMapping("/learning/account-tasks/{id}") @RequiresAuthentication @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String,Object>>> edit(@PathVariable String id,@RequestBody Edit r) { return execute(()->tasks.edit(uid(),id,r.revision,r.operation,r.fromDate,r.toDate)); }
    @PostMapping("/learning/account-tasks/import") @RequiresAuthentication @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String,Object>>> importTodos(@RequestBody List<LearningAccountTasks.LegacyTodo> items) { return execute(()->tasks.importTodos(uid(),items)); }

    @GetMapping("/learning/reviews/{kind}/{id}") @RequiresAuthentication @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String,Object>>> review(@PathVariable String kind,@PathVariable String id) { return execute(()->reviews.view(uid(),kind,id)); }
    @PostMapping("/learning/reviews/{kind}/{id}/explain") @RequiresAuthentication @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String,Object>>> explainReview(@PathVariable String kind,@PathVariable String id,@RequestBody LearningReview.Consent consent) { return execute(()->reviews.explain(uid(),kind,id,consent)); }

    @PutMapping("/learning/schedules/preference") @RequiresAuthentication @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String,Object>>> savePreference(@RequestBody PlanningPreferences.Input input) {
        return execute(()->{String uid=uid();access.requirePlanning(uid);return preferences.save(uid,input);});
    }
    @DeleteMapping("/learning/schedules/preference") @RequiresAuthentication @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String,Object>>> forgetPreference() {
        return execute(()->{preferences.forget(uid());return Collections.emptyMap();});
    }
    @PostMapping("/learning/schedules/{id}/displayed") @RequiresAuthentication @RequiresPermissions("submit")
    public ResponseEntity<CommonResult<Map<String,Object>>> displayed(@PathVariable String id) {
        return execute(()->{schedules.displayed(uid(),id);return Collections.emptyMap();});
    }
}
