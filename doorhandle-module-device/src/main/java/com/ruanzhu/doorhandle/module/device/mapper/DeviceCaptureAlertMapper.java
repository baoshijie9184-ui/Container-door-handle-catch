package com.ruanzhu.doorhandle.module.device.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ruanzhu.doorhandle.module.device.entity.DeviceCaptureAlert;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface DeviceCaptureAlertMapper extends BaseMapper<DeviceCaptureAlert> {
    String NUMBER_MATCH = "n.namespace='CAPTURE_DEVICE_NUMBER' AND n.scope_key='' AND "
            + "(n.owner_id=device_alert.device_id OR (device_alert.device_id IS NULL AND "
            + "device_alert.device_code IN (n.current_ref COLLATE utf8mb4_unicode_ci,n.payload_json->>'$.legacyDeviceCode' COLLATE utf8mb4_unicode_ci)))";
    String NUMBER = "(SELECT n.current_ref FROM runtime_state n WHERE " + NUMBER_MATCH + ")";
}
