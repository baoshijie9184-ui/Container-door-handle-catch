package com.ruanzhu.doorhandle.module.system.controller;

import com.ruanzhu.doorhandle.module.system.service.OperationsAuditService;
import com.ruanzhu.doorhandle.framework.security.TenantPrincipal;
import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.ResponseEntity;
import java.util.Map;

@RestController @RequestMapping("/api/operations/audit")
@ConditionalOnProperty(prefix="operations.audit",name="enabled",havingValue="true")
public class OperationsAuditController {
    private final OperationsAuditService service;
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.beans.factory.ObjectProvider<com.ruanzhu.doorhandle.module.system.service.FileDeliveryAuditService> deliveries;
    public OperationsAuditController(OperationsAuditService service){this.service=service;}
    @PostMapping("/changes/latest") public ResponseEntity<?> latest(@AuthenticationPrincipal TenantPrincipal principal,
            @RequestBody java.util.List<com.ruanzhu.doorhandle.contracts.collaboration.ChangeHistory.ResourceKey> resources){
        if(principal==null)throw new SecurityException();
        return ResponseEntity.ok().header("Cache-Control","no-store").body(service.latest(
                new AgentActor(principal.userId(),principal.username(),AgentActor.Role.INSPECTOR),resources));
    }
    @GetMapping("/changes") public ResponseEntity<?> changes(@AuthenticationPrincipal TenantPrincipal principal,
            @RequestParam(defaultValue="9223372036854775807") long before,@RequestParam(defaultValue="50") int size,
            @RequestParam(required=false) String domain,@RequestParam(required=false) String resourceType,@RequestParam(required=false) String resourceId,
            @RequestParam(required=false) String actorUserId,@RequestParam(required=false) String actor,@RequestParam(required=false) String actorRole,@RequestParam(required=false) String action,
            @RequestParam(required=false) java.time.Instant occurredFrom,@RequestParam(required=false) java.time.Instant occurredTo) {
        if(principal==null)throw new SecurityException();return ResponseEntity.ok().header("Cache-Control","no-store").body(service.changes(
                new AgentActor(principal.userId(),principal.username(),AgentActor.Role.INSPECTOR),before,size,
                new OperationsAuditService.Filter(domain,resourceType,resourceId,actorUserId,actor,actorRole,action,occurredFrom,occurredTo)));
    }
    @GetMapping("/changes/{id}") public ResponseEntity<?> change(@AuthenticationPrincipal TenantPrincipal principal,@PathVariable String id) {
        if(principal==null)throw new SecurityException();return ResponseEntity.ok().header("Cache-Control","no-store").body(service.change(
                new AgentActor(principal.userId(),principal.username(),AgentActor.Role.INSPECTOR),id));
    }
    @GetMapping("/deliveries") public ResponseEntity<?> deliveries(@AuthenticationPrincipal TenantPrincipal principal,@RequestParam(required=false) Integer page,@RequestParam(defaultValue="9223372036854775807") long before,@RequestParam(defaultValue="50") int size){
        if(principal==null)throw new SecurityException();
        var actor=new AgentActor(principal.userId(),principal.username(),AgentActor.Role.INSPECTOR);
        var api=deliveries.getIfAvailable();
        if(page!=null){
            if(page<1 || size<1 || size>100)throw new IllegalArgumentException("交付分页无效");
            return ResponseEntity.ok().header("Cache-Control","no-store").body(api==null?Map.of("records",java.util.List.of(),"total",0L,"page",page,"size",size):api.listPage(actor,page,size));
        }
        return ResponseEntity.ok().header("Cache-Control","no-store").body(api==null?java.util.List.of():api.list(actor,before,size));
    }
    @GetMapping public ResponseEntity<?> list(@AuthenticationPrincipal TenantPrincipal principal,@RequestParam(required=false) Integer page,@RequestParam(defaultValue="9223372036854775807") long before,@RequestParam(defaultValue="50") int size,@RequestParam(required=false) String domain){
        if(principal==null)throw new SecurityException();
        var actor=new AgentActor(principal.userId(),principal.username(),AgentActor.Role.INSPECTOR);
        if(page!=null){
            return ResponseEntity.ok().header("Cache-Control","no-store").body(service.listPage(actor,page,size,domain));
        }
        return ResponseEntity.ok().header("Cache-Control","no-store").body(service.list(actor,before,size,domain));
    }
    @ExceptionHandler(SecurityException.class) public ResponseEntity<?> denied(){return ResponseEntity.status(403).body(Map.of("message","无权读取审计"));}
    @ExceptionHandler(IllegalArgumentException.class) public ResponseEntity<?> invalid(){return ResponseEntity.badRequest().body(Map.of("message","请核对审计查询参数"));}
}
