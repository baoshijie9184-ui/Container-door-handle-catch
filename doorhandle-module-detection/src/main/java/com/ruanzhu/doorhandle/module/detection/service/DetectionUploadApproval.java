package com.ruanzhu.doorhandle.module.detection.service;

import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class DetectionUploadApproval {
    private static final String UPLOAD_TYPES = "t.task_type IN ('BATCH','BATCH_DIRECT')";
    static final String COMPLETE = """
            t.status IN ('READY','UPLOADED')
            AND COALESCE(t.processed_images,0)=0 AND t.total_images>0
            AND (t.source_oss_prefix LIKE 'detection/%/' OR t.source_oss_prefix LIKE 'CDHC/%/')
            AND CASE WHEN JSON_VALID(t.original_image_keys_json)
                     THEN JSON_LENGTH(t.original_image_keys_json) END=t.total_images
            """;
    static final String OCCUPIED = """
            EXISTS (SELECT 1 FROM detection_task f WHERE f.task_type='OSS_FOLDER'
                AND f.status<>'CANCELLED' AND BINARY f.source_oss_prefix=BINARY t.source_oss_prefix)
            """;
    static final String STATUS = "COALESCE(t.upload_approval_status,'DRAFT')";
    static final String USABLE = "(" + COMPLETE + ") AND t.upload_approval_status='APPROVED' AND NOT (" + OCCUPIED + ")";
    static final String REASON = """
            CASE WHEN t.status='UPLOADING' THEN 'UPLOAD_INCOMPLETE'
                 WHEN %s THEN 'DISPATCHED'
                 WHEN NOT COALESCE((%s),FALSE) THEN 'INELIGIBLE'
                 WHEN %s<>'APPROVED' THEN %s END
            """.formatted(OCCUPIED, COMPLETE, STATUS, STATUS);
    static final Set<String> STATUSES = Set.of("DRAFT", "PENDING", "APPROVED", "REJECTED");
    private static final String COLUMNS = """
            t.task_id AS taskId, t.created_user_id AS ownerId, t.created_by AS ownerName,
            t.source_oss_prefix AS prefix, t.original_image_keys_json AS manifest,
            t.total_images AS totalImages, t.upload_approval_version AS version,
            %s AS approvalStatus, (%s) AS complete
            """.formatted(STATUS, COMPLETE);

    public record Decision(Integer expectedVersion, String reason) {}
    public record Receipt(String taskId, String uploadApprovalStatus, int uploadApprovalVersion,
                          String uploadApprovalReason, boolean usable) {}
    record Source(String taskId, String prefix, String manifest, int totalImages) {}

    private final JdbcTemplate jdbc;
    private final BusinessUserDirectory users;
    private final DetectionWorkUnitAudit audit;
    private final com.ruanzhu.doorhandle.module.infra.service.OssStorageService storage;
    private final com.fasterxml.jackson.databind.ObjectMapper json;

    /** Confirmation freezes the original manifest and never enqueues inference. */
    @Transactional
    public boolean completeUpload(String id, java.util.List<String> keys, long maxBytes) {
        var actor=users.authenticated();
        var rows=jdbc.queryForList("SELECT "+COLUMNS+",t.status FROM detection_task t WHERE "+UPLOAD_TYPES+" AND t.task_id=? FOR UPDATE",id);
        if(rows.isEmpty())throw new BusinessException(404,"上传批次不存在");
        var row=rows.get(0);
        if(!owner(row,actor))throw new BusinessException(403,"仅上传人可确认批次");
        if(!"UPLOADING".equals(row.get("status")))throw new BusinessException(409,"批次已经确认，请刷新记录");
        try {
            var expected=json.readValue((String)row.get("manifest"),new com.fasterxml.jackson.core.type.TypeReference<java.util.List<String>>(){});
            if(keys.size()!=((Number)row.get("totalImages")).intValue() || expected.size()!=keys.size()
                    || new java.util.HashSet<>(keys).size()!=keys.size()
                    || !new java.util.HashSet<>(keys).equals(new java.util.HashSet<>(expected)))
                throw new BusinessException(409,"原图尚未完整上传，请续传全部图片后确认");
            String prefix = (String) row.get("prefix");
            var snapshot = storage.listObjectSizeSnapshot(prefix);
            java.util.Map<String, Long> listedSizes = snapshot == null ? null : snapshot.sizes();
            for(String key:expected){
                if(!key.startsWith(prefix))throw new BusinessException(409,"批次原图清单无效");
                long bytes;
                if (listedSizes != null) {
                    Long found = listedSizes.get(key);
                    if (found == null) throw new BusinessException(409,"原图缺失、为空或超过上传大小限制，请重新上传");
                    bytes = found;
                } else {
                    bytes = storage.objectSize(key);
                }
                if(bytes<1 || bytes>maxBytes)throw new BusinessException(409,"原图缺失、为空或超过上传大小限制，请重新上传");
            }
        } catch(com.fasterxml.jackson.core.JsonProcessingException invalid){throw new BusinessException(409,"批次原图清单无效");}
        return markRowUploaded(id, actor);
    }

    public record IntegrityReport(
            boolean verified,
            int expectedCount,
            int verifiedCount,
            long totalVerifiedBytes,
            int missingCount,
            int sizeMismatchCount,
            int invalidSizeCount,
            java.util.List<String> verifiedObjectKeys,
            java.util.List<com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadDefectiveFile> defectiveFiles,
            String message
    ) {}

    /**
     * 阶段 4：对 OSS 中的实际对象做存在性、大小范围与草稿登记字节数的逐项完整性校验，
     * 返回精确的通过清单与损坏/缺失文件诊断，供前端按文件粒度修复，不因局部异常丢弃已通过原图。
     */
    public IntegrityReport inspectManifestObjects(
            String prefix,
            java.util.List<String> expectedKeys,
            Map<String, com.ruanzhu.doorhandle.module.detection.service.detection.DetectionUploadPipelineStore.FileSpec> specsByKey,
            long maxBytes
    ) {
        if (expectedKeys == null || expectedKeys.isEmpty()) {
            throw new BusinessException(409, "批次原图清单为空，请重新创建草稿");
        }
        var snapshot = storage.listObjectSizeSnapshot(prefix);
        Map<String, Long> listedSizes = snapshot == null ? null : snapshot.sizes();
        var verifiedKeys = new java.util.ArrayList<String>(expectedKeys.size());
        var defective = new java.util.ArrayList<com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadDefectiveFile>();
        long totalVerifiedBytes = 0L;
        int missingCount = 0;
        int sizeMismatchCount = 0;
        int invalidSizeCount = 0;

        for (String key : expectedKeys) {
            if (key == null || !key.startsWith(prefix)) {
                throw new BusinessException(409, "批次原图清单无效");
            }
            var spec = specsByKey == null ? null : specsByKey.get(key);
            String relPath = spec != null && spec.relativePath() != null ? spec.relativePath() : key.substring(prefix.length());
            String fileName = spec != null && spec.fileName() != null ? spec.fileName()
                    : (relPath.contains("/") ? relPath.substring(relPath.lastIndexOf('/') + 1) : relPath);
            Long expectedBytes = spec == null ? null : spec.expectedBytes();

            Long actualBytes = null;
            if (listedSizes != null) {
                actualBytes = listedSizes.get(key);
            } else {
                try {
                    actualBytes = storage.objectSize(key);
                } catch (BusinessException missing) {
                    actualBytes = null;
                }
            }

            if (actualBytes == null) {
                missingCount++;
                defective.add(com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadDefectiveFile.builder()
                        .objectKey(key).fileName(fileName).relativePath(relPath)
                        .reason("MISSING").expectedBytes(expectedBytes).actualBytes(null)
                        .detail("OSS 中未找到该原图对象")
                        .build());
                continue;
            }
            if (actualBytes < 1L) {
                invalidSizeCount++;
                defective.add(com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadDefectiveFile.builder()
                        .objectKey(key).fileName(fileName).relativePath(relPath)
                        .reason("EMPTY").expectedBytes(expectedBytes).actualBytes(actualBytes)
                        .detail("OSS 对象大小为 0 B（空文件）")
                        .build());
                continue;
            }
            if (actualBytes > maxBytes) {
                invalidSizeCount++;
                defective.add(com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadDefectiveFile.builder()
                        .objectKey(key).fileName(fileName).relativePath(relPath)
                        .reason("OVERSIZE").expectedBytes(expectedBytes).actualBytes(actualBytes)
                        .detail("文件超出单图大小上限 (" + maxBytes + " B)")
                        .build());
                continue;
            }
            if (expectedBytes != null && expectedBytes > 0L && actualBytes.longValue() != expectedBytes.longValue()) {
                sizeMismatchCount++;
                defective.add(com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadDefectiveFile.builder()
                        .objectKey(key).fileName(fileName).relativePath(relPath)
                        .reason("SIZE_MISMATCH").expectedBytes(expectedBytes).actualBytes(actualBytes)
                        .detail("文件字节数不一致（期望 " + expectedBytes + " B，实际 " + actualBytes + " B）")
                        .build());
                continue;
            }
            verifiedKeys.add(key);
            totalVerifiedBytes += actualBytes;
        }

        boolean verified = defective.isEmpty() && verifiedKeys.size() == expectedKeys.size();
        String message;
        if (verified) {
            message = "全部 " + verifiedKeys.size() + " 张原图完整性校验通过";
        } else {
            var parts = new java.util.ArrayList<String>(3);
            if (missingCount > 0) parts.add("缺失 " + missingCount + " 张");
            if (sizeMismatchCount > 0) parts.add("字节不一致 " + sizeMismatchCount + " 张");
            if (invalidSizeCount > 0) parts.add("空文件或超限 " + invalidSizeCount + " 张");
            message = "文件完整性校验未通过：" + String.join("，", parts) + "，请修复异常图片后重新确认";
        }
        return new IntegrityReport(
                verified, expectedKeys.size(), verifiedKeys.size(), totalVerifiedBytes,
                missingCount, sizeMismatchCount, invalidSizeCount, verifiedKeys, defective, message
        );
    }

    /** 阶段 5：在阶段 4 完整性校验已通过且元数据已成功落盘 OSS 后，推进批次为 UPLOADED。 */
    @Transactional
    public boolean markVerifiedUploadComplete(String id) {
        var actor = users.authenticated();
        var rows = jdbc.queryForList("SELECT " + COLUMNS + ",t.status FROM detection_task t WHERE " + UPLOAD_TYPES + " AND t.task_id=? FOR UPDATE", id);
        if (rows.isEmpty()) throw new BusinessException(404, "上传批次不存在");
        var row = rows.get(0);
        if (!owner(row, actor)) throw new BusinessException(403, "仅上传人可确认批次");
        if ("UPLOADED".equals(row.get("status"))) return "APPROVED".equals(row.get("approvalStatus"));
        if (!"UPLOADING".equals(row.get("status"))) throw new BusinessException(409, "批次已经确认，请刷新记录");
        return markRowUploaded(id, actor);
    }

    private boolean markRowUploaded(String id, BusinessUserDirectory.Identity actor) {
        String state=actor.supervisor()?"APPROVED":"DRAFT";
        if(jdbc.update("""
                UPDATE detection_task SET status='UPLOADED',stage='UPLOADED',flow_status='PENDING_DETECTION',
                    upload_approval_status=?,upload_approval_reason=NULL,dispatch_id=NULL,error_message=NULL
                WHERE task_id=? AND status='UPLOADING'
                """,state,id)!=1)throw new BusinessException(409,"批次状态已变化，请刷新");
        audit.record(actor,"DETECTION_UPLOAD_COMPLETED",id,id+":upload:complete",0);
        return actor.supervisor();
    }

    @Transactional
    public Receipt submit(String id, Decision request) {
        return transitionForActor(users.authenticated(), id, request, "PENDING");
    }

    @Transactional
    public Receipt approve(String id, Decision request) {
        return transitionForActor(users.authenticated(), id, request, "APPROVED");
    }

    @Transactional
    public Receipt reject(String id, Decision request) {
        return transitionForActor(users.authenticated(), id, request, "REJECTED");
    }

    @Transactional
    public Receipt submitForActor(BusinessUserDirectory.Identity actor, String id, Decision request) {
        return transitionForActor(actor, id, request, "PENDING");
    }

    @Transactional
    public Receipt approveForActor(BusinessUserDirectory.Identity actor, String id, Decision request) {
        return transitionForActor(actor, id, request, "APPROVED");
    }

    @Transactional
    public Receipt rejectForActor(BusinessUserDirectory.Identity actor, String id, Decision request) {
        return transitionForActor(actor, id, request, "REJECTED");
    }

    private Receipt transitionForActor(BusinessUserDirectory.Identity actor, String id, Decision request, String next) {
        if (actor == null) {
            throw new BusinessException(403, "缺少已认证账号");
        }
        boolean submit = "PENDING".equals(next);
        if (submit == actor.supervisor()) {
            throw new BusinessException(403, submit ? "仅上传员工可提交批次" : "仅主管可审批员工批次");
        }
        if (request == null || request.expectedVersion() == null || request.expectedVersion() < 0) {
            throw new BusinessException(400, "请核对批次版本");
        }
        String reason = request.reason() == null ? "" : request.reason().strip();
        if (reason.length() > 1000 || reason.chars().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t')
                || ("REJECTED".equals(next) && reason.isEmpty())) {
            throw new BusinessException(400, "请填写不超过 1000 字的有效审批意见，退回原因必填");
        }
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,64}")) {
            throw new BusinessException(400, "批次编号无效");
        }
        var rows = jdbc.queryForList("SELECT " + COLUMNS + " FROM detection_task t WHERE " + UPLOAD_TYPES
                + " AND t.task_id=? FOR UPDATE", id);
        if (rows.isEmpty()) throw new BusinessException(404, "上传批次不存在");
        var row = rows.get(0);
        if (submit && !owner(row, actor)) throw new BusinessException(404, "上传批次不存在");
        if (!flag(row.get("complete")) || occupied((String)row.get("prefix"))) {
            throw new BusinessException(409, "批次尚未上传完整或已派单，请刷新核对");
        }
        String current = (String)row.get("approvalStatus");
        int version = ((Number)row.get("version")).intValue();
        if (version != request.expectedVersion()
                || (submit ? !Set.of("DRAFT", "REJECTED").contains(current) : !"PENDING".equals(current))) {
            throw new BusinessException(409, "批次审批状态已更新，请刷新后处理");
        }
        String decisionReason = submit || reason.isEmpty() ? null : reason;
        int changed = jdbc.update("""
                UPDATE detection_task SET upload_approval_status=?,upload_approval_reason=?,
                    upload_approval_version=upload_approval_version+1
                WHERE task_id=? AND upload_approval_version=?
                """, next, decisionReason, id, version);
        if (changed != 1) throw new BusinessException(409, "批次审批状态已更新，请刷新后处理");
        String action = submit ? "DETECTION_UPLOAD_SUBMITTED" : "DETECTION_UPLOAD_" + next;
        audit.record(actor, action, id, id + ":upload:" + (version + 1), version + 1L);
        return new Receipt(id, next, version + 1, decisionReason, "APPROVED".equals(next));
    }

    private static boolean owner(Map<String,Object> row, BusinessUserDirectory.Identity actor) {
        return row.get("ownerId") instanceof Number id ? id.longValue() == actor.userId()
                : Objects.equals(row.get("ownerName"), actor.username());
    }

    static boolean flag(Object value) {
        return Boolean.TRUE.equals(value) || value instanceof Number n && n.intValue() != 0;
    }

    /** Both new dispatch routes hold the exact source row until the assignment commits. */
    Source requireDispatchable(String prefix, String expectedId) {
        var rows = jdbc.queryForList("SELECT " + COLUMNS + " FROM detection_task t WHERE " + UPLOAD_TYPES
                + " AND t.source_oss_prefix=? AND BINARY t.source_oss_prefix=BINARY ? FOR UPDATE", prefix, prefix);
        if (rows.size() != 1) throw new BusinessException(409, "请选择唯一登记且可使用的原图批次");
        var row = rows.get(0);
        String id = (String)row.get("taskId");
        if ((expectedId != null && !expectedId.equals(id)) || !flag(row.get("complete"))
                || !"APPROVED".equals(row.get("approvalStatus"))) {
            throw new BusinessException(409, "批次当前暂不满足派单条件，请核对上传及审批状态");
        }
        if (occupied(prefix)) throw new BusinessException(409, "此批次已派单，请选择其他上传批次");
        return new Source(id, prefix, (String)row.get("manifest"), ((Number)row.get("totalImages")).intValue());
    }

    private boolean occupied(String prefix) {
        return !jdbc.queryForList("""
                SELECT id FROM detection_task WHERE task_type='OSS_FOLDER' AND status<>'CANCELLED'
                    AND source_oss_prefix=? AND BINARY source_oss_prefix=BINARY ? LIMIT 1 FOR UPDATE
                """, prefix, prefix).isEmpty();
    }

    /** Registered uploads without a model run can reach detection only through the folder assignment. */
    public void requireExistingModelRun(String id) {
        var state = jdbc.queryForList("""
                SELECT 1 FROM detection_task
                WHERE task_id=? AND task_type IN ('BATCH','BATCH_DIRECT')
                AND (source_oss_prefix LIKE 'detection/%/' OR source_oss_prefix LIKE 'CDHC/%/')
                AND (upload_approval_status IS NOT NULL
                     OR (dispatch_id IS NULL AND started_at IS NULL AND status IN ('READY','UPLOADING','UPLOADED','FAILED')))
                """, id);
        if (!state.isEmpty()) {
            throw new BusinessException(409, "上传批次需要从检测派单进入，请选择关联的检测任务");
        }
    }
}
