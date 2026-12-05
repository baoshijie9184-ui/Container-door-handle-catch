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
            java.util.Map<String, Long> listedSizes = storage.listObjectSizes(prefix);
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
        return transition(id, request, "PENDING");
    }

    @Transactional
    public Receipt approve(String id, Decision request) {
        return transition(id, request, "APPROVED");
    }

    @Transactional
    public Receipt reject(String id, Decision request) {
        return transition(id, request, "REJECTED");
    }

    private Receipt transition(String id, Decision request, String next) {
        var actor = users.authenticated();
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
            throw new BusinessException(409, "批次当前不可使用，请核对上传及审批状态");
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
