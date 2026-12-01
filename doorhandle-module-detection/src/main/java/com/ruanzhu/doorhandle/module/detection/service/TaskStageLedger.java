package com.ruanzhu.doorhandle.module.detection.service;

import com.ruanzhu.doorhandle.framework.sequence.TaskNumberSequence;
import com.ruanzhu.doorhandle.module.device.service.CollectionDispatchUploads;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.agent.TaskNumbers;
import com.ruanzhu.doorhandle.module.detection.entity.DetectionTask;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** All writes participate in the owning task's transaction and row lock. No read allocates numbers. */
@Service
@Transactional(rollbackFor=Exception.class)
public class TaskStageLedger {
    public static final String NS="BATCH_STAGE";
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final TaskNumberSequence sequence;
    private final CollectionDispatchUploads collectionUploads;
    public TaskStageLedger(JdbcTemplate db, ObjectMapper json, TaskNumberSequence sequence, CollectionDispatchUploads collectionUploads) {
        this.db = db;
        this.json = json;
        this.sequence = sequence;
        this.collectionUploads = collectionUploads;
    }
    public record Stage(String number,String stage,String taskId,String uploadNumber,String detectionNumber,
                        boolean historical,String status,String recordedAt,Map<String,Object> result) {}
    private ObjectNode snapshotNode(DetectionTask task){
        ObjectNode node=json.valueToTree(task);
        return node.put("uploadNumber",task.getUploadNumber()).put("detectionNumber",task.getDetectionNumber()).put("verificationNumber",task.getVerificationNumber());
    }
    private String open(DetectionTask task,String prefix,String parent,String number){
        ObjectNode data=json.createObjectNode().put("schemaVersion",1).put("stage",prefix).put("taskId",task.getTaskId())
                .put("uploadNumber",task.getUploadNumber()).put("detectionNumber",task.getDetectionNumber()).put("origin","BUSINESS_OPERATION");
        if ("SC".equals(prefix)) data.put("collectionNumber", TaskNumbers.collectionForUpload(number));
        data.set("snapshot",snapshotNode(task));
        db.update("INSERT INTO runtime_state(namespace,owner_id,scope_key,current_ref,state_code,payload_json,created_at,updated_at) VALUES('BATCH_STAGE',?,?,?,'ACTIVE',?,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))",task.getId(),number,parent,data.toString());
        return number;
    }
    /** A web upload or durable Agent transfer needs its final object key before the task row exists. */
    public String reserveForCollection(String taskId, String collectionNumber, String collector, String device) {
        String assigned = collectionUploads.claim(collectionNumber, collector, device);
        return reserveUpload(taskId, assigned);
    }

    public String reserveUpload(String taskId) {
        return reserveUpload(taskId, null);
    }

    private String reserveUpload(String taskId, String assigned) {
        if (taskId == null || taskId.isBlank()) throw new IllegalArgumentException("缺少上传任务标识");
        db.update("""
                INSERT INTO runtime_state(namespace,owner_id,scope_key,created_at,updated_at)
                VALUES('OSS_UPLOAD_RESERVATION',0,?,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                ON DUPLICATE KEY UPDATE owner_id=owner_id
                """,taskId);
        String number=db.queryForObject("""
                SELECT current_ref FROM runtime_state WHERE namespace='OSS_UPLOAD_RESERVATION'
                    AND owner_id=0 AND scope_key=? FOR UPDATE
                """,String.class,taskId);
        if (number==null) {
            number=assigned == null ? sequence.next("SC") : assigned;
            db.update("UPDATE runtime_state SET current_ref=? WHERE namespace='OSS_UPLOAD_RESERVATION' AND owner_id=0 AND scope_key=?",
                    number,taskId);
        }
        if (assigned != null && !assigned.equals(number))
            throw new BusinessException(409, "上传批次已关联其他采集派单");
        return number;
    }

