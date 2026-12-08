package com.ruanzhu.doorhandle.module.device.service;

import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.module.device.mapper.DeviceCaptureAlertMapper;
import com.ruanzhu.doorhandle.module.device.mapper.DeviceMapper;
import com.ruanzhu.doorhandle.module.device.service.impl.DeviceServiceImpl;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DeviceStatsAllocationTest {

    @Test
    void getDeviceStatsIncludesCollectionAndMaintenanceAssignedCounts() {
        DeviceMapper deviceMapper = mock(DeviceMapper.class);
        DeviceCaptureAlertMapper alertMapper = mock(DeviceCaptureAlertMapper.class);
        DeviceUsageRecordService usageRecordService = mock(DeviceUsageRecordService.class);
        BusinessUserDirectory userDirectory = mock(BusinessUserDirectory.class);

        when(deviceMapper.selectCount(any())).thenReturn(10L, 6L, 4L, 3L, 2L, 1L, 0L);
        when(deviceMapper.countAssignedByEmployeeType("COLLECTION")).thenReturn(4L);
        when(deviceMapper.countAssignedByEmployeeType("MAINTENANCE")).thenReturn(2L);

        DeviceServiceImpl service = new DeviceServiceImpl(deviceMapper, alertMapper, usageRecordService, userDirectory);
        Map<String, Object> stats = service.getDeviceStats();

        assertThat(stats)
                .containsEntry("total", 10L)
                .containsEntry("assigned", 6L)
                .containsEntry("collectionAssigned", 4L)
                .containsEntry("maintenanceAssigned", 2L)
                .containsEntry("fault", 1L)
                .containsEntry("unassigned", 4L);
    }
}
