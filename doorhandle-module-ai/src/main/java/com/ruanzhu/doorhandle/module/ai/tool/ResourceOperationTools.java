package com.ruanzhu.doorhandle.module.ai.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.contracts.agent.CollectionDispatchApi;
import com.ruanzhu.doorhandle.contracts.agent.ResourceOperationsApi;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.ToolCallParam;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import java.time.Duration;
import java.util.*;

import static com.ruanzhu.doorhandle.module.ai.tool.ToolSupport.*;

/** Consolidated resource management tools (personnel, devices, field dispatches, alerts). */
final class ResourceOperationTools implements AgentTool {
    static final Set<String> READ_NAMES = Set.of("list_field_dispatches", "list_device_usage_records");
    static final Set<String> WRITE_NAMES = Set.of(
            "dispatch_collection_task", "dispatch_maintenance_task", "update_field_dispatch_status",
            "handle_device_alert", "manage_employee", "manage_device");
    static final Set<String> NAMES = Set.of(
            "list_field_dispatches", "list_device_usage_records",
            "dispatch_collection_task", "dispatch_maintenance_task", "update_field_dispatch_status",
            "handle_device_alert", "manage_employee", "manage_device");

    private final AgentActor actor;
    private final String name;
    private final ResourceOperationsApi api;
    private final ObjectMapper json;
    private final Map<String, Object> parameters;

    ResourceOperationTools(AgentActor actor, String name, ResourceOperationsApi api, ObjectMapper json) {
        this.actor = actor;
        this.name = name;
        this.api = api;
        this.json = json;
        this.parameters = buildParameters(name);
    }

    @Override public String getName() { return name; }
    @Override public boolean isReadOnly() { return READ_NAMES.contains(name); }
    @Override public Map<String, Object> getParameters() { return parameters; }

    @Override
    public String getDescription() {
        return switch (name) {
            case "list_field_dispatches" -> "查外勤采集(CJ)或维修(MNT)派单列表及汇总。";
            case "list_device_usage_records" -> "分页查设备领用归还记录。";
            case "dispatch_collection_task" -> "派发外勤采集单(CJ)，需在岗采集工号与目标张数；省略 deviceCode 自动分配空闲设备。";
            case "dispatch_maintenance_task" -> "派发设备维修单(MNT)，需维修工号、设备编号与故障现象。";
            case "update_field_dispatch_status" -> "更新 CJ/MNT 派单状态(进行中/完成/取消)，完成或取消自动归还设备。";
            case "handle_device_alert" -> "确认或解决采集告警(传 alertId 或 alertCode)。";
            case "manage_employee" -> "管理员工档案：CREATE 新增 / UPDATE 编辑(含离职) / DELETE 删除 / SET_STATUS 改在岗或休假。";
            case "manage_device" -> "管理采集设备：CREATE 新增 / UPDATE 编辑 / DELETE 删除 / ASSIGN 领用 / RELEASE 归还 / SET_STATUS 改状态。";
            default -> "执行资源管理操作";
        };
    }

