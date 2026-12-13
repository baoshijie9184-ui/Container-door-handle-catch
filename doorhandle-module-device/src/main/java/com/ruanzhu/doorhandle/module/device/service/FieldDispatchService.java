package com.ruanzhu.doorhandle.module.device.service;

import com.ruanzhu.doorhandle.contracts.detection.CollectionCities;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.contracts.agent.TaskNumbers;
import com.ruanzhu.doorhandle.framework.sequence.TaskNumberSequence;
import com.ruanzhu.doorhandle.contracts.agent.OperationsAuditApi;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.module.device.entity.Device;
import com.ruanzhu.doorhandle.module.device.entity.Employee;
import com.ruanzhu.doorhandle.module.device.mapper.DeviceMapper;
import com.ruanzhu.doorhandle.module.device.mapper.EmployeeMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 采集派发与设备维修派发服务：
 * - 采集派发任务（COLLECTION）严格限制仅可分配给在岗采集人员（employee_type = COLLECTION, status = ACTIVE）且绑定图像采集设备。
 * - 设备维修派发任务（MAINTENANCE）严格限制仅可分配给在岗设备维修人员（employee_type = MAINTENANCE, status = ACTIVE）。
 * 数据持久化复用 compact schema 的 runtime_state（namespace = FIELD_DISPATCH_TASK）与 audit_event。
 */
