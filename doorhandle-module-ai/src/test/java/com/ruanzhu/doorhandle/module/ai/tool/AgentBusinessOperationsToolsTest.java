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

    private static String extractText(ToolResultBlock block) {
        return block.getOutput().stream().filter(TextBlock.class::isInstance).map(TextBlock.class::cast)
                .map(TextBlock::getText).reduce("", String::concat);
    }
}
