package com.ruanzhu.doorhandle.module.ai.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.contracts.agent.SystemOperationsApi;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.ToolCallParam;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import java.time.Duration;
import java.util.*;

import static com.ruanzhu.doorhandle.module.ai.tool.ToolSupport.*;

/** Consolidated organization, account, personal profile and audit log tools. */
final class SystemOperationTools implements AgentTool {
    static final Set<String> READ_NAMES = Set.of(
            "list_departments", "list_accounts", "get_personal_profile", "list_profile_change_requests", "list_operations_audit");
    static final Set<String> WRITE_NAMES = Set.of("create_department", "manage_account", "manage_profile_request");
    static final Set<String> NAMES = Set.of(
            "list_departments", "list_accounts", "get_personal_profile", "list_profile_change_requests", "list_operations_audit",
            "create_department", "manage_account", "manage_profile_request");

    private final AgentActor actor;
    private final String name;
    private final SystemOperationsApi api;
    private final ObjectMapper json;
    private final Map<String, Object> parameters;

    SystemOperationTools(AgentActor actor, String name, SystemOperationsApi api, ObjectMapper json) {
        this.actor = actor;
        this.name = name;
        this.api = api;
        this.json = json;
        this.parameters = buildParameters(name, actor != null && actor.supervisor());
    }

    @Override public String getName() { return name; }
    @Override public boolean isReadOnly() { return READ_NAMES.contains(name); }
    @Override public Map<String, Object> getParameters() { return parameters; }

    @Override
    public String getDescription() {
        return switch (name) {
            case "list_departments" -> "查企业组织部门列表。";
            case "create_department" -> "新增组织部门。";
            case "list_accounts" -> "分页查登录账号与关联员工(不含密码/密钥)。";
            case "manage_account" -> "管理登录账号：BIND_EMPLOYEE(关联/省略工号为解绑) / UPDATE_ACCESS(改角色或启停)。";
            case "get_personal_profile" -> "查本人关联员工档案。";
            case "list_profile_change_requests" -> actor != null && actor.supervisor()
                    ? "分页查团队或本人个人资料修改申请。"
                    : "分页查本人个人资料修改申请。";
            case "manage_profile_request" -> actor != null && actor.supervisor()
                    ? "审批或提交个人资料修改申请：APPROVE 批准 / REJECT 驳回 / SUBMIT 提交 / WITHDRAW 撤回。"
                    : "提交或撤回本人个人资料修改申请：SUBMIT 提交申请 / WITHDRAW 撤回申请。";
            case "list_operations_audit" -> "分页查业务操作审计日志。";
            default -> "执行系统与组织操作";
        };
    }

    private static Map<String, Object> buildParameters(String name, boolean supervisor) {
        var props = new LinkedHashMap<String, Object>();
        List<String> required;
        switch (name) {
            case "list_departments", "get_personal_profile" -> required = List.of();
            case "create_department" -> {
                props.put("name", Map.of("type", "string", "minLength", 1, "maxLength", 64));
                required = List.of("name");
            }
            case "list_accounts" -> {
                props.put("keyword", Map.of("type", "string", "maxLength", 64));
                props.put("page", integerSchema(1, 10000, 1));
                props.put("size", integerSchema(1, 100, 20));
                required = List.of();
            }
            case "manage_account" -> {
                props.put("action", Map.of("type", "string", "enum", List.of("BIND_EMPLOYEE", "UPDATE_ACCESS")));
                props.put("username", Map.of("type", "string", "minLength", 1, "maxLength", 64));
                props.put("employeeNumber", Map.of("type", "string", "maxLength", 50, "description", "省略为解绑"));
                props.put("role", Map.of("type", "string", "enum", List.of("SUPERVISOR", "INSPECTOR")));
                props.put("enabled", Map.of("type", "boolean"));
                required = List.of("action", "username");
            }
            case "list_profile_change_requests" -> {
                props.put("scope", supervisor
                        ? Map.of("type", "string", "enum", List.of("team", "mine"))
                        : Map.of("type", "string", "enum", List.of("mine"), "default", "mine"));
                props.put("status", Map.of("type", "string", "enum", List.of("ALL", "PENDING", "APPROVED", "REJECTED", "WITHDRAWN"), "default", "ALL"));
                props.put("page", integerSchema(1, 10000, 1));
                props.put("size", integerSchema(1, 100, 20));
                required = List.of();
            }
            case "manage_profile_request" -> {
                props.put("action", Map.of("type", "string", "enum", supervisor
                        ? List.of("SUBMIT", "WITHDRAW", "APPROVE", "REJECT")
                        : List.of("SUBMIT", "WITHDRAW")));
                props.put("requestId", Map.of("type", "string", "maxLength", 128));
                props.put("name", Map.of("type", "string", "maxLength", 50));
                props.put("contact", Map.of("type", "string", "maxLength", 50));
                props.put("gender", Map.of("type", "string", "maxLength", 16));
                props.put("reason", Map.of("type", "string", "maxLength", 300));
                required = List.of("action");
            }
            case "list_operations_audit" -> {
                props.put("domain", Map.of("type", "string", "maxLength", 48, "default", "ALL"));
                props.put("page", integerSchema(1, 10000, 1));
                props.put("size", integerSchema(1, 50, 20));
                required = List.of();
            }
            default -> required = List.of();
        }
        return schema(props, required);
    }

