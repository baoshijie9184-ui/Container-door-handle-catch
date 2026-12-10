package com.ruanzhu.doorhandle.module.detection.controller;

import com.ruanzhu.doorhandle.common.Result;
import com.ruanzhu.doorhandle.contracts.security.QualityAssigneeDirectory;
import com.ruanzhu.doorhandle.module.detection.service.AssigneeWorkloadService;
import com.ruanzhu.doorhandle.module.detection.service.DetectionExecutionStatusService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import jakarta.validation.constraints.Size;
import org.springframework.validation.annotation.Validated;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/detection")
@Validated
public class DetectionRuntimeController {
    public record AssigneeOption(
            String username,
            String userId,
            String revision,
            String employeeNumber,
            String employeeName,
            String department,
            int activeTaskCount,
            boolean recommended) {
        public AssigneeOption(String username, String userId, String revision,
                              String employeeNumber, String employeeName, String department) {
            this(username, userId, revision, employeeNumber, employeeName, department, 0, false);
        }
    }

    private final DetectionExecutionStatusService execution;
    private final QualityAssigneeDirectory assignees;
    private final com.ruanzhu.doorhandle.module.detection.service.IndependentVerification verification;
    private final AssigneeWorkloadService workloadService;

    public DetectionRuntimeController(DetectionExecutionStatusService execution, QualityAssigneeDirectory assignees,
            com.ruanzhu.doorhandle.module.detection.service.IndependentVerification verification) {
        this(execution, assignees, verification, null);
    }

    @Autowired
    public DetectionRuntimeController(DetectionExecutionStatusService execution, QualityAssigneeDirectory assignees,
            com.ruanzhu.doorhandle.module.detection.service.IndependentVerification verification,
            @Autowired(required = false) AssigneeWorkloadService workloadService) {
        this.verification = verification;
        this.execution = execution;
        this.assignees = assignees;
        this.workloadService = workloadService;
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
        if (taskId != null && detector == null)
            throw new com.ruanzhu.doorhandle.common.BusinessException(409, com.ruanzhu.doorhandle.module.detection.service.IndependentVerification.UNKNOWN_OPERATOR);
        boolean allowSupervisors = includeSupervisors && taskId == null;
        var found = allowSupervisors ? assignees.search(keyword, true) : assignees.search(keyword);
        var eligible = found.stream()
                .filter(option -> detector == null || !detector.equals(option.userId()))
                .toList();
        Map<Long, Integer> workloads = workloadService == null ? Map.of() : workloadService.activeTaskCounts(eligible);
        var sorted = new ArrayList<>(eligible);
        if (workloadService != null) {
            sorted.sort(Comparator
                    .comparingInt((QualityAssigneeDirectory.Option option) -> workloads.getOrDefault(option.userId(), 0))
                    .thenComparing(option -> option.employeeNumber() != null ? option.employeeNumber() : "", String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(option -> option.username() != null ? option.username() : "", String.CASE_INSENSITIVE_ORDER));
        }
        List<AssigneeOption> options = new ArrayList<>(sorted.size());
        for (int i = 0; i < sorted.size(); i++) {
            var option = sorted.get(i);
            int activeCount = workloads.getOrDefault(option.userId(), 0);
            boolean recommended = workloadService != null && i == 0;
            options.add(new AssigneeOption(
                    option.username(),
                    option.userId() == null ? null : option.userId().toString(),
                    option.revision(),
                    option.employeeNumber(),
                    option.employeeName(),
                    option.department(),
                    activeCount,
                    recommended));
        }
        return org.springframework.http.ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(Result.success(options));
    }
}
