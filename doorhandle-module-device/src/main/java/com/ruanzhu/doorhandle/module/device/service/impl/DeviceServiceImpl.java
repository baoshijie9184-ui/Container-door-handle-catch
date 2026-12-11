package com.ruanzhu.doorhandle.module.device.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.security.BusinessPrincipal;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.module.device.dto.device.DeviceAlertActionRequest;
import com.ruanzhu.doorhandle.module.device.dto.device.DeviceHeartbeatRequest;
import com.ruanzhu.doorhandle.module.device.entity.Device;
import com.ruanzhu.doorhandle.module.device.entity.DeviceCaptureAlert;
import com.ruanzhu.doorhandle.module.device.mapper.DeviceCaptureAlertMapper;
import com.ruanzhu.doorhandle.module.device.mapper.DeviceMapper;
import com.ruanzhu.doorhandle.module.device.service.DeviceService;
import com.ruanzhu.doorhandle.module.device.service.DeviceUsageRecordService;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.transaction.annotation.Transactional;
import lombok.RequiredArgsConstructor;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 设备管理服务实现类
 */
@Service
@RequiredArgsConstructor
public class DeviceServiceImpl implements DeviceService {
    private final DeviceMapper deviceMapper;
    private final DeviceCaptureAlertMapper deviceCaptureAlertMapper;
    private final DeviceUsageRecordService deviceUsageRecordService;
    private final BusinessUserDirectory businessUsers;

    private final ObjectMapper objectMapper = new ObjectMapper();
    
    @Override
    @Cacheable(cacheNames = "device", key = "'cam-only:all'")
    public List<Device> getAllDevices() {
        return deviceMapper.selectList(captureDevices());
    }
    
    @Override
    public List<Device> getAllDevicesWithEmployee() {
        return deviceMapper.findAllWithEmployee();
    }
    
    @Override
    public Map<String, Object> getDevicesByPage(String deviceCode, String deviceType, String modelName, String serialNumber, String status, Integer page, Integer size) {
        int safePage = (page == null || page < 1) ? 1 : Math.min(page, 10000);
        int safeSize = (size == null || size < 1) ? 5 : Math.min(size, 1000);

        // 创建查询条件
        QueryWrapper<Device> queryWrapper = captureDevices();
        
        // 添加各个筛选条件
        if (StringUtils.hasText(deviceCode)) {
            queryWrapper.like("device_code", deviceCode.trim());
        }
        if (StringUtils.hasText(deviceType)) {
            queryWrapper.eq("device_type", deviceType);
        }
        if (StringUtils.hasText(modelName)) {
            queryWrapper.like("model_name", modelName);
        }
        if (StringUtils.hasText(serialNumber)) {
            queryWrapper.like("serial_number", serialNumber);
        }
        if (StringUtils.hasText(status)) {
            // 兼容中英文状态值
            Map<String, String[]> statusMapping = Map.of(
                "NORMAL", new String[]{"IDLE", "空闲", "未使用", "NORMAL", "正常"},
                "IN_USE", new String[]{"IN_USE", "使用中"},
                "IDLE", new String[]{"IDLE", "空闲", "未使用", "NORMAL", "正常"},
                "FAULT", new String[]{"FAULT", "故障"},
                "MAINTENANCE", new String[]{"MAINTENANCE", "维修中", "维护中"},
                "OFFLINE", new String[]{"OFFLINE", "离线"}
            );
            String[] values = statusMapping.getOrDefault(status.toUpperCase(), new String[]{status});
            queryWrapper.in("status", List.of(values));
        }
        
        // 创建分页对象
        Page<Device> pageParam = new Page<>(safePage, safeSize);
        
        // 执行分页查询
        Page<Device> pageResult = deviceMapper.selectPage(pageParam, queryWrapper.orderByAsc("id"));
        
        // 批量加载当前页设备关联的员工信息，消除 N+1 逐行查询
        List<Long> employeeIds = pageResult.getRecords().stream()
                .map(Device::getEmployeeId)
                .filter(java.util.Objects::nonNull)
                .distinct()
                .toList();
        if (!employeeIds.isEmpty()) {
            var loaded = deviceMapper.findEmployeesByIds(employeeIds);
            if (loaded != null && !loaded.isEmpty()) {
                Map<Long, com.ruanzhu.doorhandle.module.device.entity.Employee> byId = new HashMap<>(loaded.size());
                for (var employee : loaded) {
                    if (employee != null && employee.getId() != null) {
                        byId.put(employee.getId(), employee);
                    }
                }
                for (Device device : pageResult.getRecords()) {
                    if (device.getEmployeeId() != null) {
                        device.setEmployee(byId.get(device.getEmployeeId()));
                    }
                }
            }
        }
        
        // 构建返回结果
        Map<String, Object> result = new HashMap<>();
        result.put("records", pageResult.getRecords());
        result.put("total", pageResult.getTotal());
        result.put("page", safePage);
        result.put("size", safeSize);
        
        return result;
    }
    
