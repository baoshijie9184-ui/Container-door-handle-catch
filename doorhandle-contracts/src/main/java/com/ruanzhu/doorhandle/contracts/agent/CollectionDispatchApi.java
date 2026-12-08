package com.ruanzhu.doorhandle.contracts.agent;

import com.fasterxml.jackson.annotation.JsonInclude;

/** 单体内原子采集派单门面；提议与确认执行共用单体事务，复用 FieldDispatchService 校验与设备领用规则。 */
public interface CollectionDispatchApi {
    record Command(
            String employeeNumber,
            String deviceCode,
            String title,
            String city,
            String portLocation,
            int targetCount,
            String priority,
            String dueDate,
            String remarks,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long employeeId,
            @JsonInclude(JsonInclude.Include.NON_NULL) String employeeName,
            @JsonInclude(JsonInclude.Include.NON_NULL) String department,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long deviceId,
            @JsonInclude(JsonInclude.Include.NON_NULL) String modelName,
            @JsonInclude(JsonInclude.Include.NON_NULL) String stationCode
    ) {
        public Command(String employeeNumber, String deviceCode, String title, String city,
                       String portLocation, int targetCount, String priority, String dueDate, String remarks) {
            this(employeeNumber, deviceCode, title, city, portLocation, targetCount, priority, dueDate, remarks,
                    null, null, null, null, null, null);
        }
    }

    record Snapshot(
            Long employeeId,
            String employeeNumber,
            String employeeName,
            String employeeType,
            String employeeStatus,
            String department,
            Long deviceId,
            String deviceCode,
            String deviceStatus,
            String onlineStatus
    ) {}

    record Preview(Command command, Snapshot before, String resourceVersion) {}

    record Applied(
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
            String status
    ) {}

    Preview preview(AgentActor actor, Command command);

    Applied apply(AgentActor actor, Command command, String expectedResourceVersion);

    /** A safe business-rule message which may be displayed by the Agent. */
    final class BusinessRuleViolation extends IllegalArgumentException {
        public BusinessRuleViolation(String reason) { super(reason); }
    }

    final class ResourceChanged extends IllegalStateException {
        public ResourceChanged() { super("采集员或采集设备状态已变化，请重新生成采集派单提议"); }
    }
}
