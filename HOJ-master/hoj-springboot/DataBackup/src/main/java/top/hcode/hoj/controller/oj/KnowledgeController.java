package top.hcode.hoj.controller.oj;

import org.apache.shiro.authz.annotation.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.common.result.ResultStatus;
import top.hcode.hoj.manager.oj.LearningActivityManager;
import top.hcode.hoj.manager.oj.ai.KnowledgeManager;
import top.hcode.hoj.manager.oj.ai.KnowledgeLearningManager;
import top.hcode.hoj.manager.oj.ai.AiAssistantManager;
import top.hcode.hoj.manager.oj.ai.KnowledgePdfManager;
import top.hcode.hoj.controller.KnowledgePdfResponse;
import top.hcode.hoj.pojo.dto.KnowledgeDTO;
import top.hcode.hoj.utils.ShiroUtils;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import java.util.Map;
import java.util.function.Supplier;

@RestController @RequestMapping("/api/knowledge")
public class KnowledgeController {
    @Autowired private KnowledgeManager manager;
    @Autowired private KnowledgeLearningManager learning;
    @Autowired private AiAssistantManager assistant;
    @Autowired private KnowledgePdfManager pdf;
    @Autowired private LearningActivityManager activity;
    @ModelAttribute public void noCache(HttpServletResponse response){response.setHeader("Cache-Control","no-store");}
    private CommonResult<Map<String,Object>> call(Supplier<Map<String,Object>> action){try{return CommonResult.successResponse(action.get());}catch(ObjectiveException e){return CommonResult.errorResponse(e.getMessage(),e.getStatus());}}
    @RequiresAuthentication @RequiresPermissions("submit")
    @GetMapping("/learning-path")
    public CommonResult<Map<String, Object>> learningPath() {
        return call(() -> learning.path());
    }

    @RequiresAuthentication @RequiresPermissions("submit")
    @PostMapping("/learning-path/progress")
    public CommonResult<Map<String, Object>> learningProgress(@RequestBody KnowledgeDTO.LessonProgress event) {
        return call(() -> learning.record(event));
    }
    @RequiresAuthentication @RequiresPermissions("submit")
    @GetMapping("/documents") public CommonResult<Map<String,Object>> directory(@RequestParam(defaultValue="1")int page,@RequestParam(required=false)String keyword){return call(()->manager.directory(page,keyword));}
    @RequiresAuthentication @RequiresPermissions("submit")
    @PostMapping("/search") public CommonResult<Map<String,Object>> search(@RequestBody KnowledgeDTO.Search dto){return call(()->manager.search(dto));}
    @RequiresAuthentication @RequiresPermissions("submit")
    @PostMapping("/answer") public CommonResult<Map<String,Object>> answer(@RequestBody KnowledgeDTO.Question dto){return call(()->assistant.answerKnowledge(dto));}
    @RequiresAuthentication @RequiresPermissions("submit")
    @GetMapping("/documents/{id}") public CommonResult<Map<String,Object>> read(@PathVariable String id,@RequestParam(required=false)Integer version){
        return call(() -> {
            Map<String, Object> doc = manager.read(id, version);
            if (activity != null && doc != null) {
                try {
                    String uid = ShiroUtils.getProfile().getUid();
                    String title = doc.get("title") == null ? id : String.valueOf(doc.get("title"));
                    String format = doc.get("format") == null ? null : String.valueOf(doc.get("format"));
                    activity.record(uid, LearningActivityManager.EVENT_DOC_VIEW, id, title, format, 0);
                } catch (RuntimeException ignored) {
                }
            }
            return doc;
        });
    }
    @RequiresAuthentication @RequiresPermissions("submit")
    @GetMapping("/documents/{id}/original") public void original(@PathVariable String id,@RequestParam(required=false)Integer version,HttpServletResponse response) throws IOException {
        KnowledgePdfResponse.send(response, writer -> {
            pdf.userOriginal(id, version, writer);
            if (activity != null) {
                try {
                    String uid = ShiroUtils.getProfile().getUid();
                    String title = id;
                    try {
                        Map<String, Object> doc = manager.read(id, version);
                        if (doc != null && doc.get("title") != null) {
                            title = String.valueOf(doc.get("title"));
                        }
                    } catch (RuntimeException ignored) {
                    }
                    activity.record(uid, LearningActivityManager.EVENT_DOC_DOWNLOAD, id, title, "pdf", 0);
                } catch (RuntimeException ignored) {
                }
            }
        });
    }

    @RequiresAuthentication
    @PostMapping("/activity")
    public CommonResult<Map<String, Object>> recordActivity(@RequestBody(required = false) Map<String, Object> body) {
        if (body == null) {
            return CommonResult.errorResponse("缺少事件内容", ResultStatus.FAIL);
        }
        String uid = ShiroUtils.getProfile().getUid();
        String eventType = body.get("eventType") == null ? null : String.valueOf(body.get("eventType"));
        String targetId = body.get("targetId") == null ? null : String.valueOf(body.get("targetId"));
        String targetTitle = body.get("targetTitle") == null ? null : String.valueOf(body.get("targetTitle"));
        String format = body.get("format") == null ? null : String.valueOf(body.get("format"));
        int durationSec = 0;
        Object rawDur = body.get("durationSec");
        if (rawDur instanceof Number) {
            durationSec = ((Number) rawDur).intValue();
        } else if (rawDur != null) {
            try {
                durationSec = Integer.parseInt(String.valueOf(rawDur).trim());
            } catch (NumberFormatException e) {
                durationSec = 0;
            }
        }
        boolean recorded = activity.record(uid, eventType, targetId, targetTitle, format, durationSec);
        if (!recorded) {
            return CommonResult.errorResponse("无效的学习行为事件", ResultStatus.FAIL);
        }
        return CommonResult.successResponse(Collections.singletonMap("recorded", Boolean.TRUE));
    }
}