    @Override
    @Cacheable(cacheNames = "device", key = "'cam-only:unassigned'")
    public List<Device> getUnassignedDevices() {
        // 查询employee_id为null的设备，不再限制status
        QueryWrapper<Device> queryWrapper = captureDevices();
        queryWrapper.isNull("employee_id");
        
        return deviceMapper.selectList(queryWrapper);
    }
    
    @Override
    @Cacheable(cacheNames = "device", key = "'cam-only:detail:' + #id", unless = "#result == null")
    public Device getDeviceById(Long id) {
        // 使用关联查询获取设备及其关联的员工信息
        return deviceMapper.getDeviceWithEmployee(id);
    }
    
    @Override
    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DEVICE",action="createDevice",resource="result.id",version="result.version",supervisorOnly=true)
    public Device createDevice(Device device) {
        Device.requireCaptureType(device.getDeviceType());
        if (StringUtils.hasText(device.getDeviceCode())) {
            throw new BusinessException(400, "采集设备编号由系统自动分配，请留空");
        }
        device.setDeviceType(Device.IMAGE_CAPTURE);
        device.setId(null);
        device.setDeviceCode(null);
        device.setVersion(0);
        try {
            deviceMapper.insert(device);
        } catch (org.springframework.dao.DuplicateKeyException duplicate) {
            throw new BusinessException(400, "设备登记信息重复，请核对实物序列号");
        } catch (org.springframework.dao.DataAccessException error) {
            if (error.getMostSpecificCause() instanceof java.sql.SQLException sql && sql.getErrorCode() == 30025) {
                throw new BusinessException(400, "三位采集设备编号已用完");
            }
            throw error;
        }
        return deviceMapper.selectById(device.getId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DEVICE",action="updateDevice",version="result.version",supervisorOnly=true)
    public Device updateDevice(Long id, Device device) {
        Device.requireCaptureType(device.getDeviceType());
        Device existingDevice = deviceMapper.selectById(id);
        if (existingDevice == null || !Device.IMAGE_CAPTURE.equals(existingDevice.getDeviceType())) {
            throw new BusinessException(404, "设备不存在");
        }
        device.setDeviceType(Device.IMAGE_CAPTURE);
        if (device.getVersion() == null) {
            throw new com.ruanzhu.doorhandle.common.BusinessException(400, "更新设备必须提供版本号");
        }
        
        if (StringUtils.hasText(device.getDeviceCode()) && !existingDevice.getDeviceCode().equals(device.getDeviceCode())) {
            throw new BusinessException(400, "采集设备编号分配后不能修改");
        }

        // 设置ID确保更新正确的记录
        device.setId(id);
        if (deviceMapper.updateById(device) != 1) {
            throw new com.ruanzhu.doorhandle.common.BusinessException(409, "设备资料已被其他主管更新，请刷新后重试");
        }
        return deviceMapper.selectById(id);
    }
    
    @Override
    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DEVICE",action="deleteDevice",supervisorOnly=true)
    public boolean deleteDevice(Long id) {
        // 检查设备是否存在
        Device existingDevice = deviceMapper.selectById(id);
        if (existingDevice == null) {
            throw new RuntimeException("设备不存在");
        }
        
        int result = deviceMapper.deleteById(id);
        return result > 0;
    }
    
    @Override
    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DEVICE",action="removeEmployeeFromDevice",supervisorOnly=true)
    public boolean removeEmployeeFromDevice(Long deviceId) {
        // 检查设备是否存在
        Device existingDevice = deviceMapper.selectForUsageUpdate(deviceId);
        if (existingDevice == null) {
            throw new RuntimeException("设备不存在");
        }

        // 如果设备本来就没有关联员工，直接返回成功
        if (existingDevice.getEmployeeId() == null) {
            return true;
        }

        // Close the same current receipt as employee-side unassignment before
        // clearing its live assignment. Historical receipts are never rewritten.
        if (deviceUsageRecordService.updateRecordOnUnassign(deviceId, "设备已归还")) return true;
        // Legacy assignments may have no matching open receipt; explicit NULL
        // must not be filtered by the entity's normal NOT_NULL patch strategy.
        if (deviceMapper.updateEmployeeId(deviceId, null) != 1) {
            throw new com.ruanzhu.doorhandle.common.BusinessException(409, "设备已被其他主管修改，请刷新后重试");
        }
        return true;
    }

    @Override
    @Cacheable(cacheNames = "device", key = "'cam-only:stats'")
    public Map<String, Object> getDeviceStats() {
        long total = deviceMapper.selectCount(captureDevices());
        long assigned = deviceMapper.selectCount(captureDevices().isNotNull("employee_id"));
        long collectionAssigned = deviceMapper.countAssignedByEmployeeType("COLLECTION");
        long maintenanceAssigned = deviceMapper.countAssignedByEmployeeType("MAINTENANCE");
        long inUse = deviceMapper.selectCount(captureDevices().in("status", "IN_USE", "使用中"));
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("total", total);
        stats.put("imageCapture", total);
        stats.put("inUse", inUse);
        stats.put("imageCaptureInUse", inUse);
        stats.put("idle", deviceMapper.selectCount(captureDevices().in("status", "IDLE", "未使用", "NORMAL", "正常")));
        stats.put("maintenance", deviceMapper.selectCount(captureDevices().in("status", "MAINTENANCE", "维修中", "维护中")));
        stats.put("fault", deviceMapper.selectCount(captureDevices().in("status", "FAULT", "故障")));
        stats.put("offline", deviceMapper.selectCount(captureDevices().in("status", "OFFLINE", "离线")));
        stats.put("assigned", assigned);
        stats.put("collectionAssigned", collectionAssigned);
        stats.put("maintenanceAssigned", maintenanceAssigned);
        stats.put("unassigned", total - assigned);
        return stats;
    }

    private QueryWrapper<Device> captureDevices() {
        return new QueryWrapper<Device>().eq("device_type", Device.IMAGE_CAPTURE);
    }

    @Override
    public boolean existsByDeviceCode(String deviceCode, Long excludeId) {
        return StringUtils.hasText(deviceCode) && deviceMapper.numberExists(deviceCode.trim(), excludeId);
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    public Device heartbeat(String deviceCode) {
        return heartbeat(deviceCode, null);
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    public Device heartbeat(String deviceCode, DeviceHeartbeatRequest request) {
        if (!StringUtils.hasText(deviceCode)) {
            throw new RuntimeException("设备编号不能为空");
        }
        Long employeeId = heartbeatEmployeeId();
        Device device = deviceMapper.findByDeviceCodeForUpdate(deviceCode);
        if (employeeId != null && (device == null || !employeeId.equals(device.getEmployeeId()))) {
            throw new AccessDeniedException("仅可上报本人当前领用的设备");
        }
        if (device == null) {
            throw new BusinessException(404, "采集设备不存在");
        }

        device.setOnlineStatus("ONLINE");
        device.setLastHeartbeatAt(LocalDateTime.now());
        applyRuntimeSnapshot(device, request);
        if (!"IN_USE".equals(device.getStatus()) && !"MAINTENANCE".equals(device.getStatus())
                && !"FAULT".equals(device.getStatus()) && !"NORMAL".equals(device.getStatus())) {
            device.setStatus("IDLE");
        }
        device.setUpdatedTime(LocalDateTime.now());
        if (deviceMapper.updateById(device) != 1) {
            throw new BusinessException(409, "设备已变化，请重新核对");
        }
        createCaptureAlertIfNecessary(device, request);
        return device;
    }

    private Long heartbeatEmployeeId() {
        try {
            var actor = businessUsers.authenticated();
            if (!actor.supervisor()) return businessUsers.lockDetectionEmployeeId(actor.userId(), actor.username());
            if (!businessUsers.lockCurrent(actor.userId(), actor.username()).supervisor()) {
                throw new SecurityException("主管资格已变化");
            }
            return null;
        } catch (SecurityException denied) {
            throw new AccessDeniedException("当前账号无设备心跳上报权限", denied);
        }
    }

    @Override
    @Cacheable(cacheNames = "device", key = "'cam-only:capture-alerts:' + T(java.util.Objects).toString(#status, '') + ':' + T(java.util.Objects).toString(#alertLevel, '') + ':' + T(java.util.Objects).toString(#deviceCode, '') + ':' + #page + ':' + #size")
    public Map<String, Object> listCaptureAlerts(String status, String alertLevel, String deviceCode, Integer page, Integer size) {
        int safePage = (page == null || page < 1) ? 1 : Math.min(page, 10000);
        int safeSize = (size == null || size < 1) ? 5 : Math.min(size, 100);
        Page<DeviceCaptureAlert> pageParam = new Page<>(safePage, safeSize);
        QueryWrapper<DeviceCaptureAlert> wrapper = new QueryWrapper<DeviceCaptureAlert>()
                .eq("device_type", Device.IMAGE_CAPTURE).orderByDesc("created_at").orderByDesc("id");
        if (StringUtils.hasText(status)) {
            wrapper.eq("status", status.trim().toUpperCase());
        }
        if (StringUtils.hasText(alertLevel)) {
            wrapper.eq("alert_level", alertLevel.trim().toUpperCase());
        }
        if (StringUtils.hasText(deviceCode)) {
            wrapper.like("device_code", deviceCode.trim());
        }
        Page<DeviceCaptureAlert> pageResult = deviceCaptureAlertMapper.selectPage(pageParam, wrapper);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("records", pageResult.getRecords());
        result.put("total", pageResult.getTotal());
        result.put("page", pageParam.getCurrent());
        result.put("size", pageParam.getSize());
        result.put("status", status);
        result.put("alertLevel", alertLevel);
        result.put("deviceCode", deviceCode);
        return result;
    }

    @Override
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    @Transactional(rollbackFor=Exception.class)
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DEVICE_ALERT",action="ACKNOWLEDGE",supervisorOnly=true)
    public DeviceCaptureAlert acknowledgeAlert(Long alertId, DeviceAlertActionRequest request) {
        String operator = resolveOperator();
        DeviceCaptureAlert alert = getAlert(alertId);
        alert.setStatus("ACKNOWLEDGED");
        alert.setAckOperator(operator);
        alert.setAckRemark(request == null ? null : request.getRemark());
        alert.setAcknowledgedAt(LocalDateTime.now());
        alert.setUpdatedAt(LocalDateTime.now());
        deviceCaptureAlertMapper.updateById(alert);
        return alert;
    }

    @Override
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    @Transactional(rollbackFor=Exception.class)
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DEVICE_ALERT",action="RESOLVE",supervisorOnly=true)
    public DeviceCaptureAlert resolveAlert(Long alertId, DeviceAlertActionRequest request) {
        String operator = resolveOperator();
        DeviceCaptureAlert alert = getAlert(alertId);
        alert.setStatus("RESOLVED");
        alert.setResolvedOperator(operator);
        alert.setResolvedRemark(request == null ? null : request.getRemark());
        alert.setResolvedAt(LocalDateTime.now());
        alert.setUpdatedAt(LocalDateTime.now());
        deviceCaptureAlertMapper.updateById(alert);
        return alert;
    }

    private DeviceCaptureAlert getAlert(Long alertId) {
        DeviceCaptureAlert alert = deviceCaptureAlertMapper.selectById(alertId);
        if (alert == null) {
            throw new RuntimeException("采集异常告警不存在");
        }
        return alert;
    }

    private void applyRuntimeSnapshot(Device device, DeviceHeartbeatRequest request) {
        if (request == null) {
            return;
        }
        device.setStationCode(request.getStationCode());
        device.setEdgeNodeId(request.getEdgeNodeId());
        device.setPlcStatus(request.getPlcStatus());
        device.setCameraStatus(request.getCameraStatus());
        device.setCaptureStatus(request.getCaptureStatus());
        device.setLastImageKey(request.getLastImageKey());
        device.setLastCaptureAt(parseDateTime(request.getLastCaptureAt()));
        device.setRuntimeMetadataJson(writeJson(request.getRuntimeMetadata()));
    }

    private void createCaptureAlertIfNecessary(Device device, DeviceHeartbeatRequest request) {
        if (request == null || !isCaptureException(request)) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        DeviceCaptureAlert alert = new DeviceCaptureAlert();
        alert.setAlertId("ALERT-" + now.toString().replaceAll("[^0-9]", "") + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 6));
        alert.setDeviceId(device.getId());
        alert.setDeviceCode(device.getDeviceCode());
        alert.setDeviceType(device.getDeviceType());
        alert.setStationCode(device.getStationCode());
        alert.setEdgeNodeId(device.getEdgeNodeId());
        alert.setAlertType("CAPTURE_EXCEPTION");
        alert.setAlertLevel(StringUtils.hasText(request.getAlertLevel()) ? request.getAlertLevel().trim().toUpperCase() : "MAJOR");
        alert.setAlertMessage(StringUtils.hasText(request.getAlertMessage()) ? request.getAlertMessage() : "采集端状态异常: " + request.getCaptureStatus());
        alert.setRuntimeSnapshotJson(buildRuntimeSnapshotJson(device, request));
        alert.setStatus("OPEN");
        alert.setCreatedAt(now);
        alert.setUpdatedAt(now);
        deviceCaptureAlertMapper.insert(alert);
    }

    private boolean isCaptureException(DeviceHeartbeatRequest request) {
        return isRuntimeError(request.getCaptureStatus())
                || isRuntimeError(request.getCameraStatus())
                || isRuntimeError(request.getPlcStatus())
                || StringUtils.hasText(request.getAlertMessage());
    }

    private boolean isRuntimeError(String status) {
        if (!StringUtils.hasText(status)) {
            return false;
        }
        String normalized = status.trim().toUpperCase();
        return normalized.contains("ERROR")
                || normalized.contains("FAIL")
                || normalized.contains("TIMEOUT")
                || normalized.contains("EXCEPTION")
                || normalized.contains("ALARM");
    }

    private String buildRuntimeSnapshotJson(Device device, DeviceHeartbeatRequest request) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("deviceCode", device.getDeviceCode());
        snapshot.put("stationCode", request.getStationCode());
        snapshot.put("edgeNodeId", request.getEdgeNodeId());
        snapshot.put("plcStatus", request.getPlcStatus());
        snapshot.put("cameraStatus", request.getCameraStatus());
        snapshot.put("captureStatus", request.getCaptureStatus());
        snapshot.put("lastImageKey", request.getLastImageKey());
        snapshot.put("lastCaptureAt", request.getLastCaptureAt());
        snapshot.put("runtimeMetadata", request.getRuntimeMetadata());
        return writeJson(snapshot);
    }

    private String writeJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new RuntimeException("序列化设备运行状态失败: " + ex.getMessage(), ex);
        }
    }

    private LocalDateTime parseDateTime(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        try {
            return OffsetDateTime.parse(value).toLocalDateTime();
        } catch (Exception ignored) {
            return LocalDateTime.parse(value);
        }
    }

    private String resolveOperator() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof BusinessPrincipal principal && principal.userId() != null) {
            return principal.username();
        }
        throw new SecurityException("告警操作缺少受信账号");
    }
}
