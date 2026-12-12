package com.ruanzhu.doorhandle.module.detection.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.agent.TaskNumbers;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.module.detection.entity.DetectionTask;
import com.ruanzhu.doorhandle.module.detection.service.detection.UploadFolders;
import com.ruanzhu.doorhandle.module.infra.service.OssStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.io.ByteArrayInputStream;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Publishes review archive references to OSS; supports synchronous archiving and post-commit async archiving. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReviewImageArchive {
    private static final AtomicInteger BG_SEQ = new AtomicInteger(1);
    private static final ExecutorService ASYNC_POOL = Executors.newFixedThreadPool(4, runnable -> {
        Thread thread = new Thread(runnable, "review-archive-bg-" + BG_SEQ.getAndIncrement());
        thread.setDaemon(true);
        return thread;
    });

    private final BusinessUserDirectory users;
    private final ReviewAnnotations annotations;
    private final OssStorageService storage;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    @org.springframework.beans.factory.annotation.Value("${detection.max-images-per-batch:2000}")
    private int maxImages = 2000;

    public void archive(DetectionTask task) {
        var actor = users.authenticated();
        String employee = users.employeeNumber(actor.userId());
        doArchive(task, actor, employee);
    }

    /** Schedules OSS review archiving after the enclosing transaction commits so review submission returns immediately. */
    public void archiveAsync(DetectionTask task) {
        var actor = users.authenticated();
        String employee = users.employeeNumber(actor.userId());
        DetectionTask snapshot = copyForArchive(task);
        Runnable job = () -> ASYNC_POOL.submit(() -> {
            long started = System.currentTimeMillis();
            try {
                doArchive(snapshot, actor, employee);
                log.info("Async review archive completed: taskId={}, elapsedMs={}",
                        snapshot.getTaskId(), System.currentTimeMillis() - started);
            } catch (Exception ex) {
                log.warn("Async review archive failed: taskId={}, elapsedMs={}, reason={}",
                        snapshot.getTaskId(), System.currentTimeMillis() - started, ex.getMessage());
            }
        });
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    job.run();
                }
            });
        } else {
            job.run();
        }
    }

    private static DetectionTask copyForArchive(DetectionTask src) {
        DetectionTask copy = new DetectionTask();
        copy.setId(src.getId());
        copy.setTaskId(src.getTaskId());
        copy.setDispatchId(src.getDispatchId());
        copy.setUploadNumber(src.getUploadNumber());
        copy.setDetectionNumber(src.getDetectionNumber());
        copy.setVerificationNumber(src.getVerificationNumber());
        copy.setBatchNo(src.getBatchNo());
        copy.setWorkOrderNo(src.getWorkOrderNo());
        copy.setSourceOssPrefix(src.getSourceOssPrefix());
        copy.setResultJsonOssKey(src.getResultJsonOssKey());
        copy.setOriginalImageKeysJson(src.getOriginalImageKeysJson());
        copy.setPreviewImageKeysJson(src.getPreviewImageKeysJson());
        copy.setReviewAnnotationsJson(src.getReviewAnnotationsJson());
        copy.setStatus(src.getStatus());
        copy.setReviewConclusion(src.getReviewConclusion());
        copy.setSeverityLevel(src.getSeverityLevel());
        copy.setConfirmedDefectCount(src.getConfirmedDefectCount());
        copy.setFalsePositiveCount(src.getFalsePositiveCount());
        copy.setReviewRemark(src.getReviewRemark());
        copy.setReviewedAt(src.getReviewedAt());
        return copy;
    }

    private void doArchive(DetectionTask task, BusinessUserDirectory.Identity actor, String employee) {
        String verificationNumber=TaskNumbers.display(task.getVerificationNumber());
        String prefix=UploadFolders.review(actor.supervisor(),employee,verificationNumber);
        try {
            storage.ensureOwnerFolders(prefix);
            if (task.getReviewAnnotationsJson()!=null) {
                String previous=json.readTree(task.getReviewAnnotationsJson()).path("archive").path("prefix").asText("");
                if (previous.startsWith(prefix)) prefix=UploadFolders.attempt(prefix,UUID.randomUUID().toString());
            }
            var metadata=json.createObjectNode().put("schemaVersion",1).put("stage",UploadFolders.REVIEW)
                    .put("taskId",task.getTaskId()).put("dispatchId",task.getDispatchId())
                    .put("uploadNumber",task.getUploadNumber()).put("detectionNumber",task.getDetectionNumber()).put("verificationNumber",verificationNumber)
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
            if (!originals.isArray() || originals.size()>Math.max(200, maxImages)) throw new BusinessException(409,"复检原图清单无效");
            var successful="PARTIAL_FAILED".equals(task.getStatus())?annotations.successfulSources(task):null;
            var failed=metadata.putArray("failedOriginalKeys");
            var activeSources=new ArrayList<String>();
            for (var original:originals) {
                String source=original.asText();
                if (successful!=null && !successful.contains(source)) { failed.add(source); continue; }
                activeSources.add(source);
            }
            record ArchivedEntry(String source, String key, ReviewAnnotations.Exported rendered) {}
            if (!activeSources.isEmpty()) {
                var report = annotations.loadReport(task);
                int threads=Math.min(16, activeSources.size());
                String basePrefix=prefix;
                ExecutorService pool=Executors.newFixedThreadPool(threads);
                try {
                    var futures=new ArrayList<Future<ArchivedEntry>>(activeSources.size());
                    for (int idx=0; idx<activeSources.size(); idx++) {
                        final String source=activeSources.get(idx);
                        final String key=basePrefix+"images/"+String.format(Locale.ROOT,"%04d.jpg",idx+1);
                        futures.add(pool.submit(() -> {
                            Exception last = null;
                            var copyCandidate = annotations.fastCopyCandidate(task, source, report);
                            for (int attempt = 0; attempt < 3; attempt++) {
                                try {
                                    if (copyCandidate != null && storage.copyObject(copyCandidate.previewKey(), key)) {
                                        return new ArchivedEntry(source, key,
                                                new ReviewAnnotations.Exported(null, copyCandidate.revision(), copyCandidate.targets()));
                                    }
                                    var rendered=annotations.exportImage(task,source,report);
                                    put(key,rendered.jpeg(),"image/jpeg");
                                    return new ArchivedEntry(source,key,rendered);
                                } catch (Exception ex) {
                                    last = ex;
                                    if (attempt < 2) Thread.sleep(250L * (attempt + 1));
                                }
                            }
                            throw last;
                        }));
                    }
                    for (var future:futures) {
                        ArchivedEntry entry;
                        try {
                            entry=future.get();
                        } catch (ExecutionException exec) {
                            if (exec.getCause() instanceof BusinessException expected) throw expected;
                            if (exec.getCause() instanceof Exception ex) throw ex;
                            throw new IllegalStateException(exec.getCause());
                        }
                        keys.add(entry.key());
                        var row=rows.addObject().put("sourceKey",entry.source()).put("previewKey",entry.key()).put("annotationRevision",entry.rendered().revision());
                        row.set("targets",json.valueToTree(entry.rendered().targets()));
                    }
                } finally {
                    pool.shutdownNow();
                }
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
        catch (Exception failure) { throw new BusinessException(503,"复检资料未完整保存到 OSS，结论尚未提交，请重试"); }
    }
    private void put(String key,byte[] bytes,String type) {
        storage.putObject(key,new ByteArrayInputStream(bytes),bytes.length,type);
    }
}
