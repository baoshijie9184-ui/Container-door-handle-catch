package com.ruanzhu.doorhandle.module.device.api;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.contracts.agent.CollectionDispatchApi;
import com.ruanzhu.doorhandle.contracts.agent.OperationsAuditApi;
import com.ruanzhu.doorhandle.contracts.agent.ResourceOperationsApi;
import com.ruanzhu.doorhandle.contracts.detection.CollectionCities;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.module.device.entity.Device;
import com.ruanzhu.doorhandle.module.device.entity.DeviceCaptureAlert;
import com.ruanzhu.doorhandle.module.device.entity.DeviceUsageRecord;
import com.ruanzhu.doorhandle.module.device.entity.Employee;
import com.ruanzhu.doorhandle.module.device.mapper.DeviceCaptureAlertMapper;
import com.ruanzhu.doorhandle.module.device.mapper.DeviceMapper;
import com.ruanzhu.doorhandle.module.device.mapper.DeviceUsageRecordMapper;
import com.ruanzhu.doorhandle.module.device.mapper.EmployeeMapper;
import com.ruanzhu.doorhandle.module.device.service.FieldDispatchService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

/**
 * 智能体资源/设备/告警/员工状态/产线派单直接执行门面。
 * 复用现有产线派单与设备领用规则，在服务端强制重新校验实时主管身份并写入业务审计日志。
 */
@Service
public class ResourceOperationsApiImpl implements ResourceOperationsApi {
    private static final Set<String> UNAVAILABLE_UPPER = Set.of("IN_USE", "MAINTENANCE", "FAULT", "OFFLINE");
    private static final Set<String> UNAVAILABLE_CN = Set.of("使用中", "维修中", "维护中", "故障", "离线");
    private static final Set<String> ALLOWED_DEVICE_STATUSES = Set.of("IDLE", "NORMAL", "MAINTENANCE", "FAULT");
    private static final Set<String> ALLOWED_EMPLOYEE_STATUSES = Set.of("ACTIVE", "VACATION");

    private final FieldDispatchService fieldDispatchService;
    private final CollectionDispatchApi collectionDispatchApi;
    private final EmployeeMapper employeeMapper;
    private final DeviceMapper deviceMapper;
    private final DeviceUsageRecordMapper usageRecordMapper;
    private final DeviceCaptureAlertMapper alertMapper;
    private final BusinessUserDirectory accounts;
    private final ObjectProvider<OperationsAuditApi> operationsAudit;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ruanzhu.doorhandle.module.device.service.EmployeeService employeeService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ruanzhu.doorhandle.module.device.service.DeviceService deviceService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ruanzhu.doorhandle.module.device.service.DeviceUsageRecordService usageRecordService;

    public ResourceOperationsApiImpl(
            FieldDispatchService fieldDispatchService,
            CollectionDispatchApi collectionDispatchApi,
            EmployeeMapper employeeMapper,
            DeviceMapper deviceMapper,
            DeviceUsageRecordMapper usageRecordMapper,
            DeviceCaptureAlertMapper alertMapper,
            BusinessUserDirectory accounts,
            ObjectProvider<OperationsAuditApi> operationsAudit) {
        this.fieldDispatchService = fieldDispatchService;
        this.collectionDispatchApi = collectionDispatchApi;
        this.employeeMapper = employeeMapper;
        this.deviceMapper = deviceMapper;
        this.usageRecordMapper = usageRecordMapper;
        this.alertMapper = alertMapper;
        this.accounts = accounts;
        this.operationsAudit = operationsAudit;
    }

