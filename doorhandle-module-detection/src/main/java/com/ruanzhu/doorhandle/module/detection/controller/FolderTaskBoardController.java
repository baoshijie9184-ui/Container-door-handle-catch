package com.ruanzhu.doorhandle.module.detection.controller;

import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.common.Result;
import com.ruanzhu.doorhandle.module.detection.service.FolderTaskBoard;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@Validated
@RequestMapping("/api/detection/board")
@RequiredArgsConstructor
public class FolderTaskBoardController {
    private final FolderTaskBoard board;
    private final com.ruanzhu.doorhandle.module.detection.service.DetectionUploadApproval approval;

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<Result<Void>> businessError(BusinessException error) {
        int status = error.getCode() == null ? 400 : error.getCode();
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
                .body(Result.error(status, error.getMessage()));
    }

    @GetMapping
    public Result<FolderTaskBoard.PageRows> list(@RequestParam(required=false) String phase,@RequestParam(required=false) String keyword,
            @RequestParam(required=false) String directory, @RequestParam(defaultValue="false") boolean inbox, @RequestParam(defaultValue="false") boolean uploadsOnly,
            @RequestParam(required=false) String assignedTaskId, @RequestParam(required=false) String taskList, @RequestParam(required=false) String inboxKind,
            @RequestParam(defaultValue="false") boolean mineOnly,
            @RequestParam(defaultValue="1") @Min(1) int page,@RequestParam(defaultValue="5") @Min(1) @Max(100) int size){
        if (mineOnly) {
            return Result.success(board.list(phase,keyword,directory,inbox,uploadsOnly,assignedTaskId,taskList,inboxKind,true,page,size));
        }
        return Result.success(board.list(phase,keyword,directory,inbox,uploadsOnly,assignedTaskId,taskList,inboxKind,page,size));
    }
    @GetMapping("/uploads")
    public Result<FolderTaskBoard.PageRows> uploads(@RequestParam(required=false) String scope, @RequestParam(required=false) String uploader, @RequestParam(defaultValue="false") boolean awaitingDispatch,
            @RequestParam(required=false) String keyword, @RequestParam(required=false) String phase, @RequestParam(required=false) String approvalStatus,
            @RequestParam(defaultValue="1") @Min(1) int page, @RequestParam(defaultValue="5") @Min(1) @Max(100) int size) {
        return Result.success(board.uploads(scope,uploader,keyword,phase,awaitingDispatch,approvalStatus,page,size));
    }
    @PostMapping("/uploads/{id}/submit")
    public Result<?> submitUpload(@PathVariable String id, @RequestBody com.ruanzhu.doorhandle.module.detection.service.DetectionUploadApproval.Decision request) {
        return Result.success(approval.submit(id,request));
    }
    @PostMapping("/uploads/{id}/approve")
    public Result<?> approveUpload(@PathVariable String id, @RequestBody com.ruanzhu.doorhandle.module.detection.service.DetectionUploadApproval.Decision request) {
        return Result.success(approval.approve(id,request));
    }
    @PostMapping("/uploads/{id}/reject")
    public Result<?> rejectUpload(@PathVariable String id, @RequestBody com.ruanzhu.doorhandle.module.detection.service.DetectionUploadApproval.Decision request) {
        return Result.success(approval.reject(id,request));
    }
    @GetMapping("/{id}/folder-metadata")
    public Result<java.util.Map<String,Object>> folderMetadata(@PathVariable String id) {
        return Result.success(board.folderMetadata(id));
    }
    @GetMapping("/folders")
    public Result<FolderTaskBoard.Folder> folders(@RequestParam(required=false) String prefix,@RequestParam(required=false) String marker) {
        return Result.success(board.folders(prefix,marker));
    }
    @PostMapping
    public Result<String> create(@RequestBody FolderTaskBoard.Create request){return Result.success(board.create(request));}
    @PostMapping("/applications/{id}/dispatch")
    public Result<String> dispatchApplication(@PathVariable String id, @RequestBody FolderTaskBoard.ApplicationDispatch request) {
        return Result.success(board.dispatchApplication(id, request));
    }
    @PostMapping("/{id}/assign")
    public Result<Void> assign(@PathVariable String id,@RequestBody FolderTaskBoard.Assign request){board.assign(id,request);return Result.success(null);}
    @PostMapping("/{id}/start")
    public Result<Void> start(@PathVariable String id,@RequestParam @Min(0) int version,
                              @RequestParam(required=false) String callConfigId, @RequestParam(required=false) Integer modelId,
                              @RequestParam(required=false) java.math.BigDecimal threshold) {
        board.start(id,version,callConfigId,modelId,threshold);
        return Result.success(null);
    }
}
