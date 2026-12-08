package com.ruanzhu.doorhandle.module.device.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.framework.sequence.TaskNumberSequence;
import com.ruanzhu.doorhandle.module.device.entity.Device;
import com.ruanzhu.doorhandle.module.device.entity.DeviceUsageRecord;
import com.ruanzhu.doorhandle.module.device.entity.Employee;
import com.ruanzhu.doorhandle.module.device.mapper.DeviceMapper;
import com.ruanzhu.doorhandle.module.device.mapper.DeviceUsageRecordMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CollectionUsageLinkServiceTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final TaskNumberSequence numbers = mock(TaskNumberSequence.class);
    private final BusinessUserDirectory users = mock(BusinessUserDirectory.class);
    private final ObjectMapper json = new ObjectMapper();
    private final DeviceMapper devices = mock(DeviceMapper.class);
    private final DeviceUsageRecordMapper usages = mock(DeviceUsageRecordMapper.class);
    private final CollectionUsageLinkService service = new CollectionUsageLinkService(jdbc, numbers, users, json, devices, usages);

    @Test
    void openCollectionForUsageAllocatesOneCjNumberForCollectionEmployeeOnly() {
        var device = new Device();
        device.setId(7L);
        device.setDeviceCode("CAM-007");
        device.setDeviceType(Device.IMAGE_CAPTURE);
        device.setModelName("海康相机");

        var collector = new Employee();
        collector.setId(21L);
        collector.setEmployeeNumber("EMP-001");
        collector.setName("张三");
        collector.setEmployeeType("COLLECTION");

        var usage = new DeviceUsageRecord();
        usage.setId(88L);

        when(jdbc.queryForList(anyString(), eq(FieldDispatchService.NAMESPACE), eq(88L))).thenReturn(List.of());
        when(numbers.next("SC")).thenReturn("SC-042");

        String cj = service.openCollectionForUsage(usage, device, collector);
        assertEquals("CJ-042", cj);
        assertEquals("CJ-042", usage.getCollectionNumber());
        assertEquals("ASSIGNED", usage.getCollectionStatus());
        verify(jdbc).update(contains("INSERT INTO runtime_state"),
                eq(FieldDispatchService.NAMESPACE), eq(21L), eq("CJ-042"), eq("COLLECTION:CAM-007"), contains("\"usageRecordId\":88"));

        // Maintenance assignment must not allocate a CJ number.
        var maintainer = new Employee();
        maintainer.setId(22L);
        maintainer.setEmployeeType("MAINTENANCE");
        var mUsage = new DeviceUsageRecord();
        mUsage.setId(89L);
        assertNull(service.openCollectionForUsage(mUsage, device, maintainer));
    }

    @Test
    void completeCollectionForUsageTransitionsLinkedCjToCompleted() {
        when(jdbc.queryForList(contains("FOR UPDATE"), eq(FieldDispatchService.NAMESPACE), eq(88L))).thenReturn(List.of(Map.of(
                "scope_key", "CJ-042",
                "owner_id", 21L,
                "revision", 1L,
                "state_code", "IN_PROGRESS",
                "payload_json", "{\"dispatchId\":\"CJ-042\",\"status\":\"IN_PROGRESS\",\"usageRecordId\":88}"
        )));

        String completed = service.completeCollectionForUsage(88L, "主管已验机归还");
        assertEquals("CJ-042", completed);
        verify(jdbc).update(contains("SET state_code = 'COMPLETED'"),
                eq(2L), contains("\"status\":\"COMPLETED\""), eq(FieldDispatchService.NAMESPACE), eq(21L), eq("CJ-042"));
    }

    @Test
    void openUsageForCollectionDispatchRejectsAlreadyCheckedOutDeviceAndCreatesUsageWhenIdle() {
        var device = new Device();
        device.setId(7L);
        device.setDeviceCode("CAM-007");
        device.setDeviceType(Device.IMAGE_CAPTURE);
        device.setEmployeeId(99L);

        var collector = new Employee();
        collector.setId(21L);
        collector.setEmployeeNumber("EMP-001");
        collector.setName("张三");
        collector.setEmployeeType("COLLECTION");

        when(devices.selectForUsageUpdate(7L)).thenReturn(device);
        assertThrows(BusinessException.class, () -> service.openUsageForCollectionDispatch("CJ-043", device, collector, ""));

        device.setEmployeeId(null);
        when(usages.selectNewestForDeviceUpdate(7L)).thenReturn(null);
        doAnswer(inv -> {
            DeviceUsageRecord inserted = inv.getArgument(0);
            inserted.setId(105L);
            return 1;
        }).when(usages).insert(any(DeviceUsageRecord.class));
        when(devices.updateEmployeeId(7L, 21L)).thenReturn(1);

        Long usageId = service.openUsageForCollectionDispatch("CJ-043", device, collector, "去前湾港采集");
        assertEquals(105L, usageId);
        var captor = ArgumentCaptor.forClass(DeviceUsageRecord.class);
        verify(usages).insert(captor.capture());
        assertEquals("IN_USE", captor.getValue().getStatus());
        assertEquals("CAM-007", captor.getValue().getDeviceCode());
        verify(devices).updateEmployeeId(7L, 21L);
    }

    @Test
    void returnUsageForCollectionDispatchClosesOpenUsageAndReleasesDevice() {
        var open = new DeviceUsageRecord();
        open.setId(105L);
        open.setDeviceId(7L);
        open.setEmployeeId(21L);
        open.setStatus("IN_USE");

        var device = new Device();
        device.setId(7L);
        device.setEmployeeId(21L);

        when(usages.selectForReferenceUpdate(105L)).thenReturn(open);
        when(devices.selectForUsageUpdate(7L)).thenReturn(device);
        when(devices.updateEmployeeId(7L, null)).thenReturn(1);

        service.returnUsageForCollectionDispatch(105L, 7L, "采集完成归还");
        assertEquals("RETURNED", open.getStatus());
        assertNotNull(open.getEndTime());
        verify(usages).updateById(open);
        verify(devices).updateEmployeeId(7L, null);
    }

    @Test
    void openUsageForMaintenanceDispatchRequiresFaultDeviceAndMarksMaintenance() {
        var normalDevice = new Device();
        normalDevice.setId(8L);
        normalDevice.setDeviceCode("CAM-008");
        normalDevice.setDeviceType(Device.IMAGE_CAPTURE);
        normalDevice.setStatus("NORMAL");

        var maintainer = new Employee();
        maintainer.setId(31L);
        maintainer.setEmployeeNumber("MNT-001");
        maintainer.setName("王维修");
        maintainer.setEmployeeType("MAINTENANCE");

        when(devices.selectForUsageUpdate(8L)).thenReturn(normalDevice);
        var denied = assertThrows(BusinessException.class,
                () -> service.openUsageForMaintenanceDispatch("MNT-20261208-000001", normalDevice, maintainer, ""));
        assertEquals(400, denied.getCode());

        normalDevice.setStatus("FAULT");
        when(usages.selectNewestForDeviceUpdate(8L)).thenReturn(null);
        doAnswer(inv -> {
            DeviceUsageRecord inserted = inv.getArgument(0);
            inserted.setId(205L);
            return 1;
        }).when(usages).insert(any(DeviceUsageRecord.class));
        when(devices.updateAssignmentAndStatus(8L, 31L, "MAINTENANCE")).thenReturn(1);

        Long usageId = service.openUsageForMaintenanceDispatch("MNT-20261208-000001", normalDevice, maintainer, "更换镜头");
        assertEquals(205L, usageId);
        verify(devices).updateAssignmentAndStatus(8L, 31L, "MAINTENANCE");
    }

    @Test
    void returnUsageForMaintenanceDispatchSetsNormalOnCompleteAndFaultOnCancel() {
        var open = new DeviceUsageRecord();
        open.setId(205L);
        open.setDeviceId(8L);
        open.setEmployeeId(31L);
        open.setStatus("IN_USE");

        var device = new Device();
        device.setId(8L);
        device.setEmployeeId(31L);
        device.setStatus("MAINTENANCE");

        when(usages.selectForReferenceUpdate(205L)).thenReturn(open);
        when(devices.selectForUsageUpdate(8L)).thenReturn(device);
        when(devices.updateAssignmentAndStatus(8L, null, "NORMAL")).thenReturn(1);

        service.returnUsageForMaintenanceDispatch(205L, 8L, "已修复归还", true);
        assertEquals("RETURNED", open.getStatus());
        verify(devices).updateAssignmentAndStatus(8L, null, "NORMAL");

        var cancelOpen = new DeviceUsageRecord();
        cancelOpen.setId(206L);
        cancelOpen.setDeviceId(8L);
        cancelOpen.setEmployeeId(31L);
        cancelOpen.setStatus("IN_USE");
        when(usages.selectForReferenceUpdate(206L)).thenReturn(cancelOpen);
        when(devices.updateAssignmentAndStatus(8L, null, "FAULT")).thenReturn(1);

        service.returnUsageForMaintenanceDispatch(206L, 8L, "取消维修", false);
        assertEquals("RETURNED", cancelOpen.getStatus());
        verify(devices).updateAssignmentAndStatus(8L, null, "FAULT");
    }

    @Test
    void completeCollectionForUsageAlsoCompletesLinkedMaintenanceDispatchAndUpdatesDate() {
        when(jdbc.queryForList(contains("'COLLECTION'"), eq(FieldDispatchService.NAMESPACE), eq(205L))).thenReturn(List.of());
        when(jdbc.queryForList(contains("'MAINTENANCE'"), eq(FieldDispatchService.NAMESPACE), eq(205L))).thenReturn(List.of(Map.of(
                "scope_key", "MNT-20261208-000001",
                "owner_id", 31L,
                "revision", 1L,
                "state_code", "ASSIGNED",
                "payload_json", "{\"dispatchId\":\"MNT-20261208-000001\",\"taskType\":\"MAINTENANCE\",\"deviceId\":8,\"status\":\"ASSIGNED\",\"usageRecordId\":205}"
        )));

        assertNull(service.completeCollectionForUsage(205L, "维修完成归还"));
        verify(jdbc).update(contains("SET state_code = 'COMPLETED'"),
                eq(2L), contains("\"status\":\"COMPLETED\""), eq(FieldDispatchService.NAMESPACE), eq(31L), eq("MNT-20261208-000001"));
        verify(jdbc).update(contains("SET last_maintenance_date = ?"), any(), eq(8L));
    }
}
