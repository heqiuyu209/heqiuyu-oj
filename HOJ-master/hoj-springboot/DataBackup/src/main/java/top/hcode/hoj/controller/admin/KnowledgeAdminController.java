package top.hcode.hoj.controller.admin;

import org.apache.shiro.authz.annotation.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.ai.KnowledgeAsyncJobManager;
import top.hcode.hoj.manager.oj.ai.KnowledgeManager;
import top.hcode.hoj.manager.oj.ai.KnowledgeLectureManager;
import top.hcode.hoj.manager.oj.ai.KnowledgePdfManager;
import top.hcode.hoj.manager.oj.ai.KnowledgeVideoSources;
import top.hcode.hoj.controller.KnowledgePdfResponse;
import top.hcode.hoj.pojo.dto.KnowledgeDTO;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Map;
import java.util.function.Supplier;

@RestController @RequestMapping("/api/admin/knowledge")
public class KnowledgeAdminController {
    @Autowired private KnowledgeManager manager;
    @Autowired private KnowledgePdfManager pdf;
    @Autowired private KnowledgeVideoSources videos;
    @Autowired private KnowledgeLectureManager knowledgeLectures;
    @Autowired(required = false) private KnowledgeAsyncJobManager asyncJobs;

    @RequiresAuthentication @RequiresRoles(value={"root","admin"},logical=Logical.OR)
    @GetMapping("/async-jobs/{jobId}")
    public CommonResult<Map<String,Object>> asyncJob(@PathVariable String jobId) {
        return call(() -> {
            if (asyncJobs == null) throw new ObjectiveException(503, "异步任务服务尚未就绪");
            return asyncJobs.getJob(jobId);
        });
    }

    @RequiresAuthentication @RequiresRoles(value={"root","admin"},logical=Logical.OR)
    @GetMapping("/documents/{id}/versions/{version}/lecture-excerpt")
    public CommonResult<Map<String,Object>> lectureExcerpt(@PathVariable String id, @PathVariable int version,
                                                          @RequestParam(defaultValue="1") int section,
                                                          @RequestParam(required=false) Integer topic) {
        return call(() -> knowledgeLectures.preview(id, version, section, topic));
    }

    @RequiresAuthentication @RequiresRoles(value={"root","admin"},logical=Logical.OR)
    @PostMapping("/documents/{id}/versions/{version}/lecture-draft")
    public CommonResult<Map<String,Object>> lectureDraft(@PathVariable String id, @PathVariable int version,
                                                         @RequestBody KnowledgeDTO.LectureDraft body) {
        return call(() -> asyncJobs != null ? asyncJobs.submitLectureDraft(id, version, body) : knowledgeLectures.generate(id, version, body));
    }

    @RequiresAuthentication @RequiresRoles(value={"root","admin"},logical=Logical.OR)
    @PostMapping("/documents/{id}/versions/{version}/code-templates")
    public CommonResult<Map<String,Object>> codeTemplates(@PathVariable String id, @PathVariable int version,
                                                          @RequestBody KnowledgeDTO.CodeTemplates body) {
        return call(() -> asyncJobs != null ? asyncJobs.submitCodeTemplates(id, version, body) : knowledgeLectures.generateCodeTemplates(id, version, body));
    }
    @ModelAttribute public void noCache(HttpServletResponse response){response.setHeader("Cache-Control","no-store");}
    private CommonResult<Map<String,Object>> call(Supplier<Map<String,Object>> action){try{return CommonResult.successResponse(action.get());}catch(ObjectiveException e){return CommonResult.errorResponse(e.getMessage(),e.getStatus());}}
    @RequiresAuthentication @RequiresRoles(value={"root","admin"},logical=Logical.OR)
    @GetMapping("") public CommonResult<Map<String,Object>> list(@RequestParam(defaultValue="1")int page,@RequestParam(required=false)String keyword){return call(()->manager.list(page,keyword));}
    @RequiresAuthentication @RequiresRoles(value={"root","admin"},logical=Logical.OR)
    @PostMapping("/documents") public CommonResult<Map<String,Object>> create(@RequestBody KnowledgeDTO.Upload dto){return call(()->manager.create(dto));}
    @RequiresAuthentication @RequiresRoles(value={"root","admin"},logical=Logical.OR)
    @GetMapping("/documents/{id}") public CommonResult<Map<String,Object>> detail(@PathVariable String id){return call(()->manager.detail(id));}
    @RequiresAuthentication @RequiresRoles(value={"root","admin"},logical=Logical.OR)
    @GetMapping("/documents/{id}/versions/{version}") public CommonResult<Map<String,Object>> version(@PathVariable String id,@PathVariable int version){return call(()->manager.adminVersion(id,version));}
    @RequiresAuthentication @RequiresRoles(value={"root","admin"},logical=Logical.OR)
    @PostMapping("/documents/{id}/versions") public CommonResult<Map<String,Object>> upload(@PathVariable String id,@RequestBody KnowledgeDTO.Upload dto){return call(()->dto!=null&&"pdf".equals(dto.getFormat())?pdf.reuse(id,dto):dto!=null&&"video".equals(dto.getFormat())?videos.reuse(id,dto):manager.upload(id,dto));}
    @RequiresAuthentication @RequiresRoles(value={"root","admin"},logical=Logical.OR)
    @PostMapping(value="/documents/pdf",consumes="application/pdf")
    public CommonResult<Map<String,Object>> createPdf(@RequestParam String title,@RequestParam String visibility,@RequestParam String requestId,@RequestParam String fileName,@RequestParam(defaultValue="false") boolean ocr,HttpServletRequest request) throws IOException {
        KnowledgeDTO.Upload dto=pdfMetadata(title,visibility,requestId,null);
        dto.setOcr(ocr);
        boolean async="true".equals(request.getParameter("async"));
        return call(()->async?pdf.upload(null,dto,fileName,input(request),request.getContentLengthLong(),true):pdf.upload(null,dto,fileName,input(request),request.getContentLengthLong()));
    }
    @RequiresAuthentication @RequiresRoles(value={"root","admin"},logical=Logical.OR)
    @PostMapping(value="/documents/{id}/pdf-versions",consumes="application/pdf")
    public CommonResult<Map<String,Object>> uploadPdf(@PathVariable String id,@RequestParam String title,@RequestParam String visibility,@RequestParam String requestId,@RequestParam String fileName,@RequestParam Long expectedRevision,@RequestParam(defaultValue="false") boolean ocr,HttpServletRequest request) throws IOException {
        KnowledgeDTO.Upload dto=pdfMetadata(title,visibility,requestId,expectedRevision);
        dto.setOcr(ocr);
        boolean async="true".equals(request.getParameter("async"));
        return call(()->async?pdf.upload(id,dto,fileName,input(request),request.getContentLengthLong(),true):pdf.upload(id,dto,fileName,input(request),request.getContentLengthLong()));
    }
    @RequiresAuthentication @RequiresRoles(value={"root","admin"},logical=Logical.OR)
    @GetMapping("/documents/{id}/versions/{version}/index-progress")
    public CommonResult<Map<String,Object>> indexProgress(@PathVariable String id, @PathVariable int version) {
        return call(() -> manager.indexProgress(id, version));
    }

