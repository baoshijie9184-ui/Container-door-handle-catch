package com.ruanzhu.doorhandle.module.detection.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.module.detection.entity.DetectionTask;
import com.ruanzhu.doorhandle.module.detection.service.detection.UploadFolders;
import com.ruanzhu.doorhandle.module.infra.service.OssStorageService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.io.ByteArrayInputStream;
import java.util.*;

/** The review transaction publishes its archive reference only after every OSS write succeeds. */
@Service
@RequiredArgsConstructor
public class ReviewImageArchive {
    private final BusinessUserDirectory users;
    private final ReviewAnnotations annotations;
    private final OssStorageService storage;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public void archive(DetectionTask task) {
        var actor=users.authenticated();
        String employee=users.employeeNumber(actor.userId());
        String prefix=UploadFolders.review(actor.supervisor(),employee,task.getVerificationNumber());
        try {
            storage.ensureOwnerFolders(prefix);
            if (task.getReviewAnnotationsJson()!=null) {
                String previous=json.readTree(task.getReviewAnnotationsJson()).path("archive").path("prefix").asText("");
                if (previous.startsWith(prefix)) prefix=UploadFolders.attempt(prefix,UUID.randomUUID().toString());
            }
            var metadata=json.createObjectNode().put("schemaVersion",1).put("stage",UploadFolders.REVIEW)
                    .put("taskId",task.getTaskId()).put("dispatchId",task.getDispatchId())
                    .put("uploadNumber",task.getUploadNumber()).put("detectionNumber",task.getDetectionNumber()).put("verificationNumber",task.getVerificationNumber())
                    .put("batchNo",task.getBatchNo()).put("workOrderNo",task.getWorkOrderNo())
                    .put("sourcePrefix",task.getSourceOssPrefix()).put("detectionMetadataKey",task.getResultJsonOssKey());
            metadata.putObject("operator").put("userId",actor.userId()).put("employeeNumber",employee)
                    .put("role",actor.supervisor()?UploadFolders.SUPERVISORS:UploadFolders.STAFF);
            metadata.putObject("review").put("conclusion",task.getReviewConclusion()).put("severity",task.getSeverityLevel())
                    .put("confirmedDefectCount",task.getConfirmedDefectCount()).put("falsePositiveCount",task.getFalsePositiveCount())
                    .put("remark",task.getReviewRemark()).put("reviewedAt",String.valueOf(task.getReviewedAt()));
            var rows=metadata.putArray("images");
            var keys=new ArrayList<String>();
            var originals=task.getOriginalImageKeysJson()==null?json.createArrayNode():json.readTree(task.getOriginalImageKeysJson());
            if (!originals.isArray() || originals.size()>200) throw new BusinessException(409,"校验原图清单无效");
            var successful="PARTIAL_FAILED".equals(task.getStatus())?annotations.successfulSources(task):null;
            var failed=metadata.putArray("failedOriginalKeys");
            for (var original:originals) {
                String source=original.asText();
                if (successful!=null && !successful.contains(source)) { failed.add(source); continue; }
                var rendered=annotations.exportImage(task,source);
                String key=prefix+"images/"+String.format(Locale.ROOT,"%04d.jpg",keys.size()+1);
                put(key,rendered.jpeg(),"image/jpeg");
                keys.add(key);
                var row=rows.addObject().put("sourceKey",source).put("previewKey",key).put("annotationRevision",rendered.revision());
                row.set("targets",json.valueToTree(rendered.targets()));
            }
            // Historical aggregate rows can have no original image manifest; do not invent images for them.
            metadata.put("imageCount",keys.size()).put("archiveType",keys.isEmpty()?"SUMMARY_ONLY":"IMAGES");
            String metadataKey=prefix+"metadata.json";
            put(metadataKey,json.writeValueAsBytes(metadata),"application/json");
            var reference=json.createObjectNode().put("prefix",prefix).put("metadataKey",metadataKey)
                    .put("employeeNumber",employee).put("reviewedAt",String.valueOf(task.getReviewedAt()));
            reference.set("imageKeys",json.valueToTree(keys));
            if (jdbc.update("UPDATE detection_task SET review_annotations_json=JSON_SET(COALESCE(review_annotations_json,JSON_OBJECT()),'$.archive',CAST(? AS JSON)) WHERE id=?",
                    reference.toString(),task.getId())!=1) throw new IllegalStateException("review archive reference was not saved");
        } catch (BusinessException expected) { throw expected; }
        catch (Exception failure) { throw new BusinessException(503,"校验资料未完整保存到 OSS，结论尚未提交，请重试"); }
    }
    private void put(String key,byte[] bytes,String type) {
        storage.putObject(key,new ByteArrayInputStream(bytes),bytes.length,type);
    }
}
