package com.ruanzhu.doorhandle.module.ai.assistant.service.impl;

import com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.ChatConfirmActionRequest;
import com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.ChatMessageResponse;
import com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.ChatSendMessageRequest;
import com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.ChatStreamEvent;
import com.ruanzhu.doorhandle.module.ai.assistant.service.ChatConversationService;
import com.ruanzhu.doorhandle.module.ai.assistant.service.ChatSessionService;
import com.ruanzhu.doorhandle.module.ai.assistant.service.Mem0Client;
import com.ruanzhu.doorhandle.module.ai.assistant.service.RagKnowledgeService;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.agent.*;
import com.ruanzhu.doorhandle.contracts.agent.AgentConversationApi.ReferenceContext;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory.Identity;
import com.ruanzhu.doorhandle.module.ai.assistant.config.properties.ChatAssistantProperties;
import com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.*;
import com.ruanzhu.doorhandle.module.ai.assistant.service.*;
import com.ruanzhu.doorhandle.framework.security.TenantContext;
import com.ruanzhu.doorhandle.framework.security.TenantPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.task.TaskExecutor;
import org.springframework.security.concurrent.DelegatingSecurityContextRunnable;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/** 保留主站会话协议；没有旧路由、图节点、断点恢复或独立模型客户端。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AgentScopeChatServiceImpl implements ChatConversationService, AgentChatSessionApi {
    private final ChatSessionService sessions;
    private final ObjectProvider<AgentConversationApi> agents;
    private final RagKnowledgeService knowledge;
    private final Mem0Client memory;
    private final TaskExecutor taskExecutor;
    private final ChatAssistantProperties properties;
    private final ObjectMapper json;
    private final Set<String> active = ConcurrentHashMap.newKeySet();
    private final Map<Long, Deque<Long>> rateWindows = new ConcurrentHashMap<>();
    private ObjectProvider<MessageExecutionLinks> executionLinks;
    @org.springframework.beans.factory.annotation.Autowired public void setExecutionLinks(ObjectProvider<MessageExecutionLinks> links){this.executionLinks=links;}
    private ObjectProvider<AgentWorkbenchApi> workbench;
    private AgentMemoryIntents memoryIntents;
    @org.springframework.beans.factory.annotation.Autowired(required=false) public void setMemoryIntents(AgentMemoryIntents intents){this.memoryIntents=intents;}
    @org.springframework.beans.factory.annotation.Autowired public void setWorkbench(ObjectProvider<AgentWorkbenchApi> workbench){this.workbench=workbench;}

    private AgentActor actor(String username) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof TenantPrincipal principal))
            throw new BusinessException(401, "请使用有效账号登录");
        if (!principal.username().equals(username)) throw new BusinessException(403, "登录身份与请求用户不一致");
        var roles = auth.getAuthorities().stream().map(a -> a.getAuthority()).toList();
        AgentActor.Role role = roles.contains("ROLE_SUPERVISOR") ? AgentActor.Role.SUPERVISOR
                : roles.contains("ROLE_INSPECTOR") ? AgentActor.Role.INSPECTOR : null;
        if (role == null) throw new BusinessException(403, "当前账号没有检测助手权限");
        return new AgentActor(principal.userId(), principal.username(), role);
    }
    private AgentConversationApi api() {
        var api = agents.getIfAvailable();
        if (!Boolean.TRUE.equals(properties.getEnabled()) || api == null) throw new BusinessException(503, "智能助手尚未启用");
        return api;
    }
    @Override public AgentConversationApi.Status status(String username) {
        actor(username);
        var api = agents.getIfAvailable();
        return api == null || !Boolean.TRUE.equals(properties.getEnabled())
                ? new AgentConversationApi.Status("AgentScope", "DISABLED", null) : api.status();
    }
    @Override public ChatMessageResponse handleUserMessage(String username, ChatSendMessageRequest request) {
        return execute(actor(username), request, event -> {}, new AtomicReference<>(), new AtomicBoolean());
    }
    @Override public ChatMessageResponse handleQueuedMessage(String username,ChatSendMessageRequest request,String inputId,String entryPoint){
        return execute(actor(username),request,event->{},new AtomicReference<>(),new AtomicBoolean(),"AGUI".equals(entryPoint)?inputId:null,event->{},"WORKBENCH".equals(entryPoint));
    }
    @Override public SseEmitter streamUserMessage(String username, ChatSendMessageRequest request) {
        var actor = actor(username); api();
        var emitter = new SseEmitter(190_000L);
        var run = new AtomicReference<AgentConversationApi.Run>();
        var disconnected = new AtomicBoolean();
        Runnable cancel = () -> { disconnected.set(true); var current = run.get(); if (current != null) current.cancel().run(); };
        emitter.onCompletion(cancel); emitter.onTimeout(cancel); emitter.onError(error -> cancel.run());
        Runnable task = () -> {
            try {
                send(emitter, "connected", ChatStreamEvent.status(request.getSessionId(), "已连接智能助手"));
                var response = execute(actor, request, event -> send(emitter, event.getType(), event), run, disconnected);
                if (!disconnected.get()) send(emitter, "done", ChatStreamEvent.builder().type("done").sessionId(response.getSessionId()).messageResponse(response).build());
                emitter.complete();
            } catch (Exception error) {
                log.warn("AgentScope 聊天失败：errorType={}", error.getClass().getSimpleName());
                if (!disconnected.get()) {
                    try { send(emitter, "error", ChatStreamEvent.builder().type("error").sessionId(request.getSessionId()).message("智能助手执行失败，请稍后重试").build()); }
                    catch (RuntimeException ignored) {}
                }
                emitter.complete();
            }
        };
        executeAsync(task);
        return emitter;
    }
    private void executeAsync(Runnable task) {
        var traced = io.opentelemetry.context.Context.current().wrap(task);
        taskExecutor.execute(new DelegatingSecurityContextRunnable(traced, SecurityContextHolder.getContext()));
    }
    private ChatMessageResponse execute(AgentActor actor, ChatSendMessageRequest request, Consumer<ChatStreamEvent> output,
            AtomicReference<AgentConversationApi.Run> holder, AtomicBoolean disconnected) {
        return execute(actor, request, output, holder, disconnected, null, event -> {});
    }
    @Override public void assertOwned(AgentActor supplied,String sessionId) {
        if(supplied==null||!supplied.equals(actor(supplied.username())))throw new org.springframework.security.access.AccessDeniedException("登录身份不一致");
        if(sessionId==null||!sessionId.matches("[A-Za-z0-9_.-]{1,128}"))throw new IllegalArgumentException("会话编号无效");
        try{sessions.verifySessionOwner(supplied.username(),sessionId);}
        catch(BusinessException error){throw new org.springframework.security.access.AccessDeniedException("当前账号无权读取此会话");}
    }
    @Override public AgentChatSessionApi.Run start(AgentActor supplied, String sessionId, String requestId,
                                                   String question, Consumer<AgentConversationApi.Event> events) {
        if (supplied == null || !supplied.equals(actor(supplied.username())))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN, "登录身份不一致");
        api();
        if (sessionId == null || !sessionId.matches("[A-Za-z0-9_.-]{1,128}") || requestId == null
                || !requestId.matches("[A-Za-z0-9_-]{1,128}") || question == null || question.isBlank() || question.length() > 8000 || events == null)
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "会话请求格式不正确");
        try { sessions.verifySessionOwner(supplied.username(), sessionId); }
        catch (BusinessException error) { throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.valueOf(error.getCode()), error.getMessage()); }
        api().checkRequest(supplied, "AGUI", requestId);
        var request = new ChatSendMessageRequest(); request.setSessionId(sessionId); request.setContent(question);
        var result = new CompletableFuture<AgentChatSessionApi.Reply>();
        var holder = new AtomicReference<AgentConversationApi.Run>();
        var disconnected = new AtomicBoolean();
        Runnable cancel = () -> { disconnected.set(true); var run = holder.get(); if (run != null) run.cancel().run(); result.cancel(true); };
        executeAsync(() -> {
            try {
                var saved = execute(supplied, request, event -> {}, holder, disconnected, requestId, events);
                String text = saved.getContent(); java.util.List<AgentCards.Reference> cards = java.util.List.of();
                if (AgentCards.MESSAGE_TYPE.equals(saved.getMessageType())) {
                    var envelope = json.readValue(text, AgentCards.Envelope.class); text = envelope.text(); cards = envelope.cards();
                }
                var run = holder.get(); result.complete(new AgentChatSessionApi.Reply(text, run == null ? null : run.runId(), cards,saved.getId()));
            } catch (Exception error) {
                log.warn("持久 AG-UI 会话执行失败：errorType={}", error.getClass().getSimpleName());
                if (error instanceof BusinessException business && business.getMessage() != null && !business.getMessage().isBlank()) {
                    result.completeExceptionally(new BusinessException(business.getCode(), business.getMessage()));
                } else {
                    result.completeExceptionally(new IllegalStateException("智能助手执行失败，请稍后重试"));
                }
            }
        });
        return new AgentChatSessionApi.Run(result, cancel);
    }
    private ChatMessageResponse execute(AgentActor actor, ChatSendMessageRequest request, Consumer<ChatStreamEvent> output,
            AtomicReference<AgentConversationApi.Run> holder, AtomicBoolean disconnected, String requestId,
            Consumer<AgentConversationApi.Event> agentEvents) {
        return execute(actor,request,output,holder,disconnected,requestId,agentEvents,false);
    }
    private ChatMessageResponse execute(AgentActor actor, ChatSendMessageRequest request, Consumer<ChatStreamEvent> output,
            AtomicReference<AgentConversationApi.Run> holder, AtomicBoolean disconnected, String requestId,
            Consumer<AgentConversationApi.Event> agentEvents, boolean continuation) {
        var api = api();
        if (request == null || request.getContent() == null || request.getContent().isBlank() || request.getContent().length() > 8000)
            throw new BusinessException(400, "消息长度必须在 1 到 8000 字符之间");
        if (request.getSessionId() == null || request.getSessionId().isBlank()) request.setSessionId(sessions.getOrCreateActiveSession(actor.username()).getSessionId());
        String sessionId = request.getSessionId();
        sessions.verifySessionOwner(actor.username(), sessionId);
        String key = actor.userId() + ":" + sessionId;
        if (!active.add(key)) throw new BusinessException(409, "当前会话仍在处理上一轮请求");
        var tenant = new TenantContext(actor.userId(), actor.username());
        var trace = new CopyOnWriteArrayList<AgentConversationApi.Event>();
        String runId = UUID.randomUUID().toString();
        String state = "ERROR";
        try {
            enforceRate(actor.userId());
            if (disconnected.get()) throw new CancellationException();
            var stored = sessions.listMessages(actor.username(), sessionId);
            int keep = Math.min(38, Math.max(0, properties.getMaxHistoryMessages()));
            boolean compactCommand = request.getContent().stripLeading().startsWith("/compact");
            var history = new ArrayList<AgentConversationApi.Message>();
            var textHistory = stored.stream()
                    .map(message -> compactCommand ? compactHistory(message) : textHistory(message))
                    .filter(Objects::nonNull).filter(message -> "user".equals(message.getRole())
                    || "assistant".equals(message.getRole()) && (message.getMessageType() == null || "TEXT".equals(message.getMessageType())))
                    .filter(message -> message.getContent() != null && message.getContent().length() <= 8000).toList();
            for (var message : textHistory.subList(Math.max(0, textHistory.size() - keep), textHistory.size()))
                history.add(new AgentConversationApi.Message(message.getRole(), message.getContent()));
            history.add(new AgentConversationApi.Message("user", request.getContent()));
            var restriction = AgentRequestRestriction.detect(request.getContent()).orElse(null);
            boolean command=request.getContent().stripLeading().startsWith("/");
            boolean usePrivateContext = !continuation && !command && restriction == null;
            if (restriction == null) output.accept(ChatStreamEvent.status(sessionId, "智能助手正在处理问题"));
            ReferenceContext context = usePrivateContext ? referenceContext(actor, tenant, sessionId, request.getContent())
                    : new ReferenceContext("", List.of());
            Consumer<AgentConversationApi.Event> consume = event -> {
                if (disconnected.get()) throw new IllegalStateException("聊天通道已关闭");
                agentEvents.accept(event);
                if ("TEXT_CHUNK".equals(event.type())) output.accept(ChatStreamEvent.builder().type("chunk").sessionId(sessionId).content(event.text()).build());
                else if (!"MODEL_THINKING_DELTA".equals(event.type()) && trace.size() < 200) trace.add(event);
                if (event.type() != null && event.type().startsWith("MODEL_") && event.modelReceipt() != null
                        && event.modelReceipt().get("modelRequestId") instanceof String) {
                    var exec = new LinkedHashMap<String, Object>();
                    exec.put("type", event.type());
                    exec.put("agent", Objects.toString(event.agent(), ""));
                    for (String receiptKey : List.of("modelRequestId", "parentCallId", "modelId", "provider", "model",
                            "attempt", "durationMs", "firstContentMs", "nextModelId", "failureReason", "httpStatus",
                            "inputTokens", "outputTokens", "elapsedMs", "thinkingSummary")) {
                        if (event.modelReceipt().get(receiptKey) != null) exec.put(receiptKey, event.modelReceipt().get(receiptKey));
                    }
                    output.accept(ChatStreamEvent.builder().type("model").sessionId(sessionId).execution(exec).build());
                }
                if(java.util.Set.of("TOOL_STARTED","TOOL_COMPLETED","TOOL_ERROR","TOOL_CANCELLED").contains(event.type())&&event.callId()!=null&&event.tool()!=null) {
                    var exec=new LinkedHashMap<String,Object>();
                    exec.put("type",event.type());exec.put("callId",event.callId());exec.put("tool",event.tool());exec.put("agent",Objects.toString(event.agent(),""));
                    if(event.modelReceipt()!=null){
                        for(String receiptKey:List.of("durationMs","argsSummary","resultSummary","parentCallId"))if(event.modelReceipt().get(receiptKey)!=null)exec.put(receiptKey,event.modelReceipt().get(receiptKey));
                    }
                    output.accept(ChatStreamEvent.builder().type("tool").sessionId(sessionId).execution(exec).build());
                }
            };
            AgentConversationApi.Run run;
            if (!context.sources().isEmpty()) {
                run = api.startWithReferences(actor, sessionId, history, context, consume,
                        requestId == null ? "CHAT" : "AGUI", requestId == null ? runId : requestId);
            } else {
                run = requestId == null ? api.start(actor, sessionId, history, context.text(), consume)
                        : api.start(actor, sessionId, history, context.text(), consume, "AGUI", requestId);
            }
            holder.set(run);
            if (run.runId() != null) {
                runId = run.runId();
                output.accept(ChatStreamEvent.builder().type("run").sessionId(sessionId).execution(Map.of("runId", runId)).build());
            }
            if (disconnected.get()) run.cancel().run();
            if (disconnected.get()) throw new CancellationException();
            if(!continuation)sessions.appendUserMessage(tenant, sessionId, restriction == null ? request.getContent() : restriction.summary());
            String reply = run.result().get(Math.max(185,api.maxRunSeconds()+5), TimeUnit.SECONDS);
            if (disconnected.get()) throw new CancellationException();
            var cards = run.cards().get();
            String content = reply, messageType = "TEXT";
            if (cards != null && !cards.isEmpty()) {
                try { content = json.writeValueAsString(new AgentCards.Envelope(1,reply,run.runId(),cards)); messageType = AgentCards.MESSAGE_TYPE; }
                catch (Exception error) { log.warn("卡片编码失败，保留文字回答：errorType={}",error.getClass().getSimpleName()); }
            }
            var saved = sessions.appendAssistantMessage(tenant, sessionId, content, messageType, "AGENTSCOPE", null);
            saved.setRunId(run.runId());
            var links=executionLinks==null?null:executionLinks.getIfAvailable();
            if(links!=null)links.bind(tenant,sessionId,saved.getId(),run.runId());
            if(workbench!=null&&workbench.getIfAvailable()!=null&&saved.getId()!=null)workbench.getObject().turnSaved(actor,sessionId,saved.getId(),run.runId());
            try {
                dispatchMemories(actor, tenant, sessionId, key, request.getContent(), restriction == null, usePrivateContext,
                        run.runId(), saved.getId() != null ? saved.getId() : run.runId());
            } catch (RuntimeException error) { log.warn("对话记忆保存失败：errorType={}", error.getClass().getSimpleName()); }
            state = "COMPLETED";
            return saved;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt(); state = "CANCELLED"; throw new BusinessException("助手请求已取消");
        } catch (CancellationException error) {
            state = "CANCELLED"; throw new BusinessException("助手请求已取消");
        } catch (ExecutionException | TimeoutException error) {
            if(error.getCause() instanceof AgentConversationApi.UnverifiedAnswerException unverified)
                throw new BusinessException(unverified.getMessage());
            throw new BusinessException("智能助手执行失败，请稍后重试");
        } finally {
            var run = holder.get(); if (run != null && !run.result().isDone()) run.cancel().run();
            if (memoryIntents != null && run != null && !"COMPLETED".equals(state)) memoryIntents.discard(run.runId());
            if (!trace.isEmpty()) try {
                sessions.saveExecutionTrace(tenant, sessionId, json.writeValueAsString(Map.of("framework", "AgentScope", "runId", runId,
                        "status", state, "updatedAt", LocalDateTime.now().toString(), "events", trace)));
            } catch (Exception error) { log.warn("会话执行轨迹保存失败：errorType={}", error.getClass().getSimpleName()); }
            active.remove(key);
        }
    }
    /**
     * 是否提炼记忆由模型通过 save_memory 判断；用户明确要求记住时即使模型漏调也提炼用户原话。
     * 回答保存后才派发写入；本轮仍在等待后台任务或补充信息时先暂存，避免执行中触发记忆服务写锁。
     */
    private void dispatchMemories(AgentActor actor, TenantContext tenant, String sessionId, String key, String userText,
                                  boolean permitted, boolean privateContext, String runId, Object turnId) {
        var contents = new ArrayList<String>(memoryIntents == null ? List.of() : memoryIntents.take(runId));
        if (!permitted) return;
        // Personal facts come from the user's message. Generated answers and retrieved
        // business context must not become assertions attributed to the user.
        if (contents.isEmpty() && privateContext && AgentMemoryIntents.explicitRequest(userText)) contents.add(userText);
        if (waitingPhase(actor, sessionId) != null) {
            if (memoryIntents != null) memoryIntents.defer(key, contents);
            return;
        }
        if (memoryIntents != null) {
            var pending = memoryIntents.takeDeferred(key);
            for (int i = pending.size() - 1; i >= 0; i--) if (!contents.contains(pending.get(i))) contents.add(0, pending.get(i));
        }
        for (int i = 0; i < contents.size(); i++) {
            Object turn = i == 0 ? turnId : turnId + ":" + i;
            memory.addMemoryAsync(tenant, sessionId, contents.get(i),
                    Map.of("source", "agentscope-chat", "timestamp", System.currentTimeMillis(), "turn_id", turn));
        }
    }
    private String waitingPhase(AgentActor actor, String sessionId) {
        try {
            var api = workbench == null ? null : workbench.getIfAvailable();
            return api == null ? null : api.waitingPhase(actor, sessionId);
        } catch (RuntimeException error) {
            log.warn("工作台等待状态读取失败：errorType={}", error.getClass().getSimpleName());
            return null;
        }
    }
    private ReferenceContext referenceContext(AgentActor actor, TenantContext tenant, String sessionId, String query) {
        var personal = memory.accountReference(tenant, sessionId, query, 10, 2000);
        if (!Boolean.TRUE.equals(properties.getRagEnabled())) return personal;
        int available = 6000 - (personal.text().isBlank() ? 0 : personal.text().length() + 1);
        var documents = knowledge.retrieveAgentContext(query, new Identity(actor.userId(), actor.username(), actor.supervisor()), available);
        if (personal.text().isBlank()) return documents;
        if (documents.text().isBlank()) return personal;
        var sources = new ArrayList<>(documents.sources());
        sources.addAll(personal.sources());
        return new ReferenceContext(documents.text() + "\n" + personal.text(), sources);
    }

    private ChatMessageResponse compactHistory(ChatMessageResponse message) {
        if (message == null || message.getContent() == null) return null;
        String content = message.getContent().strip();
        if (content.isEmpty() || content.startsWith("/compact") || content.startsWith("已压缩当前会话上下文") || content.startsWith("当前暂无更早历史消息需要压缩")) {
            return null;
        }
        if ("assistant".equals(message.getRole())) {
            if ("GREETING".equals(message.getIntent())) return null;
            if (message.getMessageType() != null && !Set.of("TEXT", AgentCards.MESSAGE_TYPE).contains(message.getMessageType())) return null;
            String text = content;
            if (AgentCards.MESSAGE_TYPE.equals(message.getMessageType())) {
                try {
                    text = json.readValue(content, AgentCards.Envelope.class).text();
                } catch (Exception ignored) {
                    return null;
                }
            }
            if (text == null || text.isBlank()) return null;
            var copy = new ChatMessageResponse();
            copy.setRole("assistant");
            copy.setMessageType("TEXT");
            copy.setContent(text.length() > 400 ? text.substring(0, 399) + "…" : text);
            return copy;
        }
        return message;
    }

    private ChatMessageResponse textHistory(ChatMessageResponse message) {
        if (!"assistant".equals(message.getRole()) || "GREETING".equals(message.getIntent())) return message;
        if (message.getMessageType()!=null && !Set.of("TEXT",AgentCards.MESSAGE_TYPE).contains(message.getMessageType())) return null;
        // This fallback has no provenance reader. The workbench can rebuild its own authorized history.
        var placeholder = new ChatMessageResponse();
        placeholder.setRole("assistant");
        placeholder.setMessageType("TEXT");
        placeholder.setContent("[先前回答保留在聊天记录，业务事实请重新查询]");
        return placeholder;
    }
    @Override @org.springframework.transaction.annotation.Transactional(rollbackFor=Exception.class)
    public ChatMessageResponse confirmAction(String username, ChatConfirmActionRequest request) {
        var actor = actor(username); var tenant = new TenantContext(actor.userId(), actor.username());
        sessions.verifySessionOwner(username, request.getSessionId());
        if (request.isConfirmed()) throw new BusinessException(410, "旧版 Agent 动作已停用，请到业务页面执行操作");
        sessions.getPendingAction(tenant, request.getSessionId(), request.getActionId());
        if (!sessions.transitionPendingAction(tenant, request.getSessionId(), request.getActionId(), "PENDING", "CANCELLED", null))
            throw new BusinessException(409, "此动作已处理");
        return sessions.appendAssistantMessage(tenant, request.getSessionId(), "已取消旧版待确认动作", "TEXT", "AGENTSCOPE", null);
    }
    private void enforceRate(long userId) {
        long now = System.currentTimeMillis(); var window = rateWindows.computeIfAbsent(userId, ignored -> new ArrayDeque<>());
        synchronized (window) {
            while (!window.isEmpty() && now - window.peekFirst() >= 60_000) window.removeFirst();
            if (window.size() >= Math.max(1, properties.getMaxRequestsPerMinute())) throw new BusinessException(429, "聊天请求过于频繁，请稍后再试");
            window.addLast(now);
        }
    }
    private void send(SseEmitter emitter, String event, Object data) {
        try { emitter.send(SseEmitter.event().name(event).data(data)); }
        catch (Exception error) { throw new IllegalStateException("聊天通道已关闭"); }
    }
}
