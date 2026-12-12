package com.ruanzhu.doorhandle.module.ai.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.ruanzhu.doorhandle.contracts.agent.*;
import com.ruanzhu.doorhandle.module.ai.journal.AgentJournal;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** 草稿写入必须绑定实际运行；原运行行锁与草稿业务共用单体事务。 */
public class AgentReportGateway {
    public static final String POLICY="report-own-draft-v1";
    private final QualityReportAgentApi reports;
    private final AgentJournal journal;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final ObjectMapper canonical;
    private org.springframework.beans.factory.ObjectProvider<AgentWorkbenchApi> workbench;
    @org.springframework.beans.factory.annotation.Autowired public void setWorkbench(org.springframework.beans.factory.ObjectProvider<AgentWorkbenchApi> workbench){this.workbench=workbench;}
    public AgentReportGateway(QualityReportAgentApi reports,AgentJournal journal,JdbcTemplate jdbc,PlatformTransactionManager manager,ObjectMapper json){
        this.reports=reports;this.journal=journal;this.jdbc=jdbc;this.transaction=new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        transaction.setTimeout(15);
        canonical=json.copy().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
    }
    public boolean draftsEnabled(){return journal.enabled();}
    public boolean workflowEnabled(){return draftsEnabled()&&reports!=null&&reports.workflowActionsSupported();}
    public QualityReportAgentApi.Page list(AgentActor actor,int page,int size,String status,String keyword){return reports.list(actor,page,size,status,keyword);}
    public QualityReportAgentApi.Detail get(AgentActor actor,String reportId){return reports.get(actor,reportId);}
    public List<Map<String,Object>> audit(AgentActor actor,String reportId){return reports.reportAudit(actor,reportId);}
    public QualityReportAgentApi.Detail write(AgentActor actor,String runId,String callId,String tool,Map<String,Object> args){
        if(!draftsEnabled()||runId==null||!runId.matches("[A-Za-z0-9_:.-]{1,128}")||callId==null||!callId.matches("[A-Za-z0-9_:.-]{1,160}"))
            throw new SecurityException("报告写入缺少持久运行上下文");
        boolean isDraft=Set.of("create_report_draft","edit_report_draft").contains(tool);
        boolean isWorkflow=Set.of("submit_quality_report","save_and_submit_review_report","withdraw_quality_report","decide_quality_report","revise_quality_report").contains(tool);
        if(!isDraft&&!(isWorkflow&&workflowEnabled()))throw new SecurityException("报告写工具未授权");
        if("decide_quality_report".equals(tool)||("save_and_submit_review_report".equals(tool)&&args.get("approveReason")!=null))actor.requireSupervisor();
        String requestId=digest(Map.of("runId",runId,"tool",tool,"arguments",args));
        return transaction.execute(status->{
            var rows=jdbc.queryForList("SELECT user_id,main_agent,status,lease_expires_at FROM agent_run WHERE run_id=? FOR UPDATE",runId);
            if(rows.isEmpty())throw new SecurityException("运行不存在");
            var run=rows.get(0);
            boolean permittedAgent=com.ruanzhu.doorhandle.module.ai.agent.RoleAgentCatalog.mainId(actor).equals(run.get("main_agent"))
                    ||"report-assistant".equals(run.get("main_agent"))&&workbench!=null&&workbench.getIfAvailable()!=null&&workbench.getObject().permitsSpecialistWrite(actor,runId,"report-assistant");
            if(((Number)run.get("user_id")).longValue()!=actor.userId()||!permittedAgent
                    ||!"RUNNING".equals(run.get("status")))throw new SecurityException("运行身份或状态不允许报告操作");
            Long live=jdbc.queryForObject("SELECT COUNT(*) FROM agent_run WHERE run_id=? AND legacy_clock_json IS NULL AND lease_expires_at>UTC_TIMESTAMP(6)",Long.class,runId);
            if(live!=1)throw new SecurityException("运行租约已失效");
            var origin=new QualityReportAgentApi.Origin(requestId,runId,callId,tool);
            return switch(tool){
                case "create_report_draft"->reports.createDraft(actor,new QualityReportAgentApi.Draft((String)args.get("taskId"),(String)args.get("title"),(String)args.get("narrative")),origin);
                case "edit_report_draft"->reports.editDraft(actor,new QualityReportAgentApi.Edit((String)args.get("reportId"),((Number)args.get("expectedVersion")).intValue(),(String)args.get("title"),(String)args.get("narrative")),origin);
                case "submit_quality_report"->reports.submitReport(actor,(String)args.get("reportId"),((Number)args.get("expectedVersion")).intValue(),origin);
                case "save_and_submit_review_report"->{
                    String taskId=(String)args.get("taskId");
                    String initialTitle=(String)args.get("initialTitle");
                    String initialNarrative=(String)args.get("initialNarrative");
                    if(initialTitle!=null&&!initialTitle.isBlank()&&initialNarrative!=null&&!initialNarrative.isBlank()){
                        var initOrigin=new QualityReportAgentApi.Origin(digest(Map.of("runId",runId,"step","initial","taskId",taskId,"title",initialTitle)),runId,callId,"create_report_draft");
                        reports.createDraft(actor,new QualityReportAgentApi.Draft(taskId,initialTitle,initialNarrative),initOrigin);
                    }
                    var createOrigin=new QualityReportAgentApi.Origin(digest(Map.of("runId",runId,"step","review_create","taskId",taskId,"title",args.get("title"))),runId,callId,"create_report_draft");
                    var created=reports.createDraft(actor,new QualityReportAgentApi.Draft(taskId,(String)args.get("title"),(String)args.get("narrative")),createOrigin);
                    var submitOrigin=new QualityReportAgentApi.Origin(digest(Map.of("runId",runId,"step","review_submit","reportId",created.report().reportId(),"version",created.report().version())),runId,callId,"submit_quality_report");
                    var submitted=reports.submitReport(actor,created.report().reportId(),created.report().version(),submitOrigin);
                    String approveReason=(String)args.get("approveReason");
                    if(approveReason!=null&&!approveReason.isBlank()){
                        var decideOrigin=new QualityReportAgentApi.Origin(digest(Map.of("runId",runId,"step","review_decide","reportId",submitted.report().reportId(),"version",submitted.report().version())),runId,callId,"decide_quality_report");
                        yield reports.decideReport(actor,submitted.report().reportId(),submitted.report().version(),"APPROVE",approveReason,decideOrigin);
                    }
                    yield submitted;
                }
                case "withdraw_quality_report"->reports.withdrawReport(actor,(String)args.get("reportId"),((Number)args.get("expectedVersion")).intValue(),origin);
                case "revise_quality_report"->reports.reviseReport(actor,(String)args.get("reportId"),((Number)args.get("expectedVersion")).intValue(),origin);
                case "decide_quality_report"->reports.decideReport(actor,(String)args.get("reportId"),((Number)args.get("expectedVersion")).intValue(),(String)args.get("decision"),(String)args.get("reason"),origin);
                default->throw new SecurityException("报告写工具未授权");
            };
        });
    }
    private String digest(Object value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.writeValueAsBytes(value)));}catch(Exception error){throw new IllegalStateException("报告请求摘要计算失败",error);}}
}
