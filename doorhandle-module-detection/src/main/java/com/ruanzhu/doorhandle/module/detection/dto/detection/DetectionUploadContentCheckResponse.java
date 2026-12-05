package com.ruanzhu.doorhandle.module.detection.dto.detection;

import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
@lombok.extern.jackson.Jacksonized
public class DetectionUploadContentCheckResponse {
    private String taskId;
    private String uploadNumber;
    private String pipelineStage;
    private boolean verified;
    private int expectedCount;
    private int verifiedCount;
    private long totalVerifiedBytes;
    private int missingCount;
    private int sizeMismatchCount;
    private int invalidSizeCount;
    private List<String> verifiedObjectKeys;
    private List<DetectionUploadDefectiveFile> defectiveFiles;
    private String message;
}
