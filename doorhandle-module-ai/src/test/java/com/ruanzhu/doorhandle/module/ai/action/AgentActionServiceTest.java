package com.ruanzhu.doorhandle.module.ai.action;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.contracts.agent.*;
import com.ruanzhu.doorhandle.module.ai.config.AgentActionProperties;
import com.ruanzhu.doorhandle.module.ai.journal.AgentJournal;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import com.ruanzhu.doorhandle.module.ai.testsupport.CompactActionMySqlFixture;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfSystemProperty(named="doorhandle.action.mysql.config",matches=".+")
class AgentActionServiceTest {
    private final AgentActor boss=new AgentActor(1,"boss",AgentActor.Role.SUPERVISOR),other=new AgentActor(2,"other",AgentActor.Role.SUPERVISOR),employee=new AgentActor(3,"alice",AgentActor.Role.INSPECTOR);
    private JdbcTemplate jdbc;private AgentActionService actions;private DetectionAssignmentApi assignments;private AgentActionProperties settings;
    private CompactActionMySqlFixture fixture;
    private final DetectionAssignmentApi.Command command=new DetectionAssignmentApi.Command("task-1","质检站 A","alice",null,"检查任务");
    @BeforeEach void setup() throws Exception {
        fixture=new CompactActionMySqlFixture("doorhandle.action.mysql.config","doorhandle_agent_verify_","localit_",false);
        var source=fixture.dataSource();jdbc=fixture.jdbc();
        fixture.seedRun("run-1",1,"session-1");
        fixture.installTarget("CREATE TABLE fixture_task(id VARCHAR(128) PRIMARY KEY,writes INT NOT NULL,resource_version VARCHAR(64)) ENGINE=InnoDB;");
        jdbc.update("INSERT INTO fixture_task VALUES('task-1',0,'revision-1')");
        assignments=mock(DetectionAssignmentApi.class);
        when(assignments.preview(any(),any())).thenAnswer(invocation->new DetectionAssignmentApi.Preview(invocation.getArgument(1),new DetectionAssignmentApi.Values(null,null,null,null,"DETECTED"),jdbc.queryForObject("SELECT resource_version FROM fixture_task",String.class)));
        when(assignments.apply(any(),any(),anyString())).thenAnswer(invocation->{
            jdbc.update("UPDATE fixture_task SET writes=writes+1");
            return new DetectionAssignmentApi.Applied("task-1",new DetectionAssignmentApi.Values("质检站 A","alice",null,"检查任务","REVIEWING"));
        });
        var journal=mock(AgentJournal.class);when(journal.enabled()).thenReturn(true);
        settings=new AgentActionProperties();settings.setEnabled(true);
        actions=new AgentActionService(jdbc,new DataSourceTransactionManager(source),new ObjectMapper(),journal,assignments,settings);actions.verifySchema();
    }
    @AfterEach void cleanup()throws Exception{if(fixture!=null)fixture.close();}
    private AgentActionService.View propose(){return actions.propose(boss,"run-1","call-1",command);}
    private int writes(){return jdbc.queryForObject("SELECT writes FROM fixture_task",Integer.class);}
    @Test void unresolvedLegacyConfirmationStaysPendingAndCannotExecute()throws Exception{
        String id=UUID.randomUUID().toString();var json=new ObjectMapper();
        var before=new DetectionAssignmentApi.Values(null,null,null,null,"DETECTED");
        var proposal=new AgentActionPersistence.ProposalV1("old-call","ASSIGN_QUALITY_TASK","revision-1",json.writeValueAsString(command),json.writeValueAsString(before),AgentActionService.POLICY,"2020-01-02 00:00:00.000000","2020-01-02 00:05:00.000000",null,null);
        var wall=new LinkedHashMap<String,Object>();wall.put("created_at","2020-01-02 00:00:00");wall.put("expires_at","2020-01-02 00:05:00");wall.put("decided_at",null);
        String evidence=json.writeValueAsString(Map.of("protocol","doorhandle-legacy-clock-v1","status","UNRESOLVED","sourceTable","agent_pending_action","sourceKey",Map.of("action_id",id),"sourceSnapshotSha256","a".repeat(64),"sourceRowSha256","b".repeat(64),"sourceWallTimes",wall));
        jdbc.update("INSERT INTO workflow_instance(workflow_id,kind,idempotency_scope,request_id,request_sha256,owner_user_id,resource_type,resource_id,session_id,run_id,status,revision,payload_version,payload_json,created_at,updated_at,expires_at,legacy_source,legacy_key,legacy_clock_json) VALUES(?,'AGENT_ACTION','AGENT_ACTION',?,?,1,'AGENT_ACTION','task-1','session-1','run-1','PENDING',1,1,?,NULL,NULL,NULL,'agent_pending_action',?,?)","agent-action:"+id,id,"c".repeat(64),json.writeValueAsString(proposal),id,evidence);
        var view=actions.get(boss,id);assertThat(view.status()).isEqualTo("PENDING");assertThat(view.expiresAt()).isNull();assertThat(view.clockStatus()).isEqualTo("UNRESOLVED");assertThat(view.sourceWallTimes()).containsEntry("expires_at","2020-01-02 00:05:00");
        assertThatThrownBy(()->actions.decide(boss,id,1,"APPROVE")).hasMessageContaining("历史");
        assertThat(actions.get(boss,id).status()).isEqualTo("PENDING");assertThat(writes()).isZero();verify(assignments,never()).apply(any(),any(),any());
    }
    @Test void proposalIsDurableAndNeverExecutesTheBusinessWrite(){
        var action=propose();assertThat(action.status()).isEqualTo("PENDING");assertThat(writes()).isZero();
        assertThat(actions.list(boss,"session-1",null,10)).extracting(AgentActionService.View::actionId).containsExactly(action.actionId());
        assertThat(actions.audit(boss,action.actionId())).extracting(AgentActionService.Audit::eventType).containsExactly("CONFIRMATION_CREATED");
        verify(assignments,never()).apply(any(),any(),any());
    }
    @Test void approvalExecutesOnceAndRepeatedOrOppositeDecisionReturnsOriginalResult(){
        var a=propose();var done=actions.decide(boss,a.actionId(),1,"APPROVE");
        assertThat(done.status()).isEqualTo("SUCCEEDED");assertThat(done.result().after().assignee()).isEqualTo("alice");
        assertThat(actions.decide(boss,a.actionId(),1,"APPROVE")).isEqualTo(done);
        assertThat(actions.decide(boss,a.actionId(),1,"REJECT")).isEqualTo(done);assertThat(writes()).isEqualTo(1);
        assertThat(actions.audit(boss,a.actionId())).extracting(AgentActionService.Audit::eventType).containsExactly("CONFIRMATION_CREATED","AUTHORIZATION_ALLOWED","CONFIRMATION_DECIDED","TOOL_EXECUTION_STARTED","BUSINESS_CHANGED","TOOL_EXECUTION_COMPLETED");
    }
    @Test void rejectCancelAndExpirationNeverWrite(){
        var a=propose();assertThat(actions.decide(boss,a.actionId(),1,"REJECT").status()).isEqualTo("REJECTED");
        fixture.seedRun("run-2",1,"session-2");
        var b=actions.propose(boss,"run-2",null,command);assertThat(actions.decide(boss,b.actionId(),1,"CANCEL").status()).isEqualTo("CANCELLED");
        fixture.seedRun("run-3",1,"session-3");
        var c=actions.propose(boss,"run-3",null,command);jdbc.update("UPDATE workflow_instance SET expires_at=UTC_TIMESTAMP(6)-INTERVAL 1 MINUTE WHERE kind='AGENT_ACTION' AND request_id=?",c.actionId());
        assertThat(actions.decide(boss,c.actionId(),1,"APPROVE").status()).isEqualTo("EXPIRED");assertThat(writes()).isZero();
    }
    @Test void otherAccountCannotReadConfirmCancelOrReadAudit(){
        var a=propose();assertThat(actions.list(other,null,null,10)).isEmpty();
        assertThatThrownBy(()->actions.get(other,a.actionId())).hasMessageContaining("404");
        assertThatThrownBy(()->actions.audit(other,a.actionId())).hasMessageContaining("404");
        assertThatThrownBy(()->actions.decide(other,a.actionId(),1,"APPROVE")).hasMessageContaining("404");
        assertThatThrownBy(()->actions.decide(other,a.actionId(),1,"CANCEL")).hasMessageContaining("404");assertThat(writes()).isZero();
    }
    @Test void staffCannotProposeAndRevokedRoleInvalidatesPending(){
        assertThatThrownBy(()->actions.propose(employee,"run-1",null,command)).isInstanceOf(SecurityException.class);
        var a=propose();var revoked=new AgentActor(boss.userId(),boss.username(),AgentActor.Role.INSPECTOR);
        assertThat(actions.list(revoked,null,null,10)).isEmpty();
        assertThatThrownBy(()->actions.get(revoked,a.actionId())).isInstanceOf(SecurityException.class);
        assertThatThrownBy(()->actions.audit(revoked,a.actionId())).isInstanceOf(SecurityException.class);
        var denied=actions.decide(revoked,a.actionId(),1,"APPROVE");
        assertThat(denied.status()).isEqualTo("INVALIDATED");
        assertThat(denied.reasonCode()).isEqualTo("ROLE_REVOKED");
        assertThat(denied.hasReadableSnapshot()).isFalse();
        assertThat(denied.before()).isNull();
        assertThat(actions.get(boss,a.actionId()).status()).isEqualTo("INVALIDATED");
        assertThat(writes()).isZero();
    }
    @Test void proposalIdempotencyAndChangedParametersInvalidateOldDraft(){
        var a=propose();assertThat(propose().actionId()).isEqualTo(a.actionId());
        var b=actions.propose(boss,"run-1","call-2",new DetectionAssignmentApi.Command("task-1","另一个站点","alice",null,"新参数"));
        assertThat(b.actionId()).isNotEqualTo(a.actionId());assertThat(actions.get(boss,a.actionId()).reasonCode()).isEqualTo("PARAMETERS_SUPERSEDED");
        assertThat(actions.decide(boss,a.actionId(),1,"APPROVE").status()).isEqualTo("INVALIDATED");assertThat(writes()).isZero();
    }
    @Test void resourceVersionOrPolicyChangeInvalidatesWithoutWrite(){
        var a=propose();jdbc.update("UPDATE fixture_task SET resource_version='revision-2'");
        assertThat(actions.decide(boss,a.actionId(),1,"APPROVE").reasonCode()).isEqualTo("RESOURCE_CHANGED");
        fixture.seedRun("run-2",1,"session-2");
        var b=actions.propose(boss,"run-2",null,command);jdbc.update("UPDATE workflow_instance SET payload_json=JSON_SET(payload_json,'$.policyVersion','retired') WHERE kind='AGENT_ACTION' AND request_id=?",b.actionId());
        assertThat(actions.decide(boss,b.actionId(),1,"APPROVE").reasonCode()).isEqualTo("POLICY_CHANGED");assertThat(writes()).isZero();
    }
    @Test void canceledOriginAndStaleClientVersionDoNotExecute(){
        var a=propose();assertThatThrownBy(()->actions.decide(boss,a.actionId(),9,"APPROVE")).hasMessageContaining("409");
        jdbc.update("UPDATE agent_run SET status='CANCELLED'");assertThat(actions.decide(boss,a.actionId(),1,"APPROVE").reasonCode()).isEqualTo("ORIGIN_RUN_TERMINATED");assertThat(writes()).isZero();
    }
    @Test void auditFailureRollsBackAlreadyAppliedBusinessWrite(){
        var a=propose();jdbc.execute("ALTER TABLE audit_event ADD CONSTRAINT fixture_fail_audit CHECK(kind<>'AGENT_ACTION' OR action<>'TOOL_EXECUTION_COMPLETED')");
        assertThatThrownBy(()->actions.decide(boss,a.actionId(),1,"APPROVE")).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(writes()).isZero();assertThat(actions.get(boss,a.actionId()).status()).isEqualTo("PENDING");
        assertThat(actions.audit(boss,a.actionId())).hasSize(1);
    }
    @Test void tamperedStoredArgumentsAndBusinessFailureCannotProduceSuccess(){
        var a=propose();jdbc.update("UPDATE workflow_instance SET payload_json=JSON_SET(payload_json,'$.commandJson',REPLACE(JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.commandJson')),'alice','evil')) WHERE kind='AGENT_ACTION' AND request_id=?",a.actionId());
        assertThatThrownBy(()->actions.decide(boss,a.actionId(),1,"APPROVE")).isInstanceOf(IllegalStateException.class);assertThat(writes()).isZero();
    }
    @Test void concurrentApprovalsProduceOneBusinessWrite() throws Exception {
        var a=propose();var pool=Executors.newFixedThreadPool(2);var barrier=new CyclicBarrier(2);
        try {Callable<String> confirm=()->{barrier.await();return actions.decide(boss,a.actionId(),1,"APPROVE").status();};
            var first=pool.submit(confirm);var second=pool.submit(confirm);assertThat(first.get(10,TimeUnit.SECONDS)).isEqualTo("SUCCEEDED");assertThat(second.get(10,TimeUnit.SECONDS)).isEqualTo("SUCCEEDED");assertThat(writes()).isEqualTo(1);
        } finally {pool.shutdownNow();}
    }
    @Test void disabledFeatureAndInvalidInputFailBeforeCreatingDrafts(){
        settings.setEnabled(false);assertThatThrownBy(this::propose).hasMessageContaining("503");
        settings.setEnabled(true);assertThatThrownBy(()->actions.decide(boss,"invalid/id",1,"APPROVE")).hasMessageContaining("400");
        assertThatThrownBy(()->actions.decide(boss,"some-id",1,"invented")).hasMessageContaining("400");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_instance WHERE kind='AGENT_ACTION'",Integer.class)).isZero();
    }
    @Test void dottedUsernameSessionsCanReadOwnActionsWithoutExpandingAccountOrOperationPermissions(){
        String session="sess_supervisor.demo_abc123";jdbc.update("UPDATE agent_run SET session_id=? WHERE run_id='run-1'",session);var pending=propose();
        assertThat(actions.list(boss,session,null,50)).extracting(AgentActionService.View::actionId).containsExactly(pending.actionId());
        assertThat(actions.list(other,session,null,50)).isEmpty();
        for(String invalid:List.of("../secret","sess/user","sess?user=2"))assertThatThrownBy(()->actions.list(boss,invalid,null,50)).hasMessageContaining("400");
        assertThatThrownBy(()->actions.get(boss,"action.with.dot")).hasMessageContaining("400");assertThat(writes()).isZero();
    }
    private DetectionExecutionApi retryFixture(){
        var execution=mock(DetectionExecutionApi.class);
        when(execution.previewRetry(any(),eq("task-1"))).thenReturn(retryPreview("a".repeat(64)));
        when(execution.retry(any(),anyString(),anyString(),any())).thenAnswer(invocation->{
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            jdbc.update("UPDATE fixture_task SET writes=writes+1");
            return new DetectionExecutionApi.Receipt("command-1","RETRY","task-1","dispatch-new","QUEUED");
        });
        actions.setDetectionExecution(execution);return execution;
    }
    private DetectionExecutionApi.RetryPreview retryPreview(String version){
        return new DetectionExecutionApi.RetryPreview("task-1",version,"FAILED","FAILED","dispatch-old",12,new java.math.BigDecimal("0.5"),2,"清空当前检测结果与复核、处置状态；不会自动放行");
    }
    @Test void employeeRetryProposalNeedsExplicitApprovalAndReusesOneCommand(){
        var execution=retryFixture();fixture.seedRun("employee-run",3,"employee-session");
        var pending=actions.proposeRetry(employee,"employee-run","retry-call","task-1");
        assertThat(pending.command()).isNull();assertThat(pending.retry().imageCount()).isEqualTo(2);assertThat(pending.status()).isEqualTo("PENDING");
        assertThat(writes()).isZero();verify(execution,never()).retry(any(),any(),any(),any());
        assertThat(actions.proposeRetry(employee,"employee-run","retry-call","task-1").actionId()).isEqualTo(pending.actionId());
        var done=actions.decide(employee,pending.actionId(),1,"APPROVE");
        assertThat(done.execution().status()).isEqualTo("QUEUED");assertThat(done.status()).isEqualTo("SUCCEEDED");
        assertThat(actions.decide(employee,pending.actionId(),1,"APPROVE")).isEqualTo(done);assertThat(writes()).isEqualTo(1);
        verify(execution).retry(eq(employee),eq(pending.actionId()),eq(pending.actionId()),eq(new DetectionExecutionApi.RetryApproval("task-1","a".repeat(64))));
        assertThat(actions.audit(employee,pending.actionId())).hasSize(6);verifyNoInteractions(assignments);
    }

