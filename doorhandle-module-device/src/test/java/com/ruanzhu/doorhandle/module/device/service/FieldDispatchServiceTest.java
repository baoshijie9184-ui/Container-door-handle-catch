package com.ruanzhu.doorhandle.module.device.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.agent.OperationsAuditApi;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.framework.sequence.TaskNumberSequence;
import com.ruanzhu.doorhandle.module.device.entity.Device;
import com.ruanzhu.doorhandle.module.device.entity.Employee;
import com.ruanzhu.doorhandle.module.device.mapper.DeviceMapper;
import com.ruanzhu.doorhandle.module.device.mapper.EmployeeMapper;
import com.ruanzhu.doorhandle.module.device.service.impl.EmployeeServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class FieldDispatchServiceTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final EmployeeMapper employeeMapper = mock(EmployeeMapper.class);
    private final DeviceMapper deviceMapper = mock(DeviceMapper.class);
    private final BusinessUserDirectory businessUsers = mock(BusinessUserDirectory.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<OperationsAuditApi> auditProvider = mock(ObjectProvider.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final TaskNumberSequence numbers = mock(TaskNumberSequence.class);
    private final CollectionDispatchUploads collectionUploads = mock(CollectionDispatchUploads.class);
    private final CollectionUsageLinkService usageLinks = mock(CollectionUsageLinkService.class);
    private FieldDispatchService service;

    @BeforeEach
    void setup() {
        when(businessUsers.authenticated()).thenReturn(new BusinessUserDirectory.Identity(1L, "SUP-001", true));
        service = new FieldDispatchService(jdbc, employeeMapper, deviceMapper, businessUsers,
                auditProvider, objectMapper, numbers, collectionUploads);
        service.setCollectionUsageLinks(usageLinks);
    }

    @Test
    void listsAndSearchesCurrentDepartmentWithoutRewritingUnlinkedHistory() {
        for (String type : List.of("COLLECTION", "MAINTENANCE")) {
            String current = type.equals("COLLECTION") ? "采集部二组" : "维修部";
            when(jdbc.queryForList(contains("current_department"), eq(FieldDispatchService.NAMESPACE), eq(type)))
                    .thenReturn(List.of(
                            Map.of("scope_key", "linked", "state_code", "ASSIGNED", "current_department", current,
                                    "payload_json", "{\"employeeId\":79,\"department\":\"青岛前湾质检班\"}"),
                            Map.of("scope_key", "legacy", "state_code", "COMPLETED",
                                    "payload_json", "{\"department\":\"历史质检班\"}")));
            var records = (List<?>) service.listTasks(type, "", current).get("records");
            assertEquals(1, records.size());
            assertEquals(current, ((Map<?, ?>) records.get(0)).get("department"));
            assertEquals(List.of(), service.listTasks(type, "", "青岛前湾").get("records"));
            var legacy = (List<?>) service.listTasks(type, "", "历史质检班").get("records");
            assertEquals(1, legacy.size());
            assertEquals("legacy", ((Map<?, ?>) legacy.get(0)).get("dispatchId"));
        }
    }

    @Test
    void maintenanceDispatchRejectsNonFaultDevicesAndAcceptsFaultDevices() {
        var maintainer = new Employee();
        maintainer.setId(31L);
        maintainer.setEmployeeNumber("MNT-001");
        maintainer.setName("王维修");
        maintainer.setEmployeeType("MAINTENANCE");
        maintainer.setStatus("ACTIVE");
        when(employeeMapper.selectForUsageReference(31L)).thenReturn(maintainer);

        var device = new Device();
        device.setId(8L);
        device.setDeviceCode("CAM-008");
        device.setDeviceType(Device.IMAGE_CAPTURE);
        when(deviceMapper.selectForUsageReference(8L)).thenReturn(device);

        var req = new FieldDispatchService.CreateRequest(
                "MAINTENANCE", 31L, 8L, "相机光源故障排查", "二号厂房", null, null, "光源闪烁无画面", "HIGH", "2026-12-10", "");

        for (String status : List.of("NORMAL", "IDLE", "IN_USE", "MAINTENANCE", "OFFLINE")) {
            device.setStatus(status);
            var denied = assertThrows(BusinessException.class, () -> service.createTask(req));
            assertEquals(400, denied.getCode());
            assertTrue(denied.getMessage().contains("只有故障状态的设备才能派发维修单"));
        }
        verifyNoInteractions(usageLinks);

        device.setStatus("FAULT");
        when(usageLinks.openUsageForMaintenanceDispatch(anyString(), eq(device), eq(maintainer), anyString())).thenReturn(205L);
        Map<String, Object> created = service.createTask(req);
        assertEquals("MAINTENANCE", created.get("taskType"));
        assertEquals(205L, created.get("usageRecordId"));
        verify(usageLinks).openUsageForMaintenanceDispatch(startsWith("MNT-"), eq(device), eq(maintainer), eq(""));
    }

    @Test
    void collectionDispatchRejectsFaultDevice() {
        var collector = new Employee();
        collector.setId(21L);
        collector.setEmployeeNumber("COL-001");
        collector.setName("李采集");
        collector.setEmployeeType("COLLECTION");
        collector.setStatus("ACTIVE");
        when(employeeMapper.selectForUsageReference(21L)).thenReturn(collector);

        var device = new Device();
        device.setId(8L);
        device.setDeviceCode("CAM-008");
        device.setDeviceType(Device.IMAGE_CAPTURE);
        device.setStatus("FAULT");
        when(deviceMapper.selectForUsageReference(8L)).thenReturn(device);

        var req = new FieldDispatchService.CreateRequest(
                "COLLECTION", 21L, 8L, "A1 产线采集", "A1 产线", "青岛市", 50, "", "NORMAL", "2026-12-10", "");
        var denied = assertThrows(BusinessException.class, () -> service.createTask(req));
        assertEquals(400, denied.getCode());
        verifyNoInteractions(usageLinks);
    }

    @Test
    void searchDevicesForMaintenanceFiltersOnlyUnassignedFaultDevices() {
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());
        service.searchDevices("MAINTENANCE", "");
        var sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sqlCaptor.capture(), any(RowMapper.class), any(Object[].class));
        assertTrue(sqlCaptor.getValue().contains("UPPER(COALESCE(status, '')) = 'FAULT' OR status = '故障'"));
        assertTrue(sqlCaptor.getValue().contains("employee_id IS NULL"));
    }

    @Test
    void completingMaintenanceDispatchReturnsDeviceAndSetsStatusNormal() {
        when(jdbc.queryForList(contains("FOR UPDATE"), eq(FieldDispatchService.NAMESPACE), eq("MNT-20261208-000001")))
                .thenReturn(List.of(Map.of(
                        "scope_key", "MNT-20261208-000001",
                        "owner_id", 31L,
                        "revision", 1L,
                        "state_code", "ASSIGNED",
                        "payload_json", "{\"dispatchId\":\"MNT-20261208-000001\",\"taskType\":\"MAINTENANCE\",\"deviceId\":8,\"usageRecordId\":205,\"department\":\"青岛前湾质检班\",\"status\":\"ASSIGNED\"}"
                )));

        Map<String, Object> updated = service.updateStatus("MNT-20261208-000001",
                new FieldDispatchService.StatusUpdateRequest("COMPLETED", "已修复验收正常", 1L));
        assertEquals("COMPLETED", updated.get("status"));
        assertEquals("青岛前湾质检班", updated.get("department"));
        verify(usageLinks).returnUsageForMaintenanceDispatch(205L, 8L, "已修复验收正常", true);
        verify(jdbc).update(contains("SET status = 'IDLE', employee_id = NULL, last_maintenance_date = ?"), any(), eq(8L));
    }

    @Test
    void cancellingMaintenanceDispatchRestoresFaultStatus() {
        when(jdbc.queryForList(contains("FOR UPDATE"), eq(FieldDispatchService.NAMESPACE), eq("MNT-20261208-000002")))
                .thenReturn(List.of(Map.of(
                        "scope_key", "MNT-20261208-000002",
                        "owner_id", 31L,
                        "revision", 1L,
                        "state_code", "ASSIGNED",
                        "payload_json", "{\"dispatchId\":\"MNT-20261208-000002\",\"taskType\":\"MAINTENANCE\",\"deviceId\":8,\"usageRecordId\":206,\"status\":\"ASSIGNED\"}"
                )));

        Map<String, Object> updated = service.updateStatus("MNT-20261208-000002",
                new FieldDispatchService.StatusUpdateRequest("CANCELLED", "备件暂缺", 1L));
        assertEquals("CANCELLED", updated.get("status"));
        verify(usageLinks).returnUsageForMaintenanceDispatch(206L, 8L, "备件暂缺", false);
    }

    @Test
    void directEmployeeDeviceAssignmentIsDisabledInFavorOfDispatch() {
        var employees = new EmployeeServiceImpl();
        var denied = assertThrows(BusinessException.class, () -> employees.assignDeviceToEmployee(21L, 8L));
        assertEquals(403, denied.getCode());
    }
}
