package com.ruanzhu.doorhandle.module.detection.controller;

import com.ruanzhu.doorhandle.common.Result;
import com.ruanzhu.doorhandle.module.detection.service.SingleImagePreviewService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;

/**
 * 单个图像检测控制器
 */
@RestController
@RequestMapping("/api/image-detection")
@RequiredArgsConstructor
@Tag(name = "单个图像检测", description = "单个图像检测相关接口")
public class SingleImageDetectionController {

    private final SingleImagePreviewService previewService;
    private final com.ruanzhu.doorhandle.module.model.service.DetectionModelCalls calls;

    @PostMapping(value = "/preview", consumes = {MediaType.IMAGE_JPEG_VALUE, MediaType.IMAGE_PNG_VALUE})
    @PreAuthorize("hasAnyRole('SUPERVISOR','INSPECTOR','ADMIN')")
    @Operation(summary = "单图检测预览")
    public ResponseEntity<Result<SingleImagePreviewService.Preview>> preview(
            HttpServletRequest request,
            @RequestParam(required = false) Integer modelId,
            @RequestParam(required = false) java.math.BigDecimal threshold,
            @RequestParam(required = false) String callConfigId) throws IOException {
        var call = calls.invocation(callConfigId, modelId, threshold, null, null);
        var result = previewService.detect(request.getInputStream(), request.getContentLengthLong(), call);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Result.success(result));
    }
}
