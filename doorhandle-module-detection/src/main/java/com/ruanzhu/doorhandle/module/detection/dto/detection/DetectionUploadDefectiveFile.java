package com.ruanzhu.doorhandle.module.detection.dto.detection;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
@lombok.extern.jackson.Jacksonized
public class DetectionUploadDefectiveFile {
    private String objectKey;
    private String fileName;
    private String relativePath;
    /** MISSING | EMPTY | OVERSIZE | SIZE_MISMATCH */
    private String reason;
    private Long expectedBytes;
    private Long actualBytes;
    private String detail;
}
