package com.ruanzhu.doorhandle.module.device.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.agent.TaskNumbers;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.framework.sequence.TaskNumberSequence;
import com.ruanzhu.doorhandle.module.device.entity.Device;
import com.ruanzhu.doorhandle.module.device.entity.DeviceUsageRecord;
import com.ruanzhu.doorhandle.module.device.entity.Employee;
import com.ruanzhu.doorhandle.module.device.mapper.DeviceMapper;
import com.ruanzhu.doorhandle.module.device.mapper.DeviceUsageRecordMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 保证「一次采集设备领用归还 ↔ 一个 CJ 采集编号」双向原子绑定。
 * 关联元信息存储在 runtime_state（namespace = FIELD_DISPATCH_TASK）的 payload_json.usageRecordId 中，
 * 避免修改 compact29 核心表结构。
 */
@Service
public class CollectionUsageLinkService {
    private static final TypeReference<LinkedHashMap<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final JdbcTemplate jdbc;
    private final TaskNumberSequence numbers;
    private final BusinessUserDirectory businessUsers;
    private final ObjectMapper objectMapper;
    private final DeviceMapper deviceMapper;
    private final DeviceUsageRecordMapper deviceUsageRecordMapper;

    public CollectionUsageLinkService(JdbcTemplate jdbc,
                                      TaskNumberSequence numbers,
                                      BusinessUserDirectory businessUsers,
                                      ObjectMapper objectMapper,
                                      DeviceMapper deviceMapper,
                                      DeviceUsageRecordMapper deviceUsageRecordMapper) {
        this.jdbc = jdbc;
        this.numbers = numbers;
        this.businessUsers = businessUsers;
        this.objectMapper = objectMapper;
        this.deviceMapper = deviceMapper;
        this.deviceUsageRecordMapper = deviceUsageRecordMapper;
    }

    /**
     * 当主管给采集员工登记/分配采集设备时，为本次领用自动签发一个 CJ 编号并登记采集任务。
     */
    public String openCollectionForUsage(DeviceUsageRecord usage, Device device, Employee employee) {
        if (usage == null || usage.getId() == null || device == null || employee == null) return null;
        if (!Device.IMAGE_CAPTURE.equals(device.getDeviceType()) || !"COLLECTION".equals(employee.getEmployeeType())) {
            return null;
        }
        var existing = findDispatchByUsageId(usage.getId(), false);
        if (existing != null) {
            String cj = String.valueOf(existing.get("scope_key"));
            usage.setCollectionNumber(cj);
            usage.setCollectionStatus(String.valueOf(existing.get("state_code")));
            return cj;
        }

        String dispatchId = TaskNumbers.collectionForUpload(numbers.next("SC"));
        String nowIso = Instant.now().toString();
        BusinessUserDirectory.Identity actor = currentActorOrNull();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("dispatchId", dispatchId);
        payload.put("taskType", "COLLECTION");
        payload.put("status", "ASSIGNED");
        payload.put("title", (device.getDeviceCode() == null ? "采集设备" : device.getDeviceCode()) + " 采集领用");
        payload.put("priority", "NORMAL");
        payload.put("dueDate", "");
        payload.put("portLocation", "");
        payload.put("targetCount", null);
        payload.put("faultSummary", "");
        payload.put("remarks", usage.getRemarks() == null ? "" : usage.getRemarks());
        payload.put("employeeId", employee.getId());
        payload.put("employeeNumber", employee.getEmployeeNumber());
        payload.put("employeeName", employee.getName());
        payload.put("employeeType", employee.getEmployeeType());
        payload.put("department", employee.getDepartment());
        payload.put("deviceId", device.getId());
        payload.put("deviceCode", device.getDeviceCode());
        payload.put("deviceType", device.getDeviceType());
        payload.put("modelName", device.getModelName());
        payload.put("stationCode", device.getStationCode());
        payload.put("usageRecordId", usage.getId());
        payload.put("source", "DEVICE_USAGE");
        if (actor != null) {
            payload.put("dispatchedByUserId", actor.userId());
            payload.put("dispatchedByUsername", actor.username());
        }
        payload.put("createdAt", nowIso);
        payload.put("updatedAt", nowIso);
        payload.put("completedAt", null);
        payload.put("completionNote", "");
        payload.put("revision", 1L);

        String currentRef = "COLLECTION:" + (device.getDeviceCode() == null ? device.getId() : device.getDeviceCode());
        jdbc.update(
                "INSERT INTO runtime_state(namespace, owner_id, scope_key, revision, state_code, current_ref, payload_version, payload_json, created_at, updated_at) "
                        + "VALUES(?, ?, ?, 1, 'ASSIGNED', ?, 1, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))",
                FieldDispatchService.NAMESPACE, employee.getId(), dispatchId, currentRef, toJson(payload));

        usage.setCollectionNumber(dispatchId);
        usage.setCollectionStatus("ASSIGNED");
        return dispatchId;
    }

