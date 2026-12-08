package com.ruanzhu.doorhandle.contracts.agent;

import java.util.List;
import java.util.Map;

/**
 * 智能体可直接执行的资源、设备、告警、人员状态与产线派单（采集/维修）业务门面。
 * 所有写操作均在服务端重新校验当前登录账号的实时角色权限，并写入业务审计日志。
 */
public interface ResourceOperationsApi {

    record FieldDispatchList(String taskType, List<Map<String, Object>> records, Map<String, Object> summary) {}

    record CollectionDispatchResult(
            String dispatchId,
            Long usageRecordId,
            String employeeNumber,
            String employeeName,
            String deviceCode,
            String city,
            String portLocation,
            int targetCount,
            String priority,
            String dueDate,
            String status) {}

    record MaintenanceDispatchResult(
            String dispatchId,
            Long usageRecordId,
            String employeeNumber,
            String employeeName,
            String deviceCode,
            String faultSummary,
            String priority,
            String dueDate,
            String status) {}

    record FieldDispatchStatusResult(
            String dispatchId,
            String taskType,
            String status,
            String deviceCode,
            String employeeName,
            String completionNote) {}

    record DeviceAssignmentResult(
            String deviceCode,
            String deviceStatus,
            String employeeNumber,
            String employeeName,
            String action) {}

    record DeviceStatusResult(
            String deviceCode,
            String previousStatus,
            String currentStatus) {}

    record DeviceAlertActionResult(
            String alertId,
            String alertCode,
            String deviceCode,
            String status,
            String operator,
            String remark) {}

    record EmployeeStatusResult(
            String employeeNumber,
            String employeeName,
            String previousStatus,
            String currentStatus) {}

    FieldDispatchList listFieldDispatches(AgentActor actor, String taskType, String status, String keyword);

    CollectionDispatchResult dispatchCollection(
            AgentActor actor,
            String employeeNumber,
            String deviceCode,
            String title,
            String city,
            String portLocation,
            int targetCount,
            String priority,
            String dueDate,
            String remarks);

    MaintenanceDispatchResult dispatchMaintenance(
            AgentActor actor,
            String employeeNumber,
            String deviceCode,
            String faultSummary,
            String title,
            String priority,
            String dueDate,
            String remarks,
            boolean markFaultIfNeeded);

    FieldDispatchStatusResult updateFieldDispatchStatus(
            AgentActor actor,
            String dispatchId,
            String targetStatus,
            String note);

    DeviceAssignmentResult assignDevice(AgentActor actor, String deviceCode, String employeeNumber);

    DeviceAssignmentResult releaseDevice(AgentActor actor, String deviceCode, String remark);

    DeviceStatusResult updateDeviceStatus(AgentActor actor, String deviceCode, String status, String remark);

    DeviceAlertActionResult handleDeviceAlert(AgentActor actor, String alertRef, String action, String remark);

    EmployeeStatusResult updateEmployeeStatus(AgentActor actor, String employeeNumber, String status);
}
