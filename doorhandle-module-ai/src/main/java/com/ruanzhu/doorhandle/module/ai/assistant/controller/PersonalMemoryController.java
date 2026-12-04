package com.ruanzhu.doorhandle.module.ai.assistant.controller;

import com.ruanzhu.doorhandle.module.ai.assistant.service.MemoryPreferenceService;
import com.ruanzhu.doorhandle.module.ai.assistant.service.PersonalMemoryService;

import com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.MemoryDtos;
import com.ruanzhu.doorhandle.module.ai.assistant.service.*;
import com.ruanzhu.doorhandle.framework.security.*;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/agent/memories")
@RequiredArgsConstructor
public class PersonalMemoryController {
    private final PersonalMemoryService memory;
    private final MemoryPreferenceService preferences;
    @ModelAttribute public void noCache(jakarta.servlet.http.HttpServletResponse response){response.setHeader("Cache-Control","no-store");}
    private TenantContext owner(Authentication auth) {
        if(auth==null||!auth.isAuthenticated()||!(auth.getPrincipal() instanceof TenantPrincipal principal))throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"请先登录检测系统");
        if(auth.getAuthorities().stream().noneMatch(a->java.util.Set.of("ROLE_INSPECTOR","ROLE_SUPERVISOR").contains(a.getAuthority())))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"当前账号没有助手权限");
        return new TenantContext(principal.userId(),principal.username());
    }
    @ExceptionHandler(ResponseStatusException.class) public ResponseEntity<?> rejected(ResponseStatusException error){return ResponseEntity.status(error.getStatusCode()).body(Map.of("message",error.getReason()==null?"请求无效":error.getReason()));}
    @ExceptionHandler(org.springframework.web.bind.MethodArgumentNotValidException.class) public ResponseEntity<?> invalidBody(){return ResponseEntity.badRequest().body(Map.of("message","请核对版本、正文长度并明确确认操作"));}
    @ExceptionHandler(org.springframework.dao.DataAccessException.class) public ResponseEntity<?> storageUnavailable(){return ResponseEntity.status(503).body(Map.of("message","记忆设置或审计存储暂不可用；如已提交修改或删除，请刷新核对结果"));}
    @GetMapping public MemoryDtos.Page list(Authentication auth,@RequestParam(defaultValue="50")int limit,@RequestParam(defaultValue="0")int offset){return offset==0?memory.list(owner(auth),limit):memory.list(owner(auth),limit,offset);}
    @GetMapping("/preferences") public MemoryDtos.Preference preferences(Authentication auth){return preferences.get(owner(auth));}
    @PutMapping("/preferences") public MemoryDtos.Preference change(Authentication auth,@Valid @RequestBody MemoryDtos.ChangePreference request){return preferences.change(owner(auth),request);}
    @PostMapping("/{id}/delete") public MemoryDtos.Deleted delete(Authentication auth,@PathVariable String id,@Valid @RequestBody MemoryDtos.Delete request){return memory.delete(owner(auth),id,request);}
    @PostMapping("/{id}/update") public MemoryDtos.Updated update(Authentication auth,@PathVariable String id,@Valid @RequestBody MemoryDtos.Update request){return memory.update(owner(auth),id,request);}
    @GetMapping("/audit") public List<MemoryDtos.Audit> audit(Authentication auth){return preferences.audit(owner(auth));}
    @GetMapping("/operations/needs-review") public MemoryDtos.ReceiptPage<MemoryDtos.Audit> extractionReviews(Authentication auth,
            @RequestParam(required=false) String before,@RequestParam(defaultValue="20") int limit){return preferences.extractionReviews(owner(auth),before,limit);}
    @GetMapping("/reviews") public List<MemoryDtos.ReviewHistory> reviews(Authentication auth){return memory.reviewHistory(owner(auth));}
    @GetMapping("/reviews/{id}") public MemoryDtos.Review review(Authentication auth,@PathVariable String id){return memory.getReview(owner(auth),id);}
    @PostMapping("/{id}/reviews") public ResponseEntity<MemoryDtos.Review> startReview(Authentication auth,@PathVariable String id,@Valid @RequestBody MemoryDtos.StartReview request){var result=memory.startReview(owner(auth),id,request);return ResponseEntity.status("RUNNING".equals(result.status())?202:200).body(result);}
    @PostMapping("/reviews/{id}/resolve") public MemoryDtos.Review resolveReview(Authentication auth,@PathVariable String id,@Valid @RequestBody MemoryDtos.ResolveReview request){return memory.resolveReview(owner(auth),id,request);}
    @GetMapping("/lifecycle") public List<MemoryDtos.Lifecycle> lifecycle(Authentication auth){return memory.lifecycleHistory(owner(auth));}
    @GetMapping("/lifecycle/needs-review") public MemoryDtos.ReceiptPage<MemoryDtos.Lifecycle> cleanupReviews(Authentication auth,
            @RequestParam(required=false) String before,@RequestParam(defaultValue="20") int limit){return memory.cleanupReviews(owner(auth),before,limit);}
    @PostMapping("/{id}/lifecycle") public MemoryDtos.Lifecycle changeLifecycle(Authentication auth,@PathVariable String id,@Valid @RequestBody MemoryDtos.ChangeLifecycle request){return memory.changeLifecycle(owner(auth),id,request);}
    @PostMapping("/{id}/cleanup/verify") public MemoryDtos.Lifecycle verifyCleanup(Authentication auth,@PathVariable String id,@RequestHeader(value="X-Agent-Action",defaultValue="")String action){if(!"memory-verify".equals(action))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"清理核对请求无效");return memory.verifyCleanup(owner(auth),id);}
    @PostMapping("/operations/{requestId}/verify") public MemoryDtos.Extraction verify(Authentication auth,@PathVariable String requestId,@RequestHeader(value="X-Agent-Action",defaultValue="")String action){if(!"memory-verify".equals(action))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"记忆核对请求无效");return memory.verifyExtraction(owner(auth),requestId);}
    @GetMapping("/{id}") public MemoryDtos.Item get(Authentication auth,@PathVariable String id){return memory.get(owner(auth),id);}
}