    /**
     * 主管确认归还设备时，同步将关联的 CJ 采集任务或维修派单流转至 COMPLETED。
     * 若关联的是采集派单则返回 CJ 编号（归还后可立即在「上传图片」页关联上传），维修派单则同步更新最后维护时间并返回 null。
     */
    public String completeCollectionForUsage(Long usageRecordId, String remarks) {
        if (usageRecordId == null) return null;
        var row = findDispatchByUsageId(usageRecordId, true);
        if (row != null) {
            return completeDispatchRow(row, remarks, false);
        }
        var maintenanceRow = findMaintenanceDispatchByUsageId(usageRecordId, true);
        if (maintenanceRow != null) {
            completeDispatchRow(maintenanceRow, remarks, true);
        }
        return null;
    }

    private String completeDispatchRow(Map<String, Object> row, String remarks, boolean maintenance) {
        String dispatchId = String.valueOf(row.get("scope_key"));
        String currentStatus = String.valueOf(row.get("state_code"));
        if ("COMPLETED".equals(currentStatus) || "CANCELLED".equals(currentStatus)) {
            return dispatchId;
        }
        long ownerId = ((Number) row.get("owner_id")).longValue();
        long nextRevision = ((Number) row.get("revision")).longValue() + 1L;
        Map<String, Object> payload = parsePayload(row.get("payload_json"));
        String nowIso = Instant.now().toString();
        BusinessUserDirectory.Identity actor = currentActorOrNull();

        payload.put("status", "COMPLETED");
        payload.put("revision", nextRevision);
        payload.put("updatedAt", nowIso);
        payload.put("completedAt", nowIso);
        if (actor != null) {
            payload.put("updatedByUsername", actor.username());
        }
        if (StringUtils.hasText(remarks)) {
            payload.put("completionNote", remarks.trim());
        }

        jdbc.update(
                "UPDATE runtime_state SET state_code = 'COMPLETED', revision = ?, payload_json = ?, updated_at = UTC_TIMESTAMP(6) "
                        + "WHERE namespace = ? AND owner_id = ? AND scope_key = ?",
                nextRevision, toJson(payload), FieldDispatchService.NAMESPACE, ownerId, dispatchId);
        if (maintenance && payload.get("deviceId") instanceof Number devNum) {
            jdbc.update("UPDATE device_management SET last_maintenance_date = ?, updated_at = NOW() WHERE id = ?",
                    LocalDateTime.now(), devNum.longValue());
        }
        return dispatchId;
    }

