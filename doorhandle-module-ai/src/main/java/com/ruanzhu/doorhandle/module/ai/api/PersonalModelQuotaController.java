package com.ruanzhu.doorhandle.module.ai.api;

import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.common.Result;
import com.ruanzhu.doorhandle.module.ai.model.PersonalModelQuotaService;
import com.ruanzhu.doorhandle.module.ai.model.ModelQuotaAnalytics;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/agent/model-quotas")
@ConditionalOnProperty(prefix="app.model-budget",name="enabled",havingValue="true")
public class PersonalModelQuotaController {
    private final PersonalModelQuotaService service;
    // Defaults true for direct unit-test construction; Spring runtime sets app.model-budget.quota-management=false.
    private boolean quotaManagementEnabled = true;

    public PersonalModelQuotaController(PersonalModelQuotaService service){this.service=service;}

    @Value("${app.model-budget.quota-management:false}")
    public void setQuotaManagementEnabled(boolean enabled){this.quotaManagementEnabled=enabled;}

    @ModelAttribute
    public void privateResponse(jakarta.servlet.http.HttpServletResponse response){response.setHeader("Cache-Control","private, no-store");}
    @GetMapping("/mine")
    public Result<List<PersonalModelQuotaService.MineModel>> mine(){requireQuotaManagement();return Result.success(service.mine());}
    @GetMapping("/analytics")
    public Result<ModelQuotaAnalytics> analytics(@RequestParam(defaultValue="mine") String scope,
            @RequestParam(defaultValue="7") int days) {
        return Result.success(service.analytics(scope, days));
    }
    @GetMapping("/logs")
    public Result<ModelQuotaAnalytics.LogPage> logs(@RequestParam(defaultValue="mine") String scope,
            @RequestParam(defaultValue="30") int days,
            @RequestParam(defaultValue="all") String provider,
            @RequestParam(required=false) String modelId,
            @RequestParam(defaultValue="ALL") String status,
            @RequestParam(defaultValue="1") int page,
            @RequestParam(defaultValue="20") int size) {
        return Result.success(service.logs(scope, days, provider, modelId, status, page, size));
    }
    @GetMapping("/applications")
    public Result<PersonalModelQuotaService.Page> applications(@RequestParam(defaultValue="mine")String scope,
            @RequestParam(required=false)String status,@RequestParam(defaultValue="9223372036854775807")long before,
            @RequestParam(defaultValue="20")int limit,@RequestParam(defaultValue="false") boolean includeTotal){
        requireQuotaManagement();
        return Result.success(service.applications(scope,status,before,limit,includeTotal));
    }
    @PostMapping("/applications")
    public Result<PersonalModelQuotaService.Application> apply(@RequestBody PersonalModelQuotaService.Apply request,
            @RequestHeader(value="X-Budget-Action",required=false)String marker){requireQuotaManagement();guard(marker);return Result.success(service.apply(request));}
    @PostMapping("/applications/{id}/decision")
    public Result<PersonalModelQuotaService.Application> decide(@PathVariable String id,@RequestBody PersonalModelQuotaService.Decision request,
            @RequestHeader(value="X-Budget-Action",required=false)String marker){requireQuotaManagement();guard(marker);return Result.success(service.decide(id,request));}
    @PostMapping("/applications/{id}/cancel")
    public Result<PersonalModelQuotaService.Application> cancel(@PathVariable String id,@RequestBody PersonalModelQuotaService.Cancel request,
            @RequestHeader(value="X-Budget-Action",required=false)String marker){requireQuotaManagement();guard(marker);return Result.success(service.cancel(id,request));}
    private void requireQuotaManagement(){if(!quotaManagementEnabled)throw new BusinessException(404,"额度管理与申请功能已停用");}
    private static void guard(String marker){if(!"update".equals(marker))throw new BusinessException(400,"缺少额度操作标记");}
}
