package com.ruanzhu.doorhandle.module.detection.api;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.contracts.agent.TaskNumbers;
import com.ruanzhu.doorhandle.contracts.detection.ReportInspectionV1;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory.Identity;
import com.ruanzhu.doorhandle.module.detection.entity.DetectionTask;
import com.ruanzhu.doorhandle.module.detection.mapper.DetectionTaskMapper;
import com.ruanzhu.doorhandle.module.detection.security.DetectionTaskAccessPolicy;
import com.ruanzhu.doorhandle.module.detection.service.BusinessDetectionTasks;
import com.ruanzhu.doorhandle.module.detection.service.detection.DetectionExecutionPersistence;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;

@Service
@lombok.extern.slf4j.Slf4j
public class ReportInspectionAdapter implements ReportInspectionV1 {
    private final DetectionTaskMapper tasks;
    private final DetectionTaskAccessPolicy policy;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final ObjectMapper canonical;

    public ReportInspectionAdapter(DetectionTaskMapper tasks, DetectionTaskAccessPolicy policy,
                                   JdbcTemplate jdbc, ObjectMapper json) {
        this.tasks = tasks;
        this.policy = policy;
        this.jdbc = jdbc;
        this.json = json;
        canonical = json.copy().configure(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS,true)
                .configure(com.fasterxml.jackson.databind.MapperFeature.SORT_PROPERTIES_ALPHABETICALLY,true);
    }

    @Override public boolean canRead(AgentActor actor, String taskId) {
        return policy.canAccess(tasks.selectOne(new LambdaQueryWrapper<DetectionTask>()
                .eq(DetectionTask::getTaskId, taskId)), actor);
    }

