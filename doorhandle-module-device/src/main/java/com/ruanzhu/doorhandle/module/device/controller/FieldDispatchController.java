package com.ruanzhu.doorhandle.module.device.controller;

import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.common.Result;
import com.ruanzhu.doorhandle.module.device.service.FieldDispatchService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/operations/field-dispatch")
@Tag(name = "产线派单（采集与维修）", description = "采集派发任务与设备维修派发任务管理，按员工职责严格隔离")
public class FieldDispatchController {
    private final FieldDispatchService service;

    public FieldDispatchController(FieldDispatchService service) {
        this.service = service;
    }

    @GetMapping("/handoffs")
    @PreAuthorize("hasAnyRole('SUPERVISOR','INSPECTOR')")
    public ResponseEntity<Result<List<Map<String,Object>>>> handoffs() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Result.success(service.handoffs()));
    }

    @GetMapping("/assignees")
    @PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN')")
    @Operation(summary = "按职责查询在岗可派发员工（支持工号、姓名、部门检索）")
    public ResponseEntity<Result<List<FieldDispatchService.AssigneeOption>>> assignees(
            @RequestParam String taskType,
            @RequestParam(defaultValue = "") String keyword) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(Result.success(service.searchAssignees(taskType, keyword)));
    }

    @GetMapping("/devices")
    @PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN')")
    @Operation(summary = "按派单类型查询可选设备")
    public ResponseEntity<Result<List<FieldDispatchService.DeviceOption>>> devices(
            @RequestParam String taskType,
            @RequestParam(defaultValue = "") String keyword) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(Result.success(service.searchDevices(taskType, keyword)));
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN')")
    @Operation(summary = "查询采集/维修派发任务列表")
    public ResponseEntity<Result<Map<String, Object>>> list(
            @RequestParam String taskType,
            @RequestParam(defaultValue = "") String status,
            @RequestParam(defaultValue = "") String keyword) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(Result.success(service.listTasks(taskType, status, keyword)));
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN')")
    @Operation(summary = "创建采集派发或设备维修派发任务")
    public ResponseEntity<Result<Map<String, Object>>> create(
            @RequestBody FieldDispatchService.CreateRequest request) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(Result.success(service.createTask(request)));
    }

    @PostMapping("/{dispatchId}/status")
    @PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN')")
    @Operation(summary = "更新采集/维修派发任务状态")
    public ResponseEntity<Result<Map<String, Object>>> updateStatus(
            @PathVariable String dispatchId,
            @RequestBody FieldDispatchService.StatusUpdateRequest request) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(Result.success(service.updateStatus(dispatchId, request)));
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<Result<String>> businessError(BusinessException error) {
        int code = error.getCode() == null || error.getCode() < 400 || error.getCode() > 599 ? 400 : error.getCode();
        return ResponseEntity.status(code)
                .cacheControl(CacheControl.noStore())
                .body(Result.error(code, error.getMessage()));
    }

    @ExceptionHandler({AccessDeniedException.class, SecurityException.class})
    public ResponseEntity<Result<Void>> forbidden() {
        return ResponseEntity.status(403)
                .cacheControl(CacheControl.noStore())
                .body(Result.error(403, "当前账号没有此操作权限"));
    }
}
