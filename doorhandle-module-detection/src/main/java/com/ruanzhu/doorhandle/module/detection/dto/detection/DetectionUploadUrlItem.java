package com.ruanzhu.doorhandle.module.detection.dto.detection;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
@lombok.extern.jackson.Jacksonized
@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
public class DetectionUploadUrlItem {
    private String fileName;
    private String objectKey;
    private String putUrl;
}
