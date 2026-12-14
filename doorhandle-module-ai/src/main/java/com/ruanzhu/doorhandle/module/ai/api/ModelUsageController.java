package com.ruanzhu.doorhandle.module.ai.api;

import com.ruanzhu.doorhandle.common.Result;
import com.ruanzhu.doorhandle.module.ai.model.ModelUsageService;
import com.ruanzhu.doorhandle.module.ai.model.ModelUsageTotals;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/agent/model-quotas")
@ConditionalOnProperty(prefix="app.model-budget",name="enabled",havingValue="true")
public class ModelUsageController {
    private final ModelUsageService service;

    public ModelUsageController(ModelUsageService service){this.service=service;}

    @ModelAttribute
    public void privateResponse(jakarta.servlet.http.HttpServletResponse response){response.setHeader("Cache-Control","private, no-store");}
    @GetMapping("/analytics")
    public Result<ModelUsageTotals> analytics(@RequestParam(defaultValue="mine") String scope,
            @RequestParam(defaultValue="7") int days) {
        return Result.success(service.analytics(scope, days));
    }
}