    private static Map<String, Object> buildParameters(String name) {
        var props = new LinkedHashMap<String, Object>();
        List<String> required;
        switch (name) {
            case "list_field_dispatches" -> {
                props.put("taskType", Map.of("type", "string", "enum", List.of("COLLECTION", "MAINTENANCE"), "default", "COLLECTION"));
                props.put("status", Map.of("type", "string", "enum", List.of("ALL", "ASSIGNED", "IN_PROGRESS", "COMPLETED", "CANCELLED"), "default", "ALL"));
                props.put("keyword", Map.of("type", "string", "maxLength", 80));
                required = List.of();
            }
            case "list_device_usage_records" -> {
                props.put("deviceCode", Map.of("type", "string", "maxLength", 64));
                props.put("employeeName", Map.of("type", "string", "maxLength", 50));
                props.put("employeeNumber", Map.of("type", "string", "maxLength", 50));
                props.put("status", Map.of("type", "string", "enum", List.of("ALL", "IN_USE", "RETURNED"), "default", "ALL"));
                props.put("page", integerSchema(1, 10000, 1));
                props.put("size", integerSchema(1, 100, 20));
                required = List.of();
            }
            case "dispatch_collection_task" -> {
                props.put("employeeNumber", Map.of("type", "string", "pattern", "^[A-Za-z0-9_-]{1,50}$"));
                props.put("deviceCode", Map.of("type", "string", "pattern", "^[A-Za-z0-9_-]{1,64}$", "description", "省略时自动分配空闲设备"));
                props.put("targetCount", Map.of("type", "integer", "minimum", 1, "maximum", 100000));
                props.put("title", Map.of("type", "string", "maxLength", 120));
                props.put("city", Map.of("type", "string", "maxLength", 32));
                props.put("portLocation", Map.of("type", "string", "maxLength", 80));
                props.put("dueDate", Map.of("type", "string", "pattern", "^[0-9]{4}-[0-9]{2}-[0-9]{2}$"));
                props.put("remarks", Map.of("type", "string", "maxLength", 400));
                required = List.of("employeeNumber", "targetCount");
            }
            case "dispatch_maintenance_task" -> {
                props.put("employeeNumber", Map.of("type", "string", "pattern", "^[A-Za-z0-9_-]{1,50}$"));
                props.put("deviceCode", Map.of("type", "string", "pattern", "^[A-Za-z0-9_-]{1,64}$"));
                props.put("faultSummary", Map.of("type", "string", "minLength", 1, "maxLength", 300));
                props.put("title", Map.of("type", "string", "maxLength", 120));
                props.put("dueDate", Map.of("type", "string", "pattern", "^[0-9]{4}-[0-9]{2}-[0-9]{2}$"));
                props.put("remarks", Map.of("type", "string", "maxLength", 400));
                props.put("markFaultIfNeeded", Map.of("type", "boolean", "default", true));
                required = List.of("employeeNumber", "deviceCode", "faultSummary");
            }
            case "update_field_dispatch_status" -> {
                props.put("dispatchId", Map.of("type", "string", "pattern", "^[A-Za-z0-9_-]{1,64}$"));
                props.put("status", Map.of("type", "string", "enum", List.of("IN_PROGRESS", "COMPLETED", "CANCELLED")));
                props.put("note", Map.of("type", "string", "maxLength", 300));
                required = List.of("dispatchId", "status");
            }
            case "handle_device_alert" -> {
                props.put("alertRef", Map.of("type", "string", "minLength", 1, "maxLength", 64));
                props.put("action", Map.of("type", "string", "enum", List.of("ACKNOWLEDGE", "RESOLVE")));
                props.put("remark", Map.of("type", "string", "maxLength", 300));
                required = List.of("alertRef", "action");
            }
            case "manage_employee" -> {
                props.put("action", Map.of("type", "string", "enum", List.of("CREATE", "UPDATE", "DELETE", "SET_STATUS")));
                props.put("employeeNumber", Map.of("type", "string", "pattern", "^[A-Za-z0-9_-]{1,50}$"));
                props.put("name", Map.of("type", "string", "minLength", 1, "maxLength", 50));
                props.put("employeeType", Map.of("type", "string", "enum", List.of("SUPERVISOR", "DETECTION", "COLLECTION", "MAINTENANCE")));
                props.put("department", Map.of("type", "string", "maxLength", 64));
                props.put("contact", Map.of("type", "string", "maxLength", 50));
                props.put("gender", Map.of("type", "string", "maxLength", 16));
                props.put("hireDate", Map.of("type", "string", "pattern", "^[0-9]{4}-[0-9]{2}-[0-9]{2}$"));
                props.put("status", Map.of("type", "string", "enum", List.of("ACTIVE", "VACATION", "RESIGNED")));
                required = List.of("action", "employeeNumber");
            }
            case "manage_device" -> {
                props.put("action", Map.of("type", "string", "enum", List.of("CREATE", "UPDATE", "DELETE", "ASSIGN", "RELEASE", "SET_STATUS")));
                props.put("deviceCode", Map.of("type", "string", "pattern", "^[A-Za-z0-9_-]{1,64}$"));
                props.put("employeeNumber", Map.of("type", "string", "pattern", "^[A-Za-z0-9_-]{1,50}$"));
                props.put("modelName", Map.of("type", "string", "maxLength", 80));
                props.put("serialNumber", Map.of("type", "string", "maxLength", 80));
                props.put("stationCode", Map.of("type", "string", "maxLength", 64));
                props.put("status", Map.of("type", "string", "enum", List.of("NORMAL", "MAINTENANCE", "FAULT", "OFFLINE")));
                props.put("remark", Map.of("type", "string", "maxLength", 300));
                required = List.of("action", "deviceCode");
            }
            default -> required = List.of();
        }
        return schema(props, required);
    }

