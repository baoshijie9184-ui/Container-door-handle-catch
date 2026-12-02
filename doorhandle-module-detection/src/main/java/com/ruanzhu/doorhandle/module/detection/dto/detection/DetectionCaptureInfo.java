package com.ruanzhu.doorhandle.module.detection.dto.detection;

import jakarta.validation.constraints.NotBlank;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Data;

@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
public class DetectionCaptureInfo {
    @NotBlank(message = "采集日期不能为空")
    private String captureDate;

    private String region;

    @NotBlank(message = "采集员不能为空")
    private String collector;

    @NotBlank(message = "采集设备不能为空")
    private String deviceName;

    @NotBlank(message = "图片文件夹名称不能为空")
    private String imageFolderName;

    private String captureTime;
    private String captureLocation;
    private Integer imageCount;
    private String storageDevice;
    private String storageFolder;
}
