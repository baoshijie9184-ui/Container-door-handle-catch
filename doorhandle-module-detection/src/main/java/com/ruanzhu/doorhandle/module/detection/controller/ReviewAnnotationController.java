package com.ruanzhu.doorhandle.module.detection.controller;

import com.ruanzhu.doorhandle.common.Result;
import com.ruanzhu.doorhandle.module.detection.service.ReviewAnnotations;
import com.ruanzhu.doorhandle.module.detection.service.SingleImagePreviewService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/detection/tasks/{id}/annotations")
public class ReviewAnnotationController {
    private final ReviewAnnotations annotations;

    public record ModelPreviewRequest(String sourceKey, Integer modelId, BigDecimal threshold, String callConfigId) {}

    @GetMapping
    public Result<ReviewAnnotations.View> get(@PathVariable String id, @RequestParam String sourceKey,
            @RequestParam(defaultValue="false") boolean withModel) {
        return Result.success(annotations.get(id,sourceKey,withModel));
    }

    @PostMapping
    public Result<ReviewAnnotations.View> save(@PathVariable String id,@RequestBody ReviewAnnotations.Save input) {
        return Result.success(annotations.save(id,input));
    }

    @GetMapping("/corrections")
    public Result<ReviewAnnotations.CorrectionSummary> corrections(@PathVariable String id) {
        return Result.success(annotations.correctionsForTask(id));
    }

    @PostMapping("/model-preview")
    @PreAuthorize("hasAnyRole('SUPERVISOR','INSPECTOR','ADMIN')")
    public ResponseEntity<Result<SingleImagePreviewService.Preview>> previewWithModel(
            @PathVariable String id,
            @RequestBody ModelPreviewRequest input) {
        var request = input == null ? new ModelPreviewRequest(null, null, null, null) : input;
        var preview = annotations.previewWithModel(id, request.sourceKey(), request.modelId(), request.threshold(), request.callConfigId());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Result.success(preview));
    }
}