    /**
     * 主管发起采集派单（CJ-XXX）时，同步校验该采集设备未被借出，并登记一条「使用中」的设备领用记录。
     */
    public Long openUsageForCollectionDispatch(String dispatchId, Device lockedDevice, Employee employee, String remarks) {
        if (lockedDevice == null || employee == null) {
            throw new BusinessException(400, "缺少采集设备或采集人员");
        }
        Device current = deviceMapper.selectForUsageUpdate(lockedDevice.getId());
        if (current == null) {
            throw new BusinessException(404, "所选设备不存在");
        }
        DeviceUsageRecord latest = deviceUsageRecordMapper.selectNewestForDeviceUpdate(current.getId());
        if (current.getEmployeeId() != null || (latest != null && isOpen(latest))) {
            String activeCj = latest == null ? null : findCollectionNumberByUsageId(latest.getId());
            String detail = StringUtils.hasText(activeCj) ? "（对应 " + activeCj + "）" : "";
            throw new BusinessException(409, "该采集设备当前已被领用" + detail + "，请先由主管确认归还后再派发新的采集任务");
        }

        DeviceUsageRecord usage = new DeviceUsageRecord();
        usage.setVersion(0L);
        usage.setDeviceId(current.getId());
        usage.setDeviceCode(current.getDeviceCode());
        usage.setDeviceType(Device.IMAGE_CAPTURE);
        usage.setModelName(current.getModelName());
        usage.setSerialNumber(current.getSerialNumber());
        usage.setEmployeeId(employee.getId());
        usage.setEmployeeName(employee.getName());
        usage.setEmployeeNumber(employee.getEmployeeNumber());
        usage.setContact(employee.getContact());
        usage.setStartTime(LocalDateTime.now());
        usage.setStatus("IN_USE");
        String note = StringUtils.hasText(remarks) ? remarks.trim() : ("采集派单 " + dispatchId + " 领用设备");
        usage.setRemarks(note);

        deviceUsageRecordMapper.insert(usage);
        if (deviceMapper.updateEmployeeId(current.getId(), employee.getId()) != 1) {
            throw new BusinessException(409, "设备状态已被其他主管修改，请刷新后重试");
        }
        return usage.getId();
    }

    /**
     * 主管在采集派单页确认归还完成或取消派单时，同步归还对应的设备使用记录并释放设备。
     */
    public void returnUsageForCollectionDispatch(Long usageRecordId, Long deviceId, String note) {
        DeviceUsageRecord target = null;
        if (usageRecordId != null) {
            target = deviceUsageRecordMapper.selectForReferenceUpdate(usageRecordId);
        } else if (deviceId != null) {
            DeviceUsageRecord latest = deviceUsageRecordMapper.selectNewestForDeviceUpdate(deviceId);
            if (latest != null && isOpen(latest)) {
                target = latest;
            }
        }
        if (target == null || !isOpen(target)) return;

        Device device = target.getDeviceId() == null ? null : deviceMapper.selectForUsageUpdate(target.getDeviceId());
        target.setStatus("RETURNED");
        target.setEndTime(LocalDateTime.now());
        if (StringUtils.hasText(note)) {
            target.setRemarks(note.trim());
        }
        deviceUsageRecordMapper.updateById(target);

        if (device != null && Objects.equals(device.getEmployeeId(), target.getEmployeeId())) {
            if (deviceMapper.updateEmployeeId(device.getId(), null) != 1) {
                throw new BusinessException(409, "设备状态已变化，请刷新后重试");
            }
        }
    }

