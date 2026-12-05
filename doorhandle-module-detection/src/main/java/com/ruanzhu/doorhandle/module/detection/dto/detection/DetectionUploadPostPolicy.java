package com.ruanzhu.doorhandle.module.detection.dto.detection;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
@lombok.extern.jackson.Jacksonized
public class DetectionUploadPostPolicy {
    private String host;
    private String proxyPath;
    private String dir;
    private String accessKeyId;
    private String policy;
    private String signature;
    private String successActionStatus;
    private Long expireEpochSeconds;
    private Long maxFileBytes;
}