    public void upload(DetectionTask task){
        if(task.getUploadNumber()!=null)return;
        task.setUploadNumber(open(task,"SC",null,reserveUpload(task.getTaskId())));saveNumbers(task);capture(task);
        db.update("DELETE FROM runtime_state WHERE namespace='OSS_UPLOAD_RESERVATION' AND owner_id=0 AND scope_key=? AND current_ref=?",
                task.getTaskId(),task.getUploadNumber());
        if (!"UPLOADING".equals(task.getStatus())) confirmCollectionUpload(task);
    }

    public void confirmCollectionUpload(DetectionTask task) {
        collectionUploads.complete(task.getId(), task.getUploadNumber());
    }
    public void detection(DetectionTask task){
        if(task.getDetectionNumber()!=null)return;
        openDetection(task,task.getUploadNumber()!=null?task.getUploadNumber():sequence.next("JC"));
    }
    private void openDetection(DetectionTask task,String batch) {
        task.setDetectionNumber(open(task,"JC",task.getUploadNumber(),sequence.detection(batch)));
        saveNumbers(task);capture(task);
    }
    /** Bind the authenticated operator of this actual model run before its dispatch is committed. */
    public void recordDetector(DetectionTask task, long userId) {
        if (userId <= 0 || db.update("""
                UPDATE runtime_state SET payload_json=JSON_SET(payload_json,'$.detectorUserId',CAST(? AS UNSIGNED)),
                    revision=revision+1,updated_at=UTC_TIMESTAMP(6)
                WHERE namespace='BATCH_STAGE' AND owner_id=? AND scope_key=? AND state_code='ACTIVE'
                """, userId, task.getId(), task.getDetectionNumber()) != 1)
            throw new BusinessException(409, "本轮检测人登记失败，请刷新后重试");
    }