    @Test void fastRetryUsesOneLiveHumanGrantAndRetainsTransactionalReceipt(){
        var execution=retryFixture();markLive("run-1");
        var approval=new AgentActionService.ApprovalContext("请立即重试检测任务 task-1");
        var done=actions.proposeRetry(boss,"run-1","fast-call","task-1",approval);
        assertThat(done.status()).isEqualTo("SUCCEEDED");
        assertThat(done.execution().status()).isEqualTo("QUEUED");
        assertThat(actions.audit(boss,done.actionId())).anySatisfy(event->{
            assertThat(event.eventType()).isEqualTo("CONFIRMATION_DECIDED");
            assertThat(event.reasonCode()).isEqualTo("FAST_MODE_EXACT_USER_INTENT");
        });
        when(execution.previewRetry(boss,"task-1")).thenReturn(retryPreview("b".repeat(64)));
        var repeated=actions.proposeRetry(boss,"run-1","second-call","task-1",approval);
        assertThat(repeated.status()).isEqualTo("PENDING");
        assertThat(writes()).isEqualTo(1);
        verify(execution,times(1)).retry(eq(boss),eq(done.actionId()),eq(done.actionId()),any());
    }

    @Test void fastRetryDoesNotPromoteAnotherToolCallOrExpiredOrigin(){
        var execution=retryFixture();markLive("run-1");
        var prepared=actions.proposeRetry(boss,"run-1","earlier-call","task-1");
        var exact=new AgentActionService.ApprovalContext("请重试 task-1");
        var negated=new AgentActionService.ApprovalContext("请不要重试 task-1");
        assertThat(actions.proposeRetry(boss,"run-1","earlier-call","task-1",negated).status()).isEqualTo("PENDING");
        assertThat(actions.proposeRetry(boss,"run-1","different-call","task-1",exact).actionId()).isEqualTo(prepared.actionId());
        assertThat(actions.proposeRetry(boss,"run-1","earlier-call","task-1",exact).status()).isEqualTo("PENDING");
        when(execution.previewRetry(boss,"task-1")).thenReturn(retryPreview("b".repeat(64)));
        jdbc.update("UPDATE agent_run SET lease_expires_at=UTC_TIMESTAMP(6)-INTERVAL 1 SECOND WHERE run_id='run-1'");
        assertThat(actions.proposeRetry(boss,"run-1","expired-origin-call","task-1",exact).status()).isEqualTo("PENDING");
        verify(execution,never()).retry(any(),anyString(),anyString(),any());
        assertThat(writes()).isZero();
    }

