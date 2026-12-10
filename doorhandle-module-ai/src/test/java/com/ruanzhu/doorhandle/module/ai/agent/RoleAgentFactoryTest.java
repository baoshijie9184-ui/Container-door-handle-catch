package com.ruanzhu.doorhandle.module.ai.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.contracts.agent.*;
import com.ruanzhu.doorhandle.module.ai.config.AgentScopeProperties;
import com.ruanzhu.doorhandle.module.ai.tool.BusinessToolkitFactory;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ModelRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.security.access.AccessDeniedException;
import java.nio.file.Path;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class RoleAgentFactoryTest {
    @TempDir Path workspace;
    private final AgentActor employee = new AgentActor(1, "alice", AgentActor.Role.INSPECTOR);
    private final AgentActor supervisor = new AgentActor(2, "boss", AgentActor.Role.SUPERVISOR);

    @Test void mainActuallyDelegatesThroughSpecialistToolkitToBusinessFacade() {
        var model = mock(Model.class);
        when(model.getModelName()).thenReturn("role-toolkit-test");
        var responses = new java.util.concurrent.atomic.AtomicInteger();
        when(model.stream(anyList(), anyList(), any())).thenAnswer(invocation -> {
            int step = responses.getAndIncrement();
            io.agentscope.core.message.ContentBlock content = switch (step) {
                case 0 -> io.agentscope.core.message.ToolUseBlock.builder().id("delegate-1")
                        .name("delegate_detection_task").input(java.util.Map.of("question", "查询本人检测任务"))
                        .content("{\"question\":\"查询本人检测任务\"}").build();
                case 1 -> io.agentscope.core.message.ToolUseBlock.builder().id("query-1")
                        .name("get_my_detection_tasks").input(java.util.Map.of()).build();
                default -> io.agentscope.core.message.TextBlock.builder().text("本人暂无检测任务").build();
            };
            return reactor.core.publisher.Flux.just(io.agentscope.core.model.ChatResponse.builder()
                    .id("response-" + step).content(java.util.List.of(content)).build());
        });
        ModelRegistry.register("role-toolkit-test", model);
        var properties = new AgentScopeProperties();
        properties.setModel("role-toolkit-test");
        properties.setWorkspace(workspace.toString());
        var detection = mock(DetectionAgentReadApi.class);
        when(detection.tasks(employee, 1, 20, false)).thenReturn(new DetectionAgentReadApi.TaskPage(java.util.List.of(), 0, 1, 20));
        var factory = new RoleAgentFactory(properties, new BusinessToolkitFactory(detection,
                mock(ResourceAgentReadApi.class), mock(ModelAgentReadApi.class), new ObjectMapper()));
        try (var main = (io.agentscope.harness.agent.HarnessAgent) factory.create(employee, null)) {
            var result = main.call("查询本人任务").block(java.time.Duration.ofSeconds(15));
            assertThat(result.getTextContent()).contains("暂无检测任务");
        }
        verify(detection).tasks(employee, 1, 20, false);
        assertThat(responses.get()).isEqualTo(4);
    }
    @Test void taskSpecificQueryUsesTaskFacadeWithoutSubstitutingCompanyMetrics() {
        for(var actor:java.util.List.of(employee,supervisor)) {
            String specialist=actor.supervisor()?"detection-quality":"detection-task";
            var model=mock(Model.class);when(model.getModelName()).thenReturn("task-detail-fixture");var step=new java.util.concurrent.atomic.AtomicInteger();
            when(model.stream(anyList(),anyList(),any())).thenAnswer(inv->{
                io.agentscope.core.message.ContentBlock block=switch(step.getAndIncrement()){
                    case 0->io.agentscope.core.message.ToolUseBlock.builder().id("delegate-task").name("delegate_"+specialist.replace('-','_')).input(java.util.Map.of("question","只读查询任务 det_abc 的状态和缺陷总数")).content("{\"question\":\"只读查询任务 det_abc 的状态和缺陷总数\"}").build();
                    case 1->io.agentscope.core.message.ToolUseBlock.builder().id("task-detail").name("get_task_detail").input(java.util.Map.of("taskId","det_abc")).content("{\"taskId\":\"det_abc\"}").build();
                    default->io.agentscope.core.message.TextBlock.builder().text("任务 det_abc 已完成，缺陷总数 3；未提供类别分布").build();
                };
                return reactor.core.publisher.Flux.just(io.agentscope.core.model.ChatResponse.builder().content(java.util.List.of(block)).build());
            });
            var detection=mock(DetectionAgentReadApi.class);when(detection.task(actor,"det_abc")).thenReturn(new DetectionAgentReadApi.TaskView("det_abc","COMPLETED","PENDING_REVIEW","camera-1",1,1,3,"PENDING",null,null));
            var settings=new AgentScopeProperties();settings.setWorkspace(workspace.toString());var toolkit=new BusinessToolkitFactory(detection,mock(ResourceAgentReadApi.class),mock(ModelAgentReadApi.class),new ObjectMapper());
            try(var main=(io.agentscope.harness.agent.HarnessAgent)new RoleAgentFactory(settings,toolkit,id->model).create(actor,null)){
                var delegate=main.getToolkit().getTool("delegate_"+specialist.replace('-','_'));assertThat(delegate.getDescription()).contains("get_task_detail");
                assertThat(main.call("只读查询 det_abc 的状态和缺陷总数").block(java.time.Duration.ofSeconds(15)).getTextContent()).contains("缺陷总数 3");
            }
            verify(detection).task(actor,"det_abc");verify(detection,never()).metrics(any(),anyInt());verifyNoMoreInteractions(detection);
        }
    }

    @Test void supervisorProposalRunsThroughAgentScopeButStaffCannotRegisterIt() {
        var actions=mock(com.ruanzhu.doorhandle.module.ai.action.AgentActionService.class);
        when(actions.enabled()).thenReturn(true);
        var command=new DetectionAssignmentApi.Command("task-1","站点A","alice",null,null);
        var pending=new com.ruanzhu.doorhandle.module.ai.action.AgentActionService.View("action-1","run-1","session-1","ASSIGN_QUALITY_TASK","PENDING",1,command,new DetectionAssignmentApi.Values(null,null,null,null,"DETECTED"),null,null,null,null);
        when(actions.propose(eq(supervisor),eq("run-1"),eq("proposal-1"),eq(command))).thenReturn(pending);
        var model=mock(Model.class);when(model.getModelName()).thenReturn("proposal-fixture");
        var step=new java.util.concurrent.atomic.AtomicInteger();
        when(model.stream(anyList(),anyList(),any())).thenAnswer(inv->{
            io.agentscope.core.message.ContentBlock block=switch(step.getAndIncrement()) {
                case 0->io.agentscope.core.message.ToolUseBlock.builder().id("delegate-1").name("delegate_detection_quality").input(java.util.Map.of("question","提出任务质检分配")).content("{\"question\":\"提出任务质检分配\"}").build();
                case 1->io.agentscope.core.message.ToolUseBlock.builder().id("proposal-1").name("propose_quality_assignment").input(java.util.Map.of("taskId","task-1","qualityStation","站点A","assignee","alice")).content("{\"taskId\":\"task-1\",\"qualityStation\":\"站点A\",\"assignee\":\"alice\"}").build();
                default->io.agentscope.core.message.TextBlock.builder().text("提议待确认，尚未分配").build();
            };
            return reactor.core.publisher.Flux.just(io.agentscope.core.model.ChatResponse.builder().content(java.util.List.of(block)).build());
        });
        var settings=new AgentScopeProperties();settings.setWorkspace(workspace.toString());
        var toolkit=new BusinessToolkitFactory(mock(DetectionAgentReadApi.class),mock(ResourceAgentReadApi.class),mock(ModelAgentReadApi.class),new ObjectMapper(),actions);
        var factory=new RoleAgentFactory(settings,toolkit,id->model);
        var run=mock(com.ruanzhu.doorhandle.module.ai.journal.AgentJournal.Run.class);when(run.id()).thenReturn("run-1");
        try(var agent=(io.agentscope.harness.agent.HarnessAgent)factory.create(supervisor,null,new com.ruanzhu.doorhandle.module.ai.journal.AgentJournalMiddleware(run,supervisor,true))) {
            assertThat(agent.call("将任务分配给员工").block(java.time.Duration.ofSeconds(10)).getTextContent()).contains("尚未分配");
        }
        verify(actions).propose(supervisor,"run-1","proposal-1",command);
        assertThat(factory.definitions(employee)).allSatisfy(def->assertThat(def.tools()).doesNotContain("propose_quality_assignment"));
        assertThatThrownBy(()->toolkit.create(employee,factory.definitions(supervisor).get(0),"run-1")).isInstanceOf(SecurityException.class);
    }

    @Test void supervisorCollectionDispatchRunsThroughResourceManagementAndEmployeeCannotRegisterIt() {
        var actions=mock(com.ruanzhu.doorhandle.module.ai.action.AgentActionService.class);
        when(actions.enabled()).thenReturn(true);
        when(actions.collectionDispatchEnabled()).thenReturn(true);
        var command=new CollectionDispatchApi.Command("COL-002","CAM-001","武汉市区采集","武汉市","武汉市区",100,"NORMAL",null,null);
        var preview=new CollectionDispatchApi.Preview(
                new CollectionDispatchApi.Command("COL-002","CAM-001","武汉市区采集","武汉市","武汉市区",100,"NORMAL","","",21L,"陈二","采集一组",31L,"相机",null),
                new CollectionDispatchApi.Snapshot(21L,"COL-002","陈二","COLLECTION","ACTIVE","采集一组",31L,"CAM-001","NORMAL","ONLINE"),
                "b".repeat(64));
        var pending=new com.ruanzhu.doorhandle.module.ai.action.AgentActionService.View(
                "col-action-1","run-col-1","session-1","DISPATCH_COLLECTION_TASK","PENDING",1,
                null,null,null,null,null,null,null,null,null,null,null,null,preview,null);
        when(actions.proposeCollectionDispatch(eq(supervisor),eq("run-col-1"),eq("col-call-1"),eq(command))).thenReturn(pending);
        var model=mock(Model.class);when(model.getModelName()).thenReturn("collection-dispatch-fixture");
        var step=new java.util.concurrent.atomic.AtomicInteger();
        when(model.stream(anyList(),anyList(),any())).thenAnswer(inv->{
            io.agentscope.core.message.ContentBlock block=switch(step.getAndIncrement()) {
                case 0->io.agentscope.core.message.ToolUseBlock.builder().id("delegate-res-1").name("delegate_resource_management").input(java.util.Map.of("question","给陈二派采集单，地点武汉市区，100张")).content("{\"question\":\"给陈二派采集单，地点武汉市区，100张\"}").build();
                case 1->io.agentscope.core.message.ToolUseBlock.builder().id("col-call-1").name("propose_collection_dispatch").input(java.util.Map.of("employeeNumber","COL-002","deviceCode","CAM-001","title","武汉市区采集","city","武汉市","portLocation","武汉市区","targetCount",100)).content("{\"employeeNumber\":\"COL-002\",\"deviceCode\":\"CAM-001\",\"title\":\"武汉市区采集\",\"city\":\"武汉市\",\"portLocation\":\"武汉市区\",\"targetCount\":100}").build();
                default->io.agentscope.core.message.TextBlock.builder().text("采集派单提议已保存，请主管在确认卡片核对后确认派单").build();
            };
            return reactor.core.publisher.Flux.just(io.agentscope.core.model.ChatResponse.builder().content(java.util.List.of(block)).build());
        });
        var settings=new AgentScopeProperties();settings.setWorkspace(workspace.toString());
        var toolkit=new BusinessToolkitFactory(mock(DetectionAgentReadApi.class),mock(ResourceAgentReadApi.class),mock(ModelAgentReadApi.class),new ObjectMapper(),actions);
        var factory=new RoleAgentFactory(settings,toolkit,id->model);
        var run=mock(com.ruanzhu.doorhandle.module.ai.journal.AgentJournal.Run.class);when(run.id()).thenReturn("run-col-1");
        try(var agent=(io.agentscope.harness.agent.HarnessAgent)factory.create(supervisor,null,new com.ruanzhu.doorhandle.module.ai.journal.AgentJournalMiddleware(run,supervisor,true))) {
            assertThat(agent.getToolkit().getTool("delegate_resource_management").isReadOnly()).isFalse();
            assertThat(agent.call("给陈二派采集单，地点武汉市区，100张").block(java.time.Duration.ofSeconds(10)).getTextContent()).contains("确认卡片");
        }
        verify(actions).proposeCollectionDispatch(supervisor,"run-col-1","col-call-1",command);
        verify(run,never()).event(eq("AUTHORIZATION_DENIED"),any());
        assertThat(factory.definitions(employee)).allSatisfy(def->assertThat(def.tools()).doesNotContain("propose_collection_dispatch"));
    }
    @Test void retryProposalUsesActualSdkAndRoleSpecificSpecialistWithoutExecutingDetection() {
        for(var actor:java.util.List.of(employee,supervisor)) {
            var actions=mock(com.ruanzhu.doorhandle.module.ai.action.AgentActionService.class);
            when(actions.enabled()).thenReturn(true);when(actions.retryEnabled()).thenReturn(true);
            var preview=new DetectionExecutionApi.RetryPreview("task-1","a".repeat(64),"FAILED","FAILED","dispatch-old",12,new java.math.BigDecimal("0.5"),2,"重置结果和复核状态");
            var pending=new com.ruanzhu.doorhandle.module.ai.action.AgentActionService.View("retry-1","run-1","session-1","RETRY_DETECTION","PENDING",1,null,null,null,null,null,null,preview,null);
            when(actions.proposeRetry(actor,"run-1","retry-call","task-1")).thenReturn(pending);
            var model=mock(Model.class);when(model.getModelName()).thenReturn("retry-fixture");var step=new java.util.concurrent.atomic.AtomicInteger();
            String specialist=actor.supervisor()?"detection-quality":"detection-task";
            when(model.stream(anyList(),anyList(),any())).thenAnswer(inv->{
                io.agentscope.core.message.ContentBlock block=switch(step.getAndIncrement()) {
                    case 0->io.agentscope.core.message.ToolUseBlock.builder().id("delegate-retry").name("delegate_"+specialist.replace('-','_')).input(java.util.Map.of("question","请为 task-1 提出重试，等待我确认")).content("{\"question\":\"请为 task-1 提出重试，等待我确认\"}").build();
                    case 1->io.agentscope.core.message.ToolUseBlock.builder().id("retry-call").name("propose_detection_retry").input(java.util.Map.of("taskId","task-1")).content("{\"taskId\":\"task-1\"}").build();
                    default->io.agentscope.core.message.TextBlock.builder().text("重试提议待确认，尚未派发检测").build();
                };
                return reactor.core.publisher.Flux.just(io.agentscope.core.model.ChatResponse.builder().content(java.util.List.of(block)).build());
            });
            var settings=new AgentScopeProperties();settings.setWorkspace(workspace.toString());
            var toolkit=new BusinessToolkitFactory(mock(DetectionAgentReadApi.class),mock(ResourceAgentReadApi.class),mock(ModelAgentReadApi.class),new ObjectMapper(),actions);
            var factory=new RoleAgentFactory(settings,toolkit,id->model);
            var run=mock(com.ruanzhu.doorhandle.module.ai.journal.AgentJournal.Run.class);when(run.id()).thenReturn("run-1");
            try(var main=(io.agentscope.harness.agent.HarnessAgent)factory.create(actor,null,new com.ruanzhu.doorhandle.module.ai.journal.AgentJournalMiddleware(run,actor,true))) {
                assertThat(main.getToolkit().getTool("delegate_"+specialist.replace('-','_')).isReadOnly()).isFalse();
                assertThat(main.call("请重试 task-1，先让我确认").block(java.time.Duration.ofSeconds(15)).getTextContent()).contains("尚未派发");
            }
            verify(actions).proposeRetry(actor,"run-1","retry-call","task-1");verify(actions,never()).decide(any(),any(),anyLong(),any());
            verify(run,never()).event(eq("AUTHORIZATION_DENIED"),any());
            assertThat(factory.definitions(actor).stream().filter(d->!d.id().equals(specialist)).flatMap(d->d.tools().stream())).doesNotContain("propose_detection_retry");
        }
    }
    private RoleAgentFactory factory() {
        var properties = new AgentScopeProperties();
        properties.setWorkspace(workspace.toString());
        return new RoleAgentFactory(properties, new BusinessToolkitFactory(mock(DetectionAgentReadApi.class),
                mock(ResourceAgentReadApi.class), mock(ModelAgentReadApi.class), new ObjectMapper()));
    }
    @Test void roleAndInternalAgentRequestsAreCheckedBeforeModelCreation() {
        var factory = factory();
        assertThat(factory.resolveMainId(employee, "doorhandle-assistant")).isEqualTo("employee-main");
        assertThat(factory.resolveMainId(supervisor, "supervisor-assistant")).isEqualTo("supervisor-main");
        assertThatThrownBy(() -> factory.create(employee, "supervisor-main")).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> factory.create(employee, "model-ops")).isInstanceOf(AccessDeniedException.class);
    }
    @Test void modelJudgedMemoryIsRecordedForTheRunAndOnlyAdvertisedWithTheRegistry() {
        var model=mock(Model.class);when(model.getModelName()).thenReturn("memory-fixture");var step=new java.util.concurrent.atomic.AtomicInteger();
        when(model.stream(anyList(),anyList(),any())).thenAnswer(inv->{
            io.agentscope.core.message.ContentBlock block=switch(step.getAndIncrement()){
                case 0->io.agentscope.core.message.ToolUseBlock.builder().id("memory-1").name(RoleAgentFactory.SAVE_MEMORY_TOOL).input(java.util.Map.of("content","用户希望验收资料默认导出为 PDF")).content("{\"content\":\"用户希望验收资料默认导出为 PDF\"}").build();
                default->io.agentscope.core.message.TextBlock.builder().text("已提交记忆提炼").build();
            };
            return reactor.core.publisher.Flux.just(io.agentscope.core.model.ChatResponse.builder().content(java.util.List.of(block)).build());
        });
        var settings=new AgentScopeProperties();settings.setWorkspace(workspace.toString());
        var factory=new RoleAgentFactory(settings,new BusinessToolkitFactory(mock(DetectionAgentReadApi.class),mock(ResourceAgentReadApi.class),mock(ModelAgentReadApi.class),new ObjectMapper()),id->model);
        var run=mock(com.ruanzhu.doorhandle.module.ai.journal.AgentJournal.Run.class);when(run.id()).thenReturn("run-mem");
        try(var agent=(io.agentscope.harness.agent.HarnessAgent)factory.create(employee,null,new com.ruanzhu.doorhandle.module.ai.journal.AgentJournalMiddleware(run,employee))){
            assertThat(agent.getToolkit().getToolNames()).doesNotContain(RoleAgentFactory.SAVE_MEMORY_TOOL);
        }
        var intents=new com.ruanzhu.doorhandle.module.ai.assistant.service.AgentMemoryIntents();factory.setMemoryIntents(intents);
        try(var agent=(io.agentscope.harness.agent.HarnessAgent)factory.create(employee,null,new com.ruanzhu.doorhandle.module.ai.journal.AgentJournalMiddleware(run,employee))){
            assertThat(agent.getToolkit().getToolNames()).contains(RoleAgentFactory.SAVE_MEMORY_TOOL);
            assertThat(agent.call("请记住我的验收资料默认导出为 PDF").block(java.time.Duration.ofSeconds(10)).getTextContent()).contains("已提交");
        }
        assertThat(intents.take("run-mem")).containsExactly("用户希望验收资料默认导出为 PDF");
        verify(run,never()).event(eq("AUTHORIZATION_DENIED"),any());
    }
    @Test void simpleRosterQueryCompletesInTheSameTurnThroughOneSpecialistTool() {
        var model=mock(Model.class);when(model.getModelName()).thenReturn("roster-fixture");var step=new java.util.concurrent.atomic.AtomicInteger();
        when(model.stream(anyList(),anyList(),any())).thenAnswer(inv->{
            io.agentscope.core.message.ContentBlock block=switch(step.getAndIncrement()){
                case 0->io.agentscope.core.message.ToolUseBlock.builder().id("delegate-roster").name("delegate_resource_management").input(java.util.Map.of("question","采集人员有哪些")).content("{\"question\":\"采集人员有哪些\"}").build();
                case 1->io.agentscope.core.message.ToolUseBlock.builder().id("roster").name("list_employees").input(java.util.Map.of("employeeType","COLLECTION","status","ALL")).content("{\"employeeType\":\"COLLECTION\",\"status\":\"ALL\"}").build();
                default->io.agentscope.core.message.TextBlock.builder().text("当前采集人员：陈二").build();
            };
            return reactor.core.publisher.Flux.just(io.agentscope.core.model.ChatResponse.builder().content(java.util.List.of(block)).build());
        });
        var resources=mock(ResourceAgentReadApi.class);
        when(resources.employees(eq(supervisor),any())).thenReturn(new ResourceAgentReadApi.EmployeeMatches(java.util.List.of(),0,1,50));
        var settings=new AgentScopeProperties();settings.setWorkspace(workspace.toString());
        var factory=new RoleAgentFactory(settings,new BusinessToolkitFactory(mock(DetectionAgentReadApi.class),resources,mock(ModelAgentReadApi.class),new ObjectMapper()),id->model);
        try(var agent=(io.agentscope.harness.agent.HarnessAgent)factory.create(supervisor,null)){
            assertThat(agent.call("采集人员有哪些").block(java.time.Duration.ofSeconds(10)).getTextContent()).contains("陈二");
        }
        verify(resources).employees(eq(supervisor),argThat(query->query.employeeType().equals("COLLECTION")));
        assertThat(step.get()).isEqualTo(4);
    }
    @Test void workbenchDirectModeCallsBusinessToolDirectlyInTwoModelSteps() {
        var model=mock(Model.class);when(model.getModelName()).thenReturn("direct-roster-fixture");var step=new java.util.concurrent.atomic.AtomicInteger();
        when(model.stream(anyList(),anyList(),any())).thenAnswer(inv->{
            io.agentscope.core.message.ContentBlock block=switch(step.getAndIncrement()){
                case 0->io.agentscope.core.message.ToolUseBlock.builder().id("direct-roster").name("list_employees").input(java.util.Map.of("employeeType","COLLECTION","status","ALL")).content("{\"employeeType\":\"COLLECTION\",\"status\":\"ALL\"}").build();
                default->io.agentscope.core.message.TextBlock.builder().text("当前采集人员：陈二").build();
            };
            return reactor.core.publisher.Flux.just(io.agentscope.core.model.ChatResponse.builder().content(java.util.List.of(block)).build());
        });
        var resources=mock(ResourceAgentReadApi.class);
        when(resources.employees(eq(supervisor),any())).thenReturn(new ResourceAgentReadApi.EmployeeMatches(java.util.List.of(),0,1,50));
        var settings=new AgentScopeProperties();settings.setWorkspace(workspace.toString());
        var factory=new RoleAgentFactory(settings,new BusinessToolkitFactory(mock(DetectionAgentReadApi.class),resources,mock(ModelAgentReadApi.class),new ObjectMapper()),id->model);
        var scope=mock(com.ruanzhu.doorhandle.module.ai.workbench.AgentWorkbenchService.Scope.class);
        when(scope.asyncDelegation()).thenReturn(false);
        when(scope.runId()).thenReturn("run-direct-1");
        when(scope.sdkSession()).thenReturn("sdk-direct-1");
        when(scope.prompt()).thenReturn("");
        when(scope.toolNames()).thenReturn(java.util.Set.of());
        var stateStore=mock(com.ruanzhu.doorhandle.module.ai.workbench.JdbcWorkbenchStateStore.class);
        when(stateStore.get(any(),any(),any(),any())).thenReturn(java.util.Optional.empty());
        when(stateStore.getVersioned(any(),any(),any(),any())).thenReturn(new io.agentscope.core.state.VersionedState<>(null,0));
        when(scope.stateStore()).thenReturn(stateStore);
        when(scope.awaitToolApproval(any(),any(),any(),any())).thenReturn(reactor.core.publisher.Mono.empty());
        when(scope.onAgent(any(),any(),any(),any())).thenAnswer(inv->((java.util.function.Function<io.agentscope.core.middleware.AgentInput,reactor.core.publisher.Flux<io.agentscope.core.event.AgentEvent>>)inv.getArgument(3)).apply(inv.getArgument(2)));
        when(scope.onReasoning(any(),any(),any(),any())).thenAnswer(inv->((java.util.function.Function<io.agentscope.core.middleware.ReasoningInput,reactor.core.publisher.Flux<io.agentscope.core.event.AgentEvent>>)inv.getArgument(3)).apply(inv.getArgument(2)));
        when(scope.onModelCall(any(),any(),any(),any())).thenAnswer(inv->((java.util.function.Function<io.agentscope.core.middleware.ModelCallInput,reactor.core.publisher.Flux<io.agentscope.core.event.AgentEvent>>)inv.getArgument(3)).apply(inv.getArgument(2)));
        when(scope.onActing(any(),any(),any(),any())).thenAnswer(inv->((java.util.function.Function<io.agentscope.core.middleware.ActingInput,reactor.core.publisher.Flux<io.agentscope.core.event.AgentEvent>>)inv.getArgument(3)).apply(inv.getArgument(2)));
        var run=mock(com.ruanzhu.doorhandle.module.ai.journal.AgentJournal.Run.class);when(run.id()).thenReturn("run-direct-1");
        try(var agent=(io.agentscope.harness.agent.HarnessAgent)factory.create(supervisor,null,new com.ruanzhu.doorhandle.module.ai.journal.AgentJournalMiddleware(run,supervisor),null,null,null,scope)){
            assertThat(agent.getToolkit().getToolNames()).contains("list_employees","get_task_detail")
                    .doesNotContain("delegate_resource_management","delegate_detection_quality");
            assertThat(agent.call("采集人员有哪些").block(java.time.Duration.ofSeconds(10)).getTextContent()).contains("陈二");
        }
        verify(resources).employees(eq(supervisor),argThat(query->query.employeeType().equals("COLLECTION")));
        verify(run,never()).event(eq("AUTHORIZATION_DENIED"),any());
        assertThat(step.get()).isEqualTo(2);
    }
    @Test void workbenchDirectModeExposesCustomWorkReportSubagentWithFocusedToolkit() {
        var reports=mock(com.ruanzhu.doorhandle.module.ai.report.AgentReportGateway.class);
        when(reports.draftsEnabled()).thenReturn(true);
        when(reports.workflowEnabled()).thenReturn(true);
        when(reports.list(eq(supervisor),anyInt(),anyInt(),any(),any())).thenReturn(new QualityReportAgentApi.Page(java.util.List.of(),0,1,20));
        var model=mock(Model.class);when(model.getModelName()).thenReturn("report-subagent-fixture");var step=new java.util.concurrent.atomic.AtomicInteger();
        when(model.stream(anyList(),anyList(),any())).thenAnswer(inv->{
            io.agentscope.core.message.ContentBlock block=switch(step.getAndIncrement()){
                case 0->io.agentscope.core.message.ToolUseBlock.builder().id("spawn-report-1").name(RoleAgentFactory.WORK_REPORT_SUBAGENT_TOOL).input(java.util.Map.of("task","汇总近期质检报告")).content("{\"task\":\"汇总近期质检报告\"}").build();
                case 1->io.agentscope.core.message.ToolUseBlock.builder().id("list-rep-1").name("list_quality_reports").input(java.util.Map.of()).content("{}").build();
                case 2->io.agentscope.core.message.TextBlock.builder().text("工作报告子智能体汇总完成：当前共 0 份报告").build();
                default->io.agentscope.core.message.TextBlock.builder().text("已由工作报告子智能体完成汇总：当前共 0 份报告").build();
            };
            return reactor.core.publisher.Flux.just(io.agentscope.core.model.ChatResponse.builder().content(java.util.List.of(block)).build());
        });
        var settings=new AgentScopeProperties();settings.setWorkspace(workspace.toString());
        var factory=new RoleAgentFactory(settings,new BusinessToolkitFactory(mock(DetectionAgentReadApi.class),mock(ResourceAgentReadApi.class),mock(ModelAgentReadApi.class),new ObjectMapper(),null,reports),id->model);
        var scope=mock(com.ruanzhu.doorhandle.module.ai.workbench.AgentWorkbenchService.Scope.class);
        when(scope.asyncDelegation()).thenReturn(false);
        when(scope.runId()).thenReturn("run-rep-1");
        when(scope.sdkSession()).thenReturn("sdk-rep-1");
        when(scope.prompt()).thenReturn("");
        when(scope.toolNames()).thenReturn(java.util.Set.of());
        var stateStore=mock(com.ruanzhu.doorhandle.module.ai.workbench.JdbcWorkbenchStateStore.class);
        when(stateStore.get(any(),any(),any(),any())).thenReturn(java.util.Optional.empty());
        when(stateStore.getVersioned(any(),any(),any(),any())).thenReturn(new io.agentscope.core.state.VersionedState<>(null,0));
        when(scope.stateStore()).thenReturn(stateStore);
        when(scope.awaitToolApproval(any(),any(),any(),any())).thenReturn(reactor.core.publisher.Mono.empty());
        when(scope.onAgent(any(),any(),any(),any())).thenAnswer(inv->((java.util.function.Function<io.agentscope.core.middleware.AgentInput,reactor.core.publisher.Flux<io.agentscope.core.event.AgentEvent>>)inv.getArgument(3)).apply(inv.getArgument(2)));
        when(scope.onReasoning(any(),any(),any(),any())).thenAnswer(inv->((java.util.function.Function<io.agentscope.core.middleware.ReasoningInput,reactor.core.publisher.Flux<io.agentscope.core.event.AgentEvent>>)inv.getArgument(3)).apply(inv.getArgument(2)));
        when(scope.onModelCall(any(),any(),any(),any())).thenAnswer(inv->((java.util.function.Function<io.agentscope.core.middleware.ModelCallInput,reactor.core.publisher.Flux<io.agentscope.core.event.AgentEvent>>)inv.getArgument(3)).apply(inv.getArgument(2)));
        when(scope.onActing(any(),any(),any(),any())).thenAnswer(inv->((java.util.function.Function<io.agentscope.core.middleware.ActingInput,reactor.core.publisher.Flux<io.agentscope.core.event.AgentEvent>>)inv.getArgument(3)).apply(inv.getArgument(2)));
        var run=mock(com.ruanzhu.doorhandle.module.ai.journal.AgentJournal.Run.class);when(run.id()).thenReturn("run-rep-1");
        try(var agent=(io.agentscope.harness.agent.HarnessAgent)factory.create(supervisor,null,new com.ruanzhu.doorhandle.module.ai.journal.AgentJournalMiddleware(run,supervisor,false,true,true),null,null,null,scope)){
            assertThat(agent.getToolkit().getToolNames()).contains(RoleAgentFactory.WORK_REPORT_SUBAGENT_TOOL,"list_quality_reports","get_quality_report")
                    .doesNotContain("create_report_draft","edit_report_draft","decide_quality_report");
            assertThat(agent.call("帮我写一份近期质检工作汇总报告").block(java.time.Duration.ofSeconds(10)).getTextContent()).contains("0 份报告");
        }
        verify(reports).list(eq(supervisor),anyInt(),anyInt(),any(),any());
        verify(run,never()).event(eq("AUTHORIZATION_DENIED"),any());
    }
    @Test void mainAgentsHaveOnlyFourExplicitDelegatesAndNeverShareInstances() {
        try (var models = mockStatic(ModelRegistry.class)) {
            models.when(() -> ModelRegistry.resolve(anyString())).thenReturn(mock(Model.class));
            var factory = factory();
            for (var actor : new AgentActor[]{employee, supervisor}) {
                try (var first = (io.agentscope.harness.agent.HarnessAgent) factory.create(actor, null);
                        var second = (io.agentscope.harness.agent.HarnessAgent) factory.create(actor, null)) {
                    assertThat(first).isNotSameAs(second);
                    assertThat(first.getToolkit()).isNotSameAs(second.getToolkit());
                    assertThat(first.getToolkit().getToolNames()).containsExactlyInAnyOrderElementsOf(
                            RoleAgentCatalog.specialists(actor).stream().map(d -> "delegate_" + d.id().replace('-', '_')).toList());
                }
            }
        }
    }
}
