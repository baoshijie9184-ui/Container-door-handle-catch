package com.ruanzhu.doorhandle.module.report.service;

import com.ruanzhu.doorhandle.module.detection.service.BusinessDetectionTasks;
import com.ruanzhu.doorhandle.module.detection.service.InspectionTerms;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.contracts.agent.TaskNumbers;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory.Identity;
import com.ruanzhu.doorhandle.module.report.dto.QualityReportDtos.*;
import com.ruanzhu.doorhandle.module.report.dto.ReportTime;
import com.ruanzhu.doorhandle.module.detection.entity.DetectionTask;
import com.ruanzhu.doorhandle.module.detection.mapper.DetectionTaskMapper;
import com.ruanzhu.doorhandle.module.report.repository.QualityReportRepository;
import com.ruanzhu.doorhandle.module.report.repository.QualityReportRepository.Row;
import com.ruanzhu.doorhandle.module.report.repository.ReportWorkflowRepository;
import com.ruanzhu.doorhandle.module.detection.security.DetectionTaskAccessPolicy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** 私人草稿、冻结提交及独立人工审批；不修改任务推理结果、复检或放行状态。 */
@Service
@Transactional(isolation=Isolation.READ_COMMITTED,rollbackFor=Exception.class)
public class QualityReportService {
    private final QualityReportRepository reports;
    private final DetectionTaskMapper tasks;
    private final BusinessUserDirectory users;
    private final DetectionTaskAccessPolicy policy;
    private final ObjectMapper json;
    private final ObjectMapper canonicalJson;
    private final ReportWorkflowRepository workflow;
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.beans.factory.ObjectProvider<com.ruanzhu.doorhandle.contracts.agent.OperationsAuditApi> operationsAudit;
    @org.springframework.beans.factory.annotation.Value("${operations.audit.enabled:false}") private boolean operationsAuditEnabled;
    @org.springframework.beans.factory.annotation.Value("${collaboration.change-history.enabled:false}") private boolean changeHistoryEnabled;
    @org.springframework.beans.factory.annotation.Value("${collaboration.mutations.enabled:false}") private boolean collaborationMutationsEnabled;
    @org.springframework.beans.factory.annotation.Autowired private ReportDocumentRenderer documentRenderer;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private org.springframework.beans.factory.ObjectProvider<com.ruanzhu.doorhandle.module.infra.service.OssStorageService> ossStorage;
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(QualityReportService.class);
    public QualityReportService(QualityReportRepository reports,DetectionTaskMapper tasks,BusinessUserDirectory users,
            DetectionTaskAccessPolicy policy,ObjectMapper json) {
        this.reports=reports;this.tasks=tasks;this.users=users;this.policy=policy;this.json=json;
        this.workflow=new ReportWorkflowRepository(reports.jdbc(),json);
        this.canonicalJson=json.copy().configure(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS,true)
                .configure(com.fasterxml.jackson.databind.MapperFeature.SORT_PROPERTIES_ALPHABETICALLY,true);
    }
    @Transactional(readOnly=true)
    public Map<String,Object> list(Identity actor,int page,int size,String status,String keyword) {
        return list(actor,page,size,status,keyword,false);
    }
    @Transactional(readOnly=true)
    public Map<String,Object> list(Identity actor,int page,int size,String status,String keyword,boolean awaitingMyApproval) {
        return list(actor,page,size,status,keyword,awaitingMyApproval,null);
    }
    @Transactional(readOnly=true)
    public Map<String,Object> list(Identity actor,int page,int size,String status,String keyword,boolean awaitingMyApproval,
                                   String relatedTaskId) {
        if(actor==null)throw new SecurityException("请先登录");
        actor=users.current(actor.userId(),actor.username());
        if(page<1||page>10000||size<1||size>100||(keyword!=null&&keyword.length()>128))fail(400,"查询参数不正确");
        if(status!=null&&!status.isBlank()&&!Set.of("DRAFT","SUBMITTED","APPROVED","REJECTED","WITHDRAWN").contains(status))fail(400,"报告状态不正确");
        var params=new HashMap<String,Object>();params.put("owner",actor.userId());params.put("username",actor.username());
        String where;
        if(awaitingMyApproval) {
            supervisor(actor);
            where="r.owner_user_id<>:owner";
            status="SUBMITTED";
        } else where="(r.owner_user_id=:owner"+(actor.supervisor()?" OR r.status<>'DRAFT'":"")+")";
        if(!actor.supervisor())where+=" AND ("+policy.actorPredicate("t.",policy.stableIdentityActive()?":owner":":username",":owner")
                +" OR EXISTS (SELECT 1 FROM runtime_state g WHERE g.namespace='STAFF_REPORT_TRANSFER' AND g.owner_id=r.owner_user_id AND g.scope_key=BINARY r.report_id AND g.state_code='ASSIGNED'))";
        if(status!=null&&!status.isBlank()){where+=" AND r.status=:status";params.put("status",status);}
        if(TaskNumbers.normalize(keyword)!=null){where+=" AND (t.upload_number=:taskNumber OR t.detection_number=:taskNumber OR t.verification_number=:taskNumber OR EXISTS(SELECT 1 FROM runtime_state sn WHERE sn.namespace='BATCH_STAGE' AND sn.owner_id=t.id AND sn.scope_key=:taskNumber))";params.put("taskNumber",TaskNumbers.normalize(keyword));}
        else if(keyword!=null&&!keyword.isBlank()){where+=" AND (r.task_id LIKE :keyword OR r.title LIKE :keyword OR REPLACE(r.title,'质检报告','检测报告') LIKE :keyword)";params.put("keyword","%"+keyword.trim()+"%");}
        if(relatedTaskId!=null) {
            DetectionTask related=task(actor,relatedTaskId,false);
            params.put("relatedTaskId",related.getTaskId());
            String match="r.task_id=:relatedTaskId";
            if("BATCH".equals(related.getTaskType())||"BATCH_DIRECT".equals(related.getTaskType())) {
                // A source upload can show reports for its verified formal detection run.
                match+="""
                     OR (t.task_type='OSS_FOLDER' AND t.status<>'CANCELLED' AND EXISTS (
                        SELECT 1 FROM detection_work_unit fw
                        JOIN detection_task o ON o.task_id=:relatedTaskId
                        WHERE fw.work_unit_id=t.task_id COLLATE utf8mb4_0900_ai_ci
                          AND o.status<>'CANCELLED'
                          AND fw.strategy='OSS_FOLDER' AND COALESCE(fw.assignee_user_id,'')<>''
                          AND (%s)
                     ))
                    """.formatted(BusinessDetectionTasks.traceUploadLineage("o.","t."));
            }
            where+=" AND ("+match+")";
        }
        long total=reports.count(where,params);
        long offset=(long)(page-1)*size;
        var rows=(total<=0||offset>=total)?List.<QualityReportRepository.Row>of():reports.list(where,params,page,size);
        return Map.of("records",rows.stream().map(this::view).toList(),"total",total,"page",page,"size",size);
    }
    public View get(Identity actor,String id) { actor=current(actor);return view(authorized(actor,id,false)); }
    public List<EventDelivery> events(Identity actor,String id) {
        actor=current(actor);authorized(actor,id,false);
        return workflow.events(id);
    }
    public List<EventDelivery> retryEvent(Identity actor,String id,String eventId,RetryEvent request) {
        actor=current(actor);supervisor(actor);var row=authorized(actor,id,true);
        if(eventId==null||!eventId.matches("[a-f0-9-]{36}")||request==null||request.expectedAttempts()==null||request.expectedAttempts()<0||!request.confirmed())fail(400,"请核对事件并明确确认重试");
        String digest=commandDigest("EVENT_RETRY",id+":"+eventId,request);
        if(repeat(actor,request.requestId(),digest)!=null)return events(actor,id);
        if(!workflow.retry(id,eventId,request.expectedAttempts()))
            fail(409,"事件已变化或正在发送，请刷新后重试");
        writeAudit(actor,row,"EVENT_RETRY",row.status(),"人工确认重新投递报告事件");
        businessAudit(actor,row,row,"EVENT_RETRY",request.requestId());
        workflow.saveCommand(actor.userId(),request.requestId(),digest,row,encode(view(row)));
        return events(actor,id);
    }
    public List<Audit> audit(Identity actor,String id) {
        actor=current(actor);authorized(actor,id,false);
        return workflow.audit(id);
    }
    public View create(Identity actor,Create request) {
        actor=current(actor);validateText(request.title(),request.narrative());
        String digest=commandDigest("CREATE",request.taskId(),request);
        var repeated=repeat(actor,request.requestId(),digest);if(repeated!=null)return repeated;
        var task=task(actor,request.taskId(),true);eligible(task);
        repeated=repeat(actor,request.requestId(),digest);if(repeated!=null)return repeated;
        return newDraft(actor,task,null,request.title().trim(),request.narrative(),request.requestId(),digest);
    }
    public View edit(Identity actor,String id,Edit request) {
        actor=current(actor);validateText(request.title(),request.narrative());
        String digest=commandDigest("EDIT",id,request);
        var row=authorized(actor,id,true);owner(actor,row);
        var repeated=repeat(actor,request.requestId(),digest);if(repeated!=null)return repeated;
        version(row,request.expectedVersion());state(row,"DRAFT");
        var task=reportTask(actor,row,true);eligible(task);
        reports.jdbc().update("UPDATE quality_report SET title=?,narrative=?,source_json=?,source_sha256=?,version=version+1,updated_at=? WHERE report_id=?",
                request.title().trim(),request.narrative(),encode(facts(task)),sourceDigest(task),now(),id);
        return finish(actor,id,request.requestId(),digest,"EDIT",row,null,false);
    }
    public View submit(Identity actor,String id,Command request) {
        actor=current(actor);var row=authorized(actor,id,true);owner(actor,row);
        String digest=commandDigest("SUBMIT",id,request);var repeated=repeat(actor,request.requestId(),digest);if(repeated!=null)return repeated;
        version(row,request.expectedVersion());state(row,"DRAFT");
        if(isInitialDetectionReportTitle(row.title()))fail(409,"初次检测报告无需单独审批，请在复检完成后连同复检报告一并提交审批");
        var task=reportTask(actor,row,true);eligible(task);sameSource(row,task);
        if(!"REVIEWED".equals(task.getReviewStatus())||Set.of("RECHECK","NEEDS_RECHECK").contains(Objects.toString(task.getReviewConclusion(),""))
                ||Boolean.TRUE.equals(task.getRecheckRequired())||"REWORK_REQUIRED".equals(task.getFlowStatus()))
            fail(409,"当前任务尚未完成复检核验，请先提交复检结论后再提交复检报告审核");
        String snapshot=snapshotDigest(row);
        reports.jdbc().update("UPDATE quality_report SET status='SUBMITTED',snapshot_sha256=?,submitted_at=?,version=version+1,updated_at=? WHERE report_id=?",snapshot,now(),now(),id);
        return finish(actor,id,request.requestId(),digest,"SUBMIT",row,null,true);
    }
    public View withdraw(Identity actor,String id,Command request) {
        actor=current(actor);var row=authorized(actor,id,true);owner(actor,row);
        String digest=commandDigest("WITHDRAW",id,request);var repeated=repeat(actor,request.requestId(),digest);if(repeated!=null)return repeated;
        version(row,request.expectedVersion());state(row,"SUBMITTED");
        reports.jdbc().update("UPDATE quality_report SET status='WITHDRAWN',version=version+1,updated_at=? WHERE report_id=?",now(),id);
        return finish(actor,id,request.requestId(),digest,"WITHDRAW",row,null,true);
    }
    public View revise(Identity actor,String id,Command request) {
        actor=current(actor);var row=authorized(actor,id,true);owner(actor,row);
        String digest=commandDigest("REVISE",id,request);var repeated=repeat(actor,request.requestId(),digest);if(repeated!=null)return repeated;
        version(row,request.expectedVersion());
        if(!Set.of("REJECTED","WITHDRAWN","APPROVED").contains(row.status()))fail(409,"仅已审批或撤回报告可以创建修订草稿");
        var task=reportTask(actor,row,true);eligible(task);
        return newDraft(actor,task,id,InspectionTerms.reportTitle(row.title()),display(row).narrative(),request.requestId(),digest);
    }
    public Preview preview(Identity actor,String id,DecisionPreview request) {
        actor=current(actor);supervisor(actor);var row=authorized(actor,id,true);independent(actor,row);
        version(row,request.expectedVersion());state(row,"SUBMITTED");validateDecision(request.decision(),request.reason());integrity(row);
        if("APPROVE".equals(request.decision()))approveGate(row,task(actor,row.taskId(),true));
        String token=UUID.randomUUID().toString().replace("-","")+UUID.randomUUID().toString().replace("-","");
        LocalDateTime expires=workflow.confirmation(actor.userId(),row,token,decisionDigest(request.decision(),request.reason()));
        return new Preview(view(row),request.decision(),request.reason().trim(),token,ReportTime.fromUtc(expires));
    }
    public View decide(Identity actor,String id,Decision request) {
        actor=current(actor);supervisor(actor);var row=authorized(actor,id,true);independent(actor,row);
        validateDecision(request.decision(),request.reason());
        String digest=commandDigest("DECIDE",id,request);var repeated=repeat(actor,request.requestId(),digest);if(repeated!=null)return repeated;
        version(row,request.expectedVersion());state(row,"SUBMITTED");integrity(row);
        var confirmation=workflow.requireConfirmation(actor.userId(),row,request.confirmationToken(),decisionDigest(request.decision(),request.reason()));
        if("APPROVE".equals(request.decision()))approveGate(row,task(actor,row.taskId(),true));
        String target="APPROVE".equals(request.decision())?"APPROVED":"REJECTED";
        reports.jdbc().update("UPDATE quality_report SET status=?,decided_at=?,decider_user_id=?,decider_username=?,decision_reason=?,version=version+1,updated_at=? WHERE report_id=?",
                target,now(),actor.userId(),actor.username(),request.reason().trim(),now(),id);
        workflow.consumeConfirmation(confirmation);
        return finish(actor,id,request.requestId(),digest,request.decision(),row,request.reason().trim(),true);
    }
    public String export(Identity actor,String id) {
        return exportText(actor,id,null);
    }
    private String exportText(Identity actor,String id,String reason) {
        actor=current(actor);
        boolean imported=readableReportId(id)&&!nativeReportId(id);
        var row=imported?authorized(actor,id,true,true):authorized(actor,id,true);
        state(row,"APPROVED");
        if(imported)verifyImportedExport(row);else integrity(row);
        writeAudit(actor,row,"EXPORT",row.status(),reason);
        var shown=display(row);
        var source=shown.source();
        StringBuilder text=new StringBuilder("# 已审批检测报告\n\n");
        text.append("报告编号：").append(row.reportId()).append("\n\n标题：").append(plain(InspectionTerms.reportTitle(row.title()))).append("\n\n")
                .append("任务：").append(Objects.toString(reportTaskNumber(row),"未登记")).append("\n\n编写账号：").append(row.ownerUsername())
                .append("\n\n提交时间：").append(row.submittedAt()).append("\n\n报告审批人员：").append(row.deciderUsername())
                .append("\n\n审批时间：").append(row.decidedAt()).append("\n\n审批意见：").append(plain(row.decisionReason()))
                .append("\n\n快照 SHA-256：").append(row.snapshotSha256()).append("\n\n## 检测依据（提交时快照）\n\n");
        source.forEach((key,value)->text.append("- ").append(SOURCE_LABELS.getOrDefault(key,key)).append("：").append(plain(exportSourceValue(key,value))).append("\n"));
        text.append("\n## 编写意见\n\n").append(plain(shown.narrative())).append("\n\n本报告记录人工审批结果，产品放行与公开发布按相应业务流程办理。\n");
        return text.toString();
    }
    public ReportDocumentRenderer.File exportDocument(Identity actor,String id,String format) {
        if(!Set.of("docx","pdf","xlsx").contains(format))fail(400,"报告格式不正确");
        // Same authorization, approved state, frozen hash checks and audit transaction as Markdown.
        return documentRenderer.render(exportText(actor,id,"文件格式："+format.toUpperCase(Locale.ROOT)),format);
    }
    private View newDraft(Identity actor,DetectionTask task,String previous,String title,String narrative,String requestId,String digest) {
        String id="qr-"+UUID.randomUUID();LocalDateTime now=now();
        reports.jdbc().update("INSERT INTO quality_report(report_id,previous_report_id,owner_user_id,owner_username,task_id,title,narrative,status,version,source_json,source_sha256,created_at,updated_at) VALUES(?,?,?,?,?,?,?,'DRAFT',1,?,?,?,?)",
                id,previous,actor.userId(),actor.username(),task.getTaskId(),title,narrative,encode(facts(task)),sourceDigest(task),now,now);
        return finish(actor,id,requestId,digest,previous==null?"CREATE":"REVISE",null,null,false);
    }
    private View finish(Identity actor,String id,String requestId,String digest,String action,Row before,String reason,boolean event) {
        var row=reports.get(id,false);writeAudit(actor,row,action,before==null?null:before.status(),reason);businessAudit(actor,before,row,action,requestId);var response=view(row);
        workflow.saveCommand(actor.userId(),requestId,digest,row,encode(response));
        if(event) {
            String eventId=UUID.randomUUID().toString();
            workflow.enqueue(row,actor.userId(),eventId,"detection.report."+row.status().toLowerCase(Locale.ROOT)+".v1",
                    encode(Map.of("eventId",eventId,"reportId",id,"actorUserId",actor.userId(),"status",row.status(),"version",row.version(),"schemaVersion",1)));
        }
        scheduleMetadataSync(row);
        return response;
    }
    private void scheduleMetadataSync(Row row) {
        var storageProvider = this.ossStorage;
        var storage = storageProvider == null ? null : storageProvider.getIfAvailable();
        if (storage == null || !storage.isConfigured() || row == null || row.taskId() == null) return;
        boolean isInitial = isInitialDetectionReportTitle(row.title());
        String metadataKey = resolveStageMetadataKey(row.taskId(), isInitial);
        if (metadataKey == null || metadataKey.isBlank()) return;
        var payload = new LinkedHashMap<String, Object>();
        payload.put("reportId", row.reportId());
        payload.put("stage", isInitial ? "INITIAL" : "REVIEW");
        payload.put("title", InspectionTerms.reportTitle(row.title()));
        payload.put("status", row.status());
        payload.put("ownerUsername", row.ownerUsername());
        payload.put("narrative", row.narrative());
        if (row.submittedAt() != null) payload.put("submittedAt", row.submittedAt().toString());
        if (row.deciderUsername() != null) payload.put("deciderUsername", row.deciderUsername());
        if (row.decidedAt() != null) payload.put("decidedAt", row.decidedAt().toString());
        if (row.decisionReason() != null) payload.put("decisionReason", row.decisionReason());
        if (row.snapshotSha256() != null) payload.put("snapshotSha256", row.snapshotSha256());
        if (row.updatedAt() != null) payload.put("updatedAt", row.updatedAt().toString());
        String field = isInitial ? "initialReport" : "reviewReport";
        Runnable syncTask = () -> java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                byte[] existing = storage.readObject(metadataKey, 16L * 1024 * 1024);
                var root = existing != null && existing.length > 0 ? json.readTree(existing) : json.createObjectNode();
                if (!(root instanceof com.fasterxml.jackson.databind.node.ObjectNode obj)) return;
                obj.set(field, json.valueToTree(payload));
                byte[] updated = json.writerWithDefaultPrettyPrinter().writeValueAsBytes(obj);
                storage.putObject(metadataKey, new java.io.ByteArrayInputStream(updated), updated.length, "application/json;charset=UTF-8");
            } catch (Exception e) {
                log.warn("同步质检报告到阶段元数据 JSON 失败: taskId={}, key={}, err={}", row.taskId(), metadataKey, e.getMessage());
            }
        });
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override public void afterCommit() { syncTask.run(); }
                    });
        } else {
            syncTask.run();
        }
    }
    private String resolveStageMetadataKey(String taskId, boolean isInitial) {
        try {
            var task = tasks.selectOne(new LambdaQueryWrapper<DetectionTask>().eq(DetectionTask::getTaskId, taskId));
            if (task == null) return null;
            if (isInitial) {
                if (task.getDetectionNumber() != null && !task.getDetectionNumber().isBlank()) {
                    var prefixes = reports.jdbc().queryForList(
                            "SELECT current_ref FROM runtime_state WHERE namespace='STAGE_ARCHIVE_FOLDER' AND scope_key=? LIMIT 1",
                            String.class, task.getDetectionNumber());
                    if (!prefixes.isEmpty() && prefixes.get(0) != null && !prefixes.get(0).isBlank()) {
                        String p = prefixes.get(0);
                        return (p.endsWith("/") ? p : p + "/") + "metadata.json";
                    }
                }
                return task.getResultJsonOssKey();
            } else {
                if (task.getReviewAnnotationsJson() != null && !task.getReviewAnnotationsJson().isBlank()) {
                    String key = json.readTree(task.getReviewAnnotationsJson()).path("archive").path("metadataKey").asText("");
                    if (!key.isBlank()) return key;
                }
                if (task.getVerificationNumber() != null && !task.getVerificationNumber().isBlank()) {
                    var variants = TaskNumbers.lookupVariants(task.getVerificationNumber());
                    for (String num : variants.isEmpty() ? List.of(task.getVerificationNumber()) : variants) {
                        var prefixes = reports.jdbc().queryForList(
                                "SELECT current_ref FROM runtime_state WHERE namespace='STAGE_ARCHIVE_FOLDER' AND scope_key=? LIMIT 1",
                                String.class, num);
                        if (!prefixes.isEmpty() && prefixes.get(0) != null && !prefixes.get(0).isBlank()) {
                            String p = prefixes.get(0);
                            return (p.endsWith("/") ? p : p + "/") + "metadata.json";
                        }
                    }
                }
                return null;
            }
        } catch (Exception e) {
            log.warn("定位阶段元数据路径失败: taskId={}, initial={}, err={}", taskId, isInitial, e.getMessage());
            return null;
        }
    }
    private void writeAudit(Identity actor,Row row,String action,String before,String reason) {
        workflow.audit(row,actor.userId(),actor.username(),action,before,reason);
    }
    /** Only new commands reach here; a duplicate command returns its immutable original response earlier. */
    private void businessAudit(Identity actor,Row before,Row row,String action,String request){
        if(!operationsAuditEnabled)return;
        var api=operationsAudit==null?null:operationsAudit.getIfAvailable();if(api==null)throw new IllegalStateException("必要业务审计服务不可用");
        String scope="DRAFT".equals(row.status())?"PRIVATE":"ENTERPRISE";
        var metadata=new com.ruanzhu.doorhandle.contracts.agent.OperationsAuditApi.Event(new com.ruanzhu.doorhandle.contracts.agent.AgentActor(actor.userId(),actor.username(),actor.supervisor()?com.ruanzhu.doorhandle.contracts.agent.AgentActor.Role.SUPERVISOR:com.ruanzhu.doorhandle.contracts.agent.AgentActor.Role.INSPECTOR),scope,"QUALITY_REPORT",action,row.reportId(),request,"APPLIED",(long)row.version());
        if(!changeHistoryEnabled&&!collaborationMutationsEnabled){api.append(metadata);return;}
        var previous=before==null?Map.<String,Object>of():historyFields(before);var current=historyFields(row);
        var changes=new ArrayList<com.ruanzhu.doorhandle.contracts.collaboration.ChangeHistory.Change>();
        for(var entry:current.entrySet()){
            String field=entry.getKey();Object old=previous.get(field),value=entry.getValue();
            if(before!=null&&Objects.equals(old,value))continue;
            changes.add(new com.ruanzhu.doorhandle.contracts.collaboration.ChangeHistory.Change(field,REPORT_FIELD_LABELS.get(field),before==null?"ADD":"REPLACE",old,value,"STRING",false));
        }
        var receipt=api.appendChangeWithReceipt(new com.ruanzhu.doorhandle.contracts.agent.OperationsAuditApi.ChangeEvent(metadata,"QUALITY_REPORT",null,before==null?null:(long)before.version(),changes));
        reportReceipt(receipt,row.version());
    }
    private static final Map<String,String> REPORT_FIELD_LABELS=Map.ofEntries(
            Map.entry("title","报告标题"),Map.entry("status","报告状态"),Map.entry("taskId","检测任务"),
            Map.entry("previousReportId","原报告"),Map.entry("ownerUserId","编写账号"),Map.entry("narrativeSha256","编写意见内容摘要"),
            Map.entry("sourceSha256","检测依据摘要"),Map.entry("snapshotSha256","提交快照摘要"),
            Map.entry("deciderUsername","报告审批人员"),Map.entry("decisionReason","审批意见"));
    private static Map<String,Object> historyFields(Row row){
        var fields=new LinkedHashMap<String,Object>();fields.put("title",row.title());fields.put("status",row.status());
        fields.put("taskId",row.taskId());fields.put("previousReportId",row.previousReportId());fields.put("ownerUserId",Long.toString(row.ownerUserId()));
        fields.put("narrativeSha256",sha(row.narrative()));fields.put("sourceSha256",row.sourceSha256());fields.put("snapshotSha256",row.snapshotSha256());
        fields.put("deciderUsername",row.deciderUsername());fields.put("decisionReason",row.decisionReason());return fields;
    }
    private View repeat(Identity actor,String requestId,String digest) {
        if(requestId==null||!requestId.matches("[A-Za-z0-9_-]{8,64}"))fail(400,"请求编号不正确");
        var stored=workflow.command(actor.userId(),requestId);if(stored.isEmpty())return null;var command=stored.get();
        if(!digest.equals(command.requestSha256()))fail(409,"相同请求编号不能用于不同参数");
        authorized(actor,command.resourceId(),false);
        final View response;
        try{response=json.readValue(workflow.commandPayload(command).responseJson(),View.class);}catch(Exception error){throw new IllegalStateException("报告请求结果读取失败",error);}
        // Only the report's immutable command and digest establish an exact replay.
        // The audit lookup supplements it with the original response metadata.
        if(operationsAuditEnabled&&(changeHistoryEnabled||collaborationMutationsEnabled)){
            var api=operationsAudit==null?null:operationsAudit.getIfAvailable();
            if(api==null)throw new IllegalStateException("必要业务审计服务不可用");
            var receipt=api.findChangeReceipt(new com.ruanzhu.doorhandle.contracts.agent.AgentActor(actor.userId(),actor.username(),actor.supervisor()?com.ruanzhu.doorhandle.contracts.agent.AgentActor.Role.SUPERVISOR:com.ruanzhu.doorhandle.contracts.agent.AgentActor.Role.INSPECTOR),
                    "QUALITY_REPORT","QUALITY_REPORT",command.resourceId(),requestId);
            if(receipt==null)fail(409,"原始报告修改回执未确认，请保留请求编号核对");
            reportReceipt(receipt,response.version());
        }
        return response;
    }
    private void reportReceipt(com.ruanzhu.doorhandle.contracts.agent.OperationsAuditApi.ChangeReceipt receipt,int version){
        if(receipt==null||receipt.auditId()==null||receipt.eventId()==null||!Integer.toString(version).equals(receipt.resourceVersion()))
            throw new IllegalStateException("报告修改回执与原始业务版本不一致");
        var attributes=org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        if(attributes instanceof org.springframework.web.context.request.ServletRequestAttributes servlet&&servlet.getResponse()!=null){
            servlet.getResponse().setHeader("X-Audit-ID",receipt.auditId());
            servlet.getResponse().setHeader("X-Change-Event-ID",receipt.eventId());
            servlet.getResponse().setHeader("X-Resource-Version",receipt.resourceVersion());
        }
    }
    // Imported reports retain their published identifiers. Reads still check the owner and source task below.
    static boolean readableReportId(String id) {
        return id != null && id.length() <= 64 && (nativeReportId(id) ||
                id.matches("qr-(?:seed[0-9]+|mi-[0-9]+)-[0-9]+|RPT-DET_(?:SUP_[0-9]{8}_[0-9]+|FOLDER_S[0-9]+_ST[0-9]+_CHECKED)"));
    }

    private static boolean nativeReportId(String id){return id!=null&&id.matches("qr-[a-f0-9-]{36}");}
    private Row authorized(Identity actor,String id,boolean lock) {
        return authorized(actor,id,lock,false);
    }
    private Row authorized(Identity actor,String id,boolean lock,boolean importedExport) {
        if (!readableReportId(id)) fail(404,"报告不存在或无访问权限");
        var row=reports.get(id,lock);
        if(row==null||(row.ownerUserId()!=actor.userId()&&(!actor.supervisor()||"DRAFT".equals(row.status()))))fail(404,"报告不存在或无访问权限");
        reportTask(actor,row,lock&&!importedExport);return row;
    }
    private DetectionTask reportTask(Identity actor,Row row,boolean lock) {
        return task(actor,row.taskId(),lock,row);
    }
    private DetectionTask task(Identity actor,String taskId,boolean lock) {
        return task(actor,taskId,lock,null);
    }
    private DetectionTask task(Identity actor,String taskId,boolean lock,Row report) {
        if(taskId==null||!taskId.matches("[A-Za-z0-9_-]{1,128}"))fail(400,"任务编号不正确");
        var query=new LambdaQueryWrapper<DetectionTask>();String number=TaskNumbers.normalize(taskId);
        if(number==null)query.eq(DetectionTask::getTaskId,taskId);else query.inSql(DetectionTask::getId,"SELECT owner_id FROM runtime_state WHERE namespace='BATCH_STAGE' AND scope_key='"+number+"'");
        if(lock)query.last("FOR UPDATE");
        var task=tasks.selectOne(query);
        var principal=new com.ruanzhu.doorhandle.contracts.agent.AgentActor(actor.userId(),actor.username(),actor.supervisor()?com.ruanzhu.doorhandle.contracts.agent.AgentActor.Role.SUPERVISOR:com.ruanzhu.doorhandle.contracts.agent.AgentActor.Role.INSPECTOR);
        if(task!=null && report!=null && report.ownerUserId()==actor.userId() && !actor.supervisor() &&
                Boolean.TRUE.equals(reports.jdbc().queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM runtime_state WHERE namespace='STAFF_REPORT_TRANSFER'
                    AND owner_id=? AND scope_key=? AND state_code='ASSIGNED')
                    """,Boolean.class,actor.userId(),report.reportId())))return task;
        if(!policy.canAccess(task,principal))fail(404,"任务不存在或无访问权限");
        if(lock){policy.assertCanMutate(task,principal);if(number!=null&&!java.util.Arrays.asList(task.getUploadNumber(),task.getDetectionNumber(),task.getVerificationNumber()).contains(number))fail(409,"这是历史环节编号，请选择当前检测结果编写报告");}return task;
    }
    private Identity current(Identity actor){if(actor==null)throw new SecurityException("请先登录");return changeHistoryEnabled||collaborationMutationsEnabled?users.lockCurrent(actor.userId(),actor.username()):users.current(actor.userId(),actor.username());}
    private void owner(Identity actor,Row row){if(actor.userId()!=row.ownerUserId())throw new SecurityException("只有报告本人可以修改草稿或撤回");}
    private void supervisor(Identity actor){if(!actor.supervisor())throw new SecurityException("只有主管可以审批报告");}
    private void independent(Identity actor,Row row){if(actor.userId()==row.ownerUserId())fail(403,"报告需要其他主管独立审批");}
    private void version(Row row,Integer expected){if(expected==null||expected!=row.version())fail(409,"报告版本已更新，请刷新后重试");}
    private void state(Row row,String expected){if(!expected.equals(row.status()))fail(409,"当前报告状态不允许此操作");}
    private void eligible(DetectionTask task){if(!Set.of("COMPLETED","PARTIAL_FAILED").contains(Objects.toString(task.getStatus(),"")))fail(409,"只有已完成或部分失败的检测任务可以编写报告");}
    private void sameSource(Row row,DetectionTask task){
        if (row.sourceSha256().equals(sourceDigest(task))) return;
        var deltas=reports.jdbc().queryForList("""
                SELECT payload_json FROM runtime_state WHERE owner_id=0 AND scope_key=?
                AND namespace IN ('REPORT_CANONICAL_REFERENCE','REPORT_STAFF_RENUMBER','REPORT_CAPTURE_RENUMBER','REPORT_SOURCE_RENUMBER')
                ORDER BY CASE namespace WHEN 'REPORT_CANONICAL_REFERENCE' THEN 0 WHEN 'REPORT_STAFF_RENUMBER' THEN 1 WHEN 'REPORT_CAPTURE_RENUMBER' THEN 2 ELSE 3 END
                """,String.class,task.getTaskId());
        try {
            var current=task;
            for(String delta:deltas){
                var previous=beforeRenumbering(current,json.readTree(delta));
                if(previous!=null){
                    if(row.sourceSha256().equals(sourceDigest(previous)))return;
                    current=previous;
                }
            }
        } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
            throw new IllegalStateException("Invalid report migration evidence",invalid);
        }
        fail(409,"任务依据已变化，请保存草稿更新依据或撤回后创建修订");
    }

    /** Reconstruct only fields recorded by the catalog and directory migrations.
     * All business facts, including human decisions and model results, still enter the original signature. */
    public static DetectionTask beforeRenumbering(DetectionTask current,com.fasterxml.jackson.databind.JsonNode delta) {
        var before=delta.path("before");var after=delta.path("after");
        if(!before.isObject() || !after.isObject() || before.size()!=after.size() || !before.has("version"))return null;
        var copy=new DetectionTask();
        org.springframework.beans.BeanUtils.copyProperties(current,copy);
        var bean=new org.springframework.beans.BeanWrapperImpl(copy);
        var allowed=Set.of("version","sourceOssPrefix","resultOssPrefix","resultJsonOssKey","originalImageKeysJson",
                "previewImageKeysJson","reviewAnnotationsJson","defectEvidenceJson","statisticsJson",
                "deviceName","collector","reviewRemark","dispositionRemark","batchNo","imageFolderName","createdBy","assignee","reviewer",
                "dispositionOperator","reworkOperator","assignmentRemark","reworkRemark");
        for(var fields=after.fieldNames();fields.hasNext();) {
            String name=fields.next();
            if(!allowed.contains(name) || !before.has(name))return null;
            var a=after.get(name);var b=before.get(name);
            if("version".equals(name)){
                if(!a.isIntegralNumber()||!b.isIntegralNumber()||!Objects.equals(copy.getVersion(),a.longValue()))return null;
                copy.setVersion(b.longValue());
            }else{
                if(!(a.isNull()||a.isTextual()) || !(b.isNull()||b.isTextual())
                        || !Objects.equals(bean.getPropertyValue(name),a.textValue()))return null;
                bean.setPropertyValue(name,b.textValue());
            }
        }
        return copy;
    }
    private static boolean isInitialDetectionReportTitle(String title) {
        if (title == null) return false;
        String trimmed = title.trim();
        return trimmed.startsWith("【初检报告】") || trimmed.startsWith("[初检报告]") || trimmed.startsWith("初次检测报告");
    }
    private void approveGate(Row row,DetectionTask task){
        sameSource(row,task);
        boolean initialComplete="COMPLETED".equals(task.getStatus())&&number(task.getTotalImages())>0&&number(task.getFailedImages())==0
                &&number(task.getSuccessfulImages())==number(task.getTotalImages())&&number(task.getProcessedImages())==number(task.getTotalImages());
        if(!initialComplete)fail(409,"报告依据尚有未完成的检测、复检或重新检测事项");
        if(!"REVIEWED".equals(task.getReviewStatus())||Set.of("RECHECK","NEEDS_RECHECK").contains(Objects.toString(task.getReviewConclusion(),""))
                ||Boolean.TRUE.equals(task.getRecheckRequired())||"REWORK_REQUIRED".equals(task.getFlowStatus()))fail(409,"报告依据尚有未完成的检测、复检或重新检测事项");
    }
    /** An imported report is exportable only while every frozen field matches the independently verified archive. */
    private void verifyImportedExport(Row row){
        Boolean verified=reports.jdbc().queryForObject("""
                SELECT EXISTS(SELECT 1 FROM quality_report r JOIN runtime_state a ON a.namespace='REPORT_ARCHIVE_EXPORT'
                   AND a.owner_id=r.owner_user_id AND BINARY a.scope_key=BINARY r.report_id AND a.state_code='VERIFIED'
                   WHERE r.report_id=? AND r.status='APPROVED' AND BINARY (a.payload_json->>'$.rowSha256')=BINARY SHA2(
                     JSON_ARRAY(r.report_id,r.owner_user_id,r.task_id,r.title,r.narrative,r.source_json,r.source_sha256,
                                r.snapshot_sha256,r.version,r.status,r.submitted_at,r.decided_at,r.decider_user_id,r.decision_reason),256))
                """,Boolean.class,row.reportId());
        if(!Boolean.TRUE.equals(verified))fail(409,"历史报告的已审批快照尚未核验，暂不能导出");
    }
    private void integrity(Row row){if(!Objects.equals(row.snapshotSha256(),snapshotDigest(row)))fail(409,"报告快照校验失败，不能审批或导出");}
    private String sourceDigest(DetectionTask task){return digest(task);}
    private String snapshotDigest(Row row){return digest(Map.of("taskId",row.taskId(),"ownerUserId",row.ownerUserId(),"title",row.title(),"narrative",row.narrative(),"source",decode(row.sourceJson()),"sourceSha256",row.sourceSha256()));}
    private String commandDigest(String operation,String id,Object command){return digest(Map.of("operation",operation,"id",id,"command",command));}
    private String decisionDigest(String decision,String reason){return digest(Map.of("decision",decision,"reason",reason.trim()));}
    private String digest(Object value){try{return sha(canonicalJson.writeValueAsString(value));}catch(Exception error){throw new IllegalStateException("报告摘要计算失败",error);}}
    private String reportTaskNumber(Row row){
        var source=decode(row.sourceJson());
        Object dispatch = source.get("dispatchId");
        Object finished = source.get("finishedAt");
        if (dispatch == null && finished == null) {
            if (nativeReportId(row.reportId()) || !row.taskId().equals(source.get("taskId"))) return null;
            // Imported approvals identified the owning task. A batch number remains unambiguous across reruns.
            var historical=reports.jdbc().queryForList("""
                    SELECT CASE WHEN COUNT(s.scope_key)=1 THEN MAX(s.scope_key) ELSE t.upload_number END
                    FROM detection_task t LEFT JOIN runtime_state s ON s.namespace='BATCH_STAGE' AND s.owner_id=t.id
                         AND s.scope_key LIKE 'JC-%'
                    WHERE t.task_id=? GROUP BY t.id,t.upload_number
                    """,String.class,row.taskId());
            return historical.size()==1?historical.get(0):null;
        }
        String select = """
                SELECT s.scope_key FROM runtime_state s JOIN detection_task t ON t.id=s.owner_id
                WHERE s.namespace='BATCH_STAGE' AND s.scope_key LIKE 'JC-%' AND t.task_id=?
                """;
        // The dispatch UUID identifies one run. Older sources without it use the recorded finish time.
        var found = dispatch != null
                ? reports.jdbc().queryForList(select + " AND BINARY (s.payload_json->>'$.snapshot.dispatchId')=BINARY ?",String.class,row.taskId(),dispatch)
                : reports.jdbc().queryForList(select + """
                      AND NULLIF(s.payload_json->>'$.snapshot.dispatchId','null') IS NULL
                      AND CAST(s.payload_json->>'$.snapshot.finishedAt' AS DATETIME(6))=CAST(? AS DATETIME(6))
                      """,String.class,row.taskId(),finished);
        return found.size()==1?found.get(0):null;
    }
    private record Display(String narrative, Map<String,Object> source) {}
    private Display display(Row row) {
        var entries=reports.jdbc().queryForList("""
                SELECT payload_json FROM runtime_state WHERE namespace='REPORT_DIRECTORY_DISPLAY' AND owner_id=0 AND scope_key=?
                """,String.class,row.reportId());
        var source=decode(row.sourceJson());
        String narrative=row.narrative();
        if(!entries.isEmpty()){
            try {
                var entry=json.readTree(entries.get(0));
                if(entry.has("narrative") && Objects.equals(sha(narrative),entry.path("narrativeHash").asText()))
                    narrative=entry.get("narrative").asText();
                if(entry.has("source") && Objects.equals(sha(row.sourceJson()),entry.path("sourceHash").asText()))
                    source=decode(entry.get("source").toString());
            } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
                throw new IllegalStateException("报告编号迁移资料无效",invalid);
            }
        }
        return new Display(narrative,source);
    }
    private View view(Row r){var shown=display(r);return new View(r.reportId(),r.previousReportId(),r.ownerUserId(),r.ownerUsername(),r.taskId(),InspectionTerms.reportTitle(r.title()),shown.narrative(),r.status(),r.version(),shown.source(),r.sourceSha256(),r.snapshotSha256(),r.submittedAt(),r.decidedAt(),r.deciderUsername(),r.decisionReason(),r.createdAt(),r.updatedAt(),reportTaskNumber(r));}
    private Map<String,Object> facts(DetectionTask t){
        var facts=new LinkedHashMap<String,Object>();facts.put("taskId",t.getTaskId());facts.put("dispatchId",t.getDispatchId());
        facts.put("modelId",t.getModelId());facts.put("modelVersion",t.getModelVersion());facts.put("threshold",t.getThreshold());facts.put("detectionStatus",t.getStatus());
        facts.put("totalImages",t.getTotalImages());facts.put("processedImages",t.getProcessedImages());facts.put("successfulImages",t.getSuccessfulImages());
        facts.put("failedImages",t.getFailedImages());facts.put("defectCount",t.getDefectCount());facts.put("reviewStatus",t.getReviewStatus());
        facts.put("reviewConclusion",t.getReviewConclusion());facts.put("reviewer",t.getReviewer());facts.put("reviewedAt",Objects.toString(t.getReviewedAt(),null));
        facts.put("confirmedDefectCount",t.getConfirmedDefectCount());facts.put("falsePositiveCount",t.getFalsePositiveCount());
        facts.put("flowStatus",t.getFlowStatus());facts.put("dispositionStatus",t.getDispositionStatus());facts.put("dispositionAction",t.getDispositionAction());
        facts.put("recheckRequired",t.getRecheckRequired());facts.put("finishedAt",Objects.toString(t.getFinishedAt(),null));return facts;
    }
    private static int number(Integer n){return n==null?0:n;}
    private static final Map<String,String> SOURCE_LABELS=Map.ofEntries(
            Map.entry("taskId","任务编号"),Map.entry("dispatchId","检测运行编号"),Map.entry("modelId","模型编号"),Map.entry("modelVersion","模型版本"),Map.entry("threshold","置信度阈值"),
            Map.entry("detectionStatus","检测状态"),Map.entry("totalImages","图片总数"),Map.entry("processedImages","已处理图片"),Map.entry("successfulImages","成功图片"),
            Map.entry("failedImages","失败图片"),Map.entry("defectCount","缺陷数量"),Map.entry("reviewStatus","复检状态"),Map.entry("reviewConclusion","复检结论"),
            Map.entry("reviewer","复检账号"),Map.entry("reviewedAt","复检时间"),Map.entry("confirmedDefectCount","确认缺陷数"),Map.entry("falsePositiveCount","误报数"),
            Map.entry("flowStatus","流转状态"),Map.entry("dispositionStatus","处置状态"),Map.entry("dispositionAction","处置措施"),Map.entry("recheckRequired","是否需要重新检测"),Map.entry("finishedAt","检测完成时间"));
    private static String exportSourceValue(String key, Object value) {
        if (value == null) return "未记录";
        if ("recheckRequired".equals(key) && value instanceof Boolean flag) {
            return flag ? "需要重新检测" : "无需重新检测";
        }
        String raw = Objects.toString(value, "").trim();
        if (raw.isEmpty()) return "未记录";
        return switch (key) {
            case "reviewConclusion" -> Objects.toString(InspectionTerms.reviewConclusion(raw), raw);
            case "reviewStatus" -> Objects.toString(InspectionTerms.reviewStatus(raw), raw);
            case "detectionStatus" -> Objects.toString(InspectionTerms.detectionStatus(raw), raw);
            case "flowStatus" -> Objects.toString(InspectionTerms.flowStatus(raw), raw);
            case "dispositionStatus" -> Objects.toString(InspectionTerms.dispositionStatus(raw), raw);
            case "dispositionAction" -> Objects.toString(InspectionTerms.dispositionAction(raw), raw);
            default -> raw;
        };
    }
    private static LocalDateTime now(){return LocalDateTime.now(ReportTime.BEIJING).truncatedTo(ChronoUnit.SECONDS);}
    private static void validateText(String title,String narrative){if(title==null||title.isBlank()||title.length()>120||narrative==null||narrative.isBlank()||narrative.length()>10000)fail(400,"报告标题或意见不正确");}
    private static void validateDecision(String decision,String reason){if(!Set.of("APPROVE","REJECT").contains(Objects.toString(decision,""))||reason==null||reason.isBlank()||reason.length()>500)fail(400,"审批决定及意见不正确");}
    private String encode(Object value){try{return json.writeValueAsString(value);}catch(Exception error){throw new IllegalStateException("报告数据编码失败",error);}}
    private Map<String,Object> decode(String value){try{return json.readValue(value,new TypeReference<LinkedHashMap<String,Object>>(){});}catch(Exception error){throw new IllegalStateException("报告依据读取失败",error);}}
    private static String sha(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(Exception error){throw new IllegalStateException(error);}}
    private static String plain(String value){return Objects.toString(value,"").replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\\","\\\\").replace("`","\\`").replace("*","\\*").replace("_","\\_").replace("[","\\[").replace("]","\\]").replace("#","\\#");}
    private static void fail(int code,String message){throw new BusinessException(code,message);}
}
