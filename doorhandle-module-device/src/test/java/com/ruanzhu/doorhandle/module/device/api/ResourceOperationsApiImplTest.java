package com.ruanzhu.doorhandle.module.device.api;

import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.contracts.agent.CollectionDispatchApi;
import com.ruanzhu.doorhandle.contracts.agent.OperationsAuditApi;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.module.device.entity.Device;
import com.ruanzhu.doorhandle.module.device.entity.DeviceCaptureAlert;
import com.ruanzhu.doorhandle.module.device.entity.Employee;
import com.ruanzhu.doorhandle.module.device.mapper.DeviceCaptureAlertMapper;
import com.ruanzhu.doorhandle.module.device.mapper.DeviceMapper;
import com.ruanzhu.doorhandle.module.device.mapper.DeviceUsageRecordMapper;
import com.ruanzhu.doorhandle.module.device.mapper.EmployeeMapper;
import com.ruanzhu.doorhandle.module.device.service.FieldDispatchService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ResourceOperationsApiImplTest {

    private final AgentActor supervisor = new AgentActor(19, "sup01", AgentActor.Role.SUPERVISOR);
    private final AgentActor inspector = new AgentActor(20, "det01", AgentActor.Role.INSPECTOR);

    @Test
    @SuppressWarnings("unchecked")
    void handleDeviceAlertResolvesByAlertCodeAndAudits() {
        var fieldDispatch = mock(FieldDispatchService.class);
        var collectionApi = mock(CollectionDispatchApi.class);
        var employeeMapper = mock(EmployeeMapper.class);
        var deviceMapper = mock(DeviceMapper.class);
        var usageMapper = mock(DeviceUsageRecordMapper.class);
        var alertMapper = mock(DeviceCaptureAlertMapper.class);
        var accounts = mock(BusinessUserDirectory.class);
        var auditProvider = (ObjectProvider<OperationsAuditApi>) mock(ObjectProvider.class);
        var audit = mock(OperationsAuditApi.class);

        when(accounts.current(19L, "sup01")).thenReturn(new BusinessUserDirectory.Identity(19L, "sup01", true));
        when(auditProvider.getIfAvailable()).thenReturn(audit);

        var alert = new DeviceCaptureAlert();
        alert.setId(55L);
        alert.setAlertId("ALERT-20261209-01");
        alert.setDeviceCode("CAM-001");
        alert.setStatus("OPEN");
        when(alertMapper.selectOne(any())).thenReturn(alert);

        var api = new ResourceOperationsApiImpl(fieldDispatch, collectionApi, employeeMapper, deviceMapper, usageMapper, alertMapper, accounts, auditProvider);
        var result = api.handleDeviceAlert(supervisor, "ALERT-20261209-01", "RESOLVE", "已现场校准");

        assertThat(result.status()).isEqualTo("RESOLVED");
        assertThat(result.operator()).isEqualTo("sup01");
        verify(alertMapper).updateById(alert);
        verify(audit).append(any(OperationsAuditApi.Event.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void updateEmployeeStatusRejectsResignedAndNonSupervisor() {
        var accounts = mock(BusinessUserDirectory.class);
        when(accounts.current(19L, "sup01")).thenReturn(new BusinessUserDirectory.Identity(19L, "sup01", true));
        var employeeMapper = mock(EmployeeMapper.class);
        var emp = new Employee();
        emp.setId(10L);
        emp.setEmployeeNumber("COL-002");
        emp.setName("陈二");
        emp.setStatus("ACTIVE");
        emp.setVersion(1);
        when(employeeMapper.selectOne(any())).thenReturn(emp);

        var api = new ResourceOperationsApiImpl(
                mock(FieldDispatchService.class),
                mock(CollectionDispatchApi.class),
                employeeMapper,
                mock(DeviceMapper.class),
                mock(DeviceUsageRecordMapper.class),
                mock(DeviceCaptureAlertMapper.class),
                accounts,
                mock(ObjectProvider.class));

        assertThatThrownBy(() -> api.updateEmployeeStatus(inspector, "COL-002", "VACATION"))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> api.updateEmployeeStatus(supervisor, "COL-002", "RESIGNED"))
                .isInstanceOf(IllegalArgumentException.class);

        var updated = api.updateEmployeeStatus(supervisor, "COL-002", "VACATION");
        assertThat(updated.previousStatus()).isEqualTo("ACTIVE");
        assertThat(updated.currentStatus()).isEqualTo("VACATION");
    }

    @Test
    @SuppressWarnings("unchecked")
    void dispatchCollectionAutoPicksIdleCameraWhenDeviceCodeIsOmitted() {
        var accounts = mock(BusinessUserDirectory.class);
        when(accounts.current(19L, "sup01")).thenReturn(new BusinessUserDirectory.Identity(19L, "sup01", true));

        var deviceMapper = mock(DeviceMapper.class);
        var idle = new Device();
        idle.setId(31L);
        idle.setDeviceCode("CAM-001");
        idle.setStatus("NORMAL");
        when(deviceMapper.selectList(any())).thenReturn(List.of(idle));

        var usageMapper = mock(DeviceUsageRecordMapper.class);
        when(usageMapper.selectNewestForDeviceUpdate(31L)).thenReturn(null);

        var collectionApi = mock(CollectionDispatchApi.class);
        var cmd = new CollectionDispatchApi.Command("COL-002", "CAM-001", "武汉市区采集", "武汉市", "武汉市区", 100, "NORMAL", "", "", 21L, "陈二", "采集一组", 31L, "Camera", null);
        when(collectionApi.preview(eq(supervisor), any())).thenReturn(new CollectionDispatchApi.Preview(
                cmd, new CollectionDispatchApi.Snapshot(21L, "COL-002", "陈二", "COLLECTION", "ACTIVE", "采集一组", 31L, "CAM-001", "NORMAL", "ONLINE"), "a".repeat(64)));
        when(collectionApi.apply(eq(supervisor), eq(cmd), eq("a".repeat(64)))).thenReturn(
                new CollectionDispatchApi.Applied("CJ-010", 99L, "COL-002", "陈二", "CAM-001", "武汉市", "武汉市区", 100, "NORMAL", "", "ASSIGNED"));

        var api = new ResourceOperationsApiImpl(
                mock(FieldDispatchService.class), collectionApi, mock(EmployeeMapper.class),
                deviceMapper, usageMapper, mock(DeviceCaptureAlertMapper.class), accounts, mock(ObjectProvider.class));

        var result = api.dispatchCollection(supervisor, "COL-002", null, null, null, "武汉市区", 100, "NORMAL", null, null);
        assertThat(result.dispatchId()).isEqualTo("CJ-010");
        assertThat(result.deviceCode()).isEqualTo("CAM-001");
    }
}