    @Override
    @Transactional(readOnly = true)
    public FieldDispatchList listFieldDispatches(AgentActor actor, String taskType, String status, String keyword) {
        BusinessUserDirectory.Identity identity = requireSupervisor(actor);
        String normalizedType = normalizeDispatchType(taskType);
        Map<String, Object> result = fieldDispatchService.listTasksForActor(identity, normalizedType, status, keyword);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> records = result.get("records") instanceof List<?> list
                ? list.stream().map(item -> (Map<String, Object>) item).limit(50).toList()
                : List.of();
        @SuppressWarnings("unchecked")
        Map<String, Object> summary = result.get("summary") instanceof Map<?, ?> map
                ? (Map<String, Object>) map
                : Map.of();
        return new FieldDispatchList(normalizedType, records, summary);
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    public CollectionDispatchResult dispatchCollection(
            AgentActor actor,
            String employeeNumber,
            String deviceCode,
            String title,
            String city,
            String portLocation,
            int targetCount,
            String priority,
            String dueDate,
            String remarks) {
        requireSupervisor(actor);
        String resolvedDeviceCode = deviceCode == null ? "" : deviceCode.trim();
        if (resolvedDeviceCode.isEmpty()) {
            resolvedDeviceCode = pickFirstIdleImageCaptureDevice();
        }
        String normalizedCity = normalizeOptionalCity(city, portLocation);
        var command = new CollectionDispatchApi.Command(
                employeeNumber,
                resolvedDeviceCode,
                title,
                normalizedCity,
                portLocation,
                targetCount,
                priority,
                dueDate,
                remarks);
        var preview = collectionDispatchApi.preview(actor, command);
        var applied = collectionDispatchApi.apply(actor, preview.command(), preview.resourceVersion());
        return new CollectionDispatchResult(
                applied.dispatchId(),
                applied.usageRecordId(),
                applied.employeeNumber(),
                applied.employeeName(),
                applied.deviceCode(),
                applied.city(),
                applied.portLocation(),
                applied.targetCount(),
                applied.priority(),
                applied.dueDate(),
                applied.status());
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    public MaintenanceDispatchResult dispatchMaintenance(
            AgentActor actor,
            String employeeNumber,
            String deviceCode,
            String faultSummary,
            String title,
            String priority,
            String dueDate,
            String remarks,
            boolean markFaultIfNeeded) {
        BusinessUserDirectory.Identity identity = requireSupervisor(actor);
        String empNo = requireToken(employeeNumber, "请提供维修人员工号");
        String devCode = requireToken(deviceCode, "请提供待维修设备编号");
        String fault = faultSummary == null ? "" : faultSummary.trim();
        if (fault.isEmpty() || fault.length() > 240) {
            throw new IllegalArgumentException("请填写 1 至 240 字的故障现象或维修内容");
        }
        Employee employee = employeeMapper.selectOne(new QueryWrapper<Employee>().eq("employee_number", empNo));
        if (employee == null) {
            throw new IllegalArgumentException("未找到工号为 " + empNo + " 的员工");
        }
        Device device = deviceMapper.findByDeviceCodeForUpdate(devCode);
        if (device == null) {
            throw new IllegalArgumentException("未找到编号为 " + devCode + " 的图像采集设备");
        }
        if (markFaultIfNeeded && !isFaultStatus(device.getStatus())) {
            if (device.getEmployeeId() != null || isUnavailableButNotFault(device.getStatus())) {
                throw new IllegalArgumentException("设备 " + devCode + " 当前正在使用或维护中，请先归还设备或结束当前派单后再派维修单");
            }
            deviceMapper.updateAssignmentAndStatus(device.getId(), null, "FAULT");
        }
        String resolvedTitle = title != null && !title.isBlank() ? title.trim() : (devCode + " 设备维修任务");
        Map<String, Object> created = fieldDispatchService.createTaskForActor(identity, new FieldDispatchService.CreateRequest(
                "MAINTENANCE",
                employee.getId(),
                device.getId(),
                resolvedTitle,
                "",
                null,
                null,
                fault,
                priority == null || priority.isBlank() ? "HIGH" : priority.trim().toUpperCase(Locale.ROOT),
                dueDate,
                remarks));
        Long usageId = created.get("usageRecordId") instanceof Number num ? num.longValue() : null;
        return new MaintenanceDispatchResult(
                asString(created.get("dispatchId")),
                usageId,
                asString(created.get("employeeNumber")),
                asString(created.get("employeeName")),
                asString(created.get("deviceCode")),
                asString(created.get("faultSummary")),
                asString(created.get("priority")),
                asString(created.get("dueDate")),
                asString(created.get("status")));
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    public FieldDispatchStatusResult updateFieldDispatchStatus(AgentActor actor, String dispatchId, String targetStatus, String note) {
        BusinessUserDirectory.Identity identity = requireSupervisor(actor);
        String id = requireToken(dispatchId, "请提供派单编号");
        String status = requireToken(targetStatus, "请提供目标状态").toUpperCase(Locale.ROOT);
        Map<String, Object> updated = fieldDispatchService.updateStatusForActor(
                identity, id, new FieldDispatchService.StatusUpdateRequest(status, note, null));
        return new FieldDispatchStatusResult(
                asString(updated.get("dispatchId")),
                asString(updated.get("taskType")),
                asString(updated.get("status")),
                asString(updated.get("deviceCode")),
                asString(updated.get("employeeName")),
                asString(updated.get("completionNote")));
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    public DeviceAssignmentResult assignDevice(AgentActor actor, String deviceCode, String employeeNumber) {
        BusinessUserDirectory.Identity identity = requireSupervisor(actor);
        String devCode = requireToken(deviceCode, "请提供设备编号");
        String empNo = requireToken(employeeNumber, "请提供员工工号");
        Employee matched = employeeMapper.selectOne(new QueryWrapper<Employee>().eq("employee_number", empNo));
        if (matched == null) {
            throw new IllegalArgumentException("未找到工号为 " + empNo + " 的员工");
        }
        Employee employee = employeeMapper.selectForUsageReference(matched.getId());
        if (employee == null || !"ACTIVE".equalsIgnoreCase(employee.getStatus())) {
            throw new IllegalArgumentException("只能分配给在岗员工，请核对员工状态");
        }
        Device device = deviceMapper.findByDeviceCodeForUpdate(devCode);
        if (device == null) {
            throw new IllegalArgumentException("未找到编号为 " + devCode + " 的图像采集设备");
        }
        DeviceUsageRecord latest = usageRecordMapper.selectNewestForDeviceUpdate(device.getId());
        if (device.getEmployeeId() != null || isOpenUsage(latest) || isUnavailable(device.getStatus())) {
            throw new IllegalArgumentException("设备 " + devCode + " 当前不可分配（状态：" + device.getStatus() + "），请先归还或更换设备");
        }
        deviceMapper.updateAssignmentAndStatus(device.getId(), employee.getId(), "IN_USE");
        DeviceUsageRecord record = new DeviceUsageRecord();
        record.setDeviceId(device.getId());
        record.setDeviceCode(device.getDeviceCode());
        record.setDeviceType(device.getDeviceType());
        record.setModelName(device.getModelName());
        record.setSerialNumber(device.getSerialNumber());
        record.setEmployeeId(employee.getId());
        record.setEmployeeName(employee.getName());
        record.setEmployeeNumber(employee.getEmployeeNumber());
        record.setContact(employee.getContact());
        record.setStartTime(LocalDateTime.now());
        record.setStatus("IN_USE");
        record.setRemarks("智能体协助分配给 " + employee.getName() + "（" + employee.getEmployeeNumber() + "）");
        record.setCreatedTime(LocalDateTime.now());
        record.setUpdatedTime(LocalDateTime.now());
        usageRecordMapper.insert(record);
        appendAudit(identity, "DEVICE", "assignDeviceToEmployee", String.valueOf(device.getId()),
                device.getVersion() == null ? 1L : device.getVersion() + 1L);
        return new DeviceAssignmentResult(device.getDeviceCode(), "IN_USE", employee.getEmployeeNumber(), employee.getName(), "ASSIGNED");
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    public DeviceAssignmentResult releaseDevice(AgentActor actor, String deviceCode, String remark) {
        BusinessUserDirectory.Identity identity = requireSupervisor(actor);
        String devCode = requireToken(deviceCode, "请提供设备编号");
        Device device = deviceMapper.findByDeviceCodeForUpdate(devCode);
        if (device == null) {
            throw new IllegalArgumentException("未找到编号为 " + devCode + " 的图像采集设备");
        }
        DeviceUsageRecord latest = usageRecordMapper.selectNewestForDeviceUpdate(device.getId());
        if (device.getEmployeeId() == null && !isOpenUsage(latest)) {
            throw new IllegalArgumentException("设备 " + devCode + " 当前未绑定使用员工，无需归还");
        }
        Employee prev = device.getEmployeeId() == null ? null : employeeMapper.selectById(device.getEmployeeId());
        if (isOpenUsage(latest)) {
            latest.setEndTime(LocalDateTime.now());
            latest.setStatus("RETURNED");
            String note = remark != null && !remark.isBlank() ? remark.trim() : "智能体协助归还设备";
            latest.setRemarks(note);
            latest.setUpdatedTime(LocalDateTime.now());
            usageRecordMapper.updateById(latest);
        }
        deviceMapper.updateAssignmentAndStatus(device.getId(), null, "IDLE");
        appendAudit(identity, "DEVICE", "removeEmployeeFromDevice", String.valueOf(device.getId()),
                device.getVersion() == null ? 1L : device.getVersion() + 1L);
        return new DeviceAssignmentResult(
                device.getDeviceCode(),
                "IDLE",
                prev == null ? null : prev.getEmployeeNumber(),
                prev == null ? null : prev.getName(),
                "RELEASED");
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    public DeviceStatusResult updateDeviceStatus(AgentActor actor, String deviceCode, String status, String remark) {
        BusinessUserDirectory.Identity identity = requireSupervisor(actor);
        String devCode = requireToken(deviceCode, "请提供设备编号");
        String target = requireToken(status, "请提供目标设备状态").toUpperCase(Locale.ROOT);
        if (!ALLOWED_DEVICE_STATUSES.contains(target)) {
            throw new IllegalArgumentException("目标设备状态仅支持 IDLE / MAINTENANCE / FAULT");
        }
        if ("NORMAL".equals(target)) {
            target = "IDLE";
        }
        Device device = deviceMapper.findByDeviceCodeForUpdate(devCode);
        if (device == null) {
            throw new IllegalArgumentException("未找到编号为 " + devCode + " 的图像采集设备");
        }
        if (device.getEmployeeId() != null && ("FAULT".equals(target) || "OFFLINE".equals(target))) {
            throw new IllegalArgumentException("设备 " + devCode + " 当前仍由员工领用中，请先归还设备后再调整状态");
        }
        String previous = device.getStatus();
        deviceMapper.updateAssignmentAndStatus(device.getId(), device.getEmployeeId(), target);
        appendAudit(identity, "DEVICE", "updateDeviceStatus", String.valueOf(device.getId()),
                device.getVersion() == null ? 1L : device.getVersion() + 1L);
        return new DeviceStatusResult(device.getDeviceCode(), previous, target);
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    public DeviceAlertActionResult handleDeviceAlert(AgentActor actor, String alertRef, String action, String remark) {
        BusinessUserDirectory.Identity identity = requireSupervisor(actor);
        String ref = requireToken(alertRef, "请提供告警编号或告警主键");
        String op = requireToken(action, "请提供告警处置动作").toUpperCase(Locale.ROOT);
        if (!Set.of("ACKNOWLEDGE", "RESOLVE").contains(op)) {
            throw new IllegalArgumentException("告警处置动作仅支持 ACKNOWLEDGE（确认）或 RESOLVE（解决）");
        }
        DeviceCaptureAlert alert = ref.matches("[1-9][0-9]{0,18}")
                ? alertMapper.selectById(Long.parseLong(ref))
                : alertMapper.selectOne(new QueryWrapper<DeviceCaptureAlert>().eq("alert_id", ref));
        if (alert == null) {
            throw new IllegalArgumentException("未找到对应的采集告警：" + ref);
        }
        String cleanRemark = remark == null ? null : remark.trim();
        if (cleanRemark != null && cleanRemark.length() > 300) {
            throw new IllegalArgumentException("告警处置备注不能超过 300 个字符");
        }
        LocalDateTime now = LocalDateTime.now();
        if ("ACKNOWLEDGE".equals(op)) {
            if ("RESOLVED".equalsIgnoreCase(alert.getStatus())) {
                throw new IllegalArgumentException("该告警已解决，无需再确认");
            }
            alert.setStatus("ACKNOWLEDGED");
            alert.setAckOperator(identity.username());
            alert.setAckRemark(cleanRemark);
            alert.setAcknowledgedAt(now);
        } else {
            alert.setStatus("RESOLVED");
            alert.setResolvedOperator(identity.username());
            alert.setResolvedRemark(cleanRemark);
            alert.setResolvedAt(now);
        }
        alert.setUpdatedAt(now);
        alertMapper.updateById(alert);
        appendAudit(identity, "DEVICE_ALERT", op, String.valueOf(alert.getId()), 1L);
        return new DeviceAlertActionResult(
                String.valueOf(alert.getId()),
                alert.getAlertId(),
                alert.getDeviceCode(),
                alert.getStatus(),
                identity.username(),
                cleanRemark);
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = {"employee", "dashboard"}, allEntries = true)
    public EmployeeStatusResult updateEmployeeStatus(AgentActor actor, String employeeNumber, String status) {
        BusinessUserDirectory.Identity identity = requireSupervisor(actor);
        String empNo = requireToken(employeeNumber, "请提供员工工号");
        String target = requireToken(status, "请提供目标在岗状态").toUpperCase(Locale.ROOT);
        if (!ALLOWED_EMPLOYEE_STATUSES.contains(target)) {
            throw new IllegalArgumentException("智能体仅支持调整员工状态为 ACTIVE（在岗）或 VACATION（休假）；离职或删除请到人员管理页核对办理");
        }
        Employee employee = employeeMapper.selectOne(new QueryWrapper<Employee>().eq("employee_number", empNo));
        if (employee == null) {
            throw new IllegalArgumentException("未找到工号为 " + empNo + " 的员工");
        }
        if ("RESIGNED".equalsIgnoreCase(employee.getStatus())) {
            throw new IllegalArgumentException("该员工已离职，请到人员管理页面核对恢复");
        }
        String previous = employee.getStatus();
        employee.setStatus(target);
        employee.setUpdatedTime(LocalDateTime.now());
        employeeMapper.updateById(employee);
        appendAudit(identity, "EMPLOYEE", "updateEmployeeStatus", String.valueOf(employee.getId()),
                employee.getVersion() == null ? 1L : employee.getVersion() + 1L);
        return new EmployeeStatusResult(employee.getEmployeeNumber(), employee.getName(), previous, target);
    }

    @Override
    public EmployeeProfileResult createEmployee(AgentActor actor, String name, String employeeNumber, String employeeType,
                                                String department, String contact, String gender, String hireDate, String status) {
        BusinessUserDirectory.Identity identity = requireSupervisor(actor);
        if (employeeService == null) throw new IllegalStateException("人员管理服务未就绪");
        AgentActor verified = new AgentActor(identity.userId(), identity.username(), AgentActor.Role.SUPERVISOR);
        Employee emp = new Employee();
        emp.setName(requireToken(name, "请提供员工姓名"));
        if (employeeNumber != null && !employeeNumber.isBlank()) emp.setEmployeeNumber(employeeNumber.trim());
        emp.setEmployeeType(requireToken(employeeType, "请提供岗位类型（SUPERVISOR/DETECTION/COLLECTION/MAINTENANCE）").toUpperCase(Locale.ROOT));
        if (department != null && !department.isBlank()) emp.setDepartment(department.trim());
        emp.setContact(contact == null ? "" : contact.trim());
        emp.setGender(gender == null || gender.isBlank() ? "男" : gender.trim());
        emp.setHireDate(hireDate == null || hireDate.isBlank() ? java.time.LocalDate.now().toString() : hireDate.trim());
        emp.setStatus(status == null || status.isBlank() ? "ACTIVE" : status.trim().toUpperCase(Locale.ROOT));
        com.ruanzhu.doorhandle.framework.security.AgentBusinessInvocation.runAs(verified, null, () -> {
            if (!employeeService.add(emp)) throw new BusinessException(400, "员工新增失败");
            return emp;
        });
        Employee saved = emp.getId() != null ? employeeMapper.selectById(emp.getId()) : emp;
        return toEmployeeResult(saved == null ? emp : saved);
    }

    @Override
    public EmployeeProfileResult updateEmployee(AgentActor actor, String employeeNumber, String name, String employeeType,
                                                String department, String contact, String gender, String hireDate, String status) {
        BusinessUserDirectory.Identity identity = requireSupervisor(actor);
        if (employeeService == null) throw new IllegalStateException("人员管理服务未就绪");
        String empNo = requireToken(employeeNumber, "请提供待编辑员工工号");
        Employee existing = employeeMapper.selectOne(new QueryWrapper<Employee>().eq("employee_number", empNo));
        if (existing == null) throw new IllegalArgumentException("未找到工号为 " + empNo + " 的员工");
        Employee patch = new Employee();
        patch.setId(existing.getId());
        patch.setVersion(existing.getVersion());
        patch.setEmployeeNumber(existing.getEmployeeNumber());
        patch.setName(name != null && !name.isBlank() ? name.trim() : existing.getName());
        patch.setEmployeeType(employeeType != null && !employeeType.isBlank() ? employeeType.trim().toUpperCase(Locale.ROOT) : existing.getEmployeeType());
        patch.setDepartment(department != null && !department.isBlank() ? department.trim() : existing.getDepartment());
        patch.setDepartmentId(department != null && !department.isBlank() ? null : existing.getDepartmentId());
        patch.setContact(contact != null && !contact.isBlank() ? contact.trim() : existing.getContact());
        patch.setGender(gender != null && !gender.isBlank() ? gender.trim() : existing.getGender());
        patch.setHireDate(hireDate != null && !hireDate.isBlank() ? hireDate.trim() : existing.getHireDate());
        patch.setStatus(status != null && !status.isBlank() ? status.trim().toUpperCase(Locale.ROOT) : existing.getStatus());
        AgentActor verified = new AgentActor(identity.userId(), identity.username(), AgentActor.Role.SUPERVISOR);
        long ver = existing.getVersion() == null ? 0L : existing.getVersion().longValue();
        com.ruanzhu.doorhandle.framework.security.AgentBusinessInvocation.runAs(verified, ver, () -> {
            if (!employeeService.update(patch)) throw new BusinessException(400, "员工更新失败");
            return Boolean.TRUE;
        });
        return toEmployeeResult(employeeMapper.selectById(existing.getId()));
    }

    @Override
    public DeleteResult deleteEmployee(AgentActor actor, String employeeNumber) {
        BusinessUserDirectory.Identity identity = requireSupervisor(actor);
        if (employeeService == null) throw new IllegalStateException("人员管理服务未就绪");
        String empNo = requireToken(employeeNumber, "请提供待删除员工工号");
        Employee existing = employeeMapper.selectOne(new QueryWrapper<Employee>().eq("employee_number", empNo));
        if (existing == null) throw new IllegalArgumentException("未找到工号为 " + empNo + " 的员工");
        AgentActor verified = new AgentActor(identity.userId(), identity.username(), AgentActor.Role.SUPERVISOR);
        long ver = existing.getVersion() == null ? 0L : existing.getVersion().longValue();
        boolean deleted = com.ruanzhu.doorhandle.framework.security.AgentBusinessInvocation.runAs(
                verified, ver, () -> employeeService.delete(existing.getId()));
        return new DeleteResult("EMPLOYEE", empNo, deleted);
    }

    @Override
    public DeviceProfileResult createDevice(AgentActor actor, String deviceCode, String modelName, String serialNumber,
                                            String stationCode, String status) {
        BusinessUserDirectory.Identity identity = requireSupervisor(actor);
        if (deviceService == null) throw new IllegalStateException("设备管理服务未就绪");
        AgentActor verified = new AgentActor(identity.userId(), identity.username(), AgentActor.Role.SUPERVISOR);
        Device device = new Device();
        if (deviceCode != null && !deviceCode.isBlank()) device.setDeviceCode(deviceCode.trim());
        device.setDeviceType(Device.IMAGE_CAPTURE);
        device.setModelName(modelName == null ? "" : modelName.trim());
        device.setSerialNumber(serialNumber == null ? "" : serialNumber.trim());
        if (stationCode != null && !stationCode.isBlank()) device.setStationCode(stationCode.trim());
        String normalizedStatus = status == null || status.isBlank() ? "IDLE" : status.trim().toUpperCase(Locale.ROOT);
        device.setStatus("NORMAL".equals(normalizedStatus) ? "IDLE" : normalizedStatus);
        Device saved = com.ruanzhu.doorhandle.framework.security.AgentBusinessInvocation.runAs(
                verified, null, () -> deviceService.createDevice(device));
        return toDeviceResult(saved);
    }

    @Override
    public DeviceProfileResult updateDevice(AgentActor actor, String deviceCode, String modelName, String serialNumber,
                                            String stationCode, String status) {
        BusinessUserDirectory.Identity identity = requireSupervisor(actor);
        if (deviceService == null) throw new IllegalStateException("设备管理服务未就绪");
        String devCode = requireToken(deviceCode, "请提供待编辑设备编号");
        Device existing = deviceMapper.selectOne(new QueryWrapper<Device>()
                .eq("device_type", Device.IMAGE_CAPTURE).eq("device_code", devCode));
        if (existing == null) throw new IllegalArgumentException("未找到编号为 " + devCode + " 的图像采集设备");
        Device patch = new Device();
        patch.setId(existing.getId());
        patch.setVersion(existing.getVersion());
        patch.setDeviceCode(existing.getDeviceCode());
        patch.setDeviceType(existing.getDeviceType());
        patch.setModelName(modelName != null && !modelName.isBlank() ? modelName.trim() : existing.getModelName());
        patch.setSerialNumber(serialNumber != null && !serialNumber.isBlank() ? serialNumber.trim() : existing.getSerialNumber());
        patch.setStationCode(stationCode != null && !stationCode.isBlank() ? stationCode.trim() : existing.getStationCode());
        patch.setStatus(status != null && !status.isBlank() ? status.trim().toUpperCase(Locale.ROOT) : existing.getStatus());
        patch.setEmployeeId(existing.getEmployeeId());
        AgentActor verified = new AgentActor(identity.userId(), identity.username(), AgentActor.Role.SUPERVISOR);
        long ver = existing.getVersion() == null ? 0L : existing.getVersion();
        Device saved = com.ruanzhu.doorhandle.framework.security.AgentBusinessInvocation.runAs(
                verified, ver, () -> deviceService.updateDevice(existing.getId(), patch));
        return toDeviceResult(saved);
    }

    @Override
    public DeleteResult deleteDevice(AgentActor actor, String deviceCode) {
        BusinessUserDirectory.Identity identity = requireSupervisor(actor);
        if (deviceService == null) throw new IllegalStateException("设备管理服务未就绪");
        String devCode = requireToken(deviceCode, "请提供待删除设备编号");
        Device existing = deviceMapper.selectOne(new QueryWrapper<Device>()
                .eq("device_type", Device.IMAGE_CAPTURE).eq("device_code", devCode));
        if (existing == null) throw new IllegalArgumentException("未找到编号为 " + devCode + " 的图像采集设备");
        AgentActor verified = new AgentActor(identity.userId(), identity.username(), AgentActor.Role.SUPERVISOR);
        long ver = existing.getVersion() == null ? 0L : existing.getVersion();
        boolean deleted = com.ruanzhu.doorhandle.framework.security.AgentBusinessInvocation.runAs(
                verified, ver, () -> deviceService.deleteDevice(existing.getId()));
        return new DeleteResult("DEVICE", devCode, deleted);
    }

    @Override
    @Transactional(readOnly = true)
    public UsageRecordPage listDeviceUsageRecords(AgentActor actor, String deviceCode, String employeeName,
                                                  String employeeNumber, String status, int page, int size) {
        Objects.requireNonNull(actor, "需要已认证账号");
        BusinessUserDirectory.Identity current = accounts.current(actor.userId(), actor.username());
        if (current == null || current.userId() != actor.userId() || !actor.username().equals(current.username())) {
            throw new SecurityException("当前账号身份已失效");
        }
        if (usageRecordService == null) throw new IllegalStateException("设备使用记录服务未就绪");
        int safePage = Math.max(1, Math.min(page, 10000));
        int safeSize = Math.max(1, Math.min(size, 100));
        String normalizedStatus = status == null || status.isBlank() || "ALL".equalsIgnoreCase(status.trim()) ? null : status.trim().toUpperCase(Locale.ROOT);
        Map<String, Object> raw = usageRecordService.getDeviceUsageRecords(
                safePage, safeSize, null, blankToNull(deviceCode), blankToNull(employeeName), blankToNull(employeeNumber), normalizedStatus, null, null);
        long total = raw.get("total") instanceof Number n ? n.longValue() : 0L;
        List<Map<String, Object>> records = new ArrayList<>();
        if (raw.get("records") instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof DeviceUsageRecord r) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("id", r.getId());
                    row.put("deviceCode", r.getDeviceCode());
                    row.put("modelName", r.getModelName());
                    row.put("employeeNumber", r.getEmployeeNumber());
                    row.put("employeeName", r.getEmployeeName());
                    row.put("status", r.getStatus());
                    row.put("collectionNumber", r.getCollectionNumber());
                    row.put("startTime", r.getStartTime() == null ? null : r.getStartTime().toString());
                    row.put("endTime", r.getEndTime() == null ? null : r.getEndTime().toString());
                    row.put("remarks", r.getRemarks());
                    records.add(row);
                }
            }
        }
        return new UsageRecordPage(records, total, safePage, safeSize);
    }

    private static EmployeeProfileResult toEmployeeResult(Employee e) {
        return new EmployeeProfileResult(e.getId(), e.getEmployeeNumber(), e.getName(), e.getEmployeeType(),
                e.getDepartment(), e.getStatus(), e.getGender(), e.getHireDate());
    }

    private static DeviceProfileResult toDeviceResult(Device d) {
        return new DeviceProfileResult(d.getId(), d.getDeviceCode(), d.getModelName(), d.getSerialNumber(),
                d.getStationCode(), d.getStatus());
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private String pickFirstIdleImageCaptureDevice() {
        List<Device> candidates = deviceMapper.selectList(
                new QueryWrapper<Device>()
                        .eq("device_type", Device.IMAGE_CAPTURE)
                        .isNull("employee_id")
                        .orderByAsc("device_code")
                        .last("LIMIT 30"));
        for (Device d : candidates) {
            if (d.getDeviceCode() != null && !isUnavailable(d.getStatus())) {
                DeviceUsageRecord latest = usageRecordMapper.selectNewestForDeviceUpdate(d.getId());
                if (!isOpenUsage(latest)) {
                    return d.getDeviceCode();
                }
            }
        }
        throw new BusinessException(409, "当前没有空闲可用的图像采集设备，请先归还已领用设备或完成故障维修");
    }

    private static String normalizeOptionalCity(String city, String portLocation) {
        if (city != null && !city.isBlank()) {
            String trimmed = city.trim();
            String canonical = CollectionCities.canonical(trimmed);
            if (canonical != null) return canonical;
            if (trimmed.endsWith("市区") && trimmed.length() > 2) {
                String stripped = CollectionCities.canonical(trimmed.substring(0, trimmed.length() - 1));
                if (stripped != null) return stripped;
            }
            return trimmed;
        }
        if (portLocation != null && !portLocation.isBlank()) {
            String trimmed = portLocation.trim();
            String direct = CollectionCities.canonical(trimmed);
            if (direct != null) return direct;
            int idx = trimmed.indexOf('市');
            if (idx >= 2) {
                String candidate = CollectionCities.canonical(trimmed.substring(0, idx + 1));
                if (candidate != null) return candidate;
            }
        }
        return null;
    }

    private BusinessUserDirectory.Identity requireSupervisor(AgentActor actor) {
        Objects.requireNonNull(actor, "需要已认证账号").requireSupervisor();
        BusinessUserDirectory.Identity current = accounts.current(actor.userId(), actor.username());
        if (current == null || current.userId() != actor.userId()
                || !actor.username().equals(current.username()) || !current.supervisor()) {
            throw new SecurityException("此业务操作仅对主管账号开放");
        }
        return current;
    }

    private void appendAudit(BusinessUserDirectory.Identity actor, String domain, String action, String resourceId, long version) {
        OperationsAuditApi api = operationsAudit == null ? null : operationsAudit.getIfAvailable();
        if (api == null) return;
        api.append(new OperationsAuditApi.Event(
                new AgentActor(actor.userId(), actor.username(), AgentActor.Role.SUPERVISOR),
                "ENTERPRISE",
                domain,
                action,
                resourceId,
                "agent-op-" + UUID.randomUUID(),
                "APPLIED",
                version));
    }

    private static String normalizeDispatchType(String raw) {
        String value = raw == null || raw.isBlank() ? "COLLECTION" : raw.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("COLLECTION", "MAINTENANCE").contains(value)) {
            throw new IllegalArgumentException("派单类型仅支持 COLLECTION（采集）或 MAINTENANCE（维修）");
        }
        return value;
    }

    private static String requireToken(String value, String message) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(message);
        return value.trim();
    }

    private static boolean isOpenUsage(DeviceUsageRecord record) {
        return record != null && record.getEndTime() == null
                && ("IN_USE".equalsIgnoreCase(record.getStatus()) || "使用中".equals(record.getStatus()));
    }

    private static boolean isUnavailable(String status) {
        if (status == null || status.isBlank()) return false;
        String trimmed = status.trim();
        return UNAVAILABLE_UPPER.contains(trimmed.toUpperCase(Locale.ROOT)) || UNAVAILABLE_CN.contains(trimmed);
    }

    private static boolean isFaultStatus(String status) {
        if (status == null || status.isBlank()) return false;
        return "FAULT".equalsIgnoreCase(status.trim()) || "故障".equals(status.trim());
    }

    private static boolean isUnavailableButNotFault(String status) {
        return isUnavailable(status) && !isFaultStatus(status);
    }

    private static String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