    @Override
    public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        return Mono.fromCallable(() -> {
            if (api == null) throw new IllegalStateException("系统组织业务门面未启用");
            Map<String, Object> input = param.getInput() == null ? Map.of() : param.getInput();
            checkAllowedKeys(parameters, input);
            Object data = switch (name) {
                case "list_departments" -> api.listDepartments(actor);
                case "create_department" -> api.createDepartment(actor, string(input, "name"));
                case "list_accounts" -> api.listAccounts(actor, number(input, "page", 1), number(input, "size", 20), optionalString(input, "keyword", ""));
                case "manage_account" -> switch (string(input, "action")) {
                    case "BIND_EMPLOYEE" -> api.bindAccountEmployee(actor, string(input, "username"), optionalString(input, "employeeNumber", null));
                    case "UPDATE_ACCESS" -> api.updateAccountAccess(actor, string(input, "username"), optionalString(input, "role", null), optionalNullableBoolean(input, "enabled"));
                    default -> throw new IllegalArgumentException("不支持的账号操作类型");
                };
                case "get_personal_profile" -> api.getPersonalProfile(actor);
                case "list_profile_change_requests" -> api.listProfileChangeRequests(actor, optionalString(input, "scope", null),
                        option(input, "status", "ALL"), number(input, "page", 1), number(input, "size", 20));
                case "manage_profile_request" -> switch (string(input, "action")) {
                    case "SUBMIT" -> api.submitProfileChangeRequest(actor, optionalString(input, "name", null),
                            optionalString(input, "contact", null), optionalString(input, "gender", null), optionalString(input, "reason", null));
                    case "WITHDRAW" -> api.withdrawProfileChangeRequest(actor, string(input, "requestId"));
                    case "APPROVE", "REJECT" -> api.decideProfileChangeRequest(actor, string(input, "requestId"),
                            string(input, "action"), optionalString(input, "reason", ""));
                    default -> throw new IllegalArgumentException("不支持的资料申请操作类型");
                };
                case "list_operations_audit" -> api.listOperationsAudit(actor, option(input, "domain", "ALL"),
                        number(input, "page", 1), number(input, "size", 20));
                default -> throw new SecurityException("工具未授权");
            };
            return ok(json, name, data, isReadOnly(), "已读取最新系统业务数据", "系统业务操作已执行完成并写入审计日志");
        }).subscribeOn(Schedulers.boundedElastic()).timeout(Duration.ofSeconds(20))
                .onErrorResume(error -> Mono.just(ToolResultBlock.error(
                        error instanceof SecurityException || error instanceof org.springframework.security.access.AccessDeniedException ? "当前账号无权执行该系统业务操作"
                                : error instanceof com.ruanzhu.doorhandle.common.BusinessException || error instanceof IllegalArgumentException ? error.getMessage()
                                : "系统业务操作未能完成，请核对参数与最新状态后重试")));
    }
}
