package com.ruanzhu.doorhandle.module.detection.dto.detection;

import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
@lombok.extern.jackson.Jacksonized
public class DetectionUploadPresignResponse {
    private String taskId;
    private String taskNumber;
    private String uploadNumber;
    private String version;
    private String uploadPrefix;
    private String pipelineStage;
    private DetectionUploadPostPolicy postPolicy;
    private List<DetectionUploadUrlItem> uploadUrls;
}
