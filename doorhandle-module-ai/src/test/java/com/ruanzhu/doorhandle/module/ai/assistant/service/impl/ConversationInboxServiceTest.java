package com.ruanzhu.doorhandle.module.ai.assistant.service.impl;

import com.ruanzhu.doorhandle.module.ai.assistant.service.ChatConversationService;
import com.ruanzhu.doorhandle.module.ai.assistant.service.ChatSessionService;

import com.ruanzhu.doorhandle.contracts.agent.*;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.module.ai.assistant.service.*;
import com.ruanzhu.doorhandle.framework.security.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.security.core.context.SecurityContextHolder;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.*;

@Timeout(15)
class ConversationInboxServiceTest {
    final AgentActor alice=new AgentActor(1,"alice",AgentActor.Role.INSPECTOR),bob=new AgentActor(2,"bob",AgentActor.Role.SUPERVISOR);
    JdbcTemplate jdbc;ChatSessionService sessions;ChatConversationService chat;BusinessUserDirectory users;AgentConversationControlApi control;
    ConversationInboxService inbox;final List<ConversationInboxService> services=new ArrayList<>();
    javax.sql.DataSource source(){return new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa","");}
    void installSchema()throws Exception{com.ruanzhu.doorhandle.module.ai.assistant.testsupport.CompactWorkflowFixture.install(jdbc);}
    void cleanupSchema(){}
    @BeforeEach void setup()throws Exception{
        jdbc=new JdbcTemplate(source());
        installSchema();
        sessions=mock(ChatSessionService.class);chat=mock(ChatConversationService.class);users=mock(BusinessUserDirectory.class);control=mock(AgentConversationControlApi.class);
        doCallRealMethod().when(chat).handleQueuedMessage(anyString(),any(),anyString(),anyString());
        when(users.current(1,"alice")).thenReturn(new BusinessUserDirectory.Identity(1,"alice",false));when(users.current(2,"bob")).thenReturn(new BusinessUserDirectory.Identity(2,"bob",true));
        when(sessions.resolveTenantForSystemCallback(anyString())).thenAnswer(inv->new TenantContext("bob".equals(inv.getArgument(0))?2L:1L,"bob".equals(inv.getArgument(0))?"bob":"alice"));
        when(control.inspect(any(),anyString())).thenAnswer(inv->new AgentConversationControlApi.View(inv.getArgument(1),null,"IDLE",0,false,""));when(control.maxRunSeconds()).thenReturn(1800);inbox=create();
    }
    ConversationInboxService create(){var provider=mock(ObjectProvider.class);when(provider.getIfAvailable()).thenReturn(control);when(provider.getObject()).thenReturn(control);var service=new ConversationInboxService(jdbc,new DataSourceTransactionManager(jdbc.getDataSource()),sessions,chat,users,provider);service.schema();services.add(service);return service;}
    @AfterEach void close(){try{services.forEach(ConversationInboxService::close);SecurityContextHolder.clearContext();cleanupSchema();}finally{if(jdbc!=null&&jdbc.getDataSource() instanceof com.zaxxer.hikari.HikariDataSource pool)pool.close();}}
    ConversationInboxService.Item enqueue(String text){return inbox.enqueue(alice,"s1",UUID.randomUUID().toString(),"NEXT_TURN",text);}
    String status(String id){return jdbc.queryForObject("SELECT status FROM workflow_instance WHERE workflow_id=?",String.class,id);}
    void claimWithoutDispatch(String id) {
        var store=new com.ruanzhu.doorhandle.framework.persistence.workflow.JdbcWorkflowStore(jdbc,new com.fasterxml.jackson.databind.ObjectMapper());
        new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())).executeWithoutResult(tx->{
            var row=store.find(com.ruanzhu.doorhandle.framework.persistence.workflow.WorkflowKind.CONVERSATION_INPUT,id).orElseThrow();
            var payload=store.payload(row,com.ruanzhu.doorhandle.framework.persistence.workflow.WorkflowPayloads.ConversationInputV1.class);
            store.claim(row,"STARTED",payload.withContent("",payload.contentSha256()),null,store.now().plusHours(1),Duration.ofHours(1));
        });
    }
    Duration executionWait(){return Duration.ofSeconds(3);}
    void completed(String id){await().atMost(executionWait()).until(()->"COMPLETED".equals(status(id)));}
    void active(){when(control.inspect(any(),anyString())).thenReturn(new AgentConversationControlApi.View("s1","run-1","RUNNING",0,true,""));}
    ConversationInboxService.OrderEntry order(ConversationInboxService.Item item) {
        return new ConversationInboxService.OrderEntry(item.id(),item.revision());
    }
    @Test void onlyTrustedContinuationIngressCanPersistTheInternalOrigin(){
        String id=UUID.randomUUID().toString();
        assertThatThrownBy(()->inbox.submit(alice,"s1",id,"NEXT_TURN","continue","WORKBENCH",false,true)).hasMessageContaining("入口无效");
        inbox.enqueueContinuation(alice,"s1",id,"continue");
        assertThat(jdbc.queryForObject("SELECT payload_json FROM workflow_instance WHERE workflow_id=?",String.class,id)).contains("WORKBENCH");
        inbox.dispatch();completed(id);
        verify(chat).handleQueuedMessage(eq("alice"),argThat(r->r.getContent().equals("continue")),eq(id),eq("WORKBENCH"));
    }
    @Test void directAndPromotedGuidanceAppendExactlyOnceAndCannotBeClaimedAsFutureTurns() {
        active();
        var delivered=new ArrayList<AgentSteeringInboxApi.Input>();
        doAnswer(inv -> {
            java.util.function.Supplier<AgentSteeringInboxApi.Input> commit=inv.getArgument(3);
            delivered.add(commit.get());
            return null;
        }).when(control).guide(eq(alice),eq("s1"),eq("run-1"),any());
        String fresh=UUID.randomUUID().toString();
        inbox.guide(alice,"s1",fresh,"run-1","first",null,"CHAT");
        inbox.guide(alice,"s1",fresh,"run-1","first",null,"CHAT");
        var queued=enqueue("second");
        assertThatThrownBy(() -> inbox.guide(alice,"s1",queued.id(),"run-1","second",queued.revision()+1,"AGUI")).hasMessageContaining("409");
        inbox.guide(alice,"s1",queued.id(),"run-1","second",queued.revision(),"AGUI");
        assertThat(delivered).containsExactly(new AgentSteeringInboxApi.Input(fresh,"first"),new AgentSteeringInboxApi.Input(queued.id(),"second"));
        assertThat(status(fresh)).isEqualTo("APPLIED");
        assertThat(status(queued.id())).isEqualTo("APPLIED");
        assertThat(inbox.take(alice,"s1","run-1")).isEmpty();
        verify(sessions,times(1)).appendUserMessage(any(),eq("s1"),eq("first"));
        verify(sessions,times(1)).appendUserMessage(any(),eq("s1"),eq("second"));
    }
    @Test void bothRolesRejectRestrictedGuidanceFromDirectQueueEditAndPromotion() {
        active();
        doAnswer(inv->((java.util.function.Supplier<?>)inv.getArgument(3)).get())
                .when(control).guide(any(),anyString(),eq("run-1"),any());
        for(var actor:List.of(alice,bob)){
            String session=actor.supervisor()?"bob":"s1";
            for(var text:List.of("请查看账号的登录密码。","请在终端执行一条命令。")){
                String direct=UUID.randomUUID().toString();
                assertThatThrownBy(()->inbox.guide(actor,session,direct,"run-1",text,null,"CHAT")).hasMessageContaining("403");
                assertThatThrownBy(()->inbox.enqueue(actor,session,direct,"NEXT_STEP",text,"AGUI")).hasMessageContaining("403");
                assertThat(jdbc.queryForList("SELECT id FROM workflow_instance WHERE workflow_id=?",direct)).isEmpty();
                var queued=inbox.enqueue(actor,session,UUID.randomUUID().toString(),"NEXT_TURN",text);
                assertThatThrownBy(()->inbox.steer(actor,session,queued.id(),queued.revision(),"run-1")).hasMessageContaining("403");
                assertThatThrownBy(()->inbox.guide(actor,session,queued.id(),"run-1",text,queued.revision()+1,"AGUI")).hasMessageContaining("409");
                assertThatThrownBy(()->inbox.guide(actor,session,queued.id(),"run-1",text,queued.revision(),"AGUI")).hasMessageContaining("403");
                assertThat(inbox.list(actor,session)).contains(queued);
                var allowed=inbox.enqueue(actor,session,UUID.randomUUID().toString(),"NEXT_STEP","继续核对当前记录");
                assertThatThrownBy(()->inbox.change(actor,session,allowed.id(),allowed.revision(),text)).hasMessageContaining("403");
                assertThat(inbox.list(actor,session)).contains(allowed);
                inbox.change(actor,session,allowed.id(),allowed.revision(),null);
            }
        }
        verify(sessions,never()).appendUserMessage(any(),anyString(),anyString());
        verifyNoInteractions(chat);
    }
    @Test void preexistingRestrictedGuidanceIsClearedWithoutHistoryModelOrIdleFallback(){
        var activeItem=enqueue("请查看账号的登录密码。");
        var idleItem=enqueue("请在终端执行一条命令。");
        var store=new com.ruanzhu.doorhandle.framework.persistence.workflow.JdbcWorkflowStore(jdbc,new com.fasterxml.jackson.databind.ObjectMapper());
        new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())).executeWithoutResult(tx->{
            for(var item:List.of(activeItem,idleItem)){
                var row=store.find(com.ruanzhu.doorhandle.framework.persistence.workflow.WorkflowKind.CONVERSATION_INPUT,item.id()).orElseThrow();
                var body=store.payload(row,com.ruanzhu.doorhandle.framework.persistence.workflow.WorkflowPayloads.ConversationInputV1.class);
                store.transition(row,"QUEUED",body.withMode("NEXT_STEP"),item.id().equals(activeItem.id())?"run-active":"run-ended",null,row.expiresAt());
            }
        });
        assertThat(inbox.take(alice,"s1","run-active")).isEmpty();
        inbox.dispatch();
        assertThat(inbox.list(alice,"s1")).hasSize(2).allSatisfy(item->{assertThat(item.status()).isEqualTo("FAILED");assertThat(item.content()).isEmpty();});
        assertThat(jdbc.queryForList("SELECT action FROM audit_event WHERE action LIKE 'GUIDANCE_DENIED_%'",String.class))
                .containsExactlyInAnyOrder("GUIDANCE_DENIED_PROTECTED_CREDENTIALS","GUIDANCE_DENIED_TERMINAL_EXECUTION");
        verify(sessions,never()).appendUserMessage(any(),anyString(),anyString());
        verifyNoInteractions(chat);
    }
    @Test void idleSubmitStartsImmediatelyAndOtherMessagesWaitInTheSavedOrder() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var executed = new CopyOnWriteArrayList<String>();
        when(chat.handleUserMessage(anyString(),any())).thenAnswer(inv -> {
            var request=inv.getArgument(1,com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.ChatSendMessageRequest.class);
            executed.add(request.getContent());
            if ("first".equals(request.getContent())) { entered.countDown(); release.await(5,TimeUnit.SECONDS); }
            return null;
        });
        String id=UUID.randomUUID().toString();
        var first=inbox.submit(alice,"s1",id,"NEXT_TURN","first","CHAT",true,false);
        try {
            assertThat(first.status()).isEqualTo("STARTED");
            assertThat(entered.await(2,TimeUnit.SECONDS)).isTrue();
            assertThat(inbox.submit(alice,"s1",id,"NEXT_TURN","first","CHAT",true,true).status()).isEqualTo("STARTED");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_event WHERE action='ENQUEUED'",Integer.class)).isZero();
            assertThatThrownBy(()->inbox.submit(alice,"s1",UUID.randomUUID().toString(),"NEXT_TURN","closed","CHAT",true,false)).hasMessageContaining("409");
            var a=inbox.submit(alice,"s1",UUID.randomUUID().toString(),"NEXT_TURN","A","AGUI",true,true);
            var b=enqueue("B");
            var c=enqueue("C");
            assertThat(a.status()).isEqualTo("QUEUED");
            inbox.reorder(alice,"s1",List.of(order(c),order(a),order(b)));
            assertThatThrownBy(()->inbox.reorder(alice,"s1",List.of(order(a),order(b),order(c)))).hasMessageContaining("409");
            var d=enqueue("D");
            var restarted=create();
            assertThat(restarted.list(alice,"s1").stream().filter(row->"QUEUED".equals(row.status())).map(ConversationInboxService.Item::content))
                    .containsExactly("D","B","A","C");
            release.countDown(); completed(first.id());
            for (var item:List.of(c,a,b,d)) { restarted.dispatch(); completed(item.id()); }
            assertThat(executed).containsExactly("first","C","A","B","D");
        } finally { release.countDown(); }
    }
    @Test void aStaleDropCannotOverwriteAnEditNewArrivalWithdrawalOrAnotherSession() {
        var a=enqueue("A"); var b=enqueue("B");
        var c=enqueue("C");
        assertThatThrownBy(()->inbox.reorder(alice,"s1",List.of(order(b),order(a)))).hasMessageContaining("409");
        assertThatThrownBy(()->inbox.reorder(alice,"s1",List.of(order(b),order(a),order(a)))).hasMessageContaining("409");
        assertThat(inbox.list(alice,"s1")).extracting(ConversationInboxService.Item::revision).containsOnly(0);
        assertThatThrownBy(()->inbox.reorder(bob,"s1",List.of(order(b),order(a),order(c)))).hasMessageContaining("404");
        inbox.change(alice,"s1",c.id(),0,null);
        assertThatThrownBy(()->inbox.reorder(alice,"s1",List.of(order(b),order(c),order(a)))).hasMessageContaining("409");
        inbox.change(alice,"s1",a.id(),0,"edited");
        assertThatThrownBy(()->inbox.reorder(alice,"s1",List.of(order(b),order(a)))).hasMessageContaining("409");
    }
    @Test void steeringInputsRespectReorderedDeliveryAtTheCurrentBoundary() {
        active();
        var a=inbox.submit(alice,"s1",UUID.randomUUID().toString(),"NEXT_STEP","A","CHAT",true,true);
        var b=inbox.submit(alice,"s1",UUID.randomUUID().toString(),"NEXT_STEP","B","CHAT",true,true);
        inbox.reorder(alice,"s1",List.of(order(b),order(a)));
        assertThat(inbox.take(alice,"s1","run-1")).extracting(AgentSteeringInboxApi.Input::id).containsExactly(b.id(),a.id());
    }
    @Test void promotingAPendingMessageKeepsItsIdentityDeadlineAndOriginalSubmissionReceipt(){
        var queued=enqueue("PROMOTE_ME");var deadline=jdbc.queryForMap("SELECT expires_at FROM workflow_instance").get("expires_at");active();
        var promoted=inbox.steer(alice,"s1",queued.id(),0,"run-1");
        assertThat(promoted).satisfies(item->{assertThat(item.id()).isEqualTo(queued.id());assertThat(item.mode()).isEqualTo("NEXT_STEP");assertThat(item.targetRunId()).isEqualTo("run-1");assertThat(item.revision()).isEqualTo(1);});
        assertThat(jdbc.queryForMap("SELECT expires_at FROM workflow_instance").get("expires_at")).isEqualTo(deadline);
        assertThat(inbox.enqueue(alice,"s1",queued.id(),"NEXT_TURN","PROMOTE_ME").id()).isEqualTo(queued.id());
        inbox.dispatch();verifyNoInteractions(chat);
        assertThat(inbox.take(alice,"s1","run-1")).containsExactly(new AgentSteeringInboxApi.Input(queued.id(),"PROMOTE_ME"));assertThat(inbox.take(alice,"s1","run-1")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_instance",Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT * FROM audit_event WHERE action='PROMOTED_NEXT_STEP'")).hasSize(1).allSatisfy(row->assertThat(row.toString()).doesNotContain("PROMOTE_ME"));
    }
    @Test void promotionRejectsStaleEditsWithdrawalsAndDifferentRuns(){
        active();var queued=enqueue("before");inbox.change(alice,"s1",queued.id(),0,"after");
        assertThatThrownBy(()->inbox.steer(alice,"s1",queued.id(),0,"run-1")).hasMessageContaining("409");
        assertThatThrownBy(()->inbox.steer(alice,"s1",queued.id(),1,"run-2")).hasMessageContaining("409");
        inbox.change(alice,"s1",queued.id(),1,null);assertThatThrownBy(()->inbox.steer(alice,"s1",queued.id(),2,"run-1")).hasMessageContaining("409");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_event WHERE action='PROMOTED_NEXT_STEP'",Integer.class)).isZero();
    }
    @Test void promotionRequiresAnActiveRunAnOwnedSessionAndUnexpiredInput(){
        var queued=enqueue("pending");assertThatThrownBy(()->inbox.steer(alice,"s1",queued.id(),0,"run-1")).hasMessageContaining("409");active();
        assertThatThrownBy(()->inbox.steer(bob,"bob",queued.id(),0,"run-1")).hasMessageContaining("404");
        assertThatThrownBy(()->inbox.steer(alice,"other-session",queued.id(),0,"run-1")).hasMessageContaining("404");
        jdbc.update("UPDATE workflow_instance SET expires_at=?",LocalDateTime.now().minusDays(1));assertThatThrownBy(()->inbox.steer(alice,"s1",queued.id(),0,"run-1")).hasMessageContaining("409");
        assertThat(inbox.list(alice,"s1").get(0).mode()).isEqualTo("NEXT_TURN");
    }
    @Test void promotionUsesTheSameSteeringQuotaAndLengthLimit(){
        active();var longInput=enqueue("x".repeat(4001));assertThatThrownBy(()->inbox.steer(alice,"s1",longInput.id(),0,"run-1")).hasMessageContaining("400");
        for(int i=0;i<6;i++)inbox.enqueue(alice,"s1",UUID.randomUUID().toString(),"NEXT_STEP","focus-"+i);
        var queued=enqueue("pending");assertThatThrownBy(()->inbox.steer(alice,"s1",queued.id(),0,"run-1")).hasMessageContaining("429");assertThat(inbox.list(alice,"s1").get(0).mode()).isEqualTo("NEXT_TURN");
    }
    @Test void promotionRollsBackWhenItsAuditCannotBeStored(){
        active();var queued=enqueue("PRIVATE");jdbc.execute("ALTER TABLE audit_event ADD CONSTRAINT deny_promotion CHECK(action<>'PROMOTED_NEXT_STEP')");
        assertThatThrownBy(()->inbox.steer(alice,"s1",queued.id(),0,"run-1")).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(inbox.list(alice,"s1").get(0)).satisfies(item->{assertThat(item.mode()).isEqualTo("NEXT_TURN");assertThat(item.revision()).isZero();assertThat(item.targetRunId()).isNull();});
    }
    @Test void explicitInputIsDurableIdempotentAndAuditContainsNoBody(){
        var item=enqueue("PRIVATE_INPUT");var again=inbox.enqueue(alice,"s1",item.id(),"NEXT_TURN","PRIVATE_INPUT");assertThat(again.id()).isEqualTo(item.id());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_instance",Integer.class)).isEqualTo(1);assertThat(jdbc.queryForMap("SELECT * FROM audit_event").toString()).doesNotContain("PRIVATE_INPUT");
        assertThatThrownBy(()->inbox.enqueue(alice,"s1",item.id(),"NEXT_STEP","PRIVATE_INPUT")).hasMessageContaining("409");
    }
    @Test void editedInputRetainsTheOriginalEnqueueReceipt(){
        var item=enqueue("original");inbox.change(alice,"s1",item.id(),0,"edited");
        assertThat(inbox.enqueue(alice,"s1",item.id(),"NEXT_TURN","original").content()).isEqualTo("edited");
        assertThatThrownBy(()->inbox.enqueue(alice,"s1",item.id(),"NEXT_TURN","edited")).hasMessageContaining("409");
    }
    @Test void editsAndWithdrawalRequireTheCurrentVersionAndPreserveOnlyHashesAfterWithdrawal(){
        var queued=enqueue("first");var edited=inbox.change(alice,"s1",queued.id(),0,"edited");assertThat(edited.revision()).isEqualTo(1);
        assertThatThrownBy(()->inbox.change(alice,"s1",queued.id(),0,null)).hasMessageContaining("409");
        assertThat(inbox.change(alice,"s1",queued.id(),1,null)).satisfies(item->{assertThat(item.status()).isEqualTo("CANCELLED");assertThat(item.content()).isEmpty();});
        inbox.dispatch();verifyNoInteractions(chat);
    }
    @Test void stableAccountIdProtectsMessagesEvenWhenNoThreadSecurityContextExists(){
        var queued=enqueue("PRIVATE_INPUT");assertThatThrownBy(()->inbox.list(bob,"s1")).hasMessageContaining("404");assertThatThrownBy(()->inbox.change(bob,"bob",queued.id(),0,null)).hasMessageContaining("404");assertThat(status(queued.id())).isEqualTo("QUEUED");
    }
    @Test void steeringIsDeliveredOnceAndAddedToConversationHistoryWithStableTenant(){
        active();var queued=inbox.enqueue(alice,"s1",UUID.randomUUID().toString(),"NEXT_STEP","FOCUS");
        assertThat(inbox.take(alice,"s1","other-run")).isEmpty();assertThat(inbox.take(alice,"s1","run-1")).containsExactly(new AgentSteeringInboxApi.Input(queued.id(),"FOCUS"));assertThat(inbox.take(alice,"s1","run-1")).isEmpty();
        verify(sessions).appendUserMessage(new TenantContext(1L,"alice"),"s1","FOCUS");assertThat(status(queued.id())).isEqualTo("APPLIED");assertThat(inbox.list(alice,"s1").get(0).content()).isEmpty();
    }
    @Test void aSteerThatMissedTheFinalBoundaryBecomesANormalNextTurn(){
        active();var queued=inbox.enqueue(alice,"s1",UUID.randomUUID().toString(),"NEXT_STEP","LATE_STEERING");
        when(control.inspect(any(),anyString())).thenReturn(new AgentConversationControlApi.View("s1",null,"IDLE",0,false,""));inbox.dispatch();completed(queued.id());
        assertThat(inbox.list(alice,"s1").get(0).mode()).isEqualTo("NEXT_TURN");verify(chat).handleUserMessage(eq("alice"),argThat(request->"LATE_STEERING".equals(request.getContent())));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_event WHERE action='FALLBACK_NEXT_TURN'",Integer.class)).isEqualTo(1);
    }
    @Test void concurrentDispatchersCannotRunTwoInputsOfTheSameSession()throws Exception{
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);when(chat.handleUserMessage(anyString(),any())).thenAnswer(inv->{entered.countDown();release.await(5,TimeUnit.SECONDS);return null;});
        var first=enqueue("one");var second=enqueue("two");var other=create();try{inbox.dispatch();assertThat(entered.await(2,TimeUnit.SECONDS)).isTrue();other.dispatch();assertThat(status(second.id())).isEqualTo("QUEUED");verify(chat,times(1)).handleUserMessage(anyString(),any());release.countDown();completed(first.id());other.dispatch();completed(second.id());}finally{release.countDown();}
    }
    @Test void queuedMessagesSurviveRestartButStartedMessagesAreNotReplayed(){
        var queued=enqueue("after-restart");inbox.close();var restarted=create();restarted.dispatch();completed(queued.id());
        var started=restarted.enqueue(alice,"s1",UUID.randomUUID().toString(),"NEXT_TURN","do-not-replay");claimWithoutDispatch(started.id());
        restarted.dispatch();verify(chat,times(1)).handleUserMessage(anyString(),any());assertThat(status(started.id())).isEqualTo("STARTED");
    }
    @Test void backgroundExecutionUsesFreshRoleAndNeverStoresCredentials(){
        var queued=enqueue("query");when(users.current(1,"alice")).thenReturn(new BusinessUserDirectory.Identity(1,"alice",true));
        when(chat.handleUserMessage(anyString(),any())).thenAnswer(inv->{var principal=(TenantPrincipal)SecurityContextHolder.getContext().getAuthentication().getPrincipal();assertThat(principal.userId()).isEqualTo(1L);assertThat(principal.getPassword()).isEmpty();assertThat(principal.authorities()).extracting("authority").containsExactly("ROLE_SUPERVISOR");return null;});
        inbox.dispatch();completed(queued.id());assertThat(jdbc.queryForMap("SELECT * FROM workflow_instance").toString()).doesNotContain("ROLE_SUPERVISOR","password");
    }
    @Test void failedAdmissionAuditRollsBackTheInput(){
        jdbc.execute("ALTER TABLE audit_event ADD CONSTRAINT deny_admission CHECK(action<>'ENQUEUED')");assertThatThrownBy(()->enqueue("PRIVATE")).isInstanceOf(org.springframework.dao.DataAccessException.class);assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_instance",Integer.class)).isZero();
    }
    @Test void deliveryAuditFailureRollsBackBothQueuedStateAndConversationAppend(){
        active();var queued=inbox.enqueue(alice,"s1",UUID.randomUUID().toString(),"NEXT_STEP","PRIVATE");jdbc.execute("CREATE TABLE fixture_chat(body VARCHAR(8000))");
        try {
            when(sessions.appendUserMessage(any(TenantContext.class),anyString(),anyString())).thenAnswer(inv->{jdbc.update("INSERT INTO fixture_chat(body) VALUES(?)",inv.<String>getArgument(2));return null;});
            jdbc.execute("ALTER TABLE audit_event ADD CONSTRAINT deny_delivery CHECK(action<>'APPLIED_AT_BOUNDARY')");
            assertThatThrownBy(()->inbox.take(alice,"s1","run-1")).isInstanceOf(org.springframework.dao.DataAccessException.class);assertThat(status(queued.id())).isEqualTo("QUEUED");assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM fixture_chat",Integer.class)).isZero();
        } finally {
            // Only this successfully created helper belongs to this test, not to the 27-table fixture.
            jdbc.execute("DROP TABLE fixture_chat");
        }
    }
    @Test void expirationClearsPendingBodyAndPreventsExecution(){var queued=enqueue("EXPIRED_PRIVATE");jdbc.update("UPDATE workflow_instance SET expires_at=?",LocalDateTime.now().minusDays(1));inbox.dispatch();assertThat(status(queued.id())).isEqualTo("EXPIRED");assertThat(inbox.list(alice,"s1").get(0).content()).isEmpty();verifyNoInteractions(chat);}
    @Test void accountRevocationAndExecutionFailureNeverAutomaticallyRetry(){var queued=enqueue("first");when(users.current(1,"alice")).thenThrow(new SecurityException());inbox.dispatch();assertThat(status(queued.id())).isEqualTo("FAILED");verifyNoInteractions(chat);}
    @Test void failedExecutionIsTerminal(){var queued=enqueue("query");when(chat.handleUserMessage(anyString(),any())).thenThrow(new IllegalStateException("PRIVATE_ERROR"));inbox.dispatch();await().atMost(Duration.ofSeconds(3)).until(()->"FAILED".equals(status(queued.id())));inbox.dispatch();verify(chat,times(1)).handleUserMessage(anyString(),any());assertThat(jdbc.queryForList("SELECT * FROM audit_event").toString()).doesNotContain("PRIVATE_ERROR");}
    @Test void pausedSessionsKeepQueuedMessagesWaiting(){var queued=enqueue("wait");when(control.inspect(any(),anyString())).thenReturn(new AgentConversationControlApi.View("s1","run-1","PAUSED",2,true,""));inbox.dispatch();assertThat(status(queued.id())).isEqualTo("QUEUED");verifyNoInteractions(chat);}
    @Test void missingMigrationFailsBeforeEnablingDispatch(){
        // Keep the real parent table and its foreign-key references intact while hiding its expected name.
        jdbc.execute("ALTER TABLE audit_event RENAME TO fixture_missing_audit_event");
        try {
            assertThatThrownBy(inbox::schema).hasMessageContaining("compact/005-workflow-runtime.sql");
        } finally {
            jdbc.execute("ALTER TABLE fixture_missing_audit_event RENAME TO audit_event");
        }
        inbox.schema();
    }
    @Test void actualSchedulerDispatchesPersistedInputAfterApplicationReadiness(){var queued=enqueue("ready");inbox.startDispatcher();completed(queued.id());verify(chat,times(1)).handleUserMessage(anyString(),any());}
    @Test void lastQuotaSlotIsSerializedAcrossConcurrentRequests()throws Exception{
        for(int i=0;i<15;i++)enqueue("pending-"+i);var workers=Executors.newFixedThreadPool(2);var start=new CountDownLatch(1);
        try{Callable<Integer> attempt=()->{start.await();try{enqueue("last");return 1;}catch(org.springframework.web.server.ResponseStatusException error){assertThat(error.getStatusCode().value()).isEqualTo(429);return 0;}};var first=workers.submit(attempt);var second=workers.submit(attempt);start.countDown();assertThat(first.get(4,TimeUnit.SECONDS)+second.get(4,TimeUnit.SECONDS)).isEqualTo(1);}finally{workers.shutdownNow();}
    }
    @Test void twoBusyAccountsCannotHideTheNextReadyAccountBehindThirtyTwoInputs(){
        var charlie=new AgentActor(3,"charlie",AgentActor.Role.INSPECTOR);
        when(users.current(3,"charlie")).thenReturn(new BusinessUserDirectory.Identity(3,"charlie",false));
        when(sessions.resolveTenantForSystemCallback("charlie")).thenReturn(new TenantContext(3L,"charlie"));
        when(control.inspect(any(),anyString())).thenAnswer(inv->{AgentActor actor=inv.getArgument(0);String session=inv.getArgument(1);return new AgentConversationControlApi.View(session,actor.userId()==3?null:"busy-run",actor.userId()==3?"IDLE":"RUNNING",0,false,"");});
        for(int i=0;i<16;i++)enqueue("alice-wait-"+i);
        for(int i=0;i<16;i++)inbox.enqueue(bob,"bob",UUID.randomUUID().toString(),"NEXT_TURN","bob-wait-"+i);
        var ready=inbox.enqueue(charlie,"charlie",UUID.randomUUID().toString(),"NEXT_TURN","ready-charlie");
        inbox.dispatch();completed(ready.id());
        verify(chat,times(1)).handleUserMessage(eq("charlie"),argThat(request->"ready-charlie".equals(request.getContent())));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_instance WHERE status='QUEUED'",Integer.class)).isEqualTo(32);
    }
    @Test void readyAccountsAlternateWhileTheirOwnMessagesStayInOrder(){
        var delivered=new CopyOnWriteArrayList<String>();
        when(chat.handleUserMessage(anyString(),any())).thenAnswer(inv->{delivered.add(inv.getArgument(0)+":"+((com.ruanzhu.doorhandle.module.ai.assistant.dto.chat.ChatSendMessageRequest)inv.getArgument(1)).getContent());return null;});
        var a1=enqueue("first");var a2=enqueue("second");var a3=enqueue("third");
        var b1=inbox.enqueue(bob,"bob",UUID.randomUUID().toString(),"NEXT_TURN","first");
        var b2=inbox.enqueue(bob,"bob",UUID.randomUUID().toString(),"NEXT_TURN","second");
        inbox.dispatch();completed(a1.id());inbox.dispatch();completed(b1.id());
        inbox.dispatch();completed(a2.id());inbox.dispatch();completed(b2.id());inbox.dispatch();completed(a3.id());
        assertThat(delivered).containsExactly("alice:first","bob:first","alice:second","bob:second","alice:third");
    }
    @Test void moreThanThirtyTwoBusyOwnersAreVisitedInBoundedPages(){
        when(control.inspect(any(),anyString())).thenAnswer(inv->{AgentActor actor=inv.getArgument(0);String session=inv.getArgument(1);return new AgentConversationControlApi.View(session,actor.userId()==34?null:"busy-run",actor.userId()==34?"IDLE":"RUNNING",0,false,"");});
        ConversationInboxService.Item ready=null;
        for(long user=1;user<=34;user++){
            String name="owner-"+user,session="session-"+user;
            var actor=new AgentActor(user,name,AgentActor.Role.INSPECTOR);
            when(users.current(user,name)).thenReturn(new BusinessUserDirectory.Identity(user,name,false));
            when(sessions.resolveTenantForSystemCallback(session)).thenReturn(new TenantContext(user,name));
            ready=inbox.enqueue(actor,session,UUID.randomUUID().toString(),"NEXT_TURN","page-test");
        }
        inbox.dispatch();verifyNoInteractions(chat);inbox.dispatch();completed(ready.id());
        verify(chat,times(1)).handleUserMessage(eq("owner-34"),any());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_instance WHERE status='QUEUED'",Integer.class)).isEqualTo(33);
    }
    @Test void newlyArrivingAccountsCannotKeepTheRoundFromReturningToExistingAccounts(){
        var first=enqueue("first");var second=enqueue("second");
        var b=inbox.enqueue(bob,"bob",UUID.randomUUID().toString(),"NEXT_TURN","bob");
        inbox.dispatch();completed(first.id());
        when(users.current(3,"charlie")).thenReturn(new BusinessUserDirectory.Identity(3,"charlie",false));
        when(sessions.resolveTenantForSystemCallback("charlie")).thenReturn(new TenantContext(3L,"charlie"));
        var later=inbox.enqueue(new AgentActor(3,"charlie",AgentActor.Role.INSPECTOR),"charlie",UUID.randomUUID().toString(),"NEXT_TURN","later");
        inbox.dispatch();completed(b.id());inbox.dispatch();completed(second.id());
        assertThat(status(later.id())).isEqualTo("QUEUED");
        inbox.dispatch();completed(later.id());
    }
    @Test void gracefulShutdownLetsAnAdmittedShortExecutionFinishBeforeClosingPersistence()throws Exception{
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
        var interrupted=new java.util.concurrent.atomic.AtomicBoolean();
        when(chat.handleUserMessage(anyString(),any())).thenAnswer(inv->{entered.countDown();try{release.await(3,TimeUnit.SECONDS);}catch(InterruptedException error){interrupted.set(true);throw new IllegalStateException(error);}return null;});
        var input=enqueue("finish-before-shutdown");inbox.dispatch();assertThat(entered.await(2,TimeUnit.SECONDS)).isTrue();
        var closer=Executors.newSingleThreadExecutor();
        try{
            var closing=closer.submit(inbox::close);
            await().during(Duration.ofMillis(150)).atMost(Duration.ofSeconds(1)).until(()->!closing.isDone());
            release.countDown();closing.get(3,TimeUnit.SECONDS);
            assertThat(status(input.id())).isEqualTo("COMPLETED");assertThat(interrupted).isFalse();
        }finally{release.countDown();closer.shutdownNow();}
    }
    private String unresolvedInput(long legacyId,String mode,String runId,String content,String evidence)throws Exception{
        var json=new com.fasterxml.jackson.databind.ObjectMapper();String id=UUID.randomUUID().toString();
        String contentDigest=inputDigest(content),requestDigest=inputDigest(alice.userId()+"|2:s1|"+mode+"|CHAT|"+contentDigest);
        String payload=json.writeValueAsString(new com.ruanzhu.doorhandle.framework.persistence.workflow.WorkflowPayloads.ConversationInputV1(
                alice.username(),mode,mode,"CHAT",content,contentDigest));
        String auditPayload=json.writeValueAsString(new com.ruanzhu.doorhandle.framework.persistence.workflow.AuditPayloads.ConversationInputV1("QUEUED"));
        String auditEvidence=json.writeValueAsString(Map.of("protocol","doorhandle-legacy-clock-v1","status","UNRESOLVED",
                "sourceTable","agent_conversation_input_audit","sourceKey",Map.of("id",legacyId),"sourceSnapshotSha256","a".repeat(64),
                "sourceRowSha256","b".repeat(64),"sourceWallTimes",Map.of("created_at","2026-10-17 11:45:27.244980")));
        // Mirror 31-conversation-inbox.sql: provenance belongs to the initial imported INSERT, never an UPDATE of a live input.
        new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())).executeWithoutResult(tx->{
            jdbc.update("""
                    INSERT INTO workflow_instance(workflow_id,kind,idempotency_scope,request_id,request_sha256,owner_user_id,
                      actor_user_id,resource_type,resource_id,session_id,run_id,status,revision,fence,payload_version,payload_json,
                      created_at,updated_at,expires_at,finished_at,legacy_source,legacy_key,legacy_clock_json)
                    VALUES(?,'CONVERSATION_INPUT','GLOBAL',?,?,1,1,'SESSION','s1','s1',?,'QUEUED',0,0,1,?,
                      NULL,NULL,NULL,NULL,'agent_conversation_input',?,?)
                    """,id,id,requestDigest,runId,payload,Long.toString(legacyId),evidence);
            jdbc.update("""
                    INSERT INTO audit_event(event_id,kind,owner_user_id,actor_user_id,resource_type,resource_id,session_id,
                      request_id,action,revision,content_sha256,occurred_at,payload_version,payload_json,legacy_source,legacy_key,legacy_clock_json)
                    VALUES(?,'CONVERSATION_INPUT',1,1,'CONVERSATION_INPUT',?,'s1',?,'ENQUEUED',0,?,NULL,1,?,
                      'agent_conversation_input_audit',?,?)
                    ""","legacy-inbox-"+legacyId,id,id,contentDigest,auditPayload,Long.toString(legacyId),auditEvidence);
        });
        return id;
    }
    private static String inputDigest(String value)throws java.security.NoSuchAlgorithmException{
        return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
    @Test void unresolvedHistoricalInputIsReadableButNeverExpiredSteeredConsumedOrReplayed()throws Exception{
        active();
        var times=new LinkedHashMap<String,Object>();times.put("created_at","2026-10-17 11:45:27.244980");
        times.put("updated_at","2026-10-17 11:45:46.000000");times.put("expires_at","2026-10-17 12:15:38.238041");
        String evidence=new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(Map.of(
                "protocol","doorhandle-legacy-clock-v1","status","UNRESOLVED","sourceTable","agent_conversation_input",
                "sourceKey",Map.of("id",91),"sourceSnapshotSha256","a".repeat(64),"sourceRowSha256","b".repeat(64),"sourceWallTimes",times));
        String id=unresolvedInput(91,"NEXT_STEP","run-1","RETAIN-PRIVATE-HISTORICAL-INPUT",evidence);
        var original=jdbc.queryForMap("SELECT * FROM workflow_instance WHERE workflow_id=?",id);
        var originalAudit=jdbc.queryForList("SELECT * FROM audit_event WHERE resource_id=? ORDER BY id",id);
        String storedEvidence=jdbc.queryForObject("SELECT legacy_clock_json FROM workflow_instance WHERE workflow_id=?",String.class,id);
        assertThat(new com.fasterxml.jackson.databind.ObjectMapper().readTree(storedEvidence)).isEqualTo(new com.fasterxml.jackson.databind.ObjectMapper().readTree(evidence));
        assertThat(inbox.list(alice,"s1")).singleElement().satisfies(item->{assertThat(item.status()).isEqualTo("QUEUED");assertThat(item.clockStatus()).isEqualTo("UNRESOLVED");assertThat(item.sourceWallTimes()).containsEntry("expires_at","2026-10-17 12:15:38.238041");assertThat(item.content()).isEqualTo("RETAIN-PRIVATE-HISTORICAL-INPUT");});
        assertThatThrownBy(()->inbox.change(alice,"s1",id,0,null)).hasMessageContaining("历史时区未确认");
        active();assertThatThrownBy(()->inbox.steer(alice,"s1",id,0,"run-1")).hasMessageContaining("历史时区未确认");
        assertThat(inbox.take(alice,"s1","run-1")).isEmpty();inbox.expire();inbox.dispatch();
        assertThatThrownBy(()->inbox.enqueue(alice,"s1",id,"NEXT_STEP","RETAIN-PRIVATE-HISTORICAL-INPUT")).hasMessageContaining("历史时区未确认");
        assertThatThrownBy(()->inbox.list(bob,"s1")).hasMessageContaining("404");
        assertThat(status(id)).isEqualTo("QUEUED");verifyNoInteractions(chat);
        verify(sessions,never()).appendUserMessage(any(),anyString(),eq("RETAIN-PRIVATE-HISTORICAL-INPUT"));
        assertThat(jdbc.queryForObject("SELECT legacy_clock_json FROM workflow_instance WHERE workflow_id=?",String.class,id)).isEqualTo(storedEvidence);
        assertThat(jdbc.queryForMap("SELECT * FROM workflow_instance WHERE workflow_id=?",id)).usingRecursiveComparison().isEqualTo(original);
        assertThat(jdbc.queryForList("SELECT * FROM audit_event WHERE resource_id=? ORDER BY id",id)).usingRecursiveComparison().isEqualTo(originalAudit);
    }
    @Test void newInputStillRunsWhileUnknownHistoricalInputRetainsItsOriginalState()throws Exception{
        String evidence=new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(Map.of("protocol","doorhandle-legacy-clock-v1","status","UNRESOLVED",
                "sourceTable","agent_conversation_input","sourceKey",Map.of("id",92),"sourceSnapshotSha256","a".repeat(64),"sourceRowSha256","b".repeat(64),
                "sourceWallTimes",Map.of("created_at","2026-10-17 11:45:27.244980","updated_at","2026-10-17 11:45:46.000000","expires_at","2026-10-17 12:15:38.238041")));
        String id=unresolvedInput(92,"NEXT_TURN",null,"OLD-DO-NOT-RUN",evidence);
        var original=jdbc.queryForMap("SELECT * FROM workflow_instance WHERE workflow_id=?",id);
        var originalAudit=jdbc.queryForList("SELECT * FROM audit_event WHERE resource_id=? ORDER BY id",id);
        var current=enqueue("NEW-INPUT");inbox.dispatch();completed(current.id());
        assertThat(status(id)).isEqualTo("QUEUED");assertThat(inbox.list(alice,"s1")).filteredOn(item->item.id().equals(id)).singleElement().satisfies(item->assertThat(item.clockStatus()).isEqualTo("UNRESOLVED"));
        verify(chat).handleUserMessage(eq("alice"),argThat(request->"NEW-INPUT".equals(request.getContent())));
        verify(chat,never()).handleUserMessage(eq("alice"),argThat(request->"OLD-DO-NOT-RUN".equals(request.getContent())));
        assertThat(jdbc.queryForMap("SELECT * FROM workflow_instance WHERE workflow_id=?",id)).usingRecursiveComparison().isEqualTo(original);
        assertThat(jdbc.queryForList("SELECT * FROM audit_event WHERE resource_id=? ORDER BY id",id)).usingRecursiveComparison().isEqualTo(originalAudit);
    }
}
