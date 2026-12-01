package com.ruanzhu.doorhandle.module.model.controller;

import com.ruanzhu.doorhandle.common.Result;
import com.ruanzhu.doorhandle.module.model.service.DetectionModelCalls;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/models/call-configs")
@RequiredArgsConstructor
public class DetectionModelCallController {
    private final DetectionModelCalls calls;

    @GetMapping
    @PreAuthorize("hasAnyRole('SUPERVISOR','INSPECTOR','ADMIN')")
    public Result<List<DetectionModelCalls.Config>> list() { return Result.success(calls.list()); }

    @PostMapping
    @PreAuthorize("hasRole('SUPERVISOR')")
    public Result<DetectionModelCalls.Config> create(@RequestBody DetectionModelCalls.Input input) {
        return Result.success(calls.create(input));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('SUPERVISOR')")
    public Result<Void> remove(@PathVariable UUID id) {
        calls.remove(id);
        return Result.success();
    }
}
