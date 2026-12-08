package com.ruanzhu.doorhandle.module.device.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.module.device.entity.Device;
import com.ruanzhu.doorhandle.module.device.entity.DeviceUsageRecord;
import com.ruanzhu.doorhandle.module.device.entity.Employee;
import com.ruanzhu.doorhandle.module.device.mapper.DeviceMapper;
import com.ruanzhu.doorhandle.module.device.mapper.DeviceUsageRecordMapper;
import com.ruanzhu.doorhandle.module.device.mapper.EmployeeMapper;
import com.ruanzhu.doorhandle.module.device.service.DeviceUsageRecordService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 设备使用记录服务实现类
 */
@Slf4j
@Service
public class DeviceUsageRecordServiceImpl extends ServiceImpl<DeviceUsageRecordMapper, DeviceUsageRecord> implements DeviceUsageRecordService {
    
    @Autowired
    private DeviceUsageRecordMapper deviceUsageRecordMapper;
    
    @Autowired
    private DeviceMapper deviceMapper;
    
    @Autowired
    private EmployeeMapper employeeMapper;

    @Autowired(required = false)
    private com.ruanzhu.doorhandle.module.device.service.CollectionUsageLinkService collectionUsageLinkService;
    
    private static final DateTimeFormatter DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /**
     * 状态值映射: 英文 -> 中英文兼容列表
     * 数据库可能存在中文或英文状态值，查询时需要同时匹配
     */
    private static final Map<String, List<String>> STATUS_MAPPING = Map.of(
            "IN_USE", List.of("IN_USE", "使用中"),
            "RETURNED", List.of("RETURNED", "已归还")
    );

    @Override
    public Map<String, Object> getDeviceUsageRecords(Integer page, Integer size, Long deviceId, String deviceCode,
                                               String employeeName, String employeeNumber, String status,
                                               String startTimeBegin, String startTimeEnd) {
        log.info("分页查询设备使用记录: page={}, size={}, deviceId={}, deviceCode={}, employeeName={}, employeeNumber={}, status={}, startTimeBegin={}, startTimeEnd={}",
                page, size, deviceId, deviceCode, employeeName, employeeNumber, status, startTimeBegin, startTimeEnd);

        // 构建查询参数
        Map<String, Object> params = new HashMap<>();
        if (deviceId != null) {
            params.put("deviceId", deviceId);
        }
        if (StringUtils.hasText(deviceCode)) {
            params.put("deviceCode", deviceCode);
        }
        if (StringUtils.hasText(employeeName)) {
            params.put("employeeName", employeeName);
        }
        if (StringUtils.hasText(employeeNumber)) {
            params.put("employeeNumber", employeeNumber);
        }
        if (StringUtils.hasText(status)) {
            // 兼容中英文状态值
            List<String> statusList = STATUS_MAPPING.getOrDefault(status, List.of(status));
            params.put("statusList", statusList);
        }
        
        // 处理时间范围
        LocalDateTime startTimeBeginDate = null;
        LocalDateTime startTimeEndDate = null;
        if (StringUtils.hasText(startTimeBegin)) {
            startTimeBeginDate = LocalDateTime.parse(startTimeBegin, DATE_TIME_FORMATTER);
            params.put("startTimeBegin", startTimeBeginDate);
        }
        if (StringUtils.hasText(startTimeEnd)) {
            startTimeEndDate = LocalDateTime.parse(startTimeEnd, DATE_TIME_FORMATTER);
            params.put("startTimeEnd", startTimeEndDate);
        }

        int safePage = (page == null || page < 1) ? 1 : Math.min(page, 10000);
        int safeSize = (size == null || size < 1) ? 10 : Math.min(size, 200);

        // 先统计总数，空结果或越界页直接短路返回，避免无效数据查询与关联补全
        int total = deviceUsageRecordMapper.countRecordsByConditions(params);
        long offset = (long) (safePage - 1) * safeSize;
        List<DeviceUsageRecord> records;
        if (total <= 0 || offset >= total) {
            records = List.of();
        } else {
            params.put("offset", offset);
            params.put("limit", safeSize);
            records = deviceUsageRecordMapper.selectRecordsByConditions(params);
            if (collectionUsageLinkService != null && !records.isEmpty()) {
                collectionUsageLinkService.enrichUsageRecords(records);
            }
        }

        log.info("查询到{}条设备使用记录", records.size());

        // 构建返回结果
        Map<String, Object> result = new HashMap<>();
        result.put("records", records);
        result.put("total", total);
        result.put("size", safeSize);
        result.put("current", safePage);
        result.put("pages", total <= 0 ? 0 : (total + safeSize - 1) / safeSize);

        return result;
    }

