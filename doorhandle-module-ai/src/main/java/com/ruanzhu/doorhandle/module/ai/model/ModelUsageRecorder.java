package com.ruanzhu.doorhandle.module.ai.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.framework.persistence.workflow.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Records each actual model attempt and settles a complete usage receipt once. */
@Service
@Transactional(rollbackFor=Exception.class,isolation=Isolation.READ_COMMITTED)
public class ModelUsageRecorder {
    public record Ticket(long rootId,long attemptId,long owner,String modelId,String workflowId) { }
    private final JdbcTemplate jdbc;
    private final BusinessUserDirectory users;
    private final ObjectMapper json;
    private final JdbcWorkflowStore workflows;
    private final ModelUsageLedger accounts;
    private final TransactionTemplate completion;
    public ModelUsageRecorder(JdbcTemplate jdbc,BusinessUserDirectory users,ObjectMapper json) {
        this.jdbc=jdbc;this.users=users;this.json=json;
        workflows=new JdbcWorkflowStore(jdbc,json,ModelUsageWorkflow.protocols());
        accounts=new ModelUsageLedger(jdbc);
        completion=new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
        completion.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** Returning a ticket is a one-time dispatch authorization, never a replay instruction. */
    public Ticket started(ModelUsageContext context,String requestId,String attemptId,String modelId,long reservedTokens,String basis) {
        try {
            Objects.requireNonNull(context);validate(modelId);
            var actor=users.lockCurrent(context.actor().userId(),context.actor().username());
            var requestPayload=new ModelUsageWorkflow.RequestV1(context.runId());
            var root=workflows.create(new WorkflowDraft(UUID.randomUUID().toString(),WorkflowKind.LLM_REQUEST,
                    JdbcWorkflowStore.ownerScope(actor.userId()),requestId,sha(write(requestPayload)),actor.userId(),actor.userId(),null,
                    "LLM_REQUEST",requestId,null,null,context.runId(),"OPEN",null,1,requestPayload));
            root=workflows.findLocked(WorkflowKind.LLM_REQUEST,root.workflowId()).orElseThrow();
            if(!Set.of("OPEN","NEEDS_REVIEW").contains(root.status())||root.ownerUserId()!=actor.userId()
                    ||!Objects.equals(root.runId(),context.runId()))throw new ModelAttemptTrace.RecordingException();
            var payload=new ModelUsageWorkflow.AttemptV1(modelId,reservedTokens,basis);
            var attempt=workflows.create(new WorkflowDraft(attemptId,WorkflowKind.LLM_PROVIDER_ATTEMPT,
                    "LLM_REQUEST:"+root.id(),attemptId,sha(write(payload)),actor.userId(),actor.userId(),root.id(),
                    "LLM_MODEL",modelId,null,null,context.runId(),"RESERVED",null,1,payload));
            attempt=workflows.findLocked(WorkflowKind.LLM_PROVIDER_ATTEMPT,attempt.workflowId()).orElseThrow();
            if(!"RESERVED".equals(attempt.status()))throw new ModelAttemptTrace.RecordingException();
            var reservation=accounts.reserve(root.id(),attempt.id(),actor.userId(),modelId,reservedTokens);
            if(!reservation.created())throw new ModelAttemptTrace.RecordingException();
            workflows.transition(attempt,"STARTED",payload,context.runId(),null,null);
            return new Ticket(root.id(),attempt.id(),actor.userId(),modelId,attempt.workflowId());
        } catch(RuntimeException failed) { throw new ModelAttemptTrace.RecordingException(); }
    }

    /** A logout does not invalidate accounting. Commit failures are inside the recording-error boundary. */
    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    public void finished(Ticket ticket,Map<String,Object> fields) {
        try { completion.executeWithoutResult(status->complete(ticket,fields,false)); }
        catch(RuntimeException failed) { throw new ModelAttemptTrace.RecordingException(); }
    }

    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    public void cancelUnsent(Ticket ticket) {
        try {completion.executeWithoutResult(status->complete(ticket,Map.of("modelId",ticket.modelId(),"status","CANCELLED"),true));}
        catch(RuntimeException failed) {throw new ModelAttemptTrace.RecordingException();}
    }
    private void complete(Ticket ticket,Map<String,Object> fields,boolean confirmedUnsent) {
        Objects.requireNonNull(ticket);Objects.requireNonNull(fields);validate(ticket.modelId());
        if(!ticket.modelId().equals(fields.get("modelId")))throw new IllegalStateException("Provider report model changed");
        // Owner-before-workflow ordering matches admission and usage ledger FK checks.
        if(jdbc.queryForList("SELECT id FROM users WHERE id=? FOR SHARE",Long.class,ticket.owner()).size()!=1)
            throw new IllegalStateException("Model accounting owner disappeared");
        var rootRows=rows("SELECT workflow_id FROM workflow_instance WHERE id=? AND kind='LLM_REQUEST' FOR UPDATE",ticket.rootId());
        if(rootRows.size()!=1)throw new IllegalStateException("Model request disappeared");
        var root=workflows.findLocked(WorkflowKind.LLM_REQUEST,rootRows.get(0).get("workflow_id").toString()).orElseThrow();
        var attempt=workflows.findLocked(WorkflowKind.LLM_PROVIDER_ATTEMPT,ticket.workflowId()).orElseThrow();
        if(root.ownerUserId()!=ticket.owner()||attempt.ownerUserId()!=ticket.owner()||attempt.id()!=ticket.attemptId()
                ||!Objects.equals(attempt.parentWorkflowId(),ticket.rootId())||!ticket.modelId().equals(attempt.resourceId()))
            throw new IllegalStateException("Provider report identity changed");
        String outcome=Objects.toString(fields.get("status"),"FAILED");
        if(!Set.of("COMPLETED","FAILED","CANCELLED").contains(outcome))throw new IllegalArgumentException("Invalid provider report status");
        Long input=number(fields.get("inputTokens")),output=number(fields.get("outputTokens")),cached=number(fields.get("cachedTokens"));
        if(cached!=null&&input!=null&&cached>input)throw new IllegalArgumentException("Cached tokens exceed input tokens");
        var report=new ModelUsageWorkflow.ReportV1(outcome,input,output,cached);
        String body=write(report),digest=sha(body);
        if(attempt.resultJson()!=null) {
            if(!digest.equals(attempt.resultSha256())||!digest.equals(sha(attempt.resultJson())))
                throw new IllegalStateException("Provider report conflicts with its permanent receipt");
            return;
        }
        if(!Set.of("STARTED","NEEDS_REVIEW").contains(attempt.status()))
            throw new IllegalStateException("Provider attempt was not dispatched");
        boolean settled="COMPLETED".equals(outcome)&&input!=null&&output!=null;
        if(settled) {
            accounts.settle(ticket.rootId(),ticket.attemptId(),ticket.owner(),ticket.modelId(),input,output,cached);
        }
        if(confirmedUnsent) {
            accounts.release(ticket.rootId(),ticket.attemptId(),ticket.owner(),ticket.modelId(),true);
        }
        String state=confirmedUnsent?"CANCELLED":settled?"COMPLETED":"NEEDS_REVIEW";
        var payload=workflows.payload(attempt,ModelUsageWorkflow.AttemptV1.class);
        if(!state.equals(attempt.status()))attempt=workflows.transition(attempt,state,payload,attempt.runId(),null,null);
        if(jdbc.update("""
                UPDATE workflow_instance SET result_version=1,result_json=?,result_sha256=?,revision=revision+1,
                    updated_at=UTC_TIMESTAMP(6) WHERE id=? AND revision=? AND result_json IS NULL AND status=?
                """,body,digest,attempt.id(),attempt.revision(),state)!=1)
            throw new IllegalStateException("Provider report receipt changed concurrently");
        long unresolved=jdbc.queryForObject("""
                SELECT COUNT(*) FROM workflow_instance WHERE parent_workflow_id=? AND kind='LLM_PROVIDER_ATTEMPT'
                    AND status NOT IN ('COMPLETED','FAILED','CANCELLED')
                """,Long.class,root.id());
        String rootState=unresolved==0?"COMPLETED":"NEEDS_REVIEW";
        if(!rootState.equals(root.status()))workflows.transition(root,rootState,
                workflows.payload(root,ModelUsageWorkflow.RequestV1.class),root.runId(),null,null);
    }

    private static void validate(String model) {
        try { ModelUsageWorkflow.model(model); }
        catch(IllegalArgumentException invalid) { throw new BusinessException(400,"模型标识格式不正确"); }
    }
    private List<Map<String,Object>> rows(String sql,Object... arguments) {
        return jdbc.query(sql,com.ruanzhu.doorhandle.common.LocalDateTimeRow::read,arguments);
    }
    private static Long number(Object value) {
        if(value==null)return null;
        if(!(value instanceof Number number))throw new IllegalArgumentException("Invalid token quantity");
        long result=new BigDecimal(number.toString()).longValueExact();
        if(result<0)throw new IllegalArgumentException("Negative token quantity");return result;
    }
    private String write(Object value) {
        try{return json.writeValueAsString(value);}catch(Exception error){throw new IllegalStateException("Cannot encode model accounting receipt",error);}
    }
    private static String sha(String value) {
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}
        catch(Exception error){throw new IllegalStateException(error);}
    }
}
