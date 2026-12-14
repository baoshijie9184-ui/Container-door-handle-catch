package com.ruanzhu.doorhandle.module.ai.api;

import com.ruanzhu.doorhandle.common.Result;
import com.ruanzhu.doorhandle.module.ai.model.PersonalModelQuotaService;
import com.ruanzhu.doorhandle.module.ai.model.ModelQuotaAnalytics;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/agent/model-quotas")
@ConditionalOnProperty(prefix="app.model-budget",name="enabled",havingValue="true")
public class PersonalModelQuotaController {
    private final PersonalModelQuotaService service;

    public PersonalModelQuotaController(PersonalModelQuotaService service){this.service=service;}

    @ModelAttribute
    public void privateResponse(jakarta.servlet.http.HttpServletResponse response){response.setHeader("Cache-Control","private, no-store");}
    @GetMapping("/analytics")
    public Result<ModelQuotaAnalytics> analytics(@RequestParam(defaultValue="mine") String scope,
            @RequestParam(defaultValue="7") int days) {
        return Result.success(service.analytics(scope, days));
    }
}
