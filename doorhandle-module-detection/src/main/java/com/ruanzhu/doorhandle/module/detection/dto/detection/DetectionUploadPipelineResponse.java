package com.ruanzhu.doorhandle.module.detection.dto.detection;

import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
@lombok.extern.jackson.Jacksonized
public class DetectionUploadPipelineResponse {
    private String taskId;
    private String uploadNumber;
    private String status;
    private String version;
    private String uploadPrefix;
    private String pipelineStage;
    private int totalImages;
    private int verifiedCount;
    private List<String> verifiedObjectKeys;
    private List<DetectionUploadDefectiveFile> defectiveFiles;
    private String lastError;
    private Long expireEpochSeconds;
}
