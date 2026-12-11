package com.ruanzhu.doorhandle.module.ai.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.contracts.agent.DetectionAssignmentApi;
import com.ruanzhu.doorhandle.contracts.agent.DetectionOperationsApi;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.ToolCallParam;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import java.time.Duration;
import java.util.*;

import static com.ruanzhu.doorhandle.module.ai.tool.ToolSupport.*;

/** Consolidated detection, upload batch, quality review, rework and dashboard tools. */
final class DetectionOperationTools implements AgentTool {
    static final Set<String> READ_NAMES = Set.of(
            "list_upload_batches", "list_work_unit_applications", "list_duplicate_tickets", "get_dashboard_overview");
    static final Set<String> WRITE_NAMES = Set.of(
            "manage_upload_batch", "dispatch_detection_task", "operate_detection_task",
            "assign_quality_review", "submit_quality_stage",
            "apply_work_unit", "handle_work_unit_application", "resolve_duplicate_ticket");
    static final Set<String> NAMES = Set.of(
            "list_upload_batches", "list_work_unit_applications", "list_duplicate_tickets", "get_dashboard_overview",
            "manage_upload_batch", "dispatch_detection_task", "operate_detection_task",
            "assign_quality_review", "submit_quality_stage",
            "apply_work_unit", "handle_work_unit_application", "resolve_duplicate_ticket");

    private final AgentActor actor;
    private final String name;
    private final DetectionOperationsApi api;
    private final ObjectMapper json;
    private final Map<String, Object> parameters;

