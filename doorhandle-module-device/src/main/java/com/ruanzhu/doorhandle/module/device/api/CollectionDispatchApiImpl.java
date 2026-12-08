package com.ruanzhu.doorhandle.module.device.api;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.contracts.agent.CollectionDispatchApi;
import com.ruanzhu.doorhandle.contracts.detection.CollectionCities;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.module.device.entity.Device;
import com.ruanzhu.doorhandle.module.device.entity.DeviceUsageRecord;
import com.ruanzhu.doorhandle.module.device.entity.Employee;
import com.ruanzhu.doorhandle.module.device.mapper.DeviceMapper;
import com.ruanzhu.doorhandle.module.device.mapper.DeviceUsageRecordMapper;
import com.ruanzhu.doorhandle.module.device.mapper.EmployeeMapper;
import com.ruanzhu.doorhandle.module.device.service.FieldDispatchService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** 复用外勤采集派单业务规则；确认事务先锁员工与设备并核对资源快照，再原子写入派单与领用记录。 */
@Service
public class CollectionDispatchApiImpl implements CollectionDispatchApi {
    private static final Set<String> VALID_PRIORITIES = Set.of("NORMAL", "HIGH", "URGENT");
    private static final Set<String> UNAVAILABLE_UPPER = Set.of("IN_USE", "MAINTENANCE", "FAULT", "OFFLINE");
    private static final Set<String> UNAVAILABLE_CN = Set.of("使用中", "维修中", "维护中", "故障", "离线");

    private final FieldDispatchService fieldDispatchService;
    private final EmployeeMapper employeeMapper;
    private final DeviceMapper deviceMapper;
    private final DeviceUsageRecordMapper usageRecordMapper;
    private final BusinessUserDirectory accounts;
    private final ObjectMapper json;

    public CollectionDispatchApiImpl(FieldDispatchService fieldDispatchService,
                                     EmployeeMapper employeeMapper,
                                     DeviceMapper deviceMapper,
                                     DeviceUsageRecordMapper usageRecordMapper,
                                     BusinessUserDirectory accounts,
                                     ObjectMapper json) {
        this.fieldDispatchService = fieldDispatchService;
        this.employeeMapper = employeeMapper;
        this.deviceMapper = deviceMapper;
        this.usageRecordMapper = usageRecordMapper;
        this.accounts = accounts;
        this.json = json;
    }

    @Override
    @Transactional(noRollbackFor = {ResourceChanged.class, SecurityException.class, IllegalArgumentException.class})
    public Preview preview(AgentActor actor, Command command) {
        requireSupervisor(actor);
        return inspectAndLock(command);
    }