    /**
     * 主管发起维修派单（MNT-XXX）时，校验目标设备仍处于故障状态且未被领用，登记「使用中」领用记录并将设备置为维护中。
     */
    public Long openUsageForMaintenanceDispatch(String dispatchId, Device lockedDevice, Employee employee, String remarks) {
        if (lockedDevice == null || employee == null) {
            throw new BusinessException(400, "缺少待维修设备或维修人员");
        }
        Device current = deviceMapper.selectForUsageUpdate(lockedDevice.getId());
        if (current == null) {
            throw new BusinessException(404, "所选设备不存在");
        }
        if (!FieldDispatchService.isFaultDevice(current.getStatus())) {
            throw new BusinessException(400, "只有故障状态的设备才能派发维修单");
        }
        DeviceUsageRecord latest = deviceUsageRecordMapper.selectNewestForDeviceUpdate(current.getId());
        if (current.getEmployeeId() != null || (latest != null && isOpen(latest))) {
            throw new BusinessException(409, "该设备当前已有未归还的领用记录，请先由主管确认归还后再派发维修任务");
        }

        DeviceUsageRecord usage = new DeviceUsageRecord();
        usage.setVersion(0L);
        usage.setDeviceId(current.getId());
        usage.setDeviceCode(current.getDeviceCode());
        usage.setDeviceType(Device.IMAGE_CAPTURE);
        usage.setModelName(current.getModelName());
        usage.setSerialNumber(current.getSerialNumber());
        usage.setEmployeeId(employee.getId());
        usage.setEmployeeName(employee.getName());
        usage.setEmployeeNumber(employee.getEmployeeNumber());
        usage.setContact(employee.getContact());
        usage.setStartTime(LocalDateTime.now());
        usage.setStatus("IN_USE");
        String note = StringUtils.hasText(remarks) ? remarks.trim() : ("维修派单 " + dispatchId + " 领用维修");
        usage.setRemarks(note);

        deviceUsageRecordMapper.insert(usage);
        if (deviceMapper.updateAssignmentAndStatus(current.getId(), employee.getId(), "MAINTENANCE") != 1) {
            throw new BusinessException(409, "设备状态已被其他主管修改，请刷新后重试");
        }
        return usage.getId();
    }

    /**
     * 主管在维修派单页确认归还完成或取消派单时，同步关闭维修领用记录并更新设备状态（归还完成 -> NORMAL，取消 -> FAULT）。
     */
    public void returnUsageForMaintenanceDispatch(Long usageRecordId, Long deviceId, String note, boolean completed) {
        DeviceUsageRecord target = null;
        if (usageRecordId != null) {
            target = deviceUsageRecordMapper.selectForReferenceUpdate(usageRecordId);
        } else if (deviceId != null) {
            DeviceUsageRecord latest = deviceUsageRecordMapper.selectNewestForDeviceUpdate(deviceId);
            if (latest != null && isOpen(latest)) {
                target = latest;
            }
        }
        Long targetDeviceId = target != null && target.getDeviceId() != null ? target.getDeviceId() : deviceId;
        if (target != null && isOpen(target)) {
            target.setStatus("RETURNED");
            target.setEndTime(LocalDateTime.now());
            if (StringUtils.hasText(note)) {
                target.setRemarks(note.trim());
            }
            deviceUsageRecordMapper.updateById(target);
        }
        if (targetDeviceId != null) {
            Device device = deviceMapper.selectForUsageUpdate(targetDeviceId);
            if (device != null && (target == null || device.getEmployeeId() == null || Objects.equals(device.getEmployeeId(), target.getEmployeeId()))) {
                String nextStatus = completed ? "NORMAL" : "FAULT";
                if (deviceMapper.updateAssignmentAndStatus(device.getId(), null, nextStatus) != 1) {
                    throw new BusinessException(409, "设备状态已变化，请刷新后重试");
                }
            }
        }
    }

