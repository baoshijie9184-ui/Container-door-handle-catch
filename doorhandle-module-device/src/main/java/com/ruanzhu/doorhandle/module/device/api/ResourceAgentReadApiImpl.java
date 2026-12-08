package com.ruanzhu.doorhandle.module.device.api;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.ruanzhu.doorhandle.module.device.entity.Employee;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.contracts.agent.ResourceAgentReadApi;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.module.device.entity.Device;
import com.ruanzhu.doorhandle.module.device.mapper.DeviceMapper;
import com.ruanzhu.doorhandle.module.device.entity.DeviceCaptureAlert;
import com.ruanzhu.doorhandle.module.device.mapper.DeviceCaptureAlertMapper;
import com.ruanzhu.doorhandle.module.device.service.EmployeeService;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;
import java.util.List;

@Service
public class ResourceAgentReadApiImpl implements ResourceAgentReadApi {
    private final DeviceMapper mapper;
    private final DeviceCaptureAlertMapper alerts;
    private final EmployeeService employees;
    private final BusinessUserDirectory accounts;

    public ResourceAgentReadApiImpl(DeviceMapper mapper, DeviceCaptureAlertMapper alerts, EmployeeService employees,
                                    BusinessUserDirectory accounts) {
        this.mapper = mapper;
        this.alerts = alerts;
        this.employees = employees;
        this.accounts = accounts;
    }

    @Override
    public EmployeeCounts employeeCounts(AgentActor actor) {
        requireCurrentAccount(actor);
        Map<String, Object> stats = employees.getEmployeeStats();
        return new EmployeeCounts(count(stats, "total"), count(stats, "active"),
                count(stats, "vacation"), count(stats, "resigned"));
    }

    @Override
    public EmployeeMatches employeesByName(AgentActor actor, String name, int page) {
        requireCurrentAccount(actor);
        String query = name == null ? "" : name.strip();
        if (query.isBlank() || query.codePointCount(0, query.length()) > 50 || query.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("请提供有效的人员姓名");
        }
        if (page < 1 || page > 10000) throw new IllegalArgumentException("页码超出范围");
        final int pageSize = 10;
        var matches = employees.page(new Page<Employee>(page, pageSize), employeeSummaryColumns()
                .eq("name", query).orderByAsc("id"));
        var rows = matches.getRecords().stream().map(this::employeeSummary).toList();
        return new EmployeeMatches(rows, matches.getTotal(), page, pageSize);
    }

    @Override
    public EmployeeMatches employees(AgentActor actor, EmployeeQuery query) {
        requireCurrentAccount(actor);
        Objects.requireNonNull(query, "缺少查询参数");
        var wrapper = employeeSummaryColumns();
        if (!query.employeeType().equals("ALL")) wrapper.eq("employee_type", query.employeeType());
        if (!query.status().equals("ALL")) wrapper.eq("status", query.status());
        var matches = employees.page(new Page<Employee>(query.page(), query.size()), wrapper.orderByAsc("id"));
        var rows = matches.getRecords().stream().map(this::employeeSummary).toList();
        return new EmployeeMatches(rows, matches.getTotal(), query.page(), query.size());
    }

    private QueryWrapper<Employee> employeeSummaryColumns() {
        return new QueryWrapper<Employee>()
                .select("name", "employee_number", "department", "employee_type", "status", "hire_date");
    }

    private EmployeeSummary employeeSummary(Employee row) {
        return new EmployeeSummary(row.getName(), row.getEmployeeNumber(), row.getDepartment(),
                row.getEmployeeType(), row.getStatus(), row.getHireDate());
    }

    private static long count(Map<String, Object> stats, String key) {
        Object value = stats.get(key);
        // Fresh MyBatis counts are Long; the cached JSON may decode small counts as Integer.
        if ((value instanceof Long || value instanceof Integer) && ((Number) value).longValue() >= 0) {
            return ((Number) value).longValue();
        }
        throw new IllegalStateException("人员统计缺失或格式异常");
    }