    @RequiresAuthentication @RequiresRoles(value={"root","admin"},logical=Logical.OR)
    @PostMapping("/documents/{id}/versions/{version}/reextract")
    public CommonResult<Map<String,Object>> reextract(@PathVariable String id, @PathVariable int version,
                                                      @RequestBody KnowledgeDTO.Upload request) {
        return call(() -> request != null && request.isAsync() ? pdf.reextract(id, version, request, true) : pdf.reextract(id, version, request));
    }

    @RequiresAuthentication @RequiresRoles(value={"root","admin"},logical=Logical.OR)
    @GetMapping("/review-queue")
    public CommonResult<Map<String,Object>> reviewQueue() {
        return call(manager::reviewQueue);
    }

    @RequiresAuthentication @RequiresRoles(value={"root","admin"},logical=Logical.OR)
    @PostMapping("/documents/{id}/versions/{version}/approve-index")
    public CommonResult<Map<String,Object>> approveIndex(@PathVariable String id, @PathVariable int version,
                                                         @RequestBody KnowledgeDTO.Change dto) {
        return call(() -> manager.approveIndex(id, version, dto));
    }

    @RequiresAuthentication @RequiresRoles(value={"root","admin"},logical=Logical.OR)
    @PostMapping("/clean-text")
    public CommonResult<Map<String,Object>> cleanText(@RequestBody KnowledgeDTO.CleanText dto) {
        return call(() -> manager.cleanText(dto));
    }

    private KnowledgeDTO.Upload pdfMetadata(String title,String visibility,String requestId,Long expectedRevision){KnowledgeDTO.Upload dto=new KnowledgeDTO.Upload();dto.setTitle(title);dto.setVisibility(visibility);dto.setRequestId(requestId);dto.setExpectedRevision(expectedRevision);return dto;}
    private java.io.InputStream input(HttpServletRequest request){try{return request.getInputStream();}catch(IOException e){throw new ObjectiveException(400,"PDF 文件读取失败");}}
    @RequiresAuthentication @RequiresRoles(value={"root","admin"},logical=Logical.OR)
    @GetMapping("/documents/{id}/versions/{version}/original")
    public void original(@PathVariable String id,@PathVariable int version,HttpServletResponse response) throws IOException {KnowledgePdfResponse.send(response,writer->pdf.adminOriginal(id,version,writer));}
    @RequiresAuthentication @RequiresRoles(value={"root","admin"},logical=Logical.OR)
    @PostMapping("/documents/{id}/publish") public CommonResult<Map<String,Object>> publish(@PathVariable String id,@RequestBody KnowledgeDTO.Change dto){return call(()->manager.publish(id,dto));}
    @RequiresAuthentication @RequiresRoles(value={"root","admin"},logical=Logical.OR)
    @PostMapping("/documents/{id}/unpublish") public CommonResult<Map<String,Object>> unpublish(@PathVariable String id,@RequestBody KnowledgeDTO.Change dto){return call(()->manager.unpublish(id,dto));}
    @RequiresAuthentication @RequiresRoles(value={"root","admin"},logical=Logical.OR)
    @PutMapping("/documents/{id}/visibility") public CommonResult<Map<String,Object>> visibility(@PathVariable String id,@RequestBody KnowledgeDTO.Change dto){return call(()->manager.changeVisibility(id,dto));}
    @RequiresAuthentication @RequiresRoles(value={"root","admin"},logical=Logical.OR)
    @PostMapping("/documents/{id}/delete") public CommonResult<Map<String,Object>> delete(@PathVariable String id,@RequestBody KnowledgeDTO.Change dto){return call(()->manager.remove(id,dto));}
    @RequiresAuthentication @RequiresRoles(value={"root","admin"},logical=Logical.OR)
    @PostMapping("/sync-status") public CommonResult<Map<String,Object>> syncStatus(){return call(manager::syncAllDocumentStatuses);}
    @RequiresAuthentication @RequiresRoles(value={"root","admin"},logical=Logical.OR)
    @PostMapping("/documents/{id}/versions/{version}/retry") public CommonResult<Map<String,Object>> retry(@PathVariable String id,@PathVariable int version,@RequestBody KnowledgeDTO.Change dto){return call(()->manager.retry(id,version,dto));}
}
