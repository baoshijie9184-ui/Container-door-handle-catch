package com.ruanzhu.doorhandle.module.ai.workbench;

import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.contracts.agent.ModelConfigurationApi;
import com.ruanzhu.doorhandle.contracts.agent.WorkbenchSessionApi;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.module.ai.agent.RoleAgentFactory;
import com.ruanzhu.doorhandle.module.ai.journal.AgentJournal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AgentWorkbenchSubagentRecoveryTest {
    private final AgentActor supervisor = new AgentActor(1L, "SUP-001", AgentActor.Role.SUPERVISOR);
    private WorkbenchStore store;
    private AgentWorkbenchService service;
    private ModelConfigurationApi modelConfigs;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setup() {
        store = mock(WorkbenchStore.class);
        when(store.locked(anyLong(), any())).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(1)).get());
        var settings = new WorkbenchProperties();
        settings.setEnabled(true);
        var users = mock(BusinessUserDirectory.class);
        when(users.current(1L, "SUP-001")).thenReturn(new BusinessUserDirectory.Identity(1L, "SUP-001", true));
        ObjectProvider<WorkbenchSessionApi> sessions = mock(ObjectProvider.class);
        when(sessions.getObject()).thenReturn(mock(WorkbenchSessionApi.class));
        var journal = mock(AgentJournal.class);
        when(journal.enabled()).thenReturn(true);
        service = new AgentWorkbenchService(store, settings, users, sessions, mock(RoleAgentFactory.class), journal);
        modelConfigs = mock(ModelConfigurationApi.class);
        ObjectProvider<ModelConfigurationApi> cfgProvider = mock(ObjectProvider.class);
        when(cfgProvider.getIfAvailable()).thenReturn(modelConfigs);
        when(cfgProvider.getObject()).thenReturn(modelConfigs);
        service.setModelConfigurations(cfgProvider);
    }

    private WorkbenchStore.Row row(String id, String kind, String status, long rev, Map<String, Object> data) {
        return new WorkbenchStore.Row(id, 1L, "s1", kind, status, rev, data, "2026-12-06 00:00:00.000000",
                1L, "wf-" + id, null, 0L, null, null, null);
    }

    @Test
    void waitingChildSurfacesAwaitingRecoveryAndUnblocksInputWhenChildIsInterruptedWithNoUnknownWrites() {
        String mainId = WorkbenchStore.stable(1L, "s1", "MAIN_EXECUTION");
        var main = row(mainId, "EXECUTION", "WAITING_CHILD", 5L, Map.of("logicalTaskId", "task-1"));
        var doneChild = row("child-done", "CHILD", "COMPLETED", 3L,
                Map.of("parentId", mainId, "parentTaskId", "task-1", "logicalTaskId", "child-task-1"));
        var interruptedChild = row("child-429", "CHILD", "NEEDS_REVIEW", 3L,
                Map.of("parentId", mainId, "parentTaskId", "task-1", "logicalTaskId", "child-task-2"));

        when(store.find(1L, "s1", mainId)).thenReturn(main);
        when(store.childRows(1L, "s1", mainId, "task-1")).thenReturn(List.of(interruptedChild, doneChild));
        when(store.rows(1L, "s1", "TOOL", "UNKNOWN")).thenReturn(List.of());

        assertThat(service.waitingPhase(supervisor, "s1")).isEqualTo("AWAITING_RECOVERY");
        assertThat(service.canDispatchInput(supervisor, "s1", UUID.randomUUID().toString())).isTrue();

        var runningSibling = row("child-running", "CHILD", "RUNNING", 2L,
                Map.of("parentId", mainId, "parentTaskId", "task-1", "logicalTaskId", "child-task-3"));
        when(store.childRows(1L, "s1", mainId, "task-1")).thenReturn(List.of(runningSibling, interruptedChild));
        assertThat(service.waitingPhase(supervisor, "s1")).isEqualTo("WAITING_CHILD");
        assertThat(service.canDispatchInput(supervisor, "s1", UUID.randomUUID().toString())).isFalse();
    }

    @Test
    void reselectRecoveryModelFromChildAtomicallyRebindsWaitingParentAndChild() throws Exception {
        String mainId = WorkbenchStore.stable(1L, "s1", "MAIN_EXECUTION");
        var main = row(mainId, "EXECUTION", "WAITING_CHILD", 5L, new LinkedHashMap<>(Map.of(
                "logicalTaskId", "task-1", "modelConfigVersion", 7L, "modelId", "gemini:gemini-4-neon")));
        var childData = new LinkedHashMap<String, Object>(Map.of(
                "parentId", mainId, "parentTaskId", "task-1", "logicalTaskId", "child-task-2",
                "modelConfigVersion", 7L, "modelId", "gemini:gemini-4-neon"));
        var child = row("child-429", "CHILD", "NEEDS_REVIEW", 3L, childData);

        when(store.require(1L, "s1", mainId)).thenReturn(main);
        when(store.childRows(1L, "s1", mainId, "task-1")).thenReturn(List.of(child));
        when(store.childRows(1L, "s1", "child-429", "child-task-2")).thenReturn(List.of());
        when(modelConfigs.active()).thenReturn(new ModelConfigurationApi.Active(8L, "dashscope:qwen3.5-flash", "dashscope:memory"));

        var method = AgentWorkbenchService.class.getDeclaredMethod("reselectRecoveryModel",
                AgentActor.class, String.class, WorkbenchStore.Row.class, Map.class, Object.class, Object.class);
        method.setAccessible(true);
        var updatedChildData = new LinkedHashMap<>(childData);
        method.invoke(service, supervisor, "s1", child, updatedChildData, "dashscope:qwen3.5-flash", 8L);

        assertThat(updatedChildData.get("modelId")).isEqualTo("dashscope:qwen3.5-flash");
        assertThat(updatedChildData.get("modelConfigVersion")).isEqualTo(8L);
        verify(store).update(eq(main), eq("WAITING_CHILD"), argThat(map ->
                "dashscope:qwen3.5-flash".equals(map.get("modelId")) && Long.valueOf(8L).equals(map.get("modelConfigVersion"))),
                eq("MODEL_CONFIGURATION_RESELECTED"));
    }
}