    @Override
    @Transactional(noRollbackFor = {ResourceChanged.class, SecurityException.class, IllegalArgumentException.class})
    public Applied apply(AgentActor actor, Command command, String expectedResourceVersion) {
        BusinessUserDirectory.Identity identity = requireSupervisor(actor);
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("采集派单必须在数据库事务内执行");
        }
        if (expectedResourceVersion == null || !expectedResourceVersion.matches("[a-f0-9]{64}")) {
            throw new ResourceChanged();
        }
        Preview current = inspectAndLock(command);
        if (!current.resourceVersion().equals(expectedResourceVersion)) {
            throw new ResourceChanged();
        }
        Command cmd = current.command();
        Map<String, Object> created = fieldDispatchService.createTaskForActor(identity, new FieldDispatchService.CreateRequest(
                "COLLECTION",
                cmd.employeeId(),
                cmd.deviceId(),
                cmd.title(),
                cmd.portLocation(),
                cmd.city(),
                cmd.targetCount(),
                "",
                cmd.priority(),
                cmd.dueDate(),
                cmd.remarks()
        ));
        String dispatchId = created == null ? null : asString(created.get("dispatchId"));
        String status = created == null ? null : asString(created.get("status"));
        if (dispatchId == null || dispatchId.isBlank() || !"ASSIGNED".equals(status)
                || !Objects.equals(cmd.employeeNumber(), asString(created.get("employeeNumber")))
                || !Objects.equals(cmd.deviceCode(), asString(created.get("deviceCode")))) {
            throw new IllegalStateException("采集派单结果核验失败");
        }
        Long usageRecordId = created.get("usageRecordId") instanceof Number num ? num.longValue() : null;
        return new Applied(
                dispatchId,
                usageRecordId,
                cmd.employeeNumber(),
                cmd.employeeName(),
                cmd.deviceCode(),
                cmd.city(),
                cmd.portLocation(),
                cmd.targetCount(),
                cmd.priority(),
                cmd.dueDate(),
                status
        );
    }

    private Preview inspectAndLock(Command command) {
        if (command == null) {
            throw new BusinessRuleViolation("缺少采集派单参数");
        }
        String employeeNumber = trimToEmpty(command.employeeNumber());
        if (!employeeNumber.matches("[A-Za-z0-9_-]{1,50}")) {
            throw new BusinessRuleViolation("请提供有效的采集人员工号（例如 COL-001）");
        }
        String deviceCode = trimToEmpty(command.deviceCode());
        if (!deviceCode.matches("[A-Za-z0-9_-]{1,64}")) {
            throw new BusinessRuleViolation("请提供有效的图像采集设备编号（例如 CAM-001）");
        }
        int targetCount = command.targetCount();
        if (targetCount < 1 || targetCount > 100000) {
            throw new BusinessRuleViolation("目标采集张数须为 1 至 100000");
        }
        String priority = command.priority() == null || command.priority().isBlank()
                ? "NORMAL" : command.priority().trim().toUpperCase(Locale.ROOT);
        if (!VALID_PRIORITIES.contains(priority)) {
            throw new BusinessRuleViolation("优先级无效，仅支持 NORMAL / HIGH / URGENT");
        }
        String dueDate = trimToEmpty(command.dueDate());
        if (!dueDate.isEmpty()) {
            try {
                LocalDate.parse(dueDate);
            } catch (Exception ex) {
                throw new BusinessRuleViolation("计划完成日期格式须为 YYYY-MM-DD");
            }
        }
        String portLocation = trimLimit(command.portLocation(), 80, "采集地点");
        String remarks = trimLimit(command.remarks(), 400, "补充备注");
        String city = normalizeCity(command.city());
        if (city == null && !portLocation.isEmpty()) {
            city = inferCityFromLocation(portLocation);
        }
        String title = trimLimit(command.title(), 120, "任务标题");
        if (title.isEmpty()) {
            String locationPart = !portLocation.isEmpty() ? portLocation : (city != null ? city : "外勤");
            title = trimLimit(locationPart + "门把手采集任务", 120, "任务标题");
        }

        Employee matchedEmployee = employeeMapper.selectOne(
                new QueryWrapper<Employee>().eq("employee_number", employeeNumber));
        if (matchedEmployee == null || matchedEmployee.getId() == null) {
            throw new BusinessRuleViolation("未找到工号为 " + employeeNumber + " 的员工");
        }
        Employee employee = employeeMapper.selectForUsageReference(matchedEmployee.getId());
        if (employee == null) {
            throw new BusinessRuleViolation("所选员工不存在或已变更");
        }
        if (command.employeeId() != null && !command.employeeId().equals(employee.getId())) {
            throw new ResourceChanged();
        }
        if (!"ACTIVE".equalsIgnoreCase(employee.getStatus())) {
            throw new BusinessRuleViolation("只能派发给在岗员工，当前员工状态为：" + describeEmployeeStatus(employee.getStatus()));
        }
        if (!"COLLECTION".equalsIgnoreCase(employee.getEmployeeType())) {
            throw new BusinessRuleViolation("采集派发任务只能分配给在岗采集人员（COLLECTION），所选员工 "
                    + employee.getEmployeeNumber() + " · " + employee.getName()
                    + " 的岗位为" + describeEmployeeType(employee.getEmployeeType()));
        }

        Device device = deviceMapper.findByDeviceCodeForUpdate(deviceCode);
        if (device == null || device.getId() == null) {
            throw new BusinessRuleViolation("未找到编号为 " + deviceCode + " 的图像采集设备" + availableDevicesHint());
        }
        if (command.deviceId() != null && !command.deviceId().equals(device.getId())) {
            throw new ResourceChanged();
        }
        if (!Device.IMAGE_CAPTURE.equals(device.getDeviceType())) {
            throw new BusinessRuleViolation("只能派发图像采集设备");
        }
        if (isUnavailableForCollection(device.getStatus())) {
            throw new BusinessRuleViolation("所选图像采集设备 " + device.getDeviceCode() + " 当前处于不可用状态（"
                    + describeDeviceStatus(device.getStatus()) + "），请选择其他空闲采集设备" + availableDevicesHint());
        }
        DeviceUsageRecord latestUsage = usageRecordMapper.selectNewestForDeviceUpdate(device.getId());
        if (device.getEmployeeId() != null || isOpenUsage(latestUsage)) {
            throw new BusinessRuleViolation("采集设备 " + device.getDeviceCode()
                    + " 当前已被领用，请先确认归还或选择其他空闲采集设备" + availableDevicesHint());
        }

        Command normalized = new Command(
                employee.getEmployeeNumber(),
                device.getDeviceCode(),
                title,
                city,
                portLocation,
                targetCount,
                priority,
                dueDate,
                remarks,
                employee.getId(),
                employee.getName(),
                employee.getDepartment(),
                device.getId(),
                device.getModelName(),
                device.getStationCode()
        );
        Snapshot before = new Snapshot(
                employee.getId(),
                employee.getEmployeeNumber(),
                employee.getName(),
                employee.getEmployeeType(),
                employee.getStatus(),
                employee.getDepartment(),
                device.getId(),
                device.getDeviceCode(),
                device.getStatus(),
                device.getOnlineStatus()
        );
        return new Preview(normalized, before, version(employee, device, latestUsage));
    }

    private String availableDevicesHint() {
        try {
            List<Device> devices = deviceMapper.selectList(
                    new QueryWrapper<Device>()
                            .select("device_code", "status", "employee_id")
                            .eq("device_type", Device.IMAGE_CAPTURE)
                            .isNull("employee_id")
                            .orderByAsc("device_code")
                            .last("LIMIT 20"));
            String available = devices.stream()
                    .filter(d -> d.getDeviceCode() != null && !isUnavailableForCollection(d.getStatus()))
                    .limit(5)
                    .map(Device::getDeviceCode)
                    .collect(Collectors.joining("、"));
            return available.isEmpty() ? "（当前暂无空闲可用的图像采集设备）" : "；当前空闲可选设备：" + available;
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    private BusinessUserDirectory.Identity requireSupervisor(AgentActor actor) {
        Objects.requireNonNull(actor, "需要已认证的账号").requireSupervisor();
        BusinessUserDirectory.Identity current = accounts.current(actor.userId(), actor.username());
        if (current == null || current.userId() != actor.userId() || !actor.username().equals(current.username()) || !current.supervisor()) {
            throw new SecurityException("仅主管账号可执行外勤采集派单");
        }
        return current;
    }

    private String version(Employee employee, Device device, DeviceUsageRecord latestUsage) {
        try {
            byte[] encoded = json.writeValueAsString(Arrays.asList(
                    "collection-dispatch-v1",
                    employee.getId(),
                    employee.getEmployeeNumber(),
                    employee.getName(),
                    employee.getEmployeeType(),
                    employee.getStatus(),
                    employee.getDepartment(),
                    device.getId(),
                    device.getDeviceCode(),
                    device.getDeviceType(),
                    device.getStatus(),
                    device.getEmployeeId(),
                    device.getVersion(),
                    latestUsage == null ? null : latestUsage.getId(),
                    latestUsage == null ? null : latestUsage.getStatus(),
                    latestUsage == null ? null : latestUsage.getEndTime()
            )).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(encoded));
        } catch (Exception error) {
            throw new IllegalStateException("采集派单资源快照生成失败", error);
        }
    }

    static String normalizeCity(String rawCity) {
        if (rawCity == null || rawCity.isBlank()) return null;
        String trimmed = rawCity.trim();
        String canonical = CollectionCities.canonical(trimmed);
        if (canonical != null) return canonical;
        if (trimmed.endsWith("市区") && trimmed.length() > 2) {
            String stripped = CollectionCities.canonical(trimmed.substring(0, trimmed.length() - 1));
            if (stripped != null) return stripped;
        }
        throw new BusinessRuleViolation(CollectionCities.INVALID);
    }

    private static String inferCityFromLocation(String location) {
        if (location == null || location.isBlank()) return null;
        String trimmed = location.trim();
        String direct = CollectionCities.canonical(trimmed);
        if (direct != null) return direct;
        int cityIdx = trimmed.indexOf('市');
        if (cityIdx >= 2) {
            String candidate = CollectionCities.canonical(trimmed.substring(0, cityIdx + 1));
            if (candidate != null) return candidate;
        }
        return null;
    }

    private static boolean isOpenUsage(DeviceUsageRecord record) {
        return record != null && record.getEndTime() == null
                && ("IN_USE".equalsIgnoreCase(record.getStatus()) || "使用中".equals(record.getStatus()));
    }

    private static boolean isUnavailableForCollection(String status) {
        if (status == null || status.isBlank()) return false;
        String trimmed = status.trim();
        return UNAVAILABLE_UPPER.contains(trimmed.toUpperCase(Locale.ROOT)) || UNAVAILABLE_CN.contains(trimmed);
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private static String trimLimit(String value, int max, String label) {
        String trimmed = trimToEmpty(value);
        if (trimmed.length() > max) {
            throw new BusinessRuleViolation(label + "长度不能超过 " + max + " 个字符");
        }
        return trimmed;
    }

    private static String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static String describeDeviceStatus(String status) {
        if (status == null || status.isBlank()) return "未知";
        String trimmed = status.trim();
        return switch (trimmed.toUpperCase(Locale.ROOT)) {
            case "NORMAL" -> "正常";
            case "IDLE" -> "未使用";
            case "IN_USE" -> "使用中";
            case "FAULT" -> "故障";
            case "MAINTENANCE" -> "维护中";
            case "OFFLINE" -> "离线";
            default -> trimmed;
        };
    }

    private static String describeEmployeeType(String type) {
        if (type == null) return "未分配岗位";
        return switch (type.toUpperCase(Locale.ROOT)) {
            case "DETECTION" -> "检测人员（DETECTION）";
            case "COLLECTION" -> "采集人员（COLLECTION）";
            case "MAINTENANCE" -> "设备维修人员（MAINTENANCE）";
            case "SUPERVISOR" -> "主管（SUPERVISOR）";
            default -> type;
        };
    }

    private static String describeEmployeeStatus(String status) {
        if (status == null) return "未知";
        return switch (status.toUpperCase(Locale.ROOT)) {
            case "ACTIVE" -> "在岗";
            case "VACATION" -> "休假";
            case "RESIGNED" -> "离职";
            default -> status;
        };
    }
}
