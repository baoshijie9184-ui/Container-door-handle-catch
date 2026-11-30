package com.ruanzhu.doorhandle.module.detection.controller;

import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.module.detection.service.DetectionTaskReferences;
import com.ruanzhu.doorhandle.module.system.security.TenantPrincipal;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/detection/task-references")
public class DetectionTaskReferenceController {
    private final DetectionTaskReferences references;
    public DetectionTaskReferenceController(DetectionTaskReferences references){this.references=references;}
    @GetMapping public ResponseEntity<?> list(Authentication auth,@RequestParam List<String> ids){
        if(auth==null||!(auth.getPrincipal() instanceof TenantPrincipal user)||!auth.isAuthenticated())return ResponseEntity.status(401).build();
        var roles=auth.getAuthorities().stream().map(a->a.getAuthority()).toList();
        var role=roles.contains("ROLE_SUPERVISOR")?AgentActor.Role.SUPERVISOR:roles.contains("ROLE_INSPECTOR")?AgentActor.Role.INSPECTOR:null;
        if(role==null)return ResponseEntity.status(403).build();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(references.readable(new AgentActor(user.userId(),user.username(),role),ids));
    }
    @ExceptionHandler(IllegalArgumentException.class) ResponseEntity<?> invalid(){return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).body(java.util.Map.of("message","任务编号格式或数量不正确"));}
}