    public void linkUpload(DetectionTask task,String uploadTaskId){
        var rows=db.queryForList("SELECT upload_number FROM detection_task WHERE task_id=?",String.class,uploadTaskId);
        if(rows.size()!=1||rows.get(0)==null)throw new BusinessException(409,"上传批次编号尚未登记");
        task.setUploadNumber(rows.get(0));saveNumbers(task);capture(task);
    }
    public void verification(DetectionTask task){
        if(task.getVerificationNumber()!=null)return;
        if(task.getDetectionNumber()==null)throw new BusinessException(409,"缺少本轮检测编号");
        task.setVerificationNumber(open(task,"JY",task.getDetectionNumber(),"JY"+task.getDetectionNumber().substring(2)));saveNumbers(task);capture(task);
    }
    /** Only a formal new run creates a new JC; delivery retries retain the same JC. */
    public void nextDetection(DetectionTask task){
        capture(task);
        for(String number:Arrays.asList(task.getDetectionNumber(),task.getVerificationNumber()))if(number!=null)
            db.update("UPDATE runtime_state SET state_code='SEALED',updated_at=UTC_TIMESTAMP(6) WHERE namespace='BATCH_STAGE' AND owner_id=? AND scope_key=? AND state_code='ACTIVE'",task.getId(),number);
        String batch=task.getDetectionNumber()!=null?task.getDetectionNumber():task.getUploadNumber();
        task.setDetectionNumber(null);task.setVerificationNumber(null);saveNumbers(task);
        if(batch==null)detection(task);else openDetection(task,batch);
    }
    private void saveNumbers(DetectionTask task){
        if(task.getUploadNumber()!=null && ((task.getBatchNo()!=null && !task.getUploadNumber().equals(task.getBatchNo()))
                || (task.getImageFolderName()!=null && !task.getUploadNumber().equals(task.getImageFolderName())))){
            db.update("""
                    INSERT INTO runtime_state(namespace,owner_id,scope_key,payload_json)
                    VALUES('ORIGINAL_BATCH_REFERENCE',?,'SOURCE',JSON_OBJECT('batchNo',?,'folder',?))
                    ON DUPLICATE KEY UPDATE owner_id=owner_id
                    """,task.getId(),task.getBatchNo(),task.getImageFolderName());
        }
        if(db.update("UPDATE detection_task SET upload_number=?,detection_number=?,verification_number=?,batch_no=COALESCE(?,batch_no),registered_folder_name=COALESCE(?,registered_folder_name),updated_at=updated_at WHERE id=?",task.getUploadNumber(),task.getDetectionNumber(),task.getVerificationNumber(),task.getUploadNumber(),task.getUploadNumber(),task.getId())!=1)
            throw new IllegalStateException("Missing task for business numbering");
        if(task.getUploadNumber()!=null){
            task.setBatchNo(task.getUploadNumber());
            task.setImageFolderName(task.getUploadNumber());
        }
    }
    public void capture(DetectionTask task){
        for(String number:Arrays.asList(task.getUploadNumber(),task.getDetectionNumber(),task.getVerificationNumber())){
            if(number==null)continue;
            // SC is owned by the upload row; a downstream task never changes its source snapshot.
            var rows=db.queryForList("SELECT payload_json FROM runtime_state WHERE namespace='BATCH_STAGE' AND owner_id=? AND scope_key=? AND state_code='ACTIVE'",String.class,task.getId(),number);
            if(rows.isEmpty())continue;
            try {
                ObjectNode data=(ObjectNode)json.readTree(rows.get(0));
                data.put("uploadNumber",task.getUploadNumber()).put("detectionNumber",task.getDetectionNumber());
                data.set("snapshot",snapshotNode(task));
                db.update("UPDATE runtime_state SET payload_json=?,revision=revision+1,updated_at=UTC_TIMESTAMP(6) WHERE namespace='BATCH_STAGE' AND owner_id=? AND scope_key=? AND state_code='ACTIVE'",data.toString(),task.getId(),number);
            }catch(java.io.IOException invalid){throw new IllegalStateException("Invalid task stage snapshot",invalid);}
        }
    }
    /** Caller must authorize the returned task before exposing a reference or snapshot. */
    public DetectionTask snapshot(String reference){
        String number=TaskNumbers.normalize(reference);if(number==null)return null;
        var rows=db.queryForList("SELECT payload_json FROM runtime_state WHERE namespace='BATCH_STAGE' AND scope_key=?",String.class,number);
        if(rows.isEmpty())return null;
        try{return json.treeToValue(json.readTree(rows.get(0)).path("snapshot"),DetectionTask.class);}
        catch(java.io.IOException invalid){throw new IllegalStateException("Invalid task stage snapshot",invalid);}
    }
    /** Safe summary only; storage keys, original images and annotations remain behind their existing APIs. */
    public List<Stage> history(DetectionTask task){
        return db.query("SELECT scope_key,state_code,payload_json,created_at FROM runtime_state WHERE namespace='BATCH_STAGE' AND owner_id=? ORDER BY created_at,scope_key",(row,n)->{
            try{
                var data=json.readTree(row.getString(3));var snap=data.path("snapshot");var result=new LinkedHashMap<String,Object>();
                for(String key:List.of("totalImages","processedImages","defectCount","reviewConclusion","reviewStatus","reviewer","reviewedAt","modelVersion","createdBy","assignedAt","assignee","finishedAt","flowStatus"))
                    if(!snap.path(key).isMissingNode()&&!snap.path(key).isNull())result.put(key,json.convertValue(snap.get(key),Object.class));
                String stage=data.path("stage").asText(),status="JY".equals(stage)?snap.path("reviewStatus").asText("PENDING"):snap.path("status").asText();
                return new Stage(row.getString(1),stage,task.getTaskId(),data.path("uploadNumber").asText(null),data.path("detectionNumber").asText(null),"SEALED".equals(row.getString(2)),status,row.getString(4),result);
            }catch(java.io.IOException invalid){throw new IllegalStateException(invalid);}
        },task.getId());
    }
}
