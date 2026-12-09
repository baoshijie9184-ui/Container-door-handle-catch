package com.ruanzhu.doorhandle.contracts.agent;

import java.util.List;
import java.util.Map;

/** 报告查询、本人草稿起草/编辑、提交/撤回及主管独立审批门面。 */
public interface QualityReportAgentApi {
    record Summary(String reportId,String taskId,String title,String status,int version,String ownerUsername,String taskNumber) {
        public Summary(String reportId,String taskId,String title,String status,int version,String ownerUsername){this(reportId,taskId,title,status,version,ownerUsername,null);}
    }
    record Page(List<Summary> records,long total,int page,int size) {}
    record Detail(Summary report,String narrative,Map<String,Object> source,String decisionReason,String deciderUsername,String pagePath) {}
    record Origin(String requestId,String runId,String callId,String tool) {}
    record Draft(String taskId,String title,String narrative) {}
    record Edit(String reportId,int expectedVersion,String title,String narrative) {}
    record WriteReceipt(String reportId,int savedVersion,String tool,String status) {}
    default java.util.Optional<WriteReceipt> receipt(AgentActor actor,String runId,String callId,String tool){return java.util.Optional.empty();}
    default boolean workflowActionsSupported(){return false;}
    Page list(AgentActor actor,int page,int size,String status,String keyword);
    Detail get(AgentActor actor,String reportId);
    Detail createDraft(AgentActor actor,Draft draft,Origin origin);
    Detail editDraft(AgentActor actor,Edit edit,Origin origin);
    default Detail submitReport(AgentActor actor,String reportId,int expectedVersion,Origin origin){throw new UnsupportedOperationException("报告提交未接入");}
    default Detail withdrawReport(AgentActor actor,String reportId,int expectedVersion,Origin origin){throw new UnsupportedOperationException("报告撤回未接入");}
    default Detail decideReport(AgentActor actor,String reportId,int expectedVersion,String decision,String reason,Origin origin){throw new UnsupportedOperationException("报告审批未接入");}
    default Detail reviseReport(AgentActor actor,String reportId,int expectedVersion,Origin origin){throw new UnsupportedOperationException("报告修订未接入");}
    default List<Map<String,Object>> reportAudit(AgentActor actor,String reportId){throw new UnsupportedOperationException("报告审计历史未接入");}
}
