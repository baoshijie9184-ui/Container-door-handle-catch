package com.ruanzhu.doorhandle.module.detection.controller;

import com.ruanzhu.doorhandle.common.Result;
import com.ruanzhu.doorhandle.contracts.security.QualityAssigneeDirectory;
import com.ruanzhu.doorhandle.module.detection.service.DetectionExecutionStatusService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import jakarta.validation.constraints.Size;
import org.springframework.validation.annotation.Validated;
import java.util.ArrayList;
import java.util.List;

@RestController
@RequestMapping("/api/detection")
@Validated
public class DetectionRuntimeController {
    public record AssigneeOption(String username, String userId, String revision,
                                 String employeeNumber, String employeeName, String department,
                                 boolean initialDetector) {
        public AssigneeOption(String username, String userId, String revision,
                              String employeeNumber, String employeeName, String department) {
            this(username, userId, revision, employeeNumber, employeeName, department, false);
        }
    }

    private final DetectionExecutionStatusService execution;
    private final QualityAssigneeDirectory assignees;
    private final com.ruanzhu.doorhandle.module.detection.service.IndependentVerification verification;

    public DetectionRuntimeController(DetectionExecutionStatusService execution, QualityAssigneeDirectory assignees,
            com.ruanzhu.doorhandle.module.detection.service.IndependentVerification verification) {
        this.verification = verification;
        this.execution = execution;
        this.assignees = assignees;
    }

    @GetMapping("/runtime")
    public org.springframework.http.ResponseEntity<Result<DetectionExecutionStatusService.Status>> runtime() {
        return org.springframework.http.ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                .body(Result.success(execution.current()));
    }

    public org.springframework.http.ResponseEntity<Result<List<AssigneeOption>>> assignees(String keyword, String taskId) {
        return assignees(keyword, taskId, false);
    }

    @GetMapping("/quality-assignees")
    @PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN')")
    public org.springframework.http.ResponseEntity<Result<List<AssigneeOption>>> assignees(@RequestParam(defaultValue="") @Size(max=50) String keyword,
            @RequestParam(required=false) @Size(min=1,max=128) String taskId,
            @RequestParam(defaultValue="false") boolean includeSupervisors) {
        Long detector = taskId == null ? null : verification.detector(taskId);
        boolean allowSupervisors = includeSupervisors && taskId == null;
        var found = new ArrayList<>(allowSupervisors ? assignees.search(keyword, true) : assignees.search(keyword));
        if (taskId != null && detector != null && found.stream().noneMatch(o -> detector.equals(o.userId()))) {
            assignees.search(keyword, true).stream()
                    .filter(o -> detector.equals(o.userId()))
                    .findFirst()
                    .ifPresent(found::add);
        }
        var options = found.stream().map(option -> new AssigneeOption(
                option.username(),
                option.userId() == null ? null : option.userId().toString(),
                option.revision(),
                option.employeeNumber(),
                option.employeeName(),
                option.department(),
                detector != null && detector.equals(option.userId()))).toList();
        return org.springframework.http.ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(Result.success(options));
    }
}