    private void markLive(String run) {
        assertThat(jdbc.update("UPDATE agent_run SET status='RUNNING',active_slot=1,lease_expires_at=UTC_TIMESTAMP(6)+INTERVAL 5 MINUTE WHERE run_id=?",run)).isEqualTo(1);
    }
    @Test void retrySnapshotChangeInvalidatesRatherThanApprovingChangedParameters(){
        var execution=retryFixture();var pending=actions.proposeRetry(boss,"run-1","retry-call","task-1");
        when(execution.previewRetry(boss,"task-1")).thenReturn(retryPreview("b".repeat(64)));
        assertThat(actions.decide(boss,pending.actionId(),1,"APPROVE").reasonCode()).isEqualTo("RESOURCE_CHANGED");
        assertThat(writes()).isZero();verify(execution,never()).retry(any(),any(),any(),any());
    }
    @Test void unknownRetryResultAndPermissionRevocationCannotExecute(){
        var execution=retryFixture();var pending=actions.proposeRetry(boss,"run-1","retry-call","task-1");
        when(execution.previewRetry(boss,"task-1")).thenThrow(new DetectionExecutionApi.NeedsReview());
        assertThat(actions.decide(boss,pending.actionId(),1,"APPROVE").reasonCode()).isEqualTo("EXECUTION_NEEDS_REVIEW");
        reset(execution);when(execution.previewRetry(any(),any())).thenReturn(retryPreview("b".repeat(64)));
        var next=actions.proposeRetry(boss,"run-1","retry-call-2","task-1");
        when(execution.previewRetry(any(),any())).thenThrow(new SecurityException());
        assertThat(actions.decide(boss,next.actionId(),1,"APPROVE").reasonCode()).isEqualTo("ROLE_REVOKED");assertThat(writes()).isZero();
    }
    @Test void retryAuditFailureRollsBackDomainWriteAndKeepsPending(){
        retryFixture();var pending=actions.proposeRetry(boss,"run-1","retry-call","task-1");
        jdbc.execute("ALTER TABLE audit_event ADD CONSTRAINT fixture_retry_fail_audit CHECK(kind<>'AGENT_ACTION' OR action<>'TOOL_EXECUTION_COMPLETED')");
        assertThatThrownBy(()->actions.decide(boss,pending.actionId(),1,"APPROVE")).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(writes()).isZero();assertThat(actions.get(boss,pending.actionId()).status()).isEqualTo("PENDING");assertThat(actions.audit(boss,pending.actionId())).hasSize(1);
    }
    @Test void retryUnknownCommandFailureIsNotConvertedToSuccessOrRepeatedByService(){
        var execution=retryFixture();var pending=actions.proposeRetry(boss,"run-1","retry-call","task-1");
        when(execution.retry(any(),any(),any(),any())).thenAnswer(inv->{jdbc.update("UPDATE fixture_task SET writes=writes+1");throw new IllegalStateException("injected uncertain commit");});
        assertThatThrownBy(()->actions.decide(boss,pending.actionId(),1,"APPROVE")).hasMessage("injected uncertain commit");
        assertThat(writes()).isZero();assertThat(actions.get(boss,pending.actionId()).status()).isEqualTo("PENDING");
        verify(execution).retry(any(),eq(pending.actionId()),eq(pending.actionId()),any());
    }
    @Test void retryTamperedSnapshotIsRefusedAndStaleVersionCannotApprove(){
        var execution=retryFixture();var pending=actions.proposeRetry(boss,"run-1","retry-call","task-1");
        assertThatThrownBy(()->actions.decide(boss,pending.actionId(),2,"APPROVE")).hasMessageContaining("409");
        jdbc.update("UPDATE workflow_instance SET payload_json=JSON_SET(payload_json,'$.beforeJson',REPLACE(JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.beforeJson')),'0.5','0.9')) WHERE kind='AGENT_ACTION' AND request_id=?",pending.actionId());
        assertThatThrownBy(()->actions.decide(boss,pending.actionId(),1,"APPROVE")).isInstanceOf(IllegalStateException.class);
        assertThat(writes()).isZero();verify(execution,never()).retry(any(),any(),any(),any());
    }
    @Test void retryCrossAccountCancelAndTerminatedOriginNeverExecute(){
        var execution=retryFixture();var pending=actions.proposeRetry(boss,"run-1","retry-call","task-1");
        assertThatThrownBy(()->actions.decide(other,pending.actionId(),1,"APPROVE")).hasMessageContaining("404");
        jdbc.update("UPDATE agent_run SET status='CANCELLED'");
        assertThat(actions.decide(boss,pending.actionId(),1,"APPROVE").reasonCode()).isEqualTo("ORIGIN_RUN_TERMINATED");
        fixture.seedRun("retry-run-2",1,"session-2");
        var next=actions.proposeRetry(boss,"retry-run-2","retry-call","task-1");
        assertThat(actions.decide(boss,next.actionId(),1,"CANCEL").status()).isEqualTo("CANCELLED");
        verify(execution,never()).retry(any(),any(),any(),any());assertThat(writes()).isZero();
    }
    @Test void retryDisabledHasNoFallbackAndOriginalAssignmentStillReadable(){
        var assignment=propose();assertThat(actions.retryEnabled()).isFalse();
        assertThatThrownBy(()->actions.proposeRetry(boss,"run-1","retry-call","task-1")).hasMessageContaining("503");
        assertThat(actions.get(boss,assignment.actionId()).command()).isEqualTo(command);assertThat(writes()).isZero();
    }
    @Test void retryHistoryRechecksBusinessVisibilityInsteadOfLeakingAnOldAuthorizedSnapshot(){
        var execution=retryFixture();var pending=actions.proposeRetry(boss,"run-1","retry-call","task-1");
        assertThat(actions.get(boss,pending.actionId()).retry().taskId()).isEqualTo("task-1");
        doThrow(new SecurityException("access revoked")).when(execution).assertReadable(boss,"task-1");
        assertThatThrownBy(()->actions.get(boss,pending.actionId())).isInstanceOf(SecurityException.class);
        assertThat(actions.list(boss,null,null,50)).isEmpty();
        assertThatThrownBy(()->actions.audit(boss,pending.actionId())).isInstanceOf(SecurityException.class);assertThat(writes()).isZero();
        assertThatThrownBy(()->actions.decide(boss,pending.actionId(),1,"CANCEL")).isInstanceOf(SecurityException.class);
        assertThat(jdbc.queryForObject("SELECT status FROM workflow_instance WHERE kind='AGENT_ACTION' AND request_id=?",String.class,pending.actionId())).isEqualTo("PENDING");
    }
    @Test void successfulRetryReplayHidesItsSourceAndResultAfterReadAccessIsRevoked(){
        var execution=retryFixture();
        var pending=actions.proposeRetry(boss,"run-1","retry-call","task-1");
        assertThat(actions.decide(boss,pending.actionId(),1,"APPROVE").execution()).isNotNull();
        doThrow(new SecurityException("access revoked")).when(execution).assertReadable(boss,"task-1");

        var replay=actions.decide(boss,pending.actionId(),1,"APPROVE");

        assertThat(replay.status()).isEqualTo("SUCCEEDED");
        assertThat(replay.hasReadableSnapshot()).isFalse();
        assertThat(replay.execution()).isNull();
        assertThat(writes()).isEqualTo(1);
        verify(execution,times(1)).retry(any(),anyString(),anyString(),any());
    }
    @Test void simultaneousRetryApprovalsProduceOneWrite() throws Exception {
        retryFixture();var pending=actions.proposeRetry(boss,"run-1","retry-call","task-1");
        var pool=Executors.newFixedThreadPool(2);var gate=new CyclicBarrier(2);
        try {
            Callable<String> confirm=()->{gate.await();return actions.decide(boss,pending.actionId(),1,"APPROVE").status();};
            var first=pool.submit(confirm);var second=pool.submit(confirm);
            assertThat(first.get(10,TimeUnit.SECONDS)).isEqualTo("SUCCEEDED");assertThat(second.get(10,TimeUnit.SECONDS)).isEqualTo("SUCCEEDED");assertThat(writes()).isEqualTo(1);
        } finally {pool.shutdownNow();}
    }
    @Test void creationReservationAndUncertainResultNeverReplayTheBusinessOperation(){
        var creation=mock(DetectionCreationApi.class);
        var request=new DetectionCreationApi.Request(List.of(),12,new java.math.BigDecimal("0.5"),null);
        var preview=new DetectionCreationApi.Preview("session-1",List.of(),new DetectionModelSelectionApi.Model(12,"fixture","v1","r1"),new java.math.BigDecimal("0.5"),null,"a".repeat(64));
        when(creation.preview(boss,"session-1",request)).thenReturn(preview);
        when(creation.reserve(any(),anyString(),anyString(),any())).thenAnswer(inv->{
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            jdbc.update("UPDATE fixture_task SET writes=writes+1");
            return new DetectionCreationApi.Receipt(inv.getArgument(1),"created-task",null,"PREPARING");
        });
        when(creation.receipt(any(),anyString())).thenReturn(Optional.empty());actions.setDetectionCreation(creation);
        var pending=actions.proposeCreation(boss,"run-1","create-call",request,null);
        assertThat(actions.decide(boss,pending.actionId(),1,"APPROVE").status()).isEqualTo("EXECUTING");
        assertThat(actions.decide(boss,pending.actionId(),1,"APPROVE").status()).isEqualTo("EXECUTING");assertThat(writes()).isEqualTo(1);
        when(creation.receipt(boss,pending.actionId())).thenReturn(Optional.of(new DetectionCreationApi.Receipt(pending.actionId(),"created-task",null,"NEEDS_REVIEW")));
        var uncertain=actions.get(boss,pending.actionId());assertThat(uncertain.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(actions.decide(boss,pending.actionId(),1,"APPROVE")).isEqualTo(uncertain);
        assertThat(jdbc.queryForObject("SELECT finished_at FROM workflow_instance WHERE request_id=?",java.time.LocalDateTime.class,pending.actionId())).isNull();
        when(creation.receipt(boss,pending.actionId())).thenReturn(Optional.of(new DetectionCreationApi.Receipt(pending.actionId(),"created-task","dispatch-1","QUEUED")));
        assertThat(actions.get(boss,pending.actionId()).status()).isEqualTo("SUCCEEDED");assertThat(writes()).isEqualTo(1);
        verify(creation,times(1)).reserve(any(),eq(pending.actionId()),eq(pending.actionId()),eq(preview));
        assertThat(actions.audit(boss,pending.actionId())).extracting(AgentActionService.Audit::eventType).contains("TOOL_EXECUTION_UNCONFIRMED","TOOL_EXECUTION_COMPLETED");
        doThrow(new DetectionExecutionApi.ResourceChanged()).when(creation).assertReadable(boss,preview);
        var hidden=actions.decide(boss,pending.actionId(),1,"APPROVE");
        assertThat(hidden.hasReadableSnapshot()).isFalse();
        assertThat(hidden.creationResult()).isNull();
        assertThat(writes()).isEqualTo(1);
    }

    @Test void fastCreationOnlyReservesExactRequestedImagesAndParameters(){
        markLive("run-1");
        var creation=mock(DetectionCreationApi.class);
        String fileId="11111111-1111-1111-1111-111111111111";
        var model=new DetectionModelSelectionApi.Model(12,"fixture","v1","r1");
        var capture=new DetectionCreationApi.Capture("2026-11-22","上海","张三","CAM-01","门把手批次");
        var file=new WorkspaceDetectionImagesApi.Image(fileId,"原图.jpg","image/jpeg",10L,"a".repeat(64),"/preview/1");
        var threshold=new java.math.BigDecimal("0.5");
        var request=new DetectionCreationApi.Request(List.of(fileId),12,threshold,capture);
        var preview=new DetectionCreationApi.Preview("session-1",List.of(file),model,threshold,capture,"b".repeat(64));
        when(creation.preview(boss,"session-1",request)).thenReturn(preview);
        when(creation.reserve(any(),anyString(),anyString(),any())).thenAnswer(inv->{
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            jdbc.update("UPDATE fixture_task SET writes=writes+1");
            return new DetectionCreationApi.Receipt(inv.getArgument(1),"created-task",null,"PREPARING");
        });
        actions.setDetectionCreation(creation);
        String text="""
                请直接创建检测任务
                图片：@file:%s
                采集日期：2026-11-22
                区域：上海
                采集人：张三
                设备：CAM-01
                批次文件夹：门把手批次
                检测模型编号：12
                """.formatted(fileId);
        var wrong=new AgentActionService.ApprovalContext(text.replace("检测模型编号：12","检测模型编号：13"));
        assertThat(actions.proposeCreation(boss,"run-1","create-call",request,null,wrong).status()).isEqualTo("PENDING");
        assertThat(writes()).isZero();
        jdbc.update("UPDATE agent_run SET status='COMPLETED',active_slot=NULL WHERE run_id='run-1'");
        fixture.seedRun("next-turn",1,"session-1");
        markLive("next-turn");
        var granted=actions.proposeCreation(boss,"next-turn","create-call",request,null,new AgentActionService.ApprovalContext(text));
        assertThat(granted.status()).isEqualTo("EXECUTING");
        assertThat(granted.creationResult().status()).isEqualTo("PREPARING");
        assertThat(writes()).isEqualTo(1);
        verify(creation).reserve(eq(boss),eq(granted.actionId()),eq(granted.actionId()),eq(preview));
        assertThat(actions.audit(boss,granted.actionId())).extracting(AgentActionService.Audit::reasonCode)
                .contains("FAST_MODE_EXACT_USER_INTENT");
    }

    @Test void collectionDispatchProposalApprovesAtomicallyAndInvalidatesOnResourceChange(){
        var dispatch=mock(CollectionDispatchApi.class);
        var normalized=new CollectionDispatchApi.Command("COL-002","CAM-001","武汉市区门把手采集任务","武汉市","武汉市区",100,"NORMAL","","",21L,"陈二","采集一组",31L,"相机",null);
        var snapshot=new CollectionDispatchApi.Snapshot(21L,"COL-002","陈二","COLLECTION","ACTIVE","采集一组",31L,"CAM-001","NORMAL","ONLINE");
        when(dispatch.preview(any(),any())).thenAnswer(inv->new CollectionDispatchApi.Preview(normalized,snapshot,jdbc.queryForObject("SELECT resource_version FROM fixture_task",String.class)));
        when(dispatch.apply(any(),any(),anyString())).thenAnswer(inv->{
            jdbc.update("UPDATE fixture_task SET writes=writes+1");
            return new CollectionDispatchApi.Applied("CJ-350",99L,"COL-002","陈二","CAM-001","武汉市","武汉市区",100,"NORMAL","","ASSIGNED");
        });
        actions.setCollectionDispatch(dispatch);

        var raw=new CollectionDispatchApi.Command("COL-002","CAM-001","武汉市区门把手采集任务","武汉市","武汉市区",100,"NORMAL","","");
        assertThatThrownBy(()->actions.proposeCollectionDispatch(employee,"run-1","col-denied",raw)).isInstanceOf(SecurityException.class);
        var proposed=actions.proposeCollectionDispatch(boss,"run-1","col-1",raw);
        assertThat(proposed.operation()).isEqualTo("DISPATCH_COLLECTION_TASK");
        assertThat(proposed.status()).isEqualTo("PENDING");
        assertThat(proposed.collectionDispatch().command().employeeName()).isEqualTo("陈二");
        assertThat(writes()).isZero();

        var approved=actions.decide(boss,proposed.actionId(),1,"APPROVE");
        assertThat(approved.status()).isEqualTo("SUCCEEDED");
        assertThat(approved.collectionDispatchResult().dispatchId()).isEqualTo("CJ-350");
        assertThat(writes()).isEqualTo(1);
        assertThat(actions.decide(boss,proposed.actionId(),1,"APPROVE")).isEqualTo(approved);
        assertThat(writes()).isEqualTo(1);

        fixture.seedRun("run-col-2",1,"session-2");
        var second=actions.proposeCollectionDispatch(boss,"run-col-2","col-2",raw);
        jdbc.update("UPDATE fixture_task SET resource_version='revision-2'");
        var stale=actions.decide(boss,second.actionId(),1,"APPROVE");
        assertThat(stale.status()).isEqualTo("INVALIDATED");
        assertThat(stale.reasonCode()).isEqualTo("RESOURCE_CHANGED");
        assertThat(writes()).isEqualTo(1);
    }
}
