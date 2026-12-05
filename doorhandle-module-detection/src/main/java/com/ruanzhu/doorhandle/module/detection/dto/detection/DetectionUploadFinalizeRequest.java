package com.ruanzhu.doorhandle.module.detection.dto.detection;

import jakarta.validation.Valid;
import lombok.Data;

import java.util.List;

@Data
public class DetectionUploadFinalizeRequest {
    @Valid
    private DetectionUploadMetadata metadata;

    @Valid
    private List<DetectionUploadedFileItem> uploadedFiles;
}
