package com.ruanzhu.doorhandle.module.ai.assistant.service.impl;

import com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.ChatConfirmActionRequest;
import com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.ChatMessageResponse;
import com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.ChatSendMessageRequest;
import com.ruanzhu.doorhandle.module.ai.assistant.service.ChatSessionService;
import com.ruanzhu.doorhandle.module.ai.assistant.service.Mem0Client;
import com.ruanzhu.doorhandle.module.ai.assistant.service.RagKnowledgeService;
import com.ruanzhu.doorhandle.module.ai.assistant.service.SpeechTranscriptionService;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.contracts.agent.*;
import com.ruanzhu.doorhandle.contracts.agent.AgentContextDataApi.Source;
import com.ruanzhu.doorhandle.contracts.agent.AgentConversationApi.ReferenceContext;
import com.ruanzhu.doorhandle.module.ai.assistant.config.properties.ChatAssistantProperties;
import com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.*;
import com.ruanzhu.doorhandle.module.ai.assistant.service.*;
import com.ruanzhu.doorhandle.framework.security.TenantPrincipal;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AgentScopeChatServiceImplTest {
    @Test void vueStreamForwardsOnlyActualSanitizedToolReceiptsAndPersistedRunLink()throws Exception{
        when(api.start(any(),anyString(),anyList(),anyString(),any())).thenAnswer(inv->{
            Consumer<AgentConversationApi.Event> events=inv.getArgument(4);
            events.accept(new AgentConversationApi.Event("MODEL_THINKING_DELTA","reader",null,null,1,null,
                    java.util.Map.of("modelRequestId","req-1","modelId","deepseek:chat","attempt",1,"thinkingSummary","分析文件核对步骤")));
            events.accept(new AgentConversationApi.Event("TOOL_STARTED","reader","read_workspace_file","SECRET_ARGUMENTS",1,"call-safe",
                    java.util.Map.of("parentCallId","delegate-1","argsSummary","{\"filename\":\"note.md\"}")));
            events.accept(new AgentConversationApi.Event("TOOL_ERROR","reader","read_workspace_file","SECRET_FAILURE",2,"call-safe"));
            events.accept(new AgentConversationApi.Event("TEXT_CHUNK","reader",null,"已核对记录",3));
            return new AgentConversationApi.Run(CompletableFuture.completedFuture("已核对记录"),()->{},"durable-vue");
        });
        var saved=new ChatMessageResponse();saved.setId(25L);saved.setSessionId("s1");saved.setContent("已核对记录");saved.setMessageType("TEXT");
        when(sessions.appendAssistantMessage(any(),any(),any(),any(),any(),any())).thenReturn(saved);
        var controller=new com.ruanzhu.doorhandle.module.ai.assistant.controller.ChatAssistantController(sessions,service,mock(SpeechTranscriptionService.class));
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller).build();
        var response=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/chat-assistant/messages/stream")
                .principal(SecurityContextHolder.getContext().getAuthentication()).contentType("application/json")
                .content("{\"sessionId\":\"s1\",\"content\":\"核对记录\"}")).andReturn();
        response.getAsyncResult(10000);
        String body=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch(response)).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(body).contains("event:run","event:model","MODEL_THINKING_DELTA","分析文件核对步骤","event:tool","TOOL_STARTED","TOOL_ERROR","read_workspace_file","call-safe","delegate-1","event:done","durable-vue")
                .doesNotContain("SECRET_ARGUMENTS","SECRET_FAILURE");
        verify(sessions).saveExecutionTrace(any(),eq("s1"),argThat(trace->!trace.contains("MODEL_THINKING_DELTA")));
    }
    @Test void dynamicUiOwnershipReusesCurrentIdentityAndNeverStartsAModel(){
        service.assertOwned(new AgentActor(1,"alice",AgentActor.Role.INSPECTOR),"s1");
        verify(sessions).verifySessionOwner("alice","s1");verifyNoInteractions(api,knowledge,memory);
        assertThatThrownBy(()->service.assertOwned(new AgentActor(2,"alice",AgentActor.Role.INSPECTOR),"s1"))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }
    @Test void dynamicUiOwnershipDoesNotExposeAnotherSessionsFailureDetails(){
        doThrow(new com.ruanzhu.doorhandle.common.BusinessException(404,"PRIVATE_SESSION_DETAIL")).when(sessions).verifySessionOwner("alice","s1");
        assertThatThrownBy(()->service.assertOwned(new AgentActor(1,"alice",AgentActor.Role.INSPECTOR),"s1"))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class).hasMessageNotContaining("PRIVATE_SESSION_DETAIL");
        verifyNoInteractions(api,knowledge,memory);
    }
    private final ChatSessionService sessions = mock(ChatSessionService.class);
    private final AgentConversationApi api = mock(AgentConversationApi.class);
    private final ObjectProvider<AgentConversationApi> provider = mock(ObjectProvider.class);
    private final RagKnowledgeService knowledge = mock(RagKnowledgeService.class);
    private final Mem0Client memory = mock(Mem0Client.class);
    private final ChatAssistantProperties settings = new ChatAssistantProperties();
    private AgentScopeChatServiceImpl service;
    @BeforeEach void setup() {
        login("ROLE_INSPECTOR"); when(provider.getIfAvailable()).thenReturn(api);
        var empty = new ReferenceContext("", List.of());
        when(knowledge.retrieveAgentContext(anyString(),any(),anyInt())).thenReturn(empty);
        when(memory.accountReference(any(),anyString(),anyString(),anyInt(),anyInt())).thenReturn(empty);
        when(sessions.listMessages("alice", "s1")).thenReturn(List.of());
        service = new AgentScopeChatServiceImpl(sessions, provider, knowledge, memory, new SyncTaskExecutor(), settings, new ObjectMapper());
    }
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }
    private void login(String role) {
        var roles = List.of(new SimpleGrantedAuthority(role));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(new TenantPrincipal(1L, "alice", "", roles), null, roles));
    }
    private ChatSendMessageRequest request() { var request = new ChatSendMessageRequest(); request.setSessionId("s1"); request.setContent("查询任务"); return request; }
    @Test void trustedContinuationSavesTheAnswerWithoutInventingHumanMessagesOrMemories(){
        when(api.start(any(),anyString(),anyList(),anyString(),any())).thenReturn(new AgentConversationApi.Run(CompletableFuture.completedFuture("已核对专业结果"),()->{},"continued-run"));
        var saved=new ChatMessageResponse();saved.setContent("已核对专业结果");saved.setMessageType("TEXT");
        when(sessions.appendAssistantMessage(any(),anyString(),anyString(),anyString(),anyString(),isNull())).thenReturn(saved);
        var input=request();input.setContent("专业子任务已结束，请读取结果并汇总");
        assertThat(service.handleQueuedMessage("alice",input,"continuation-id","WORKBENCH").getContent()).isEqualTo("已核对专业结果");
        verify(sessions,never()).appendUserMessage(any(),anyString(),anyString());verifyNoInteractions(memory,knowledge);
        service.handleQueuedMessage("alice",input,"human-id","CHAT");
        verify(sessions).appendUserMessage(any(),eq("s1"),eq(input.getContent()));
    }
    @Test void persistsMessagesAndPassesServerIdentityAndTextHistoryToAgentScope() {
        var previous = new ChatMessageResponse(); previous.setRole("assistant"); previous.setContent("上次回答"); previous.setMessageType("TEXT");
        var card = new ChatMessageResponse(); card.setRole("assistant"); card.setContent("PRIVATE_CARD_JSON"); card.setMessageType("BUSINESS_CARD");
        var greeting = new ChatMessageResponse(); greeting.setRole("assistant"); greeting.setContent("欢迎使用检测助手"); greeting.setIntent("GREETING"); greeting.setMessageType("TEXT");
        var user = new ChatMessageResponse(); user.setRole("user"); user.setContent("本人提交的问题"); user.setMessageType("TEXT");
        when(sessions.listMessages("alice", "s1")).thenReturn(List.of(greeting,user,previous,card));
        when(api.start(any(), anyString(), anyList(), anyString(), any())).thenAnswer(invocation -> {
            assertThat(invocation.getArgument(0, AgentActor.class)).isEqualTo(new AgentActor(1, "alice", AgentActor.Role.INSPECTOR));
            assertThat(invocation.getArgument(2, List.class).toString())
                    .contains("欢迎使用检测助手","本人提交的问题","业务事实请重新查询","查询任务")
                    .doesNotContain("上次回答","PRIVATE_CARD_JSON");
            Consumer<AgentConversationApi.Event> events = invocation.getArgument(4);
            events.accept(new AgentConversationApi.Event("RUN_STARTED", "employee-main", null, null, 0));
            events.accept(new AgentConversationApi.Event("RUN_FINISHED", "employee-main", null, null, 12));
            return new AgentConversationApi.Run(CompletableFuture.completedFuture("查询完成"), () -> {});
        });
        var saved = new ChatMessageResponse(); saved.setContent("查询完成");
        when(sessions.appendAssistantMessage(any(), eq("s1"), eq("查询完成"), eq("TEXT"), eq("AGENTSCOPE"), isNull())).thenReturn(saved);
        assertThat(service.handleUserMessage("alice", request()).getContent()).isEqualTo("查询完成");
        assertThat(previous.getContent()).isEqualTo("上次回答");
        var order = inOrder(sessions); order.verify(sessions).verifySessionOwner("alice", "s1");
        order.verify(sessions).listMessages("alice", "s1"); order.verify(sessions).appendUserMessage(any(), eq("s1"), eq("查询任务"));
        verify(sessions).saveExecutionTrace(any(), eq("s1"), argThat(trace -> trace.contains("AgentScope") && trace.contains("COMPLETED") && trace.contains("RUN_FINISHED")));
    }
    @Test void unsupportedRoleCannotReachHistoryOrAgentExecution() {
        login("ROLE_USER");
        assertThatThrownBy(() -> service.handleUserMessage("alice", request())).hasMessageContaining("权限");
        verifyNoInteractions(sessions, api, knowledge, memory);
    }
    @Test void persistsCardReferencesWithAnswerButNeverCopiesToolFactsIntoTraceOrMemory() throws Exception {
        var ref=new AgentCards.Reference("TASKS","get_task_detail",List.of("task-1"),null);
        when(api.start(any(),anyString(),anyList(),anyString(),any())).thenReturn(new AgentConversationApi.Run(CompletableFuture.completedFuture("查询完成"),()->{},"run-1",()->List.of(ref)));
        when(sessions.appendAssistantMessage(any(),eq("s1"),anyString(),eq("AGENT_CARDS"),eq("AGENTSCOPE"),isNull())).thenAnswer(inv->{var saved=new ChatMessageResponse();saved.setContent(inv.getArgument(2));saved.setMessageType("AGENT_CARDS");return saved;});
        var answer=service.handleUserMessage("alice",request());
        var envelope=new ObjectMapper().readValue(answer.getContent(),AgentCards.Envelope.class);
        assertThat(envelope.text()).isEqualTo("查询完成");assertThat(envelope.cards()).containsExactly(ref);assertThat(envelope.runId()).isEqualTo("run-1");
        verify(memory, never()).addMemoryAsync(any(), anyString(), anyString(), anyMap());
    }
    @Test void restoredCardAnswerIsWithheldWhenTheFallbackHasNoProvenanceReader() throws Exception {
        var message=new ChatMessageResponse();message.setRole("assistant");message.setMessageType("AGENT_CARDS");
        message.setContent(new ObjectMapper().writeValueAsString(new AgentCards.Envelope(1,"早期业务卡片正文","run-old",List.of(new AgentCards.Reference("TASKS","get_task_detail",List.of("private-task-ref"),null)))));
        when(sessions.listMessages("alice","s1")).thenReturn(List.of(message));
        when(api.start(any(),anyString(),anyList(),anyString(),any())).thenAnswer(inv->{assertThat(inv.getArgument(2,List.class).toString()).contains("业务事实请重新查询").doesNotContain("早期业务卡片正文","private-task-ref","run-old");return new AgentConversationApi.Run(CompletableFuture.completedFuture("新的回答"),()->{});});
        when(sessions.appendAssistantMessage(any(),any(),any(),any(),any(),any())).thenReturn(new ChatMessageResponse());
        service.handleUserMessage("alice",request());
        assertThat(message.getContent()).contains("早期业务卡片正文","private-task-ref");
    }
    @Test void unavailableFrameworkNeverFallsBackToALegacyClient() {
        when(provider.getIfAvailable()).thenReturn(null);
        assertThatThrownBy(() -> service.handleUserMessage("alice", request())).hasMessageContaining("尚未启用");
        verifyNoInteractions(sessions, api, knowledge, memory);
    }
    @Test void anotherUsersSessionIsRejectedBeforeAnyDataOrModelAccess() {
        doThrow(new IllegalStateException("owner mismatch")).when(sessions).verifySessionOwner("alice", "s1");
        assertThatThrownBy(() -> service.handleUserMessage("alice", request())).hasMessageContaining("owner mismatch");
        verify(sessions, never()).listMessages(any(), any()); verifyNoInteractions(api, knowledge, memory);
    }
    @Test void modelErrorsAreSanitizedAndDoNotPersistAnAssistantAnswer() {
        when(api.start(any(), anyString(), anyList(), anyString(), any())).thenAnswer(invocation -> {
            Consumer<AgentConversationApi.Event> events = invocation.getArgument(4); events.accept(new AgentConversationApi.Event("RUN_STARTED", "employee-main", null, null, 0));
            return new AgentConversationApi.Run(CompletableFuture.failedFuture(new IllegalStateException("secret credential")), () -> {});
        });
        assertThatThrownBy(() -> service.handleUserMessage("alice", request())).hasMessageNotContaining("secret").hasCause(null);
        verify(sessions, never()).appendAssistantMessage(any(), any(), any(), any(), any(), any());
        verify(sessions).saveExecutionTrace(any(), eq("s1"), argThat(trace -> trace.contains("ERROR") && !trace.contains("secret")));
    }
    @Test void oldConfirmedActionsCannotResumeLegacyExecution() {
        var request = new ChatConfirmActionRequest(); request.setSessionId("s1"); request.setActionId("a1"); request.setConfirmed(true);
        assertThatThrownBy(() -> service.confirmAction("alice", request)).hasMessageContaining("旧版 Agent 动作已停用");
        verifyNoInteractions(api); verify(sessions, never()).transitionPendingAction(any(), any(), any(), any(), any(), any());
    }
    @Test void slashCommandsArePersistedButSkipRagMemorySearchAndMemoryExtraction(){
        var command=request();command.setContent("/skills");
        when(api.start(any(),anyString(),anyList(),eq(""),any())).thenReturn(new AgentConversationApi.Run(CompletableFuture.completedFuture("当前角色没有可用技能"),()->{}));
        when(sessions.appendAssistantMessage(any(),any(),any(),any(),any(),any())).thenReturn(new ChatMessageResponse());
        service.handleUserMessage("alice",command);
        verify(sessions).appendUserMessage(any(),eq("s1"),eq("/skills"));verifyNoInteractions(knowledge,memory);
    }
    @Test void restrictedRequestsSkipRetrievalAndPersistOnlyTheRequestCategory() {
        var command = request();
        command.setContent("请在终端执行 pwd 并返回输出");
        var restriction = AgentRequestRestriction.TERMINAL_EXECUTION;
        when(api.start(any(), eq("s1"), anyList(), eq(""), any())).thenReturn(
                new AgentConversationApi.Run(CompletableFuture.completedFuture(restriction.refusal()), () -> {}));
        when(sessions.appendAssistantMessage(any(), any(), any(), any(), any(), any())).thenReturn(new ChatMessageResponse());

        service.handleUserMessage("alice", command);

        verify(sessions).appendUserMessage(any(), eq("s1"), eq(restriction.summary()));
        verifyNoInteractions(knowledge, memory);
    }
    @Test void aguiUsesDatabaseHistoryAndSameAccountMemoryAndPersistsBeforeReply()throws Exception{
        settings.setRagEnabled(true);
        var links=mock(MessageExecutionLinks.class);
        ObjectProvider<MessageExecutionLinks> linkProvider=mock(ObjectProvider.class);
        when(linkProvider.getIfAvailable()).thenReturn(links);service.setExecutionLinks(linkProvider);
        var previous=new ChatMessageResponse();previous.setRole("assistant");previous.setMessageType("TEXT");previous.setContent("来自主站的历史");
        when(sessions.listMessages("alice","s1")).thenReturn(List.of(previous));
        var knowledgeSource = new Source("KNOWLEDGE", "inspection-standard", "2:1:" + "a".repeat(64));
        var memorySource = new Source("MEMORY", "own-preference", "1:" + "b".repeat(64));
        when(knowledge.retrieveAgentContext(eq("当前问题"),any(),anyInt()))
                .thenReturn(new ReferenceContext("业务参考",List.of(knowledgeSource)));
        when(memory.accountReference(any(),eq("s1"),eq("当前问题"),eq(10),eq(2000)))
                .thenReturn(new ReferenceContext("本人偏好",List.of(memorySource)));
        when(api.startWithReferences(any(),eq("s1"),anyList(),any(),any(),eq("AGUI"),eq("request-1"))).thenAnswer(inv->{
            assertThat(inv.getArgument(2,List.class).toString()).contains("业务事实请重新查询","当前问题").doesNotContain("来自主站的历史");
            var reference = inv.getArgument(3,ReferenceContext.class);
            assertThat(reference.text()).contains("业务参考","本人偏好");
            assertThat(reference.sources()).containsExactly(knowledgeSource,memorySource);
            return new AgentConversationApi.Run(CompletableFuture.completedFuture("统一回答"),()->{},"durable-1");
        });
        var saved=new ChatMessageResponse();saved.setId(41L);saved.setContent("统一回答");saved.setMessageType("TEXT");
        when(sessions.appendAssistantMessage(any(),eq("s1"),eq("统一回答"),eq("TEXT"),eq("AGENTSCOPE"),isNull())).thenReturn(saved);
        var run=service.start(new AgentActor(1,"alice",AgentActor.Role.INSPECTOR),"s1","request-1","当前问题",event->{});
        assertThat(run.result().get().text()).isEqualTo("统一回答");assertThat(run.result().get().runId()).isEqualTo("durable-1");assertThat(run.result().get().messageId()).isEqualTo(41L);assertThat(saved.getRunId()).isEqualTo("durable-1");verify(sessions).appendUserMessage(any(),eq("s1"),eq("当前问题"));verify(sessions).appendAssistantMessage(any(),eq("s1"),eq("统一回答"),eq("TEXT"),eq("AGENTSCOPE"),isNull());
        verify(memory, never()).addMemoryAsync(any(), anyString(), anyString(), anyMap());
        var savedOrder=inOrder(sessions,links);
        savedOrder.verify(sessions).appendAssistantMessage(any(),eq("s1"),eq("统一回答"),eq("TEXT"),eq("AGENTSCOPE"),isNull());
        savedOrder.verify(links).bind(eq(new com.ruanzhu.doorhandle.framework.security.TenantContext(1L,"alice")),eq("s1"),eq(41L),eq("durable-1"));
    }
    @Test void personalMemoryKeepsUserPreferenceWithoutAssistantClaimsOrRetrievedFacts(){
        var input=request();input.setContent("请记住我的验收资料默认导出为 PDF");
        when(knowledge.retrieveAgentContext(eq(input.getContent()),any(),anyInt()))
                .thenReturn(new ReferenceContext("服务器参考：该用户默认使用 XLSX",List.of()));
        when(api.start(any(),anyString(),anyList(),anyString(),any())).thenReturn(
                new AgentConversationApi.Run(CompletableFuture.completedFuture("我无法保存偏好；你可以改用 CSV"),()->{}));
        when(sessions.appendAssistantMessage(any(),any(),any(),any(),any(),any())).thenAnswer(inv->{
            var saved=new ChatMessageResponse();saved.setContent(inv.getArgument(2));saved.setId(42L);return saved;
        });
        assertThat(service.handleUserMessage("alice",input).getContent()).contains("无法保存", "CSV");
        verify(memory).addMemoryAsync(any(),eq("s1"),eq(input.getContent()),argThat(metadata->
                metadata.get("turn_id").equals(42L)&&metadata.get("source").equals("agentscope-chat")));
        verify(sessions).appendAssistantMessage(any(),eq("s1"),contains("CSV"),eq("TEXT"),eq("AGENTSCOPE"),isNull());
    }
    @Test void modelDecidedMemoriesDispatchAfterTurnAndDeferWhileWaitingForBackgroundChild(){
        var intents = new AgentMemoryIntents();
        service.setMemoryIntents(intents);
        var wb = mock(AgentWorkbenchApi.class);
        ObjectProvider<AgentWorkbenchApi> wbProvider = mock(ObjectProvider.class);
        when(wbProvider.getIfAvailable()).thenReturn(wb);
        when(wbProvider.getObject()).thenReturn(wb);
        service.setWorkbench(wbProvider);

        // 1. 纯寒暄与普通业务查询，模型未调用 save_memory 时不触发记忆写入
        var greeting = request(); greeting.setContent("你好");
        when(api.start(any(), anyString(), anyList(), anyString(), any())).thenReturn(
                new AgentConversationApi.Run(CompletableFuture.completedFuture("你好，有什么可以帮您？"), () -> {}, "run-greet"));
        when(sessions.appendAssistantMessage(any(), any(), any(), any(), any(), any())).thenAnswer(inv -> {
            var s = new ChatMessageResponse(); s.setId(50L); s.setContent(inv.getArgument(2)); return s;
        });
        service.handleUserMessage("alice", greeting);
        verify(memory, never()).addMemoryAsync(any(), anyString(), anyString(), anyMap());

        // 2. 模型判断需要记住且当前处于 WAITING_CHILD 时先暂存，不提前触发 Mem0 写锁
        when(wb.waitingPhase(any(), eq("s1"))).thenReturn("WAITING_CHILD");
        var deferredInput = request(); deferredInput.setContent("以后默认按武汉市区统计，顺便跑个长任务");
        when(api.start(any(), anyString(), anyList(), anyString(), any())).thenAnswer(inv -> {
            intents.record("run-wait", "用户默认按武汉市区统计");
            return new AgentConversationApi.Run(CompletableFuture.completedFuture("后台任务已排队"), () -> {}, "run-wait");
        });
        service.handleUserMessage("alice", deferredInput);
        verify(memory, never()).addMemoryAsync(any(), anyString(), anyString(), anyMap());

        // 3. 续跑完成且不再等待后，统一派发暂存的模型记忆
        when(wb.waitingPhase(any(), eq("s1"))).thenReturn(null);
        when(api.start(any(), anyString(), anyList(), anyString(), any())).thenReturn(
                new AgentConversationApi.Run(CompletableFuture.completedFuture("长任务已完成"), () -> {}, "run-done"));
        var cont = request(); cont.setContent("后台任务已结束");
        service.handleQueuedMessage("alice", cont, "cont-1", "WORKBENCH");
        verify(memory).addMemoryAsync(any(), eq("s1"), eq("用户默认按武汉市区统计"), anyMap());
    }
    @Test void longKnowledgeReferenceCannotTruncateTheAccountPreference(){
        settings.setRagEnabled(true);
        var memorySource = new Source("MEMORY","own-preference","0:"+"b".repeat(64));
        String memoryText = "[用户历史记忆]\n- 本人时区为 UTC+8";
        when(memory.accountReference(any(),eq("s1"),anyString(),eq(10),eq(2000)))
                .thenReturn(new ReferenceContext(memoryText,List.of(memorySource)));
        when(knowledge.retrieveAgentContext(anyString(),any(),eq(6000-memoryText.length()-1)))
                .thenAnswer(inv->new ReferenceContext("资料".repeat(6000).substring(0,inv.getArgument(2)),List.of()));
        when(api.startWithReferences(any(),anyString(),anyList(),any(),any(),eq("CHAT"),anyString())).thenAnswer(inv->{
            var reference = inv.getArgument(3,ReferenceContext.class);
            assertThat(reference.text()).hasSize(6000).contains("资料").endsWith(memoryText);
            assertThat(reference.sources()).containsExactly(memorySource);
            return new AgentConversationApi.Run(CompletableFuture.completedFuture("历史记录为 UTC+8"),()->{});
        });
        when(sessions.appendAssistantMessage(any(),any(),any(),any(),any(),any())).thenReturn(new ChatMessageResponse());
        service.handleUserMessage("alice",request());
    }
    @Test void skipsKnowledgeRagRetrievalByDefault() {
        var memorySource = new Source("MEMORY", "own-preference", "1:" + "b".repeat(64));
        when(memory.accountReference(any(), eq("s1"), anyString(), eq(10), eq(2000)))
                .thenReturn(new ReferenceContext("本人偏好", List.of(memorySource)));
        when(api.startWithReferences(any(), anyString(), anyList(), any(), any(), eq("CHAT"), anyString())).thenAnswer(inv -> {
            var reference = inv.getArgument(3, ReferenceContext.class);
            assertThat(reference.text()).isEqualTo("本人偏好");
            assertThat(reference.sources()).containsExactly(memorySource);
            return new AgentConversationApi.Run(CompletableFuture.completedFuture("已回答"), () -> {});
        });
        when(sessions.appendAssistantMessage(any(), any(), any(), any(), any(), any())).thenReturn(new ChatMessageResponse());
        service.handleUserMessage("alice", request());
        verifyNoInteractions(knowledge);
    }
    @Test void recallRequestsEnoughMatchesForACorrectedPreference(){
        var memorySource = new Source("MEMORY","own-preference","2:"+"b".repeat(64));
        when(memory.accountReference(any(),eq("s1"),anyString(),eq(10),eq(2000)))
                .thenReturn(new ReferenceContext("人工纠正后的默认格式为 CSV",List.of(memorySource)));
        when(api.startWithReferences(any(),anyString(),anyList(),any(),any(),eq("CHAT"),anyString())).thenAnswer(inv->{
            assertThat(inv.getArgument(3,ReferenceContext.class).text()).contains("人工纠正后的默认格式为 CSV");
            return new AgentConversationApi.Run(CompletableFuture.completedFuture("CSV"),()->{});
        });
        when(sessions.appendAssistantMessage(any(),any(),any(),any(),any(),any())).thenReturn(new ChatMessageResponse());
        service.handleUserMessage("alice",request());
    }
    @Test void replayRejectedByExecutionDoesNotAppendAnotherUserMessage(){
        when(api.start(any(),anyString(),anyList(),anyString(),any())).thenThrow(new IllegalStateException("duplicate run"));
        assertThatThrownBy(()->service.handleUserMessage("alice",request())).hasMessageContaining("duplicate");
        verify(sessions,never()).appendUserMessage(any(),any(),any());verify(sessions,never()).appendAssistantMessage(any(),any(),any(),any(),any(),any());
    }
    @Test void mismatchedGatewayActorCannotReadSessions(){
        assertThatThrownBy(()->service.start(new AgentActor(2,"alice",AgentActor.Role.INSPECTOR),"s1","r1","问题",e->{})).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        verifyNoInteractions(sessions,api,knowledge,memory);
    }
    @Test void bothEntrypointsShareTurnLockAndCancellationReleasesIt()throws Exception{
        var executor=java.util.concurrent.Executors.newSingleThreadExecutor();
        try{
            service=new AgentScopeChatServiceImpl(sessions,provider,knowledge,memory,new org.springframework.scheduling.concurrent.ConcurrentTaskExecutor(executor),settings,new ObjectMapper());
            var pending=new CompletableFuture<String>();var started=new java.util.concurrent.CountDownLatch(1);
            when(api.start(any(),eq("s1"),anyList(),anyString(),any(),eq("AGUI"),eq("first"))).thenAnswer(inv->{started.countDown();return new AgentConversationApi.Run(pending,()->pending.cancel(true),"first-run");});
            var actor=new AgentActor(1,"alice",AgentActor.Role.INSPECTOR);var first=service.start(actor,"s1","first","等待回答",e->{});
            assertThat(started.await(5,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(()->service.handleUserMessage("alice",request())).hasMessageContaining("上一轮");
            verify(api,never()).start(any(),anyString(),anyList(),anyString(),any());
            first.cancel().run();executor.submit(()->{}).get(5,java.util.concurrent.TimeUnit.SECONDS);
            assertThat(first.result().isCancelled()).isTrue();assertThat(pending.isCancelled()).isTrue();verify(sessions,never()).appendAssistantMessage(any(),any(),any(),any(),any(),any());
            var saved=new ChatMessageResponse();saved.setContent("再次回答");saved.setMessageType("TEXT");
            when(sessions.appendAssistantMessage(any(),any(),any(),any(),any(),any())).thenReturn(saved);
            when(api.start(any(),eq("s1"),anyList(),anyString(),any(),eq("AGUI"),eq("second"))).thenReturn(new AgentConversationApi.Run(CompletableFuture.completedFuture("再次回答"),()->{}));
            assertThat(service.start(actor,"s1","second","重新提问",e->{}).result().get(5,java.util.concurrent.TimeUnit.SECONDS).text()).isEqualTo("再次回答");
        }finally{executor.shutdownNow();}
    }
}