    DetectionOperationTools(AgentActor actor, String name, DetectionOperationsApi api, ObjectMapper json) {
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
            case "list_upload_batches" -> "分页查上传批次(SC)，可筛选可派单(awaitingDispatch)与审批状态。";
            case "manage_upload_batch" -> "操作上传批次(SC)：SUBMIT 提交审批(员工) / APPROVE 批准 / REJECT 退回(主管，退回需填 reason)。";
            case "dispatch_detection_task" -> "将已审批上传批次(SC)派发初检任务(JC)，assignee 传姓名/工号/账号。";
            case "operate_detection_task" -> "操作检测任务(JC)：START 启动检测 / RETRY 重跑检测 / REASSIGN 改派初检员(需 assignee)。";
            case "assign_quality_review" -> "将已初检任务(JC)分派复检员工或主管复检(FJ)。";
            case "submit_quality_stage" -> "提交复检/处置/返工结果：stage=REVIEW(复检结论)/DISPOSITION(质量处置)/REWORK(返工结果)。";
            case "list_work_unit_applications" -> "查检测任务申领列表。";
            case "apply_work_unit" -> "提交检测任务申领。";
            case "handle_work_unit_application" -> "审批/驳回/撤回任务申领(APPROVE 需传 uploadTaskRef)。";
            case "list_duplicate_tickets" -> "查待处理重复检测工单。";
            case "resolve_duplicate_ticket" -> "裁定重复检测工单。";
            case "get_dashboard_overview" -> "获取首页综合统计总览(趋势/缺陷六分类/地区/模型/复检/待办)。";
            default -> "执行检测业务操作";
        };
    }

    private static Map<String, Object> buildParameters(String name) {
        var props = new LinkedHashMap<String, Object>();
        List<String> required;
        switch (name) {
            case "list_upload_batches" -> {
                props.put("awaitingDispatch", Map.of("type", "boolean", "default", false));
                props.put("approvalStatus", Map.of("type", "string", "enum", List.of("ALL", "DRAFT", "PENDING", "APPROVED", "REJECTED"), "default", "ALL"));
                props.put("keyword", Map.of("type", "string", "maxLength", 80));
                props.put("page", integerSchema(1, 10000, 1));
                props.put("size", integerSchema(1, 100, 20));
                required = List.of();
            }
            case "manage_upload_batch" -> {
                props.put("action", Map.of("type", "string", "enum", List.of("SUBMIT", "APPROVE", "REJECT")));
                props.put("taskRef", Map.of("type", "string", "minLength", 1, "maxLength", 128, "description", "SC 短号或 taskId"));
                props.put("reason", Map.of("type", "string", "maxLength", 500, "description", "退回时必填"));
                required = List.of("action", "taskRef");
            }
            case "dispatch_detection_task" -> {
                props.put("uploadTaskRef", Map.of("type", "string", "minLength", 1, "maxLength", 128, "description", "SC 短号或 taskId"));
                props.put("assignee", Map.of("type", "string", "minLength", 1, "maxLength", 64));
                props.put("remark", Map.of("type", "string", "maxLength", 300));
                required = List.of("uploadTaskRef", "assignee");
            }
            case "operate_detection_task" -> {
                props.put("action", Map.of("type", "string", "enum", List.of("START", "RETRY", "REASSIGN")));
                props.put("taskRef", Map.of("type", "string", "minLength", 1, "maxLength", 128, "description", "JC 短号或 taskId"));
                props.put("assignee", Map.of("type", "string", "maxLength", 64));
                props.put("modelId", Map.of("type", "integer", "minimum", 1, "maximum", 2147483647));
                props.put("threshold", Map.of("type", "number", "minimum", 0, "maximum", 1));
                required = List.of("action", "taskRef");
            }
            case "assign_quality_review" -> {
                props.put("taskRef", Map.of("type", "string", "minLength", 1, "maxLength", 128, "description", "JC 短号或 taskId"));
                props.put("assignee", Map.of("type", "string", "minLength", 1, "maxLength", 64));
                props.put("qualityStation", Map.of("type", "string", "maxLength", 64));
                props.put("dueAt", Map.of("type", "string", "maxLength", 32));
                props.put("remark", Map.of("type", "string", "maxLength", 300));
                required = List.of("taskRef", "assignee");
            }
            case "submit_quality_stage" -> {
                props.put("stage", Map.of("type", "string", "enum", List.of("REVIEW", "DISPOSITION", "REWORK")));
                props.put("taskRef", Map.of("type", "string", "minLength", 1, "maxLength", 128, "description", "JC/FJ 短号或 taskId"));
                props.put("conclusion", Map.of("type", "string", "enum", List.of("PASS", "CONFIRMED_DEFECT", "FALSE_POSITIVE", "NEEDS_RECHECK")));
                props.put("dispositionAction", Map.of("type", "string", "enum", List.of("RELEASE", "REWORK", "SCRAP", "ARCHIVE")));
                props.put("reworkResult", Map.of("type", "string", "enum", List.of("FIXED", "SCRAPPED", "RECHECK_NEEDED")));
                props.put("confirmedDefectCount", Map.of("type", "integer", "minimum", 0, "maximum", 100000));
                props.put("falsePositiveCount", Map.of("type", "integer", "minimum", 0, "maximum", 100000));
                props.put("recheckRequired", Map.of("type", "boolean"));
                props.put("remark", Map.of("type", "string", "maxLength", 500));
                required = List.of("stage", "taskRef");
            }
            case "list_work_unit_applications" -> {
                props.put("keyword", Map.of("type", "string", "maxLength", 80));
                props.put("page", integerSchema(1, 10000, 1));
                props.put("size", integerSchema(1, 50, 20));
                required = List.of();
            }
            case "apply_work_unit" -> {
                props.put("imageCount", Map.of("type", "integer", "minimum", 1, "maximum", 10000));
                props.put("modelVersion", Map.of("type", "string", "maxLength", 64));
                props.put("remark", Map.of("type", "string", "maxLength", 300));
                required = List.of("imageCount");
            }
            case "handle_work_unit_application" -> {
                props.put("workUnitId", Map.of("type", "string", "minLength", 1, "maxLength", 128));
                props.put("action", Map.of("type", "string", "enum", List.of("APPROVE", "REJECT", "WITHDRAW")));
                props.put("uploadTaskRef", Map.of("type", "string", "maxLength", 128));
                props.put("reason", Map.of("type", "string", "maxLength", 300));
                required = List.of("workUnitId", "action");
            }
            case "list_duplicate_tickets" -> required = List.of();
            case "resolve_duplicate_ticket" -> {
                props.put("ticketId", Map.of("type", "string", "minLength", 1, "maxLength", 128));
                props.put("resolution", Map.of("type", "string", "enum", List.of("KEEP_LEFT", "KEEP_RIGHT", "KEEP_BOTH", "IGNORE")));
                props.put("comparisonResult", Map.of("type", "string", "maxLength", 500));
                required = List.of("ticketId", "resolution");
            }
            case "get_dashboard_overview" -> {
                props.put("timeRange", Map.of("type", "string", "enum", List.of("week", "month", "year"), "default", "month"));
                required = List.of();
            }
            default -> required = List.of();
        }
        return schema(props, required);
    }

    @Override
    public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        return Mono.fromCallable(() -> {
            if (api == null) throw new IllegalStateException("检测业务执行门面未启用");
            Map<String, Object> input = param.getInput() == null ? Map.of() : param.getInput();
            checkAllowedKeys(parameters, input);
            Object data = switch (name) {
                case "list_upload_batches" -> api.listUploadBatches(actor, optionalBoolean(input, "awaitingDispatch", false),
                        option(input, "approvalStatus", "ALL"), optionalString(input, "keyword", ""),
                        number(input, "page", 1), number(input, "size", 20));
                case "manage_upload_batch" -> switch (string(input, "action")) {
                    case "SUBMIT" -> api.submitUploadBatch(actor, string(input, "taskRef"));
                    case "APPROVE", "REJECT" -> api.reviewUploadBatch(actor, string(input, "taskRef"),
                            string(input, "action"), optionalString(input, "reason", null));
                    default -> throw new IllegalArgumentException("不支持的批次操作类型");
                };
                case "dispatch_detection_task" -> api.dispatchDetectionTask(actor, string(input, "uploadTaskRef"),
                        string(input, "assignee"), optionalString(input, "remark", null));
                case "operate_detection_task" -> switch (string(input, "action")) {
                    case "START" -> api.startDetectionTask(actor, string(input, "taskRef"),
                            optionalInteger(input, "modelId", 1, Integer.MAX_VALUE), optionalBigDecimal(input, "threshold", 0.0, 1.0));
                    case "RETRY" -> api.retryDetectionTask(actor, string(input, "taskRef"));
                    case "REASSIGN" -> api.reassignDetectionTask(actor, string(input, "taskRef"), string(input, "assignee"));
                    default -> throw new IllegalArgumentException("不支持的检测任务操作类型");
                };
                case "assign_quality_review" -> api.assignQualityReview(actor, string(input, "taskRef"),
                        string(input, "assignee"), optionalString(input, "qualityStation", null),
                        optionalString(input, "dueAt", null), optionalString(input, "remark", null));
                case "submit_quality_stage" -> switch (string(input, "stage")) {
                    case "REVIEW" -> api.submitQualityReview(actor, string(input, "taskRef"), string(input, "conclusion"),
                            null, optionalInteger(input, "confirmedDefectCount", 0, 100000),
                            optionalInteger(input, "falsePositiveCount", 0, 100000), optionalString(input, "remark", null));
                    case "DISPOSITION" -> api.submitQualityDisposition(actor, string(input, "taskRef"),
                            string(input, "dispositionAction"), optionalNullableBoolean(input, "recheckRequired"),
                            optionalString(input, "remark", null));
                    case "REWORK" -> api.submitReworkResult(actor, string(input, "taskRef"),
                            optionalString(input, "reworkResult", "FIXED"), optionalNullableBoolean(input, "recheckRequired"),
                            optionalString(input, "remark", null));
                    default -> throw new IllegalArgumentException("不支持的质量环节类型");
                };
                case "list_work_unit_applications" -> api.listWorkUnitApplications(actor, number(input, "page", 1),
                        number(input, "size", 20), optionalString(input, "keyword", ""));
                case "apply_work_unit" -> api.applyWorkUnit(actor, intInRange(input, "imageCount", 1, 10000),
                        optionalString(input, "modelVersion", null), optionalString(input, "remark", null));
                case "handle_work_unit_application" -> api.handleWorkUnitApplication(actor, string(input, "workUnitId"),
                        string(input, "action"), optionalString(input, "uploadTaskRef", null), optionalString(input, "reason", null));
                case "list_duplicate_tickets" -> api.listDuplicateTickets(actor);
                case "resolve_duplicate_ticket" -> api.resolveDuplicateTicket(actor, string(input, "ticketId"),
                        string(input, "resolution"), optionalString(input, "comparisonResult", ""));
                case "get_dashboard_overview" -> api.getDashboardOverview(actor, optionalString(input, "timeRange", "month"));
                default -> throw new SecurityException("工具未授权");
            };
            return ok(json, name, data, isReadOnly(), "已读取最新业务数据", "检测业务操作已执行完成并写入审计日志");
        }).subscribeOn(Schedulers.boundedElastic()).timeout(isReadOnly() ? Duration.ofSeconds(25) : Duration.ofSeconds(180))
                .onErrorResume(error -> Mono.just(ToolResultBlock.error(
                        error instanceof SecurityException || error instanceof org.springframework.security.access.AccessDeniedException ? "当前账号无权执行该检测业务操作"
                                : error instanceof DetectionAssignmentApi.IndependentReviewerRequired || error instanceof com.ruanzhu.doorhandle.common.BusinessException || error instanceof IllegalArgumentException ? error.getMessage()
                                : "检测业务操作未能完成，请核对最新任务状态后重试")));
    }
}
