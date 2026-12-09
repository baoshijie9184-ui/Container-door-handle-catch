package com.ruanzhu.doorhandle.module.ai.service;

import com.ruanzhu.doorhandle.contracts.agent.AgentConversationApi;
import com.ruanzhu.doorhandle.module.ai.journal.AgentJournal;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AgentUiJournalTest {
    @Test void forwardsActualToolReceiptsWithStableIdsWithoutArgumentsOrReasoning(){
        var stored=mock(AgentJournal.Run.class);var events=new ArrayList<AgentConversationApi.Event>();
        var run=AgentScopeConversationService.uiJournal(stored,events::add);
        var fields=Map.<String,Object>of("agent","task-reader","tool","get_task_detail","callId","call-1","elapsedMs",17,"arguments","SECRET_ARGUMENTS");
        run.event("TOOL_STARTED",fields);run.event("MODEL_STARTED",fields);run.event("TOOL_COMPLETED",fields);
        assertThat(events).hasSize(2);assertThat(events.get(0).callId()).isEqualTo("call-1");assertThat(events.get(1).type()).isEqualTo("TOOL_COMPLETED");
        assertThat(events.toString()).doesNotContain("SECRET_ARGUMENTS");verify(stored).event("MODEL_STARTED",fields);
    }

    @Test void forwardsLiveThinkingDeltasAndParentCallIdWithoutPersistingTransientThinkingEvents() {
        var stored = mock(AgentJournal.Run.class);
        var events = new ArrayList<AgentConversationApi.Event>();
        var run = AgentScopeConversationService.uiJournal(stored, events::add);
        var thinking = Map.<String, Object>of(
                "agent", "supervisor-main",
                "modelRequestId", "req-1",
                "modelId", "deepseek:chat",
                "attempt", 1,
                "thinkingSummary", "先核对人员档案与设备状态"
        );
        run.liveEvent("MODEL_THINKING_DELTA", thinking);
        verify(stored, never()).event(eq("MODEL_THINKING_DELTA"), any());
        assertThat(events).hasSize(1);
        assertThat(events.get(0).type()).isEqualTo("MODEL_THINKING_DELTA");
        assertThat(events.get(0).modelReceipt()).containsEntry("thinkingSummary", "先核对人员档案与设备状态");

        var subTool = Map.<String, Object>of(
                "agent", "resource-ops",
                "tool", "find_employees_by_name",
                "callId", "sub-1",
                "parentCallId", "delegate-1",
                "argsSummary", "{\"name\":\"陈二\"}"
        );
        run.event("TOOL_STARTED", subTool);
        assertThat(events).hasSize(2);
        assertThat(events.get(1).modelReceipt())
                .containsEntry("parentCallId", "delegate-1")
                .containsEntry("argsSummary", "{\"name\":\"陈二\"}");
    }
}
