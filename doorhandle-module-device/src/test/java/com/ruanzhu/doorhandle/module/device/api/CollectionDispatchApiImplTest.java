package com.ruanzhu.doorhandle.module.device.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.contracts.agent.CollectionDispatchApi;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.module.device.entity.Device;
import com.ruanzhu.doorhandle.module.device.entity.DeviceUsageRecord;
import com.ruanzhu.doorhandle.module.device.entity.Employee;
import com.ruanzhu.doorhandle.module.device.mapper.DeviceMapper;
import com.ruanzhu.doorhandle.module.device.mapper.DeviceUsageRecordMapper;
import com.ruanzhu.doorhandle.module.device.mapper.EmployeeMapper;
import com.ruanzhu.doorhandle.module.device.service.FieldDispatchService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class CollectionDispatchApiImplTest {
    private final FieldDispatchService fieldDispatch = mock(FieldDispatchService.class);
    private final EmployeeMapper employeeMapper = mock(EmployeeMapper.class);
    private final DeviceMapper deviceMapper = mock(DeviceMapper.class);
    private final DeviceUsageRecordMapper usageMapper = mock(DeviceUsageRecordMapper.class);
    private final BusinessUserDirectory accounts = mock(BusinessUserDirectory.class);
    private final CollectionDispatchApiImpl api = new CollectionDispatchApiImpl(
            fieldDispatch, employeeMapper, deviceMapper, usageMapper, accounts, new ObjectMapper().findAndRegisterModules());

    private final AgentActor supervisor = new AgentActor(10L, "boss", AgentActor.Role.SUPERVISOR);
    private final AgentActor inspector = new AgentActor(11L, "alice", AgentActor.Role.INSPECTOR);
    private final BusinessUserDirectory.Identity supervisorIdentity =
            new BusinessUserDirectory.Identity(10L, "boss", true);

    @BeforeEach
    void setup() {
        when(accounts.current(10L, "boss")).thenReturn(supervisorIdentity);
        when(accounts.current(11L, "alice")).thenReturn(new BusinessUserDirectory.Identity(11L, "alice", false));
    }

    @AfterEach
    void cleanupTx() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    private Employee activeCollector() {
        Employee emp = new Employee();
        emp.setId(21L);
        emp.setEmployeeNumber("COL-002");
        emp.setName("陈二");
        emp.setEmployeeType("COLLECTION");
        emp.setStatus("ACTIVE");
        emp.setDepartment("采集一组");
        return emp;
    }

    private Device idleCamera() {
        Device dev = new Device();
        dev.setId(31L);
        dev.setDeviceCode("CAM-001");
        dev.setDeviceType(Device.IMAGE_CAPTURE);
        dev.setModelName("海康工业相机");
        dev.setStatus("NORMAL");
        dev.setOnlineStatus("ONLINE");
        dev.setVersion(2);
        return dev;
    }

    @Test
    void previewNormalizesCityInfersTitleAndProducesDeterministicVersion() {
        Employee emp = activeCollector();
        Device dev = idleCamera();
        when(employeeMapper.selectOne(any())).thenReturn(emp);
        when(employeeMapper.selectForUsageReference(21L)).thenReturn(emp);
        when(deviceMapper.findByDeviceCodeForUpdate("CAM-001")).thenReturn(dev);
        when(usageMapper.selectNewestForDeviceUpdate(31L)).thenReturn(null);

        var cmd = new CollectionDispatchApi.Command("COL-002", "CAM-001", null, "武汉市区", "武汉市区", 100, "NORMAL", "", "");
        var preview = api.preview(supervisor, cmd);

        assertThat(preview.command().city()).isEqualTo("武汉市");
        assertThat(preview.command().portLocation()).isEqualTo("武汉市区");
        assertThat(preview.command().title()).isEqualTo("武汉市区门把手采集任务");
        assertThat(preview.command().employeeId()).isEqualTo(21L);
        assertThat(preview.command().employeeName()).isEqualTo("陈二");
        assertThat(preview.command().deviceId()).isEqualTo(31L);
        assertThat(preview.resourceVersion()).matches("[a-f0-9]{64}");
        assertThat(api.preview(supervisor, cmd).resourceVersion()).isEqualTo(preview.resourceVersion());
    }

    @Test
    void previewInfersCityFromPortLocationWhenCityOmitted() {
        Employee emp = activeCollector();
        Device dev = idleCamera();
        when(employeeMapper.selectOne(any())).thenReturn(emp);
        when(employeeMapper.selectForUsageReference(21L)).thenReturn(emp);
        when(deviceMapper.findByDeviceCodeForUpdate("CAM-001")).thenReturn(dev);
        when(usageMapper.selectNewestForDeviceUpdate(31L)).thenReturn(null);

        var preview = api.preview(supervisor, new CollectionDispatchApi.Command("COL-002", "CAM-001", "武汉采集", null, "武汉市区", 100, null, null, null));
        assertThat(preview.command().city()).isEqualTo("武汉市");
        assertThat(preview.command().priority()).isEqualTo("NORMAL");
    }

    @Test
    void rejectsNonSupervisorNonCollectorAndUnavailableDeviceWithHelpfulHints() {
        var cmd = new CollectionDispatchApi.Command("COL-002", "CAM-001", "武汉采集", "武汉市", "武汉市区", 100, "NORMAL", null, null);
        assertThatThrownBy(() -> api.preview(inspector, cmd)).isInstanceOf(SecurityException.class);

        Employee detector = activeCollector();
        detector.setEmployeeType("DETECTION");
        when(employeeMapper.selectOne(any())).thenReturn(detector);
        when(employeeMapper.selectForUsageReference(21L)).thenReturn(detector);
        assertThatThrownBy(() -> api.preview(supervisor, cmd))
                .isInstanceOf(CollectionDispatchApi.BusinessRuleViolation.class)
                .hasMessageContaining("在岗采集人员");

        Employee emp = activeCollector();
        when(employeeMapper.selectOne(any())).thenReturn(emp);
        when(employeeMapper.selectForUsageReference(21L)).thenReturn(emp);
        Device busy = idleCamera();
        busy.setStatus("IN_USE");
        Device fallback = idleCamera();
        fallback.setDeviceCode("CAM-002");
        when(deviceMapper.findByDeviceCodeForUpdate("CAM-001")).thenReturn(busy);
        when(deviceMapper.selectList(any())).thenReturn(List.of(fallback));
        assertThatThrownBy(() -> api.preview(supervisor, cmd))
                .isInstanceOf(CollectionDispatchApi.BusinessRuleViolation.class)
                .hasMessageContaining("CAM-001", "使用中", "CAM-002");

        Device openUsageDev = idleCamera();
        DeviceUsageRecord open = new DeviceUsageRecord();
        open.setId(88L);
        open.setStatus("IN_USE");
        when(deviceMapper.findByDeviceCodeForUpdate("CAM-001")).thenReturn(openUsageDev);
        when(usageMapper.selectNewestForDeviceUpdate(31L)).thenReturn(open);
        assertThatThrownBy(() -> api.preview(supervisor, cmd))
                .isInstanceOf(CollectionDispatchApi.BusinessRuleViolation.class)
                .hasMessageContaining("已被领用");
    }

    @Test
    void applyVerifiesSnapshotAndDelegatesToFieldDispatchServiceAtomically() {
        Employee emp = activeCollector();
        Device dev = idleCamera();
        when(employeeMapper.selectOne(any())).thenReturn(emp);
        when(employeeMapper.selectForUsageReference(21L)).thenReturn(emp);
        when(deviceMapper.findByDeviceCodeForUpdate("CAM-001")).thenReturn(dev);
        when(usageMapper.selectNewestForDeviceUpdate(31L)).thenReturn(null);

        var preview = api.preview(supervisor, new CollectionDispatchApi.Command("COL-002", "CAM-001", "武汉市区采集", "武汉市", "武汉市区", 100, "HIGH", "2026-12-10", "注意光线"));
        when(fieldDispatch.createTaskForActor(eq(supervisorIdentity), any())).thenReturn(Map.of(
                "dispatchId", "CJ-350",
                "usageRecordId", 99L,
                "employeeNumber", "COL-002",
                "deviceCode", "CAM-001",
                "status", "ASSIGNED"
        ));

        TransactionSynchronizationManager.setActualTransactionActive(true);
        var applied = api.apply(supervisor, preview.command(), preview.resourceVersion());
        assertThat(applied.dispatchId()).isEqualTo("CJ-350");
        assertThat(applied.usageRecordId()).isEqualTo(99L);
        assertThat(applied.targetCount()).isEqualTo(100);
        assertThat(applied.status()).isEqualTo("ASSIGNED");

        dev.setVersion(3);
        assertThatThrownBy(() -> api.apply(supervisor, preview.command(), preview.resourceVersion()))
                .isInstanceOf(CollectionDispatchApi.ResourceChanged.class);
    }
}
