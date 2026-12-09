package com.ruanzhu.doorhandle.module.ai.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.contracts.agent.*;
import com.ruanzhu.doorhandle.module.ai.agent.RoleAgentCatalog;
import com.ruanzhu.doorhandle.module.ai.agent.RoleAgentFactory;
import com.ruanzhu.doorhandle.module.ai.config.AgentScopeProperties;
import com.ruanzhu.doorhandle.module.ai.journal.AgentJournal;
import com.ruanzhu.doorhandle.module.ai.journal.AgentJournalMiddleware;
import com.ruanzhu.doorhandle.module.ai.report.AgentReportGateway;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.Model;
import io.agentscope.core.tool.ToolCallParam;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Flux;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AgentBusinessOperationsToolsTest {
    @TempDir Path workspace;
    private final AgentActor supervisor = new AgentActor(19, "sup01", AgentActor.Role.SUPERVISOR);
    private final AgentActor employee = new AgentActor(20, "det01", AgentActor.Role.INSPECTOR);
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void supervisorCatalogRegistersDirectBusinessToolsWhileEmployeeRemainsScoped() {
        var resourceOps = mock(ResourceOperationsApi.class);
        var detectionOps = mock(DetectionOperationsApi.class);
        var reports = mock(AgentReportGateway.class);
        when(reports.draftsEnabled()).thenReturn(true);
        when(reports.workflowEnabled()).thenReturn(true);

        var toolkits = new BusinessToolkitFactory(
                mock(DetectionAgentReadApi.class),
                mock(ResourceAgentReadApi.class),
                mock(ModelAgentReadApi.class),
                json,
                null,
                reports);
        toolkits.setResourceOperations(resourceOps);
        toolkits.setDetectionOperations(detectionOps);

        var supDefs = RoleAgentCatalog.specialists(supervisor, false, true, true, false, false, false, true, true, true);
        var resDef = supDefs.stream().filter(d -> d.id().equals("resource-management")).findFirst().orElseThrow();
        assertThat(resDef.tools()).contains(
                "list_field_dispatches",
                "dispatch_collection_task",
                "dispatch_maintenance_task",
                "update_field_dispatch_status",
                "assign_device",
                "release_device",
                "update_device_status",
                "handle_device_alert",
                "update_employee_status");
        var dqDef = supDefs.stream().filter(d -> d.id().equals("detection-quality")).findFirst().orElseThrow();
        assertThat(dqDef.tools()).contains("list_upload_batches", "review_upload_batch", "dispatch_detection_task", "assign_quality_review");
        var repDef = supDefs.stream().filter(d -> d.id().equals("report-assistant")).findFirst().orElseThrow();
        assertThat(repDef.tools()).contains("submit_quality_report", "withdraw_quality_report", "decide_quality_report");

        var empDefs = RoleAgentCatalog.specialists(employee, false, true, true, false, false, false, true, true, true);
        assertThat(empDefs).allSatisfy(def -> assertThat(def.tools()).doesNotContain(
                "dispatch_collection_task", "dispatch_maintenance_task", "handle_device_alert",
                "review_upload_batch", "dispatch_detection_task", "assign_quality_review", "decide_quality_report"));
        var empReport = empDefs.stream().filter(d -> d.id().equals("report-assistant")).findFirst().orElseThrow();
        assertThat(empReport.tools()).contains("submit_quality_report", "withdraw_quality_report");
        assertThatThrownBy(() -> toolkits.create(employee, resDef, "run-1")).isInstanceOf(SecurityException.class);
    }

    @Test
    void supervisorDirectlyDispatchesCollectionAndHandlesAlertThroughHarness() {
        var resourceOps = mock(ResourceOperationsApi.class);
        var detectionOps = mock(DetectionOperationsApi.class);
        when(resourceOps.dispatchCollection(eq(supervisor), eq("COL-002"), isNull(), isNull(), eq("武汉市"), eq("武汉市区"), eq(100), eq("NORMAL"), isNull(), isNull()))
                .thenReturn(new ResourceOperationsApi.CollectionDispatchResult(
                        "CJ-009", 88L, "COL-002", "陈二", "CAM-001", "武汉市", "武汉市区", 100, "NORMAL", "", "ASSIGNED"));
        when(resourceOps.handleDeviceAlert(eq(supervisor), eq("ALERT-100"), eq("RESOLVE"), eq("现场已重启相机")))
                .thenReturn(new ResourceOperationsApi.DeviceAlertActionResult(
                        "12", "ALERT-100", "CAM-001", "RESOLVED", "sup01", "现场已重启相机"));

        var toolkits = new BusinessToolkitFactory(
                mock(DetectionAgentReadApi.class),
                mock(ResourceAgentReadApi.class),
                mock(ModelAgentReadApi.class),
                json);
        toolkits.setResourceOperations(resourceOps);
        toolkits.setDetectionOperations(detectionOps);

        var model = mock(Model.class);
        when(model.getModelName()).thenReturn("direct-business-fixture");
        var step = new AtomicInteger();
        when(model.stream(anyList(), anyList(), any())).thenAnswer(inv -> {
            ContentBlock block = switch (step.getAndIncrement()) {
                case 0 -> ToolUseBlock.builder().id("del-1").name("delegate_resource_management")
                        .input(Map.of("question", "给陈二（COL-002）派采集单，武汉市区100张，并解决告警ALERT-100"))
                        .content("{}").build();
                case 1 -> ToolUseBlock.builder().id("op-1").name("dispatch_collection_task")
                        .input(Map.of("employeeNumber", "COL-002", "city", "武汉市", "portLocation", "武汉市区", "targetCount", 100))
                        .content("{}").build();
                case 2 -> ToolUseBlock.builder().id("op-2").name("handle_device_alert")
                        .input(Map.of("alertRef", "ALERT-100", "action", "RESOLVE", "remark", "现场已重启相机"))
                        .content("{}").build();
                default -> TextBlock.builder().text("已为陈二派发采集单 CJ-009（绑定 CAM-001），并解决告警 ALERT-100。").build();
            };
            return Flux.just(ChatResponse.builder().content(List.of(block)).build());
        });

        var settings = new AgentScopeProperties();
        settings.setWorkspace(workspace.toString());
        var factory = new RoleAgentFactory(settings, toolkits, id -> model);
        var run = mock(AgentJournal.Run.class);
        when(run.id()).thenReturn("run-direct-1");
        var middleware = new AgentJournalMiddleware(run, supervisor, false, false, false);

        try (var agent = (io.agentscope.harness.agent.HarnessAgent) factory.create(supervisor, null, middleware)) {
            assertThat(agent.getToolkit().getTool("delegate_resource_management").isReadOnly()).isFalse();
            String reply = agent.call("给陈二派采集单并解决告警").block(Duration.ofSeconds(15)).getTextContent();
            assertThat(reply).contains("CJ-009").contains("ALERT-100");
        }
        verify(resourceOps).dispatchCollection(supervisor, "COL-002", null, null, "武汉市", "武汉市区", 100, "NORMAL", null, null);
        verify(resourceOps).handleDeviceAlert(supervisor, "ALERT-100", "RESOLVE", "现场已重启相机");
    }

    @Test
    void detectionOperationsToolsInvokeFacadeDirectly() {
        var detectionOps = mock(DetectionOperationsApi.class);
        when(detectionOps.dispatchDetectionTask(supervisor, "SC-005", "det01", null))
                .thenReturn(new DetectionOperationsApi.DetectionDispatchResult(
                        "det_folder_1", "JC-005", "SC-005", "det01", "李四", 20, "READY"));
        when(detectionOps.assignQualityReview(supervisor, "JC-005", "det02", null, null, "请加急复检"))
                .thenReturn(new DetectionOperationsApi.QualityReviewAssignResult(
                        "det_folder_1", "JC-005", "FJ-005", "det02", null, null, "PENDING_REVIEW"));

        var toolkits = new BusinessToolkitFactory(
                mock(DetectionAgentReadApi.class),
                mock(ResourceAgentReadApi.class),
                mock(ModelAgentReadApi.class),
                json);
        toolkits.setDetectionOperations(detectionOps);

        var dqDef = RoleAgentCatalog.specialists(supervisor, false, false, false, false, false, false, false, true, false)
                .stream().filter(d -> d.id().equals("detection-quality")).findFirst().orElseThrow();
        var tk = toolkits.create(supervisor, dqDef, "run-det-1");

        ToolResultBlock dispatchRes = tk.getTool("dispatch_detection_task")
                .callAsync(ToolCallParam.builder().input(Map.of("uploadTaskRef", "SC-005", "assignee", "det01")).build())
                .block(Duration.ofSeconds(5));
        assertThat(extractText(dispatchRes)).contains("JC-005").contains("\"businessExecuted\":true");

        ToolResultBlock reviewRes = tk.getTool("assign_quality_review")
                .callAsync(ToolCallParam.builder().input(Map.of("taskRef", "JC-005", "assignee", "det02", "remark", "请加急复检")).build())
                .block(Duration.ofSeconds(5));
        assertThat(extractText(reviewRes)).contains("FJ-005").contains("\"businessExecuted\":true");
    }

    @Test
    void fullParityCoversModelSystemResourceDetectionAndReportAcrossRoles() {
        var resourceOps = mock(ResourceOperationsApi.class);
        var detectionOps = mock(DetectionOperationsApi.class);
        var modelOps = mock(ModelOperationsApi.class);
        var systemOps = mock(SystemOperationsApi.class);
        var reports = mock(AgentReportGateway.class);
        when(reports.draftsEnabled()).thenReturn(true);
        when(reports.workflowEnabled()).thenReturn(true);

        when(modelOps.updateModelLifecycle(supervisor, 7, "SET_DEFAULT"))
                .thenReturn(new ModelOperationsApi.ModelActionResult(7, "yolov8-handle", "v2.1", "ACTIVE", true, "SET_DEFAULT", "已设为默认模型"));
        when(modelOps.configureModelRollout(supervisor, 7, "CANARY", 25, "B", 6))
                .thenReturn(Map.of("updated", true, "modelId", 7, "deploymentStrategy", "CANARY", "canaryPercent", 25));
        when(systemOps.createDepartment(supervisor, "质量复检部"))
                .thenReturn(Map.of("id", 5, "name", "质量复检部", "version", 0));
        when(systemOps.getPersonalProfile(employee))
                .thenReturn(Map.of("employeeNumber", "DET-001", "name", "李四", "status", "ACTIVE"));
        when(systemOps.submitProfileChangeRequest(employee, null, "13800138000", null, "更换手机号"))
                .thenReturn(Map.of("id", "req-1", "status", "PENDING"));
        when(resourceOps.createEmployee(supervisor, "赵六", "COL-009", "COLLECTION", "采集部", null, null, null, "ACTIVE"))
                .thenReturn(new ResourceOperationsApi.EmployeeProfileResult(99L, "COL-009", "赵六", "COLLECTION", "采集部", "ACTIVE", null, null));
        when(detectionOps.getDashboardOverview(employee, "week"))
                .thenReturn(Map.of("stats", Map.of("totalTasks", 12)));
        when(detectionOps.submitQualityReview(employee, "FJ-005", "PASS", "NONE", 0, 0, "核验无误"))
                .thenReturn(new DetectionOperationsApi.TaskActionResult("t-5", "FJ-005", "SUBMIT_QUALITY_REVIEW", "REVIEWED", "CONFIRMED", "复检结论已提交"));
        String sampleReportId = "qr-11111111-1111-1111-1111-111111111111";
        var revisedDetail = new QualityReportAgentApi.Detail(
                new QualityReportAgentApi.Summary(sampleReportId, "t-5", "复检报告", "DRAFT", 3, "det01", "JC-005"),
                "修订正文", Map.of(), null, null, "/reports/" + sampleReportId);
        when(reports.write(eq(employee), eq("run-rep1"), any(), eq("revise_quality_report"), eq(Map.of("reportId", sampleReportId, "expectedVersion", 2))))
                .thenReturn(revisedDetail);
        when(reports.audit(supervisor, sampleReportId))
                .thenReturn(List.of(Map.of("action", "SUBMIT")));

        var toolkits = new BusinessToolkitFactory(
                mock(DetectionAgentReadApi.class),
                mock(ResourceAgentReadApi.class),
                mock(ModelAgentReadApi.class),
                json,
                null,
                reports);
        toolkits.setResourceOperations(resourceOps);
        toolkits.setDetectionOperations(detectionOps);
        toolkits.setModelOperations(modelOps);
        toolkits.setSystemOperations(systemOps);

        var supDefs = RoleAgentCatalog.specialists(supervisor, false, true, true, false, false, false, true, true, true, true, true);
        var empDefs = RoleAgentCatalog.specialists(employee, false, true, true, false, false, false, true, true, true, true, true);

        // Supervisor has model-ops, system-admin, CRUD resource tools, full detection & report workflow
        var modelDef = supDefs.stream().filter(d -> d.id().equals("model-ops")).findFirst().orElseThrow();
        var sysDef = supDefs.stream().filter(d -> d.id().equals("system-admin")).findFirst().orElseThrow();
        var resDef = supDefs.stream().filter(d -> d.id().equals("resource-management")).findFirst().orElseThrow();
        var supReportDef = supDefs.stream().filter(d -> d.id().equals("report-assistant")).findFirst().orElseThrow();

        assertThat(modelDef.tools()).contains("update_model_lifecycle", "update_model_info", "record_model_evaluation", "configure_model_rollout");
        assertThat(sysDef.tools()).contains("list_departments", "create_department", "list_accounts", "bind_account_employee",
                "update_account_access", "list_profile_change_requests", "decide_profile_change_request", "list_operations_audit");
        assertThat(resDef.tools()).contains("create_employee", "update_employee", "delete_employee", "create_device", "update_device", "delete_device", "list_device_usage_records");
        assertThat(supReportDef.tools()).contains("get_report_audit_trail", "revise_quality_report", "decide_quality_report");

        // Employee gets full personal & authorized workflow tools, never supervisor-only tools
        var empPersonalDef = empDefs.stream().filter(d -> d.id().equals("personal-account")).findFirst().orElseThrow();
        var empQrDef = empDefs.stream().filter(d -> d.id().equals("quality-review")).findFirst().orElseThrow();
        var empPaDef = empDefs.stream().filter(d -> d.id().equals("personal-analytics")).findFirst().orElseThrow();
        var empRepDef = empDefs.stream().filter(d -> d.id().equals("report-assistant")).findFirst().orElseThrow();

        assertThat(empPersonalDef.tools()).contains("get_personal_profile", "submit_profile_change_request", "withdraw_profile_change_request", "list_operations_audit");
        assertThat(empQrDef.tools()).contains("submit_quality_review", "submit_quality_disposition", "submit_rework_result");
        assertThat(empPaDef.tools()).contains("get_dashboard_overview");
        assertThat(empRepDef.tools()).contains("get_report_audit_trail", "revise_quality_report");
        assertThat(empDefs).allSatisfy(def -> assertThat(def.tools()).doesNotContain(
                "create_department", "list_accounts", "update_account_access", "decide_profile_change_request",
                "update_model_lifecycle", "create_employee", "delete_employee", "create_device", "delete_device"));

        // RBAC enforcement: employee cannot instantiate supervisor system-admin or model-ops
        assertThatThrownBy(() -> toolkits.create(employee, sysDef, "run-rbac-1")).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> toolkits.create(employee, modelDef, "run-rbac-2")).isInstanceOf(SecurityException.class);

        // Execute tools across all 5 modules
        var modelTk = toolkits.create(supervisor, modelDef, "run-m1");
        assertThat(extractText(modelTk.getTool("update_model_lifecycle")
                .callAsync(ToolCallParam.builder().input(Map.of("modelId", 7, "action", "SET_DEFAULT")).build())
                .block(Duration.ofSeconds(5)))).contains("SET_DEFAULT").contains("\"businessExecuted\":true");
        assertThat(extractText(modelTk.getTool("configure_model_rollout")
                .callAsync(ToolCallParam.builder().input(Map.of("modelId", 7, "deploymentStrategy", "CANARY", "canaryPercent", 25, "abGroup", "B", "rollbackFromModelId", 6)).build())
                .block(Duration.ofSeconds(5)))).contains("CANARY").contains("\"businessExecuted\":true");

        var sysTk = toolkits.create(supervisor, sysDef, "run-s1");
        assertThat(extractText(sysTk.getTool("create_department")
                .callAsync(ToolCallParam.builder().input(Map.of("name", "质量复检部")).build())
                .block(Duration.ofSeconds(5)))).contains("质量复检部").contains("\"businessExecuted\":true");

        var resTk = toolkits.create(supervisor, resDef, "run-r1");
        assertThat(extractText(resTk.getTool("create_employee")
                .callAsync(ToolCallParam.builder().input(Map.of("name", "赵六", "employeeNumber", "COL-009", "employeeType", "COLLECTION", "department", "采集部")).build())
                .block(Duration.ofSeconds(5)))).contains("COL-009").contains("\"businessExecuted\":true");

        var empPersonalTk = toolkits.create(employee, empPersonalDef, "run-ep1");
        assertThat(empPersonalTk.getTool("get_personal_profile").isReadOnly()).isTrue();
        assertThat(extractText(empPersonalTk.getTool("get_personal_profile")
                .callAsync(ToolCallParam.builder().input(Map.of()).build())
                .block(Duration.ofSeconds(5)))).contains("DET-001").contains("\"businessExecuted\":false");
        assertThat(extractText(empPersonalTk.getTool("submit_profile_change_request")
                .callAsync(ToolCallParam.builder().input(Map.of("contact", "13800138000", "reason", "更换手机号")).build())
                .block(Duration.ofSeconds(5)))).contains("req-1").contains("\"businessExecuted\":true");

        var empQrTk = toolkits.create(employee, empQrDef, "run-qr1");
        assertThat(extractText(empQrTk.getTool("submit_quality_review")
                .callAsync(ToolCallParam.builder().input(Map.of("taskRef", "FJ-005", "conclusion", "PASS", "severityLevel", "NONE", "confirmedDefectCount", 0, "falsePositiveCount", 0, "remark", "核验无误")).build())
                .block(Duration.ofSeconds(5)))).contains("FJ-005").contains("\"businessExecuted\":true");

        var empPaTk = toolkits.create(employee, empPaDef, "run-pa1");
        assertThat(empPaTk.getTool("get_dashboard_overview").isReadOnly()).isTrue();
        assertThat(extractText(empPaTk.getTool("get_dashboard_overview")
                .callAsync(ToolCallParam.builder().input(Map.of("timeRange", "week")).build())
                .block(Duration.ofSeconds(5)))).contains("totalTasks").contains("\"businessExecuted\":false");

        var empRepTk = toolkits.create(employee, empRepDef, "run-rep1");
        assertThat(extractText(empRepTk.getTool("revise_quality_report")
                .callAsync(ToolCallParam.builder().input(Map.of("reportId", sampleReportId, "expectedVersion", 2)).build())
                .block(Duration.ofSeconds(5)))).contains("PRIVATE_DRAFT_SAVED");

        var supRepTk = toolkits.create(supervisor, supReportDef, "run-rep2");
        assertThat(extractText(supRepTk.getTool("get_report_audit_trail")
                .callAsync(ToolCallParam.builder().input(Map.of("reportId", sampleReportId)).build())
                .block(Duration.ofSeconds(5)))).contains("SUBMIT");
    }

    private static String extractText(ToolResultBlock block) {
        return block.getOutput().stream().filter(TextBlock.class::isInstance).map(TextBlock.class::cast)
                .map(TextBlock::getText).reduce("", String::concat);
    }
}