    @Override
    public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        return Mono.fromCallable(() -> {
            if (api == null) throw new IllegalStateException("资源业务执行门面未启用");
            Map<String, Object> input = param.getInput() == null ? Map.of() : param.getInput();
            checkAllowedKeys(parameters, input);
            Object data = switch (name) {
                case "list_field_dispatches" -> {
                    String st = option(input, "status", "ALL");
                    yield api.listFieldDispatches(actor, option(input, "taskType", "COLLECTION"),
                            "ALL".equalsIgnoreCase(st) ? "" : st, optionalString(input, "keyword", ""));
                }
                case "list_device_usage_records" -> {
                    String st = option(input, "status", "ALL");
                    yield api.listDeviceUsageRecords(actor, optionalString(input, "deviceCode", null),
                            optionalString(input, "employeeName", null), optionalString(input, "employeeNumber", null),
                            "ALL".equalsIgnoreCase(st) ? null : st, number(input, "page", 1), number(input, "size", 20));
                }
                case "dispatch_collection_task" -> api.dispatchCollection(actor, string(input, "employeeNumber"),
                        optionalString(input, "deviceCode", null), optionalString(input, "title", null),
                        optionalString(input, "city", null), optionalString(input, "portLocation", null),
                        intInRange(input, "targetCount", 1, 100000), "NORMAL",
                        optionalString(input, "dueDate", null), optionalString(input, "remarks", null));
                case "dispatch_maintenance_task" -> api.dispatchMaintenance(actor, string(input, "employeeNumber"),
                        string(input, "deviceCode"), string(input, "faultSummary"), optionalString(input, "title", null),
                        "HIGH", optionalString(input, "dueDate", null), optionalString(input, "remarks", null),
                        optionalBoolean(input, "markFaultIfNeeded", true));
                case "update_field_dispatch_status" -> api.updateFieldDispatchStatus(actor, string(input, "dispatchId"),
                        string(input, "status"), optionalString(input, "note", null));
                case "handle_device_alert" -> api.handleDeviceAlert(actor, string(input, "alertRef"),
                        string(input, "action"), optionalString(input, "remark", null));
                case "manage_employee" -> switch (string(input, "action")) {
                    case "CREATE" -> api.createEmployee(actor, string(input, "name"), string(input, "employeeNumber"),
                            optionalString(input, "employeeType", "DETECTION"), optionalString(input, "department", null),
                            optionalString(input, "contact", null), optionalString(input, "gender", null),
                            optionalString(input, "hireDate", null), optionalString(input, "status", "ACTIVE"));
                    case "UPDATE" -> api.updateEmployee(actor, string(input, "employeeNumber"),
                            optionalString(input, "name", null), optionalString(input, "employeeType", null),
                            optionalString(input, "department", null), optionalString(input, "contact", null),
                            optionalString(input, "gender", null), optionalString(input, "hireDate", null),
                            optionalString(input, "status", null));
                    case "DELETE" -> api.deleteEmployee(actor, string(input, "employeeNumber"));
                    case "SET_STATUS" -> api.updateEmployeeStatus(actor, string(input, "employeeNumber"), string(input, "status"));
                    default -> throw new IllegalArgumentException("不支持的员工操作类型");
                };
                case "manage_device" -> switch (string(input, "action")) {
                    case "CREATE" -> api.createDevice(actor, string(input, "deviceCode"), optionalString(input, "modelName", null),
                            optionalString(input, "serialNumber", null), optionalString(input, "stationCode", null),
                            optionalString(input, "status", "NORMAL"));
                    case "UPDATE" -> api.updateDevice(actor, string(input, "deviceCode"), optionalString(input, "modelName", null),
                            optionalString(input, "serialNumber", null), optionalString(input, "stationCode", null),
                            optionalString(input, "status", null));
                    case "DELETE" -> api.deleteDevice(actor, string(input, "deviceCode"));
                    case "ASSIGN" -> api.assignDevice(actor, string(input, "deviceCode"), string(input, "employeeNumber"));
                    case "RELEASE" -> api.releaseDevice(actor, string(input, "deviceCode"), optionalString(input, "remark", null));
                    case "SET_STATUS" -> api.updateDeviceStatus(actor, string(input, "deviceCode"), string(input, "status"),
                            optionalString(input, "remark", null));
                    default -> throw new IllegalArgumentException("不支持的设备操作类型");
                };
                default -> throw new SecurityException("工具未授权");
            };
            return ok(json, name, data, isReadOnly(), "已读取最新业务记录", "业务操作已执行完成并写入审计日志");
        }).subscribeOn(Schedulers.boundedElastic()).timeout(Duration.ofSeconds(20))
                .onErrorResume(error -> Mono.just(ToolResultBlock.error(
                        error instanceof SecurityException || error instanceof org.springframework.security.access.AccessDeniedException ? "当前账号无权执行该业务操作"
                                : error instanceof CollectionDispatchApi.BusinessRuleViolation || error instanceof com.ruanzhu.doorhandle.common.BusinessException || error instanceof IllegalArgumentException ? error.getMessage()
                                : "业务操作未能完成，请核对最新状态后重试")));
    }
}