    @Override public Snapshot snapshot(Identity actor, String taskId, boolean lock, String ownedReportId) {
        if(taskId==null||!taskId.matches("[A-Za-z0-9_-]{1,128}"))fail(400,"任务编号不正确");
        var query=new LambdaQueryWrapper<DetectionTask>();String number=TaskNumbers.normalize(taskId);
        if(number==null)query.eq(DetectionTask::getTaskId,taskId);else query.inSql(DetectionTask::getId,"SELECT owner_id FROM runtime_state WHERE namespace='BATCH_STAGE' AND scope_key='"+number+"'");
        if(lock)query.last("FOR UPDATE");
        var task=tasks.selectOne(query);
        var principal=new AgentActor(actor.userId(),actor.username(),actor.supervisor()?AgentActor.Role.SUPERVISOR:AgentActor.Role.INSPECTOR);
        if (task == null) fail(404,"任务不存在或无访问权限");
        boolean transferred = ownedReportId != null && !actor.supervisor() &&
                Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM runtime_state WHERE namespace='STAFF_REPORT_TRANSFER'
                    AND owner_id=? AND scope_key=? AND state_code='ASSIGNED')
                    """,Boolean.class,actor.userId(),ownedReportId));
        if (!transferred) {
            if (!policy.canAccess(task,principal)) fail(404,"任务不存在或无访问权限");
            if (lock) policy.assertCanMutate(task,principal);
        }
        if (lock && number != null && !Arrays.asList(task.getUploadNumber(),task.getDetectionNumber(),
                task.getVerificationNumber()).contains(number)) fail(409,"这是历史环节编号，请选择当前检测结果编写报告");
        return new Snapshot(
                task.getTaskId(),
                task.getDispatchId(),
                task.getModelId(),
                task.getModelVersion(),
                task.getThreshold(),
                task.getStatus(),
                task.getTotalImages(),
                task.getProcessedImages(),
                task.getSuccessfulImages(),
                task.getFailedImages(),
                task.getDefectCount(),
                task.getReviewStatus(),
                task.getReviewConclusion(),
                task.getReviewer(),
                task.getReviewedAt(),
                task.getConfirmedDefectCount(),
                task.getFalsePositiveCount(),
                task.getFlowStatus(),
                task.getDispositionStatus(),
                task.getDispositionAction(),
                task.getRecheckRequired(),
                task.getFinishedAt(),
                digest(task), lock ? historicalDigests(task) : List.of());
    }

    private String digest(DetectionTask task) {
        try { return DetectionExecutionPersistence.sha(canonical.writeValueAsString(task)); }
        catch(Exception error) { throw new IllegalStateException("报告摘要计算失败",error); }
    }

    private List<String> historicalDigests(DetectionTask task) {
        List<String> hashes = new ArrayList<>();
        var deltas=jdbc.queryForList("""
                SELECT payload_json FROM runtime_state WHERE owner_id=0 AND scope_key=?
                AND namespace IN ('REPORT_CANONICAL_REFERENCE','REPORT_STAFF_RENUMBER','REPORT_CAPTURE_RENUMBER','REPORT_SOURCE_RENUMBER')
                ORDER BY CASE namespace WHEN 'REPORT_CANONICAL_REFERENCE' THEN 0 WHEN 'REPORT_STAFF_RENUMBER' THEN 1 WHEN 'REPORT_CAPTURE_RENUMBER' THEN 2 ELSE 3 END
                """,String.class,task.getTaskId());
        try {
            var current=task;
            for(String delta:deltas){
                var previous=beforeRenumbering(current,json.readTree(delta));
                if(previous!=null){
                    hashes.add(digest(previous));
                    current=previous;
                }
            }
        } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
            throw new IllegalStateException("Invalid report migration evidence",invalid);
        }
        return hashes;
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
    @Override public Set<String> matchingReports(Identity actor, List<Candidate> candidates, String number, String relatedTaskId) {
        if (candidates.isEmpty()) return Set.of();
        if (candidates.size() > 500) throw new IllegalArgumentException("Too many report candidates");
        var args = new HashMap<String,Object>();
        args.put("ids", candidates.stream().map(Candidate::taskId).distinct().toList());
        args.put("owner",actor.userId());
        args.put("username",actor.username());
        String visible = actor.supervisor() ? "TRUE" : policy.actorPredicate("t.",policy.stableIdentityActive()?":owner":":username",":owner");
        String where = "t.task_id IN (:ids)";
        if (number != null) {
            where += " AND (t.upload_number=:number OR t.detection_number=:number OR t.verification_number=:number"
                    + " OR EXISTS(SELECT 1 FROM runtime_state sn WHERE sn.namespace='BATCH_STAGE' AND sn.owner_id=t.id AND sn.scope_key=:number))";
            args.put("number",number);
        }
        if (relatedTaskId != null) {
            args.put("relatedTaskId",relatedTaskId);
            where += " " + """
                    AND (t.task_id=:relatedTaskId
                     OR (t.task_type='OSS_FOLDER' AND t.status<>'CANCELLED' AND EXISTS (
                        SELECT 1 FROM detection_work_unit fw
                        JOIN detection_task o ON o.task_id=:relatedTaskId
                        WHERE fw.work_unit_id=t.task_id COLLATE utf8mb4_0900_ai_ci
                          AND o.task_type IN ('BATCH','BATCH_DIRECT') AND o.status<>'CANCELLED'
                          AND fw.strategy='OSS_FOLDER' AND COALESCE(fw.assignee_user_id,'')<>''
                          AND (%s)
                     )))
                    """.formatted(BusinessDetectionTasks.traceUploadLineage("o.","t."));
        }
        var named = new NamedParameterJdbcTemplate(jdbc);
        var allowed = new HashMap<String,Boolean>();
        named.query("SELECT t.task_id, (" + visible + ") FROM detection_task t WHERE " + where,
                args, (org.springframework.jdbc.core.RowCallbackHandler) row -> allowed.put(row.getString(1),row.getBoolean(2)));
        Set<String> transfers = Set.of();
        if (allowed.containsValue(false)) {
            args.put("reports",candidates.stream().map(Candidate::reportId).toList());
            transfers = new HashSet<>(named.queryForList("""
                    SELECT scope_key FROM runtime_state WHERE namespace='STAFF_REPORT_TRANSFER'
                    AND owner_id=:owner AND state_code='ASSIGNED' AND scope_key IN (:reports)
                    """,args,String.class));
        }
        Set<String> result = new HashSet<>();
        for (var candidate : candidates) {
            Boolean permitted = allowed.get(candidate.taskId());
            if (permitted != null && (permitted || transfers.contains(candidate.reportId()))) result.add(candidate.reportId());
        }
        return result;
    }

    @Override public String stageNumber(String taskId, String dispatch, String finished) {
        if (dispatch == null && finished == null) {
            // Imported approvals identified the owning task. A batch number remains unambiguous across reruns.
            var historical=jdbc.queryForList("""
                    SELECT CASE WHEN COUNT(s.scope_key)=1 THEN MAX(s.scope_key) ELSE t.upload_number END
                    FROM detection_task t LEFT JOIN runtime_state s ON s.namespace='BATCH_STAGE' AND s.owner_id=t.id
                         AND s.scope_key LIKE 'JC-%'
                    WHERE t.task_id=? GROUP BY t.id,t.upload_number
                    """,String.class,taskId);
            return historical.size()==1?historical.get(0):null;
        }
        String select = """
                SELECT s.scope_key FROM runtime_state s JOIN detection_task t ON t.id=s.owner_id
                WHERE s.namespace='BATCH_STAGE' AND s.scope_key LIKE 'JC-%' AND t.task_id=?
                """;
        // The dispatch UUID identifies one run. Older sources without it use the recorded finish time.
        var found = dispatch != null
                ? jdbc.queryForList(select + " AND BINARY (s.payload_json->>'$.snapshot.dispatchId')=BINARY ?",String.class,taskId,dispatch)
                : jdbc.queryForList(select + """
                      AND NULLIF(s.payload_json->>'$.snapshot.dispatchId','null') IS NULL
                      AND CAST(s.payload_json->>'$.snapshot.finishedAt' AS DATETIME(6))=CAST(? AS DATETIME(6))
                      """,String.class,taskId,finished);
        return found.size()==1?found.get(0):null;
    }
    @Override public String metadataKey(String taskId, boolean isInitial) {
        try {
            var task = tasks.selectOne(new LambdaQueryWrapper<DetectionTask>().eq(DetectionTask::getTaskId, taskId));
            if (task == null) return null;
            if (isInitial) {
                if (task.getDetectionNumber() != null && !task.getDetectionNumber().isBlank()) {
                    var prefixes = jdbc.queryForList(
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
                        var prefixes = jdbc.queryForList(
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
    private static void fail(int code,String message) { throw new BusinessException(code,message); }
}