@Service
public class FieldDispatchService {
    public static final String NAMESPACE = "FIELD_DISPATCH_TASK";
    private static final Set<String> VALID_TYPES = Set.of("COLLECTION", "MAINTENANCE");
    private static final Set<String> VALID_STATUSES = Set.of("ASSIGNED", "IN_PROGRESS", "COMPLETED", "CANCELLED");
    private static final Set<String> VALID_PRIORITIES = Set.of("NORMAL", "HIGH", "URGENT");
    private static final DateTimeFormatter ID_DATE = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneId.of("Asia/Shanghai"));
    private static final TypeReference<LinkedHashMap<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final JdbcTemplate jdbc;
    private final TaskNumberSequence numbers;
    private final CollectionDispatchUploads collectionUploads;
    private final EmployeeMapper employeeMapper;
    private final DeviceMapper deviceMapper;
    private final BusinessUserDirectory businessUsers;
    private final ObjectProvider<OperationsAuditApi> operationsAudit;
    private final ObjectMapper objectMapper;
    private CollectionUsageLinkService collectionUsageLinks;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setCollectionUsageLinks(CollectionUsageLinkService collectionUsageLinks) {
        this.collectionUsageLinks = collectionUsageLinks;
    }

    public FieldDispatchService(JdbcTemplate jdbc,
                                EmployeeMapper employeeMapper,
                                DeviceMapper deviceMapper,
                                BusinessUserDirectory businessUsers,
                                ObjectProvider<OperationsAuditApi> operationsAudit,
                                ObjectMapper objectMapper,
                                TaskNumberSequence numbers,
                                CollectionDispatchUploads collectionUploads) {
        this.numbers = numbers;
        this.collectionUploads = collectionUploads;
        this.jdbc = jdbc;
        this.employeeMapper = employeeMapper;
        this.deviceMapper = deviceMapper;
        this.businessUsers = businessUsers;
        this.operationsAudit = operationsAudit;
        this.objectMapper = objectMapper;
    }

    public record AssigneeOption(Long employeeId, String employeeNumber, String employeeName, String employeeType, String department) {}

    public record DeviceOption(Long id, String deviceCode, String deviceType, String modelName, String status, String onlineStatus, String stationCode) {}

    public record CreateRequest(
            String taskType,
            Long employeeId,
            Long deviceId,
            String title,
            String portLocation,
            String city,
            Integer targetCount,
            String faultSummary,
            String priority,
            String dueDate,
            String remarks) {}

    public record StatusUpdateRequest(String status, String note, Long expectedRevision) {
        public StatusUpdateRequest(String status, String note) {
            this(status, note, null);
        }
    }

    @Transactional
    public List<Map<String, Object>> handoffs() {
        var actor = businessUsers.authenticated();
        if (!actor.supervisor()) businessUsers.lockDetectionEmployee(actor.userId(), actor.username());
        return collectionUploads.awaitingUpload();
    }

    public List<AssigneeOption> searchAssignees(String rawTaskType, String keyword) {
        requireSupervisor();
        String taskType = normalizeTaskType(rawTaskType);
        String term = keyword == null ? "" : keyword.trim();
        if (term.length() > 50) {
            throw new BusinessException(400, "搜索关键字过长");
        }
        String sql = "SELECT id, employee_number, name, employee_type, department "
                + "FROM employee "
                + "WHERE status = 'ACTIVE' AND employee_type = ? "
                + "AND (? = '' "
                + "  OR LOCATE(LOWER(?), LOWER(COALESCE(employee_number, ''))) > 0 "
                + "  OR LOCATE(LOWER(?), LOWER(COALESCE(name, ''))) > 0 "
                + "  OR LOCATE(LOWER(?), LOWER(COALESCE(department, ''))) > 0) "
                + "ORDER BY employee_number ASC, id ASC LIMIT 60";
        return jdbc.query(sql, (rs, i) -> new AssigneeOption(
                rs.getLong("id"),
                rs.getString("employee_number"),
                rs.getString("name"),
                rs.getString("employee_type"),
                rs.getString("department")
        ), taskType, term, term, term, term);
    }

    public List<DeviceOption> searchDevices(String rawTaskType, String keyword) {
        requireSupervisor();
        String taskType = normalizeTaskType(rawTaskType);
        String term = keyword == null ? "" : keyword.trim();
        if (term.length() > 50) {
            throw new BusinessException(400, "设备搜索关键字过长");
        }
        StringBuilder sql = new StringBuilder(
                "SELECT id, device_code, device_type, model_name, status, online_status, station_code "
                        + "FROM device_management WHERE device_type = 'IMAGE_CAPTURE' ");
        List<Object> params = new ArrayList<>();
        if (!term.isEmpty()) {
            sql.append("AND (LOCATE(LOWER(?), LOWER(COALESCE(device_code, ''))) > 0 "
                    + "OR LOCATE(LOWER(?), LOWER(COALESCE(model_name, ''))) > 0 "
                    + "OR LOCATE(LOWER(?), LOWER(COALESCE(station_code, ''))) > 0) ");
            params.add(term);
            params.add(term);
            params.add(term);
        }
        if ("MAINTENANCE".equals(taskType)) {
            sql.append("AND (UPPER(COALESCE(status, '')) = 'FAULT' OR status = '故障') AND employee_id IS NULL "
                    + "ORDER BY device_code ASC LIMIT 100");
        } else {
            sql.append("ORDER BY CASE "
                    + "WHEN UPPER(COALESCE(status, '')) IN ('IN_USE', 'MAINTENANCE', 'FAULT', 'OFFLINE') OR status IN ('使用中', '维修中', '维护中', '故障', '离线') THEN 2 "
                    + "WHEN UPPER(COALESCE(status, '')) IN ('NORMAL', 'IDLE') OR status IN ('正常', '未使用', '空闲') THEN 0 ELSE 1 END, device_code ASC LIMIT 100");
        }
        return jdbc.query(sql.toString(), (rs, i) -> new DeviceOption(
                rs.getLong("id"),
                rs.getString("device_code"),
                rs.getString("device_type"),
                rs.getString("model_name"),
                rs.getString("status"),
                rs.getString("online_status"),
                rs.getString("station_code")
        ), params.toArray());
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Map<String, Object> listTasks(String rawTaskType, String rawStatus, String keyword) {
        return listTasksForActor(requireSupervisor(), rawTaskType, rawStatus, keyword);
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Map<String, Object> listTasksForActor(BusinessUserDirectory.Identity actor, String rawTaskType, String rawStatus, String keyword) {
        if (actor == null || !actor.supervisor()) {
            throw new org.springframework.security.access.AccessDeniedException("仅主管账号可查看采集与设备维修派发任务");
        }
        String taskType = normalizeTaskType(rawTaskType);
        String statusFilter = rawStatus == null ? "" : rawStatus.trim().toUpperCase(Locale.ROOT);
        if (!statusFilter.isEmpty() && !VALID_STATUSES.contains(statusFilter)) {
            throw new BusinessException(400, "不支持的任务状态筛选: " + statusFilter);
        }
        String term = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);

        var rows = jdbc.queryForList(
                """
                SELECT r.scope_key, r.owner_id, r.revision, r.state_code, r.payload_json, r.created_at, r.updated_at,
                       COALESCE(d.name, e.department) AS current_department
                  FROM runtime_state r
                  LEFT JOIN employee e ON e.id = NULLIF(r.payload_json->>'$.employeeId', 'null')
                  LEFT JOIN organization_department d ON d.id = e.department_id
                 WHERE r.namespace = ? AND r.payload_json->>'$.taskType' = ?
                 ORDER BY r.created_at DESC, r.scope_key DESC
                """,
                NAMESPACE, taskType);

        boolean collection = "COLLECTION".equals(taskType);
        Map<String, Map<String, Object>> uploads = collection ? collectionUploads.records() : new LinkedHashMap<>();
        int uploaded = (int) uploads.values().stream().filter(item -> item.get("uploadNumber") != null).count();
        List<Map<String, Object>> items = new ArrayList<>();
        for (var row : rows) {
            Map<String, Object> item = parsePayload(row);
            // Only project current affiliation into the list. Status writes must retain the original snapshot.
            if (row.get("current_department") instanceof String department && !department.isBlank()) {
                item.put("department", department);
            }
            if ("UPLOAD_REGISTER".equals(item.get("source"))) {
                // Older imported orders put the upload city in the worksite field.
                item.putIfAbsent("city", CollectionCities.canonical((String) item.get("portLocation")));
                item.remove("portLocation");
            }
            var batch = uploads.remove(String.valueOf(item.get("dispatchId")));
            if (batch != null) {
                item.putIfAbsent("city", batch.get("city"));
                item.put("uploadNumber", batch.get("uploadNumber"));
                item.put("imageCount", batch.get("imageCount"));
                item.put("uploadStarted", true);
            }
            items.add(item);
        }
        items.addAll(uploads.values());
        List<Map<String, Object>> filtered = new ArrayList<>();
        int total = 0, assigned = 0, inProgress = 0, completed = 0, cancelled = 0;
        for (var item : items) {
            item.put("captureNumber", item.get("deviceCode"));
            String state = String.valueOf(item.getOrDefault("status", "ASSIGNED"));
            total++;
            switch (state) {
                case "ASSIGNED" -> assigned++;
                case "IN_PROGRESS" -> inProgress++;
                case "COMPLETED" -> completed++;
                case "CANCELLED" -> cancelled++;
                default -> {}
            }
            if (!statusFilter.isEmpty() && !statusFilter.equals(state)) {
                continue;
            }
            if (!term.isEmpty() && !matchesKeyword(item, term)) {
                continue;
            }
            filtered.add(item);
        }

        filtered.sort(Comparator.comparing((Map<String, Object> m) -> String.valueOf(m.getOrDefault("createdAt", ""))).reversed());

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("total", total);
        if (collection) summary.put("uploaded", uploaded);
        summary.put("assigned", assigned);
        summary.put("inProgress", inProgress);
        summary.put("completed", completed);
        summary.put("cancelled", cancelled);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("records", filtered);
        response.put("summary", summary);
        return response;
    }

    @Transactional
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    public Map<String, Object> createTask(CreateRequest req) {
        return createTaskForActor(requireSupervisor(), req);
    }

    @Transactional
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    public Map<String, Object> createTaskForActor(BusinessUserDirectory.Identity actor, CreateRequest req) {
        if (actor == null || !actor.supervisor()) {
            throw new org.springframework.security.access.AccessDeniedException("仅主管账号可执行采集与设备维修派发操作");
        }
        if (req == null) {
            throw new BusinessException(400, "缺少派发任务参数");
        }
        String taskType = normalizeTaskType(req.taskType());
        if (req.employeeId() == null || req.employeeId() <= 0) {
            throw new BusinessException(400, "请选择负责执行的在岗员工");
        }
        if (req.deviceId() == null || req.deviceId() <= 0) {
            throw new BusinessException(400, "COLLECTION".equals(taskType) ? "请选择执行采集的图像采集设备" : "请选择待维修的设备");
        }
        String title = req.title() == null ? "" : req.title().trim();
        if (title.isEmpty() || title.length() > 120) {
            throw new BusinessException(400, "任务标题长度须为 1 至 120 个字符");
        }
        String priority = req.priority() == null || req.priority().isBlank()
                ? "NORMAL" : req.priority().trim().toUpperCase(Locale.ROOT);
        if (!VALID_PRIORITIES.contains(priority)) {
            throw new BusinessException(400, "任务优先级无效，仅支持 NORMAL / HIGH / URGENT");
        }
        String dueDate = req.dueDate() == null ? "" : req.dueDate().trim();
        if (!dueDate.isEmpty()) {
            try {
                LocalDate.parse(dueDate);
            } catch (Exception ex) {
                throw new BusinessException(400, "计划完成日期格式须为 YYYY-MM-DD");
            }
        }
        String city = null;
        if ("COLLECTION".equals(taskType) && req.city() != null && !req.city().isBlank()) {
            city = CollectionCities.canonical(req.city());
            if (city == null) throw new BusinessException(400, CollectionCities.INVALID);
        }
        String portLocation = trimLimit(req.portLocation(), 80);
        String faultSummary = trimLimit(req.faultSummary(), 240);
        String remarks = trimLimit(req.remarks(), 400);
        Integer targetCount = req.targetCount();
        if ("COLLECTION".equals(taskType)) {
            if (targetCount == null || targetCount < 1 || targetCount > 100000) {
                throw new BusinessException(400, "采集派发任务的目标采集张数须为 1 至 100000");
            }
        } else {
            if (faultSummary.isEmpty()) {
                throw new BusinessException(400, "设备维修派发任务必须填写故障现象或维修内容");
            }
            targetCount = null;
        }

        // Strict row-locked employee duty verification
        Employee employee = employeeMapper.selectForUsageReference(req.employeeId());
        if (employee == null) {
            throw new BusinessException(404, "所选员工不存在");
        }
        if (!"ACTIVE".equalsIgnoreCase(employee.getStatus())) {
            throw new BusinessException(400, "只能派发给在岗员工，当前员工状态为：" + describeEmployeeStatus(employee.getStatus()));
        }
        if (!taskType.equalsIgnoreCase(employee.getEmployeeType())) {
            String requiredLabel = "COLLECTION".equals(taskType) ? "采集人员（COLLECTION）" : "设备维修人员（MAINTENANCE）";
            throw new BusinessException(400,
                    ("COLLECTION".equals(taskType) ? "采集派发任务" : "设备维修派发任务")
                            + "只能分配给在岗" + requiredLabel
                            + "，所选员工 " + employee.getEmployeeNumber() + " · " + employee.getName()
                            + " 的岗位为 " + describeEmployeeType(employee.getEmployeeType()));
        }

        // Strict row-locked device verification
        Device device = deviceMapper.selectForUsageReference(req.deviceId());
        if (device == null) {
            throw new BusinessException(404, "所选设备不存在");
        }
        if (!Device.IMAGE_CAPTURE.equals(device.getDeviceType())) {
            throw new BusinessException(400, "只能派发图像采集设备");
        }
        if ("COLLECTION".equals(taskType) && isUnavailableForCollection(device.getStatus())) {
            throw new BusinessException(400, "所选图像采集设备当前处于不可用状态（" + describeDeviceStatus(device.getStatus()) + "），请先完成设备归还或维修后再派单");
        }
        if ("MAINTENANCE".equals(taskType) && !isFaultDevice(device.getStatus())) {
            throw new BusinessException(400, "只有故障状态的设备才能派发维修单，当前设备状态为：" + describeDeviceStatus(device.getStatus()));
        }

        String dispatchId = "COLLECTION".equals(taskType)
                ? TaskNumbers.collectionForUpload(numbers.next("SC"))
                : "MNT-" + ID_DATE.format(Instant.now()) + "-"
                        + UUID.randomUUID().toString().replace("-", "").substring(0, 6).toUpperCase(Locale.ROOT);
        Long usageRecordId = null;
        if ("COLLECTION".equals(taskType) && collectionUsageLinks != null) {
            usageRecordId = collectionUsageLinks.openUsageForCollectionDispatch(dispatchId, device, employee, remarks);
        } else if ("MAINTENANCE".equals(taskType)) {
            if (collectionUsageLinks != null) {
                usageRecordId = collectionUsageLinks.openUsageForMaintenanceDispatch(dispatchId, device, employee, remarks);
            } else if (deviceMapper.updateAssignmentAndStatus(device.getId(), employee.getId(), "MAINTENANCE") != 1) {
                throw new BusinessException(409, "设备状态已被其他主管修改，请刷新后重试");
            }
        }
        String nowIso = Instant.now().toString();
        String requestId = "field-dispatch-" + UUID.randomUUID();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("dispatchId", dispatchId);
        payload.put("taskType", taskType);
        payload.put("status", "ASSIGNED");
        payload.put("title", title);
        payload.put("priority", priority);
        payload.put("dueDate", dueDate);
        if (city != null) payload.put("city", city);
        if (usageRecordId != null) payload.put("usageRecordId", usageRecordId);
        payload.put("portLocation", portLocation);
        payload.put("targetCount", targetCount);
        payload.put("faultSummary", faultSummary);
        payload.put("remarks", remarks);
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
        payload.put("dispatchedByUserId", actor.userId());
        payload.put("dispatchedByUsername", actor.username());
        payload.put("createdAt", nowIso);
        payload.put("updatedAt", nowIso);
        payload.put("completedAt", null);
        payload.put("completionNote", "");
        payload.put("revision", 1L);

        String json = toJson(payload);
        String currentRef = taskType + ":" + device.getDeviceCode();

        jdbc.update(
                "INSERT INTO runtime_state(namespace, owner_id, scope_key, revision, state_code, current_ref, payload_version, payload_json, created_at, updated_at) "
                        + "VALUES(?, ?, ?, 1, 'ASSIGNED', ?, 1, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))",
                NAMESPACE, employee.getId(), dispatchId, currentRef, json);

        appendAudit(actor,
                "COLLECTION".equals(taskType) ? "FIELD_COLLECTION_DISPATCHED" : "FIELD_MAINTENANCE_DISPATCHED",
                dispatchId, requestId, 1L);

        return payload;
    }

    @Transactional
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    public Map<String, Object> updateStatus(String dispatchId, StatusUpdateRequest req) {
        return updateStatusForActor(requireSupervisor(), dispatchId, req);
    }

    @Transactional
    @CacheEvict(cacheNames = {"device", "dashboard"}, allEntries = true)
    public Map<String, Object> updateStatusForActor(BusinessUserDirectory.Identity actor, String dispatchId, StatusUpdateRequest req) {
        if (actor == null || !actor.supervisor()) {
            throw new org.springframework.security.access.AccessDeniedException("仅主管账号可执行采集与设备维修派发操作");
        }
        String trimmedId = dispatchId == null ? "" : dispatchId.trim();
        if (!trimmedId.matches("[A-Za-z0-9_-]{1,120}")) {
            throw new BusinessException(400, "任务编号无效");
        }
        if (req == null || req.status() == null || req.status().isBlank()) {
            throw new BusinessException(400, "缺少目标状态");
        }
        String targetStatus = req.status().trim().toUpperCase(Locale.ROOT);
        if (!Set.of("IN_PROGRESS", "COMPLETED", "CANCELLED").contains(targetStatus)) {
            throw new BusinessException(400, "仅支持流转至 IN_PROGRESS / COMPLETED / CANCELLED");
        }
        String note = trimLimit(req.note(), 300);

        var rows = jdbc.queryForList(
                "SELECT scope_key, owner_id, revision, state_code, payload_json, created_at, updated_at "
                        + "FROM runtime_state WHERE namespace = ? AND scope_key = ? FOR UPDATE",
                NAMESPACE, trimmedId);
        if (rows.isEmpty()) {
            throw new BusinessException(404, "派发任务不存在: " + trimmedId);
        }
        var row = rows.get(0);
        long currentRevision = ((Number) row.get("revision")).longValue();
        if (req.expectedRevision() != null && req.expectedRevision().longValue() != currentRevision) {
            throw new BusinessException(409, "派发任务已被其他主管更新，请刷新后重试");
        }
        String currentStatus = String.valueOf(row.get("state_code"));
        if ("COMPLETED".equals(currentStatus) || "CANCELLED".equals(currentStatus)) {
            throw new BusinessException(409, "任务已处于终态（" + currentStatus + "），无法再次变更");
        }
        if (targetStatus.equals(currentStatus)) {
            throw new BusinessException(409, "任务当前已处于 " + currentStatus + " 状态，请勿重复提交");
        }
        long ownerId = ((Number) row.get("owner_id")).longValue();
        long nextRevision = currentRevision + 1L;
        Map<String, Object> payload = parsePayload(row);
        if ("CANCELLED".equals(targetStatus) && "COLLECTION".equals(payload.get("taskType"))
                && collectionUploads.registered(TaskNumbers.uploadForCollection(trimmedId)))
            throw new BusinessException(409, "此派单已有上传批次，请在原批次中继续上传");
        String nowIso = Instant.now().toString();
        payload.put("status", targetStatus);
        payload.put("revision", nextRevision);
        payload.put("updatedAt", nowIso);
        payload.put("updatedByUsername", actor.username());
        if (!note.isEmpty()) {
            payload.put("completionNote", note);
        }
        if ("COMPLETED".equals(targetStatus)) {
            payload.put("completedAt", nowIso);
        }

        jdbc.update(
                "UPDATE runtime_state SET state_code = ?, revision = ?, payload_json = ?, updated_at = UTC_TIMESTAMP(6) "
                        + "WHERE namespace = ? AND owner_id = ? AND scope_key = ?",
                targetStatus, nextRevision, toJson(payload), NAMESPACE, ownerId, trimmedId);

        if ("COLLECTION".equals(String.valueOf(payload.get("taskType")))
                && ("COMPLETED".equals(targetStatus) || "CANCELLED".equals(targetStatus))
                && collectionUsageLinks != null) {
            Long usageId = payload.get("usageRecordId") instanceof Number num ? num.longValue() : null;
            Long devId = payload.get("deviceId") instanceof Number num ? num.longValue() : null;
            String returnNote = !note.isEmpty() ? note
                    : ("COMPLETED".equals(targetStatus) ? ("采集派单 " + trimmedId + " 主管确认归还完成") : ("采集派单 " + trimmedId + " 已取消归还"));
            collectionUsageLinks.returnUsageForCollectionDispatch(usageId, devId, returnNote);
        }

        if ("MAINTENANCE".equals(String.valueOf(payload.get("taskType")))
                && ("COMPLETED".equals(targetStatus) || "CANCELLED".equals(targetStatus))) {
            Long usageId = payload.get("usageRecordId") instanceof Number num ? num.longValue() : null;
            Long devId = payload.get("deviceId") instanceof Number num ? num.longValue() : null;
            boolean completed = "COMPLETED".equals(targetStatus);
            String returnNote = !note.isEmpty() ? note
                    : (completed ? ("维修派单 " + trimmedId + " 主管确认归还完成") : ("维修派单 " + trimmedId + " 已取消归还"));
            if (collectionUsageLinks != null) {
                collectionUsageLinks.returnUsageForMaintenanceDispatch(usageId, devId, returnNote, completed);
            }
            if (devId != null) {
                if (completed) {
                    jdbc.update("UPDATE device_management SET status = 'IDLE', employee_id = NULL, last_maintenance_date = ?, version = version + 1, updated_at = NOW() WHERE id = ?",
                            LocalDateTime.now(), devId);
                } else if (collectionUsageLinks == null) {
                    jdbc.update("UPDATE device_management SET status = 'FAULT', employee_id = NULL, version = version + 1, updated_at = NOW() WHERE id = ?",
                            devId);
                }
            }
        }

        appendAudit(actor, "FIELD_DISPATCH_STATUS_UPDATED", trimmedId, "field-status-" + UUID.randomUUID(), nextRevision);
        return payload;
    }

    private BusinessUserDirectory.Identity requireSupervisor() {
        BusinessUserDirectory.Identity actor = businessUsers.authenticated();
        if (!actor.supervisor()) {
            throw new org.springframework.security.access.AccessDeniedException("仅主管账号可执行采集与设备维修派发操作");
        }
        return actor;
    }

    static boolean isFaultDevice(String status) {
        if (status == null || status.isBlank()) return false;
        String trimmed = status.trim();
        return "FAULT".equalsIgnoreCase(trimmed) || "故障".equals(trimmed);
    }

    private static boolean isUnavailableForCollection(String status) {
        if (status == null || status.isBlank()) return false;
        String trimmed = status.trim();
        String upper = trimmed.toUpperCase(Locale.ROOT);
        return Set.of("IN_USE", "MAINTENANCE", "FAULT", "OFFLINE").contains(upper)
                || Set.of("使用中", "维修中", "维护中", "故障", "离线").contains(trimmed);
    }

    private static String describeDeviceStatus(String status) {
        if (status == null || status.isBlank()) return "未知";
        String trimmed = status.trim();
        return switch (trimmed.toUpperCase(Locale.ROOT)) {
            case "NORMAL", "IDLE" -> "空闲";
            case "IN_USE" -> "使用中";
            case "FAULT" -> "故障";
            case "MAINTENANCE" -> "维护中";
            case "OFFLINE" -> "离线";
            default -> trimmed;
        };
    }

    private static String normalizeTaskType(String raw) {
        String normalized = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (!VALID_TYPES.contains(normalized)) {
            throw new BusinessException(400, "任务类型无效，仅支持 COLLECTION（采集派发）或 MAINTENANCE（设备维修派发）");
        }
        return normalized;
    }

    private static String trimLimit(String value, int max) {
        if (value == null) return "";
        String trimmed = value.trim();
        if (trimmed.length() > max) {
            throw new BusinessException(400, "文本长度超过限制（最多 " + max + " 个字符）");
        }
        return trimmed;
    }

    private Map<String, Object> parsePayload(Map<String, Object> row) {
        Map<String, Object> map = new LinkedHashMap<>();
        Object raw = row.get("payload_json");
        if (raw != null) {
            try {
                map.putAll(objectMapper.readValue(String.valueOf(raw), MAP_TYPE));
            } catch (Exception ignored) {
            }
        }
        map.putIfAbsent("dispatchId", row.get("scope_key"));
        map.put("status", row.get("state_code"));
        if ("COMPLETED".equals(row.get("state_code"))) {
            Object completedAt = map.get("completedAt");
            if (completedAt == null || String.valueOf(completedAt).isBlank() || "null".equals(String.valueOf(completedAt))) {
                Object fallback = map.get("updatedAt");
                if (fallback == null || String.valueOf(fallback).isBlank()) fallback = map.get("createdAt");
                if (fallback == null && row.get("updated_at") instanceof java.sql.Timestamp ts) {
                    fallback = ts.toInstant().toString();
                } else if (fallback == null && row.get("updated_at") instanceof java.time.LocalDateTime ldt) {
                    fallback = ldt.atOffset(java.time.ZoneOffset.UTC).toInstant().toString();
                }
                if (fallback != null) {
                    map.put("completedAt", String.valueOf(fallback));
                }
            }
        }
        if (row.get("revision") instanceof Number rev) {
            map.put("revision", rev.longValue());
        }
        return map;
    }

    private static boolean matchesKeyword(Map<String, Object> item, String term) {
        for (String key : List.of("dispatchId", "uploadNumber", "title", "employeeNumber", "employeeName", "department",
                "deviceCode", "modelName", "city", "portLocation", "faultSummary", "remarks")) {
            Object val = item.get(key);
            if (val != null && String.valueOf(val).toLowerCase(Locale.ROOT).contains(term)) {
                return true;
            }
        }
        return false;
    }

    private String toJson(Map<String, Object> map) {
        try {
            return objectMapper.writeValueAsString(map);
        } catch (Exception ex) {
            throw new IllegalStateException("序列化派发任务数据失败", ex);
        }
    }

    private void appendAudit(BusinessUserDirectory.Identity actor, String action, String resourceId, String requestId, long version) {
        OperationsAuditApi sink = operationsAudit.getIfAvailable();
        if (sink == null) return;
        AgentActor auditActor = new AgentActor(actor.userId(), actor.username(), AgentActor.Role.SUPERVISOR);
        sink.append(new OperationsAuditApi.Event(auditActor, "ENTERPRISE", "DEVICE", action, resourceId, requestId, "APPLIED", version));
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
