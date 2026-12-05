package com.ruanzhu.doorhandle.module.detection.dto.detection;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
public class DetectionUploadPresignRequest {
    @Size(max = 5000, message = "单次预签名对象数超出上限")
    private List<String> objectKeys;

    @Valid
    @Size(max = 5000, message = "单次预签名文件数超出上限")
    private List<DetectionUploadFileRequest> files;
}
