package com.ruanzhu.doorhandle.module.ai.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.contracts.agent.*;
import com.ruanzhu.doorhandle.module.ai.agent.RoleAgentCatalog;
import io.agentscope.core.tool.ToolCallParam;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class BusinessToolkitFactoryTest {
    private final DetectionAgentReadApi detection = mock(DetectionAgentReadApi.class);
    private final ResourceAgentReadApi resources = mock(ResourceAgentReadApi.class);
    private final ModelAgentReadApi models = mock(ModelAgentReadApi.class);
    private final BusinessToolkitFactory factory = new BusinessToolkitFactory(detection, resources, models,
            new ObjectMapper().findAndRegisterModules());
    private final AgentActor employee = new AgentActor(1, "alice", AgentActor.Role.INSPECTOR);
    private final AgentActor supervisor = new AgentActor(2, "boss", AgentActor.Role.SUPERVISOR);

    @Test void personnelCountsUseTheRequestActorAndHaveNoCallerSuppliedScope() {
        for (var actor : List.of(supervisor, employee)) {
            var owners = RoleAgentCatalog.specialists(actor).stream()
                    .filter(def -> def.tools().contains("get_employee_counts")).toList();
            assertThat(owners).hasSize(1);
            var tool = factory.create(actor, owners.get(0)).getTool("get_employee_counts");
            assertThat(tool.getParameters().get("properties")).isEqualTo(Map.of());
            when(resources.employeeCounts(actor)).thenReturn(new ResourceAgentReadApi.EmployeeCounts(9, 7, 0, 2));
            var result = tool.callAsync(ToolCallParam.builder().input(Map.of()).build()).block();
            assertThat(result.getOutput().toString()).contains("get_employee_counts", "vacation", "resigned");
            tool.callAsync(ToolCallParam.builder().input(Map.of("userId", 1)).build()).block();
            verify(resources, times(1)).employeeCounts(actor);
        }
    }
    @Test void nameLookupUsesTheAuthenticatedActorAndRequiresAnExplicitName() {
        for (var actor : List.of(supervisor, employee)) {
            var owner = RoleAgentCatalog.specialists(actor).stream()
                    .filter(def -> def.tools().contains("find_employees_by_name")).findFirst().orElseThrow();
            var tool = factory.create(actor, owner).getTool("find_employees_by_name");
            assertThat(tool.getParameters().get("required")).isEqualTo(List.of("name"));
            when(resources.employeesByName(actor, "张三", 1)).thenReturn(new ResourceAgentReadApi.EmployeeMatches(List.of(), 0, 1, 10));
            var result = tool.callAsync(ToolCallParam.builder().input(Map.of("name", "张三")).build()).block();
            assertThat(result.getOutput().toString()).contains("records", "total");
            for (Map<String,Object> input : List.<Map<String,Object>>of(Map.of(), Map.of("name", "张三", "role", "SUPERVISOR"))) {
                tool.callAsync(ToolCallParam.builder().input(input).build()).block();
            }
            verify(resources).employeesByName(actor, "张三", 1);
        }
        verifyNoMoreInteractions(resources);
    }
    @Test void employeeDirectoryListingSupportsRoleAndStatusFiltersAndLocalizesChineseLabels() {
        for (var actor : List.of(supervisor, employee)) {
            var owners = RoleAgentCatalog.specialists(actor).stream()
                    .filter(def -> def.tools().contains("list_employees")).toList();
            assertThat(owners).hasSize(1);
            var tool = factory.create(actor, owners.get(0)).getTool("list_employees");
            assertThat(tool.isReadOnly()).isTrue();
            assertThat(tool.getParameters()).containsEntry("additionalProperties", false);
            var query = new ResourceAgentReadApi.EmployeeQuery("COLLECTION", "ACTIVE", 1, 50);
            when(resources.employees(actor, query)).thenReturn(new ResourceAgentReadApi.EmployeeMatches(
                    List.of(new ResourceAgentReadApi.EmployeeSummary("王采集", "COL-001", "采集一组", "COLLECTION", "ACTIVE", "2025-03-01")),
                    1, 1, 50));
            var result = tool.callAsync(ToolCallParam.builder()
                    .input(Map.of("employeeType", "COLLECTION", "status", "ACTIVE")).build()).block();
            assertThat(result.getOutput().toString())
                    .contains("list_employees", "王采集", "COL-001", "采集", "在岗")
                    .doesNotContain("\"COLLECTION\"", "\"ACTIVE\"");
            for (var invalid : List.<Map<String, Object>>of(
                    Map.of("employeeType", "HACKER"),
                    Map.of("status", "UNKNOWN"),
                    Map.of("size", 101),
                    Map.of("employeeType", "COLLECTION", "userId", 2))) {
                var err = tool.callAsync(ToolCallParam.builder().input(invalid).build()).block();
                assertThat(err.getState()).isEqualTo(io.agentscope.core.message.ToolResultState.ERROR);
            }
            verify(resources, times(1)).employees(actor, query);
        }
        verifyNoMoreInteractions(resources);
    }
    @Test void allEightToolkitsHaveExactWhitelistsAndAreReadOnly() {
        for (var actor : List.of(employee, supervisor)) {
            for (var definition : RoleAgentCatalog.specialists(actor)) {
                var toolkit = factory.create(actor, definition);
                assertThat(toolkit.getToolNames()).containsExactlyInAnyOrderElementsOf(definition.tools());
                for (String name : toolkit.getToolNames()) assertThat(toolkit.getTool(name).isReadOnly()).isTrue();
            }
        }
        assertThatThrownBy(() -> factory.create(employee, RoleAgentCatalog.specialists(supervisor).get(1)))
                .isInstanceOf(SecurityException.class);
    }
    @Test void asyncToolsKeepServerBoundIdentityAndRejectSpoofedIdentity() {
        when(detection.tasks(employee, 1, 20, false)).thenReturn(new DetectionAgentReadApi.TaskPage(List.of(), 0, 1, 20));
        var tool = factory.create(employee, RoleAgentCatalog.specialists(employee).get(0)).getTool("get_my_detection_tasks");
        tool.callAsync(ToolCallParam.builder().input(Map.of()).build()).block();
        verify(detection).tasks(employee, 1, 20, false);
        clearInvocations(detection);
        tool.callAsync(ToolCallParam.builder().input(Map.of("userId", 2, "role", "SUPERVISOR")).build()).block();
        verifyNoInteractions(detection);
    }
    @Test void invalidPagingNeverReachesTheDatabaseFacade() {
        var tool = factory.create(employee, RoleAgentCatalog.specialists(employee).get(0)).getTool("get_my_detection_tasks");
        for (Object value : List.of(0, -1, 1.5, 10001, "1")) {
            tool.callAsync(ToolCallParam.builder().input(Map.of("page", value)).build()).block();
        }
        verifyNoInteractions(detection);
    }
    @Test void toolErrorsDoNotExposeInternalExceptionDetails() {
        when(detection.tasks(employee, 1, 20, false)).thenThrow(new IllegalStateException("jdbc:secret-password"));
        var tool = factory.create(employee, RoleAgentCatalog.specialists(employee).get(0)).getTool("get_my_detection_tasks");
        var result = tool.callAsync(ToolCallParam.builder().input(Map.of()).build()).block();
        assertThat(result.getOutput().toString()).doesNotContain("secret-password");
    }
    @Test void alertToolsBindSupervisorAndExposeStrictSchemasWithSafeDefaults() {
        var definition=RoleAgentCatalog.specialists(supervisor).stream().filter(d->d.id().equals("resource-management")).findFirst().orElseThrow();
        var toolkit=factory.create(supervisor,definition);
        var tool=toolkit.getTool("list_device_alerts");
        when(resources.alerts(eq(supervisor),any())).thenReturn(new ResourceAgentReadApi.AlertPage(List.of(),null,false,java.time.LocalDateTime.now()));
        var result=tool.callAsync(ToolCallParam.builder().input(Map.of()).build()).block();
        assertThat(result.getOutput().toString()).contains("list_device_alerts","queriedAt").doesNotContain("runtimeSnapshot");
        verify(resources).alerts(supervisor,new ResourceAgentReadApi.AlertQuery("OPEN","ALL",null,null,20));
        tool.callAsync(ToolCallParam.builder().input(Map.of("status","ALL","level","CRITICAL","deviceId","9","beforeId","9223372036854775807","size",5)).build()).block();
        verify(resources).alerts(supervisor,new ResourceAgentReadApi.AlertQuery("ALL","CRITICAL","9","9223372036854775807",5));
        assertThat(tool.isReadOnly()).isTrue();assertThat(toolkit.getTool("get_device_alert").isReadOnly()).isTrue();
        assertThat(tool.getParameters()).containsEntry("additionalProperties",false);
        assertThat(RoleAgentCatalog.specialists(employee)).allSatisfy(d->assertThat(d.tools()).doesNotContain("list_device_alerts","get_device_alert"));
    }
    @Test void malformedAlertFiltersAndSpoofedIdentityNeverReachResourceFacade() {
        var definition=RoleAgentCatalog.specialists(supervisor).stream().filter(d->d.id().equals("resource-management")).findFirst().orElseThrow();
        var toolkit=factory.create(supervisor,definition);var list=toolkit.getTool("list_device_alerts");
        for(var input:List.<Map<String,Object>>of(Map.of("status","open"),Map.of("level","ALARM"),Map.of("deviceId",9),Map.of("beforeId","01"),
                Map.of("beforeId","9223372036854775808"),Map.of("beforeId",1.5),Map.of("page",2),Map.of("size",101),Map.of("userId",8),Map.of("role","SUPERVISOR"))) {
            var result=list.callAsync(ToolCallParam.builder().input(input).build()).block();
            assertThat(result.getState()).isEqualTo(io.agentscope.core.message.ToolResultState.ERROR);
        }
        for(Object id:List.of(7,"0","01","ALERT-code","9223372036854775808","../secret")) {
            var result=toolkit.getTool("get_device_alert").callAsync(ToolCallParam.builder().input(Map.of("alertId",id)).build()).block();
            assertThat(result.getState()).isEqualTo(io.agentscope.core.message.ToolResultState.ERROR);
        }
        verifyNoInteractions(resources);
    }
    @Test void alertDetailUsesPrimaryKeyAndDoesNotExposeDatabaseErrorBodies() {
        var definition=RoleAgentCatalog.specialists(supervisor).stream().filter(d->d.id().equals("resource-management")).findFirst().orElseThrow();
        var tool=factory.create(supervisor,definition).getTool("get_device_alert");
        when(resources.alert(supervisor,7)).thenReturn(new ResourceAgentReadApi.AlertView("7","ALERT-CODE",null,"LINE-A","CAPTURE_EXCEPTION","MAJOR","OPEN",null,null));
        assertThat(tool.callAsync(ToolCallParam.builder().input(Map.of("alertId","7")).build()).block().getOutput().toString())
                .contains("ALERT-CODE", "采集异常", "重要", "未处理")
                .doesNotContain("\"CAPTURE_EXCEPTION\"", "\"MAJOR\"", "\"OPEN\"");
        verify(resources).alert(supervisor,7);
        when(resources.alert(supervisor,7)).thenThrow(new IllegalStateException("jdbc:PRIVATE_DATABASE_PASSWORD"));
        assertThat(tool.callAsync(ToolCallParam.builder().input(Map.of("alertId","7")).build()).block().getOutput().toString()).doesNotContain("PRIVATE_DATABASE_PASSWORD");
    }
    @Test void detectionModelOperationsUseStrictPrimaryKeyAndNeverRegisterWritesOrEmployeeAccess(){
        var definition=RoleAgentCatalog.specialists(supervisor).stream().filter(d->d.id().equals("model-ops")).findFirst().orElseThrow();
        var toolkit=factory.create(supervisor,definition);var tool=toolkit.getTool("get_model_operations");
        assertThat(toolkit.getToolNames()).containsExactlyInAnyOrder("list_models","get_model_operations");
        assertThat(tool.isReadOnly()).isTrue();assertThat(tool.getParameters()).containsEntry("additionalProperties",false);
        assertThat(RoleAgentCatalog.specialists(employee)).allSatisfy(d->assertThat(d.tools()).doesNotContain("get_model_operations"));
        for(var input:List.<Map<String,Object>>of(Map.of(),Map.of("modelId",7),Map.of("modelId","0"),Map.of("modelId","01"),
                Map.of("modelId","2147483648"),Map.of("modelId","../7"),Map.of("modelId","7","userId",8),Map.of("modelId","7","publish",true))) {
            var result=tool.callAsync(ToolCallParam.builder().input(input).build()).block();
            assertThat(result.getState()).isEqualTo(io.agentscope.core.message.ToolResultState.ERROR);
        }
        verifyNoInteractions(models);
        var record=new ModelAgentReadApi.Operations(new ModelAgentReadApi.ModelView(7,"六类检测","v2","PUBLISHED",true),null,null,
                new ModelAgentReadApi.Evaluation(null,null,null,null,null,null),new ModelAgentReadApi.Rollout("CANARY",0,null,null),
                new ModelAgentReadApi.Usage(0,null,null),java.time.LocalDateTime.now(),List.of());
        when(models.operations(supervisor,7)).thenReturn(record);
        var result=tool.callAsync(ToolCallParam.builder().input(Map.of("modelId","7")).build()).block();
        assertThat(result.getOutput().toString()).contains("get_model_operations","configuredPercent","六类检测");verify(models).operations(supervisor,7);
        when(models.operations(supervisor,7)).thenThrow(new IllegalStateException("PRIVATE_MODEL_PATH"));
        assertThat(tool.callAsync(ToolCallParam.builder().input(Map.of("modelId","7")).build()).block().getOutput().toString()).doesNotContain("PRIVATE_MODEL_PATH");
    }
    @Test void taskReadToolsLocalizeStatusesToChinese() {
        var definition = RoleAgentCatalog.specialists(supervisor).stream()
                .filter(d -> d.id().equals("detection-quality")).findFirst().orElseThrow();
        var toolkit = factory.create(supervisor, definition);
        var sample = new DetectionAgentReadApi.TaskView(
                "det_folder_25aaef8089e041e3ad9e6294e7781f3d",
                "COMPLETED", "REVIEWING", "CAM-003", 11, 11, 2,
                "REVIEWED", "DEFECT_CONFIRMED", null,
                "JC-346", "SC-346", "JC-346", "FJ-346",
                false, "CJ-346", "DET-001（张三）", "SUP-001");
        when(detection.task(supervisor, "JC-346")).thenReturn(sample);
        var detailOut = toolkit.getTool("get_task_detail")
                .callAsync(ToolCallParam.builder().input(Map.of("taskId", "JC-346")).build())
                .block().getOutput().toString();
        assertThat(detailOut).contains("检测完成", "复检中", "已复检", "确认存在缺陷", "CJ-346", "DET-001（张三）")
                .doesNotContain("COMPLETED", "REVIEWING", "REVIEWED", "DEFECT_CONFIRMED");

        var ready = new DetectionAgentReadApi.TaskView(
                "det_ready_1", "READY", "PENDING_DETECTION", "CAM-003", 11, 0, 0,
                "PENDING", null, null, "JC-346", "SC-346", "JC-346", null,
                false, "CJ-346", "DET-001（张三）", null);
        when(detection.tasks(supervisor, 1, 20, false))
                .thenReturn(new DetectionAgentReadApi.TaskPage(List.of(ready), 1, 1, 20));
        var listOut = toolkit.getTool("search_detection_tasks")
                .callAsync(ToolCallParam.builder().input(Map.of("page", 1, "size", 20)).build())
                .block().getOutput().toString();
        assertThat(listOut).contains("检测中", "待检测", "待复检")
                .doesNotContain("READY", "PENDING_DETECTION", "PENDING");
    }

    @Test void collectionDispatchProposalToolIsSupervisorOnlyValidatesInputsAndSurfacesBusinessRules() {
        var actions = mock(com.ruanzhu.doorhandle.module.ai.action.AgentActionService.class);
        when(actions.enabled()).thenReturn(true);
        when(actions.collectionDispatchEnabled()).thenReturn(true);
        var withActions = new BusinessToolkitFactory(detection, resources, models,
                new ObjectMapper().findAndRegisterModules(), actions);

        assertThat(RoleAgentCatalog.specialists(employee, true, false, false, false, false, true))
                .allSatisfy(def -> assertThat(def.tools()).doesNotContain("propose_collection_dispatch"));
        var resourceDef = RoleAgentCatalog.specialists(supervisor, true, false, false, false, false, true).stream()
                .filter(d -> d.id().equals("resource-management")).findFirst().orElseThrow();
        var tool = withActions.create(supervisor, resourceDef, "run-1").getTool("propose_collection_dispatch");
        assertThat(tool).isNotNull();
        assertThat(tool.isReadOnly()).isFalse();
        assertThat(tool.getParameters()).containsEntry("additionalProperties", false);

        var cmd = new CollectionDispatchApi.Command("COL-002", "CAM-001", "武汉市区采集", "武汉市", "武汉市区", 100, "NORMAL", null, null);
        var preview = new CollectionDispatchApi.Preview(
                new CollectionDispatchApi.Command("COL-002", "CAM-001", "武汉市区采集", "武汉市", "武汉市区", 100, "NORMAL", "", "", 21L, "陈二", "采集一组", 31L, "相机", null),
                new CollectionDispatchApi.Snapshot(21L, "COL-002", "陈二", "COLLECTION", "ACTIVE", "采集一组", 31L, "CAM-001", "NORMAL", "ONLINE"),
                "a".repeat(64));
        var pending = new com.ruanzhu.doorhandle.module.ai.action.AgentActionService.View(
                "act-col-1", "run-1", "session-1", "DISPATCH_COLLECTION_TASK", "PENDING", 1L,
                null, null, null, null, null, null, null, null, null, null, null, null, preview, null);
        when(actions.proposeCollectionDispatch(eq(supervisor), eq("run-1"), any(), eq(cmd))).thenReturn(pending);

        var okInput = new java.util.LinkedHashMap<String, Object>();
        okInput.put("employeeNumber", "COL-002");
        okInput.put("deviceCode", "CAM-001");
        okInput.put("targetCount", 100);
        okInput.put("title", "武汉市区采集");
        okInput.put("city", "武汉市");
        okInput.put("portLocation", "武汉市区");
        okInput.put("dueDate", null);
        var ok = tool.callAsync(ToolCallParam.builder().input(okInput).build()).block();
        assertThat(ok.getOutput().toString()).contains("DISPATCH_COLLECTION_TASK", "PENDING", "act-col-1");

        when(actions.proposeCollectionDispatch(eq(supervisor), eq("run-1"), any(), argThat(c -> c != null && "CAM-999".equals(c.deviceCode()))))
                .thenThrow(new CollectionDispatchApi.BusinessRuleViolation("所选图像采集设备 CAM-999 当前处于不可用状态（使用中）"));
        var ruleErr = tool.callAsync(ToolCallParam.builder()
                .input(Map.of("employeeNumber", "COL-002", "deviceCode", "CAM-999", "targetCount", 100)).build()).block();
        assertThat(ruleErr.getState()).isEqualTo(io.agentscope.core.message.ToolResultState.ERROR);
        assertThat(ruleErr.getOutput().toString()).contains("CAM-999", "使用中");

        var spoofed = tool.callAsync(ToolCallParam.builder()
                .input(Map.of("employeeNumber", "COL-002", "deviceCode", "CAM-001", "targetCount", 100, "userId", 99)).build()).block();
        assertThat(spoofed.getState()).isEqualTo(io.agentscope.core.message.ToolResultState.ERROR);
    }
}
