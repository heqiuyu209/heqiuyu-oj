package top.hcode.hoj.controller.admin;

import org.apache.shiro.authz.annotation.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.oj.external.NowCoderCatalogManager;
import top.hcode.hoj.manager.oj.external.NowCoderSourceManager;
import top.hcode.hoj.pojo.dto.RemoteStatementDTO;
import java.util.Map;
import java.util.function.Supplier;
import javax.servlet.http.HttpServletResponse;

@RestController @RequestMapping("/api/admin/remote-sources/nowcoder")
public class NowCoderRemoteSourceController {
    @Autowired private NowCoderCatalogManager catalogue;
    @Autowired private NowCoderSourceManager discovery;
    @ModelAttribute public void noCache(HttpServletResponse response){response.setHeader("Cache-Control","no-store");}
    private CommonResult<Map<String,Object>> call(Supplier<Map<String,Object>> action){try{return CommonResult.successResponse(action.get());}catch(ObjectiveException e){return CommonResult.errorResponse(e.getMessage(),e.getStatus());}}
    @GetMapping("") @RequiresAuthentication @RequiresRoles(value={"root","admin","problem_admin"},logical=Logical.OR)
    public CommonResult<Map<String,Object>> list(@RequestParam(defaultValue="1") int page,@RequestParam(required=false) String keyword,@RequestParam(required=false) Integer ratingMin,@RequestParam(required=false) Integer ratingMax,@RequestParam(required=false) Boolean importedOnly){return call(()->catalogue.list(page,keyword,ratingMin,ratingMax,importedOnly));}
    @PostMapping("/sync") @RequiresAuthentication @RequiresRoles(value={"root","admin","problem_admin"},logical=Logical.OR)
    public CommonResult<Map<String,Object>> sync(){return call(catalogue::requestSync);}
    @PostMapping("/lookup") @RequiresAuthentication @RequiresRoles(value={"root","admin","problem_admin"},logical=Logical.OR)
    public CommonResult<Map<String,Object>> lookup(@RequestBody RemoteStatementDTO dto){return call(()->discovery.lookup(dto.getSourceId()));}
}