    @Override
    public List<DeviceView> devices(AgentActor actor, int page, int size) {
        requireSupervisor(actor);
        if (page < 1 || page > 10000 || size < 1 || size > 100) throw new IllegalArgumentException("分页参数超出范围");
        return mapper.selectList(deviceSummaryColumns().orderByAsc("id")
                        .last("LIMIT " + size + " OFFSET " + ((page - 1) * size)))
                .stream().map(this::view).toList();
    }

    @Override
    public DeviceView device(AgentActor actor, long deviceId) {
        requireSupervisor(actor);
        if (deviceId < 1) throw new IllegalArgumentException("设备 ID 不合法");
        Device device = mapper.selectOne(deviceSummaryColumns().eq("id", deviceId));
        if (device == null) throw new BusinessException(404, "设备不存在");
        return view(device);
    }

    private DeviceView view(Device d) {
        return new DeviceView(d.getId().toString(), d.getDeviceCode(), d.getStatus(), d.getOnlineStatus(),
                d.getPlcStatus(), d.getCameraStatus(), d.getCaptureStatus());
    }

    private QueryWrapper<Device> deviceSummaryColumns() {
        return new QueryWrapper<Device>().select("id", "device_code", "status", "online_status",
                "plc_status", "camera_status", "capture_status").eq("device_type", Device.IMAGE_CAPTURE);
    }

    @Override
    public AlertPage alerts(AgentActor actor, AlertQuery query) {
        requireSupervisor(actor);
        Objects.requireNonNull(query, "缺少查询参数");
        var wrapper = alertSummaryColumns();
        if (!query.status().equals("ALL")) wrapper.eq("status", query.status());
        if (!query.level().equals("ALL")) wrapper.eq("alert_level", query.level());
        if (query.deviceId() != null) wrapper.eq("device_id", Long.parseLong(query.deviceId()));
        if (query.beforeId() != null) wrapper.lt("id", Long.parseLong(query.beforeId()));
        var rows = alerts.selectList(wrapper.orderByDesc("id").last("LIMIT " + (query.size() + 1)));
        boolean more = rows.size() > query.size();
        var items = rows.stream().limit(query.size()).map(this::alertView).toList();
        return new AlertPage(items, more ? items.get(items.size() - 1).alertId() : null, more, LocalDateTime.now());
    }

    @Override
    public AlertView alert(AgentActor actor, long alertId) {
        requireSupervisor(actor);
        if (alertId < 1) throw new IllegalArgumentException("告警 ID 不合法");
        var alert = alerts.selectOne(alertSummaryColumns().eq("id", alertId));
        if (alert == null) throw new BusinessException(404, "告警不存在");
        return alertView(alert);
    }

    private QueryWrapper<DeviceCaptureAlert> alertSummaryColumns() {
        return new QueryWrapper<DeviceCaptureAlert>()
                .select("id", "alert_id", "device_id", "device_code",
                        "alert_type", "alert_level", "status", "created_at", "updated_at")
                .eq("device_type", Device.IMAGE_CAPTURE);
    }

    private AlertView alertView(DeviceCaptureAlert alert) {
        return new AlertView(alert.getId().toString(), alert.getAlertId(), Objects.toString(alert.getDeviceId(), null),
                alert.getDeviceCode(), alert.getAlertType(), alert.getAlertLevel(), alert.getStatus(), alert.getCreatedAt(), alert.getUpdatedAt());
    }

    private void requireSupervisor(AgentActor actor) {
        Objects.requireNonNull(actor, "需要已认证的账号").requireSupervisor();
        if (!requireCurrentAccount(actor).supervisor()) throw new SecurityException("此工具仅对检测主管开放");
    }

    private BusinessUserDirectory.Identity requireCurrentAccount(AgentActor actor) {
        Objects.requireNonNull(actor, "需要已认证的账号");
        var current = accounts.current(actor.userId(), actor.username());
        if (current.userId() != actor.userId() || !current.username().equals(actor.username())) {
            throw new SecurityException("当前账号身份已失效");
        }
        return current;
    }
}