    /**
     * 批量为设备使用记录补充对应的 CJ 采集编号、采集状态及已关联的 SC 上传编号。
     */
    public void enrichUsageRecords(List<DeviceUsageRecord> records) {
        if (records == null || records.isEmpty()) return;
        List<Long> ids = records.stream()
                .map(DeviceUsageRecord::getId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (ids.isEmpty()) return;

        String placeholders = ids.stream().map(id -> "?").collect(Collectors.joining(","));
        String sql = "SELECT CAST(f.payload_json->>'$.usageRecordId' AS UNSIGNED) AS usage_id, "
                + "f.scope_key AS collection_number, f.state_code AS collection_status, "
                + "(SELECT s.scope_key FROM runtime_state s WHERE s.namespace='BATCH_STAGE' AND s.state_code='ACTIVE' "
                + " AND s.batch_stage_number=CONCAT('SC', SUBSTRING(f.scope_key, 3)) LIMIT 1) AS upload_number "
                + "FROM runtime_state f "
                + "WHERE f.namespace = ? AND f.payload_json->>'$.taskType' = 'COLLECTION' "
                + "  AND CAST(f.payload_json->>'$.usageRecordId' AS UNSIGNED) IN (" + placeholders + ")";
        Object[] args = new Object[ids.size() + 1];
        args[0] = FieldDispatchService.NAMESPACE;
        for (int i = 0; i < ids.size(); i++) args[i + 1] = ids.get(i);

        Map<Long, Map<String, Object>> byUsageId = new HashMap<>();
        for (var row : jdbc.queryForList(sql, args)) {
            Object rawId = row.get("usage_id");
            if (rawId instanceof Number n) {
                byUsageId.put(n.longValue(), row);
            }
        }
        for (DeviceUsageRecord record : records) {
            if (record.getId() == null) continue;
            var matched = byUsageId.get(record.getId());
            if (matched == null) continue;
            record.setCollectionNumber(stringOrNull(matched.get("collection_number")));
            record.setCollectionStatus(stringOrNull(matched.get("collection_status")));
            record.setUploadNumber(stringOrNull(matched.get("upload_number")));
        }
    }

    public String findCollectionNumberByUsageId(Long usageRecordId) {
        if (usageRecordId == null) return null;
        var row = findDispatchByUsageId(usageRecordId, false);
        return row == null ? null : stringOrNull(row.get("scope_key"));
    }

    private Map<String, Object> findDispatchByUsageId(Long usageRecordId, boolean forUpdate) {
        String sql = "SELECT scope_key, owner_id, revision, state_code, payload_json "
                + "FROM runtime_state "
                + "WHERE namespace = ? AND payload_json->>'$.taskType' = 'COLLECTION' "
                + "  AND CAST(payload_json->>'$.usageRecordId' AS UNSIGNED) = ? "
                + "ORDER BY updated_at DESC LIMIT 1" + (forUpdate ? " FOR UPDATE" : "");
        var rows = jdbc.queryForList(sql, FieldDispatchService.NAMESPACE, usageRecordId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private Map<String, Object> findMaintenanceDispatchByUsageId(Long usageRecordId, boolean forUpdate) {
        String sql = "SELECT scope_key, owner_id, revision, state_code, payload_json "
                + "FROM runtime_state "
                + "WHERE namespace = ? AND payload_json->>'$.taskType' = 'MAINTENANCE' "
                + "  AND CAST(payload_json->>'$.usageRecordId' AS UNSIGNED) = ? "
                + "ORDER BY updated_at DESC LIMIT 1" + (forUpdate ? " FOR UPDATE" : "");
        var rows = jdbc.queryForList(sql, FieldDispatchService.NAMESPACE, usageRecordId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private BusinessUserDirectory.Identity currentActorOrNull() {
        try {
            return businessUsers.authenticated();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static boolean isOpen(DeviceUsageRecord record) {
        return record.getEndTime() == null && ("IN_USE".equals(record.getStatus()) || "使用中".equals(record.getStatus()));
    }

    private static String stringOrNull(Object value) {
        if (value == null) return null;
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? null : text;
    }

    private Map<String, Object> parsePayload(Object raw) {
        if (raw == null) return new LinkedHashMap<>();
        try {
            return objectMapper.readValue(String.valueOf(raw), MAP_TYPE);
        } catch (Exception ignored) {
            return new LinkedHashMap<>();
        }
    }

    private String toJson(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (Exception error) {
            throw new BusinessException(500, "采集领用关联数据序列化失败");
        }
    }
}