    @Override
    public List<DeviceUsageRecord> getDeviceUsageRecordsByDeviceId(Long deviceId) {
        log.info("查询设备ID={}的使用记录", deviceId);
        List<DeviceUsageRecord> records = deviceUsageRecordMapper.findByDeviceId(deviceId);
        if (collectionUsageLinkService != null) {
            collectionUsageLinkService.enrichUsageRecords(records);
        }
        return records;
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DEVICE_USAGE",action="createDeviceUsageRecord",resource="arg0.id",supervisorOnly=true)
    public void createDeviceUsageRecord(DeviceUsageRecord deviceUsageRecord) {
        if (deviceUsageRecord.getStartTime() == null) {
            deviceUsageRecord.setStartTime(LocalDateTime.now());
        }
        if (!StringUtils.hasText(deviceUsageRecord.getStatus())) {
            deviceUsageRecord.setStatus("IN_USE");
        }
        Employee assignee = validateChangedReferences(deviceUsageRecord, null);
        boolean assign = openUsage(deviceUsageRecord) && deviceUsageRecord.getDeviceId() != null && assignee != null;
        if (assign && (!"ACTIVE".equals(assignee.getStatus()) ||
                !("COLLECTION".equals(assignee.getEmployeeType()) || "MAINTENANCE".equals(assignee.getEmployeeType())))) {
            throw new BusinessException(400, "采集设备只能分配给在岗的采集人员或维修人员");
        }
        deviceUsageRecord.setVersion(0L);
        deviceUsageRecordMapper.insert(deviceUsageRecord);
        if (assign) {
            Device device = deviceMapper.selectById(deviceUsageRecord.getDeviceId());
            device.setStatus("MAINTENANCE".equals(assignee.getEmployeeType()) ? "MAINTENANCE" : "IN_USE");
            device.setEmployeeId(deviceUsageRecord.getEmployeeId());
            if (deviceMapper.updateById(device) != 1) throw new BusinessException(409, "设备已变化，请刷新后重试");
            if (collectionUsageLinkService != null && "COLLECTION".equals(assignee.getEmployeeType())) {
                collectionUsageLinkService.openCollectionForUsage(deviceUsageRecord, device, assignee);
            }
        }
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DEVICE_USAGE",action="updateDeviceUsageRecord",resource="arg0.id",supervisorOnly=true)
    public void updateDeviceUsageRecord(DeviceUsageRecord deviceUsageRecord) {
        log.info("更新设备使用记录: {}", deviceUsageRecord);
        
        DeviceUsageRecord existingRecord = deviceUsageRecordMapper.selectForReferenceUpdate(deviceUsageRecord.getId());
        if (existingRecord == null) {
            log.warn("要更新的设备使用记录不存在: {}", deviceUsageRecord.getId());
            return;
        }
        validateChangedReferences(deviceUsageRecord, existingRecord);
        
        // 如果状态从"IN_USE"变为"RETURNED"，则设置归还时间
        boolean returning = "IN_USE".equals(existingRecord.getStatus()) && "RETURNED".equals(deviceUsageRecord.getStatus());
        if (returning) {
            if (deviceUsageRecord.getEndTime() == null) {
                deviceUsageRecord.setEndTime(LocalDateTime.now());
            }
            
            // 更新设备状态
            releaseCurrentAssignment(lockCurrentAssignment(existingRecord));
        }
        
        // 更新记录
        deviceUsageRecordMapper.updateById(deviceUsageRecord);
        if (returning && collectionUsageLinkService != null) {
            collectionUsageLinkService.completeCollectionForUsage(existingRecord.getId(), deviceUsageRecord.getRemarks());
        }
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DEVICE_USAGE",action="deleteDeviceUsageRecord",supervisorOnly=true)
    public void deleteDeviceUsageRecord(Long id) {
        log.info("删除设备使用记录ID={}", id);
        
        DeviceUsageRecord record = deviceUsageRecordMapper.selectForReferenceUpdate(id);
        if (record == null) {
            log.warn("要删除的设备使用记录不存在: {}", id);
            return;
        }
        
        // 如果记录状态为"IN_USE"，需要更新设备状态
        releaseCurrentAssignment(lockCurrentAssignment(record));
        
        // 删除记录
        deviceUsageRecordMapper.deleteById(id);
    }

    @Override
    public DeviceUsageRecord getById(Long id) {
        return deviceUsageRecordMapper.selectById(id);
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DEVICE_USAGE",action="createRecord",supervisorOnly=true)
    public boolean createRecord(DeviceUsageRecord record) {
        validateChangedReferences(record, null);
        record.setVersion(0L);
        if (record.getStartTime() == null) {
            record.setStartTime(LocalDateTime.now());
        }
        
        if (!StringUtils.hasText(record.getStatus())) {
            record.setStatus("IN_USE");
        }

        return save(record);
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DEVICE_USAGE",action="updateRecord",supervisorOnly=true)
    public boolean updateRecord(DeviceUsageRecord record) {
        DeviceUsageRecord existing = deviceUsageRecordMapper.selectForReferenceUpdate(record.getId());
        if (existing == null) return false;
        validateChangedReferences(record, existing);
        return updateById(record);
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DEVICE_USAGE",action="deleteRecord",supervisorOnly=true)
    public boolean deleteRecord(Long id) {
        return removeById(id);
    }

    @Override
    public List<DeviceUsageRecord> getRecordsByDeviceId(Long deviceId) {
        return deviceUsageRecordMapper.findByDeviceId(deviceId);
    }

    @Override
    public List<DeviceUsageRecord> getRecordsByEmployeeId(Long employeeId) {
        QueryWrapper<DeviceUsageRecord> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("employee_id", employeeId);
        queryWrapper.orderByDesc("start_time");
        return list(queryWrapper);
    }

    @Override
    public List<DeviceUsageRecord> getActiveRecords() {
        QueryWrapper<DeviceUsageRecord> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("status", "IN_USE");
        queryWrapper.isNull("end_time");
        queryWrapper.orderByDesc("start_time");
        return list(queryWrapper);
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DEVICE_USAGE",action="returnDevice",supervisorOnly=true)
    public boolean returnDevice(Long id, String remarks) {
        DeviceUsageRecord record = deviceUsageRecordMapper.selectForReferenceUpdate(id);
        if (record == null) {
            return false;
        }
        if (record.getEndTime() != null || "RETURNED".equals(record.getStatus()) || "已归还".equals(record.getStatus())) return true;
        Device assigned = lockCurrentAssignment(record);

        // 更新记录状态
        record.setStatus("RETURNED");
        record.setEndTime(LocalDateTime.now());
        
        if (StringUtils.hasText(remarks)) {
            record.setRemarks(remarks);
        }
        
        boolean updated = updateById(record);
        
        // 更新设备状态并完结对应的 CJ 采集编号
        if (updated) {
            releaseCurrentAssignment(assigned);
            if (collectionUsageLinkService != null) {
                collectionUsageLinkService.completeCollectionForUsage(record.getId(), remarks);
            }
        }
        
        return updated;
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DEVICE",action="USAGE_ASSIGN",supervisorOnly=true)
    public boolean createRecordOnAssign(Long deviceId, Long employeeId, String remarks) {
        if (deviceId == null || employeeId == null) {
            return false;
        }
        
        // 获取设备和员工信息
        Employee employee = employeeMapper.selectForUsageReference(employeeId);
        Device device = deviceMapper.selectForUsageReference(deviceId);
        
        if (device == null || employee == null) {
            return false;
        }
        
        // 创建新的使用记录
        DeviceUsageRecord record = new DeviceUsageRecord();
        record.setDeviceId(deviceId);
        setDeviceSnapshot(record, device);

        record.setEmployeeId(employeeId);
        record.setEmployeeName(employee.getName());
        record.setEmployeeNumber(employee.getEmployeeNumber());
        record.setContact(employee.getContact());
        
        record.setStartTime(LocalDateTime.now());
        record.setStatus("IN_USE");
        record.setRemarks(remarks);
        
        boolean saved = save(record);
        
        // 更新设备状态并生成对应的 CJ 采集编号
        if (saved) {
            device.setStatus("MAINTENANCE".equals(employee.getEmployeeType()) ? "MAINTENANCE" : "IN_USE");
            device.setEmployeeId(employeeId);
            if (deviceMapper.updateById(device) != 1) {
                throw new BusinessException(409, "设备已被其他主管修改，请刷新后重试");
            }
            if (collectionUsageLinkService != null && "COLLECTION".equals(employee.getEmployeeType())) {
                collectionUsageLinkService.openCollectionForUsage(record, device, employee);
            }
        }
        
        return saved;
    }

    private Employee validateChangedReferences(DeviceUsageRecord record, DeviceUsageRecord existing) {
        // Old references survive parent deletion. Only introducing a different non-null ID
        // needs a live parent; omitted IDs retain MyBatis' existing partial-update contract.
        Employee employee = null;
        Long employeeId = record.getEmployeeId();
        if (employeeId != null && (existing == null || !employeeId.equals(existing.getEmployeeId()))) {
            employee = employeeId > 0 ? employeeMapper.selectForUsageReference(employeeId) : null;
            if (employee == null)
                throw new BusinessException(400, "关联员工不存在，请重新选择");
        }
        if (employee != null) {
            record.setEmployeeNumber(employee.getEmployeeNumber());
        } else if (existing != null) {
            record.setEmployeeNumber(existing.getEmployeeNumber());
        } else if (StringUtils.hasText(record.getEmployeeNumber())) {
            throw new BusinessException(400, "请从人员名录选择领用人");
        }
        Device.requireCaptureType(record.getDeviceType());
        Long deviceId = record.getDeviceId();
        if (deviceId != null && (existing == null || !deviceId.equals(existing.getDeviceId()))) {
            Device device = deviceId > 0 ? deviceMapper.selectForUsageReference(deviceId) : null;
            if (device == null) throw new BusinessException(400, "关联设备不存在，请重新选择");
            setDeviceSnapshot(record, device);
        } else if (existing != null) {
            record.setDeviceCode(existing.getDeviceCode());
            record.setModelName(existing.getModelName());
            record.setSerialNumber(existing.getSerialNumber());
            record.setDeviceType(existing.getDeviceType());
        } else {
            if (StringUtils.hasText(record.getDeviceCode())) {
                throw new BusinessException(400, "请从采集设备名录选择设备");
            }
            record.setDeviceCode(null);
            record.setDeviceType(Device.IMAGE_CAPTURE);
        }
        return employee;
    }

    private void setDeviceSnapshot(DeviceUsageRecord record, Device device) {
        record.setDeviceCode(device.getDeviceCode());
        record.setModelName(device.getModelName());
        record.setSerialNumber(device.getSerialNumber());
        record.setDeviceType(Device.IMAGE_CAPTURE);
    }

    private Device lockCurrentAssignment(DeviceUsageRecord record) {
        if (record.getDeviceId() == null || record.getEmployeeId() == null || !openUsage(record)) return null;
        Device device = deviceMapper.selectForUsageUpdate(record.getDeviceId());
        if (device == null || !record.getEmployeeId().equals(device.getEmployeeId())) return null;
        DeviceUsageRecord newest = deviceUsageRecordMapper.selectNewestForDeviceUpdate(record.getDeviceId());
        return newest != null && java.util.Objects.equals(record.getId(), newest.getId())
                && record.getEmployeeId().equals(newest.getEmployeeId()) && openUsage(newest) ? device : null;
    }

    private static boolean openUsage(DeviceUsageRecord record) {
        return record.getEndTime() == null && ("IN_USE".equals(record.getStatus()) || "使用中".equals(record.getStatus()));
    }

    private void releaseCurrentAssignment(Device device) {
        if (device == null) return;
        // Use the explicit nullable update, not MyBatis' NOT_NULL entity update strategy.
        if (deviceMapper.updateEmployeeId(device.getId(), null) != 1)
            throw new BusinessException(409, "设备状态已变化，请刷新后重试");
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DEVICE",action="USAGE_RETURN",supervisorOnly=true)
    public boolean updateRecordOnUnassign(Long deviceId, String remarks) {
        if (deviceId == null) {
            return false;
        }
        
        Device device = deviceMapper.selectForUsageUpdate(deviceId);
        if (device == null || device.getEmployeeId() == null) {
            return false;
        }
        
        // The compound audit captures this same latest allocation ID. Never fall
        // back to an older open row when the latest receipt is already closed.
        DeviceUsageRecord record = deviceUsageRecordMapper.selectNewestForDeviceUpdate(deviceId);
        if (record == null || !openUsage(record) || !device.getEmployeeId().equals(record.getEmployeeId())) {
            return false;
        }
        
        // 更新记录
        record.setStatus("RETURNED");
        record.setEndTime(LocalDateTime.now());
        
        if (StringUtils.hasText(remarks)) {
            record.setRemarks(remarks);
        }
        
        if (!updateById(record)) {
            throw new BusinessException(409, "设备领用记录已变化，请刷新后重试");
        }
        releaseCurrentAssignment(device);
        if (collectionUsageLinkService != null) {
            collectionUsageLinkService.completeCollectionForUsage(record.getId(), remarks);
        }
        return true;
    }
} 
