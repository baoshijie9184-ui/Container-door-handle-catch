package com.ruanzhu.doorhandle.module.detection.dto.detection;

import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
@lombok.extern.jackson.Jacksonized
public class ResumeUploadResponse {
    private String taskId;
    private String taskNumber;
    private String uploadNumber;
    private String detectionNumber;
    private String verificationNumber;
    private String version;
    private DetectionUploadPostPolicy postPolicy;
    private List<DetectionUploadUrlItem> uploadUrls;
}
