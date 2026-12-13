package com.ruanzhu.doorhandle.module.detection.api;

import com.ruanzhu.doorhandle.contracts.detection.InspectionTerms;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.agent.*;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.module.detection.entity.DetectionTask;
import com.ruanzhu.doorhandle.module.detection.mapper.DetectionTaskMapper;
import com.ruanzhu.doorhandle.module.detection.service.*;
import com.ruanzhu.doorhandle.module.detection.service.detection.DetectionQualityWorkflow;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

/**
 * 智能体检测业务流转直接执行门面：
 * 支持上传批次查询/审批、已上传批次派发初检任务（SC -> JC）、已完成初检任务派发独立复检（JC -> FJ）。
 */
@Service
public class DetectionOperationsApiImpl implements DetectionOperationsApi {
    private final JdbcTemplate jdbc;
    private final DetectionTaskMapper taskMapper;
    private final DetectionUploadApproval uploadApproval;
    private final FolderTaskBoard folderBoard;
    private final IndependentVerification verification;
    private final BusinessUserDirectory accounts;
    private final AgentUserDirectory agentUsers;
    private final ObjectProvider<TaskStageLedger> stageLedger;
    private final ObjectProvider<DetectionIdentityService> identityService;
    private final ObjectProvider<OperationsAuditApi> operationsAudit;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private DetectionTaskService detectionTaskService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private DetectionWorkUnitService workUnitService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private DetectionDuplicateTicketService duplicateTicketService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private DashboardService dashboardService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private DetectionExecutionApi executionApi;

    public DetectionOperationsApiImpl(
            JdbcTemplate jdbc,
            DetectionTaskMapper taskMapper,
            DetectionUploadApproval uploadApproval,
            FolderTaskBoard folderBoard,
            IndependentVerification verification,
            BusinessUserDirectory accounts,
            AgentUserDirectory agentUsers,
            ObjectProvider<TaskStageLedger> stageLedger,
            ObjectProvider<DetectionIdentityService> identityService,
            ObjectProvider<OperationsAuditApi> operationsAudit) {
        this.jdbc = jdbc;
        this.taskMapper = taskMapper;
        this.uploadApproval = uploadApproval;
        this.folderBoard = folderBoard;
        this.verification = verification;
        this.accounts = accounts;
        this.agentUsers = agentUsers;
        this.stageLedger = stageLedger;
        this.identityService = identityService;
        this.operationsAudit = operationsAudit;
    }

    @Override
    @Transactional(readOnly = true)
    public UploadBatchPage listUploadBatches(
            AgentActor actor,
            boolean awaitingDispatch,
            String approvalStatus,
            String keyword,
            int page,
            int size) {
        BusinessUserDirectory.Identity identity = requireCurrent(actor);
        if (page < 1 || page > 10000 || size < 1 || size > 100) {
            throw new IllegalArgumentException("分页参数超出范围");
        }
        StringBuilder where = new StringBuilder(" WHERE t.task_type IN ('BATCH','BATCH_DIRECT') ");
        List<Object> params = new ArrayList<>();
        if (!identity.supervisor()) {
            where.append(" AND (t.created_user_id = ? OR t.created_by = ?) ");
            params.add(identity.userId());
            params.add(identity.username());
        }
        if (approvalStatus != null && !approvalStatus.isBlank() && !"ALL".equalsIgnoreCase(approvalStatus.trim())) {
            String normalized = approvalStatus.trim().toUpperCase(Locale.ROOT);
            if (!Set.of("DRAFT", "PENDING", "APPROVED", "REJECTED").contains(normalized)) {
                throw new IllegalArgumentException("审批状态仅支持 ALL / DRAFT / PENDING / APPROVED / REJECTED");
            }
            where.append(" AND COALESCE(t.upload_approval_status,'DRAFT') = ? ");
            params.add(normalized);
        }
        if (awaitingDispatch) {
            String awaitingInitial = "(t.status IN ('READY','UPLOADED') AND COALESCE(t.processed_images,0)=0 AND t.total_images>0"
                    + " AND t.upload_approval_status='APPROVED'"
                    + " AND NOT EXISTS (SELECT 1 FROM detection_task f WHERE f.task_type='OSS_FOLDER' AND f.status<>'CANCELLED' AND BINARY f.source_oss_prefix=BINARY t.source_oss_prefix))";
            String awaitingChildReview = "EXISTS (SELECT 1 FROM detection_task c WHERE c.task_type='OSS_FOLDER' AND c.status<>'CANCELLED'"
                    + " AND t.source_oss_prefix IS NOT NULL AND t.source_oss_prefix<>''"
                    + " AND BINARY c.source_oss_prefix=BINARY t.source_oss_prefix"
                    + " AND NOT EXISTS (SELECT 1 FROM detection_task newer WHERE newer.task_type='OSS_FOLDER' AND newer.status<>'CANCELLED' AND BINARY newer.source_oss_prefix=BINARY c.source_oss_prefix AND newer.id>c.id)"
                    + " AND c.status IN ('COMPLETED','PARTIAL_FAILED') AND COALESCE(c.review_status,'') NOT IN ('REVIEWED','SKIPPED')"
                    + " AND c.flow_status IN ('PENDING_REVIEW','REVIEWING','CONFIRMED','REWORK_REQUIRED','RECHECK_REQUIRED','HOLD')"
                    + " AND COALESCE(c.assignee,'')='' AND c.assignee_user_id IS NULL)";
            String awaitingDirectReview = "(NOT EXISTS (SELECT 1 FROM detection_task f WHERE f.task_type='OSS_FOLDER' AND f.status<>'CANCELLED' AND BINARY f.source_oss_prefix=BINARY t.source_oss_prefix)"
                    + " AND t.status IN ('COMPLETED','PARTIAL_FAILED') AND COALESCE(t.review_status,'') NOT IN ('REVIEWED','SKIPPED')"
                    + " AND t.flow_status IN ('PENDING_REVIEW','REVIEWING','CONFIRMED','REWORK_REQUIRED','RECHECK_REQUIRED','HOLD')"
                    + " AND COALESCE(t.assignee,'')='' AND t.assignee_user_id IS NULL)";
            where.append(" AND (").append(awaitingInitial).append(" OR ").append(awaitingChildReview).append(" OR ").append(awaitingDirectReview).append(") ");
        }
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            where.append(" AND (LOCATE(LOWER(?), LOWER(COALESCE(t.upload_number,''))) > 0 ")
                 .append(" OR LOCATE(LOWER(?), LOWER(COALESCE(t.image_folder_name,''))) > 0 ")
                 .append(" OR LOCATE(LOWER(?), LOWER(COALESCE(t.task_id,''))) > 0) ");
            params.add(kw);
            params.add(kw);
            params.add(kw);
        }

        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM detection_task t " + where, Long.class, params.toArray());
        long total = count == null ? 0L : count;
        long offset = (long) (page - 1) * size;
        if (total == 0L || offset >= total) {
            return new UploadBatchPage(List.of(), total, page, size);
        }
        List<Object> rowParams = new ArrayList<>(params);
        rowParams.add(size);
        rowParams.add(offset);
        String sql = """
                SELECT t.task_id, t.upload_number, t.image_folder_name, t.total_images, t.status,
                       COALESCE(t.upload_approval_status,'DRAFT') AS approval_status,
                       t.created_by, DATE_FORMAT(t.created_at,'%Y-%m-%d %H:%i:%s') AS created_at,
                       EXISTS (SELECT 1 FROM detection_task f WHERE f.task_type='OSS_FOLDER' AND f.status<>'CANCELLED'
                               AND BINARY f.source_oss_prefix=BINARY t.source_oss_prefix) AS dispatched
                  FROM detection_task t
                """ + where + " ORDER BY t.created_at DESC, t.id DESC LIMIT ? OFFSET ?";
        List<UploadBatchItem> items = jdbc.query(sql, (rs, idx) -> {
            String uploadNo = rs.getString("upload_number");
            String st = rs.getString("status");
            String approval = rs.getString("approval_status");
            int totalImages = rs.getInt("total_images");
            boolean dispatched = rs.getInt("dispatched") != 0;
            boolean usable = ("READY".equals(st) || "UPLOADED".equals(st)) && totalImages > 0 && "APPROVED".equals(approval) && !dispatched;
            return new UploadBatchItem(
                    rs.getString("task_id"),
                    uploadNo,
                    uploadNo == null ? null : TaskNumbers.collectionForUpload(uploadNo),
                    rs.getString("image_folder_name"),
                    totalImages,
                    st,
                    approval,
                    usable,
                    dispatched,
                    rs.getString("created_by"),
                    rs.getString("created_at"));
        }, rowParams.toArray());
        return new UploadBatchPage(items, total, page, size);
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = {"detection-task", "dashboard"}, allEntries = true)
    public UploadReviewResult reviewUploadBatch(AgentActor actor, String taskRef, String decision, String reason) {
        BusinessUserDirectory.Identity identity = requireSupervisor(actor);
        String op = decision == null ? "" : decision.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("APPROVE", "REJECT").contains(op)) {
            throw new IllegalArgumentException("审批决定仅支持 APPROVE（通过）或 REJECT（退回）");
        }
        DetectionTask batch = resolveUploadBatch(taskRef);
        Integer rawVersion = jdbc.queryForObject(
                "SELECT upload_approval_version FROM detection_task WHERE task_id = ?", Integer.class, batch.getTaskId());
        int version = rawVersion == null ? 0 : rawVersion;
        var req = new DetectionUploadApproval.Decision(version, reason);
        var receipt = "APPROVE".equals(op)
                ? uploadApproval.approveForActor(identity, batch.getTaskId(), req)
                : uploadApproval.rejectForActor(identity, batch.getTaskId(), req);
        return new UploadReviewResult(
                receipt.taskId(),
                batch.getUploadNumber(),
                receipt.uploadApprovalStatus(),
                receipt.uploadApprovalVersion(),
                receipt.uploadApprovalReason(),
                receipt.usable());
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = {"detection-task", "dashboard"}, allEntries = true)
    public DetectionDispatchResult dispatchDetectionTask(AgentActor actor, String uploadTaskRef, String assignee, String remark) {
        BusinessUserDirectory.Identity identity = requireSupervisor(actor);
        DetectionTask batch = resolveUploadBatch(uploadTaskRef);
        if (batch.getSourceOssPrefix() == null || batch.getSourceOssPrefix().isBlank()) {
            throw new BusinessException(409, "上传批次缺少 OSS 图片目录，无法派发初检任务");
        }
        AgentUserDirectory.Inspector target = resolveDetectionOperator(assignee);
        String createdTaskId = folderBoard.createForActor(identity, UUID.randomUUID(), batch.getSourceOssPrefix(), target);
        DetectionTask created = taskMapper.selectOne(new QueryWrapper<DetectionTask>().eq("task_id", createdTaskId));
        String assigneeName = lookupEmployeeDisplayName(target.userId());
        return new DetectionDispatchResult(
                createdTaskId,
                created == null ? null : created.getDetectionNumber(),
                batch.getUploadNumber(),
                target.username(),
                assigneeName == null ? target.username() : assigneeName,
                created == null || created.getTotalImages() == null ? (batch.getTotalImages() == null ? 0 : batch.getTotalImages()) : created.getTotalImages(),
                created == null ? "READY" : created.getStatus());
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = {"detection-task", "dashboard"}, allEntries = true)
    public QualityReviewAssignResult assignQualityReview(
            AgentActor actor,
            String taskRef,
            String assignee,
            String qualityStation,
            String dueAt,
            String remark) {
        BusinessUserDirectory.Identity identity = requireSupervisor(actor);
        DetectionTask task = resolveDetectionTaskForUpdate(taskRef);
        DetectionQualityWorkflow.assertAssignable(task);
        AgentUserDirectory.Inspector recipient = resolveQualityInspector(assignee);
        verification.check(task.getTaskId(), recipient.userId());
        agentUsers.lockDetectionOperator(recipient);

        String nextFlow = DetectionQualityWorkflow.assignedFlow(task);
        LocalDateTime now = LocalDateTime.now();
        TaskStageLedger ledger = stageLedger == null ? null : stageLedger.getIfAvailable();
        if (ledger != null) {
            ledger.verification(task);
        }
        String normalizedStation = qualityStation == null || qualityStation.isBlank()
                ? null : InspectionTerms.reviewStation(qualityStation.trim());
        LocalDateTime parsedDue = null;
        if (dueAt != null && !dueAt.isBlank()) {
            try {
                parsedDue = LocalDateTime.parse(dueAt.trim().replace(' ', 'T'));
            } catch (RuntimeException invalid) {
                throw new IllegalArgumentException("截止时间格式须为 YYYY-MM-DDTHH:mm:ss");
            }
        }
        task.setQualityStation(normalizedStation);
        task.setAssignee(recipient.username());
        task.setAssignmentRemark(remark == null ? null : remark.trim());
        task.setAssignedAt(now);
        task.setDueAt(parsedDue);
        task.setFlowStatus(nextFlow);
        task.setUpdatedAt(now);
        taskMapper.updateById(task);
        taskMapper.clearClaimCandidates(task.getTaskId());

        DetectionIdentityService ids = identityService == null ? null : identityService.getIfAvailable();
        if (ids != null) {
            ids.recordAssignment(task, recipient);
        } else {
            taskMapper.bindQualityAssignment(task.getTaskId(), recipient.userId(), recipient.username(), identity.userId(), identity.username());
        }

        OperationsAuditApi audit = operationsAudit == null ? null : operationsAudit.getIfAvailable();
        if (audit != null) {
            audit.append(new OperationsAuditApi.Event(
                    new AgentActor(identity.userId(), identity.username(), AgentActor.Role.SUPERVISOR),
                    "ENTERPRISE",
                    "DETECTION",
                    "assignQualityTask",
                    task.getTaskId(),
                    "agent-review-" + UUID.randomUUID(),
                    "APPLIED",
                    task.getVersion() == null ? 1L : task.getVersion().longValue()));
        }

        return new QualityReviewAssignResult(
                task.getTaskId(),
                task.getDetectionNumber(),
                task.getVerificationNumber() == null ? null : TaskNumbers.display(task.getVerificationNumber()),
                recipient.username(),
                normalizedStation,
                parsedDue == null ? null : parsedDue.toString(),
                nextFlow);
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = {"detection-task", "dashboard"}, allEntries = true)
    public UploadReviewResult submitUploadBatch(AgentActor actor, String taskRef) {
        BusinessUserDirectory.Identity identity = requireCurrent(actor);
        DetectionTask batch = resolveUploadBatch(taskRef);
        Integer rawVersion = jdbc.queryForObject(
                "SELECT upload_approval_version FROM detection_task WHERE task_id = ?", Integer.class, batch.getTaskId());
        int version = rawVersion == null ? 0 : rawVersion;
        var receipt = uploadApproval.submitForActor(identity, batch.getTaskId(), new DetectionUploadApproval.Decision(version, null));
        return new UploadReviewResult(receipt.taskId(), batch.getUploadNumber(), receipt.uploadApprovalStatus(),
                receipt.uploadApprovalVersion(), receipt.uploadApprovalReason(), receipt.usable());
    }

    @Override
    public TaskActionResult reassignDetectionTask(AgentActor actor, String taskRef, String assignee) {
        BusinessUserDirectory.Identity identity = requireSupervisor(actor);
        DetectionTask task = resolveTaskRead(taskRef);
        Integer unitVersion = jdbc.queryForObject(
                "SELECT version FROM detection_work_unit WHERE work_unit_id = ? AND strategy = 'OSS_FOLDER' LIMIT 1",
                Integer.class, task.getTaskId());
        if (unitVersion == null) throw new BusinessException(404, "未找到该任务的初检派单记录");
        AgentUserDirectory.Inspector target = resolveDetectionOperator(assignee);
        AgentActor verified = new AgentActor(identity.userId(), identity.username(), AgentActor.Role.SUPERVISOR);
        com.ruanzhu.doorhandle.framework.security.AgentBusinessInvocation.runAs(verified, unitVersion.longValue(), () -> {
            folderBoard.assign(task.getTaskId(), new FolderTaskBoard.Assign(unitVersion,
                    new FolderTaskBoard.Recipient(target.username(), target.userId(), target.revision())));
            return Boolean.TRUE;
        });
        return new TaskActionResult(task.getTaskId(), displayNumber(task), "REASSIGN_DETECTION", task.getStatus(), task.getFlowStatus(),
                "已改派初检任务给 " + target.username());
    }

    @Override
    public TaskActionResult startDetectionTask(AgentActor actor, String taskRef, Integer modelId, java.math.BigDecimal threshold) {
        BusinessUserDirectory.Identity identity = requireCurrent(actor);
        DetectionTask task = resolveTaskRead(taskRef);
        Integer unitVersion = jdbc.queryForObject(
                "SELECT version FROM detection_work_unit WHERE work_unit_id = ? AND strategy = 'OSS_FOLDER' LIMIT 1",
                Integer.class, task.getTaskId());
        if (unitVersion == null) throw new BusinessException(404, "未找到该任务的初检派单记录");
        AgentActor verified = toVerifiedActor(identity);
        com.ruanzhu.doorhandle.framework.security.AgentBusinessInvocation.runAs(verified, unitVersion.longValue(), () -> {
            folderBoard.start(task.getTaskId(), unitVersion, null, modelId, threshold);
            return Boolean.TRUE;
        });
        String etaText = estimateDetectionDuration(task.getTotalImages());
        int total = task.getTotalImages() == null ? 0 : task.getTotalImages();
        String msg = total > 0
                ? String.format("图片检测任务已转入后台运行（共 %d 张图片，预计耗时%s），您无需停留干等，可随时询问进度，检测完成后可查看结果并填写初检报告。", total, etaText)
                : String.format("图片检测任务已转入后台运行（预计耗时%s），您无需停留干等，可随时询问进度，检测完成后可查看结果并填写初检报告。", etaText);
        return new TaskActionResult(task.getTaskId(), displayNumber(task), "START_DETECTION", "PROCESSING", "DETECTING", msg);
    }

    private static String estimateDetectionDuration(Integer totalImages) {
        int count = totalImages == null || totalImages <= 0 ? 10 : totalImages;
        int seconds = Math.max(15, (int) Math.round(12 + count * 1.8));
        if (seconds < 60) return "约 " + seconds + " 秒";
        if (seconds < 300) {
            int mins = seconds / 60;
            int rem = seconds % 60;
            return rem >= 10 ? String.format("约 %d 分 %d 秒", mins, rem) : String.format("约 %d 分钟", mins);
        }
        if (seconds < 3600) return String.format("约 %d 分钟", (int) Math.ceil(seconds / 60.0));
        return String.format("约 %.1f 小时", seconds / 3600.0);
    }

    @Override
    public TaskActionResult retryDetectionTask(AgentActor actor, String taskRef) {
        BusinessUserDirectory.Identity identity = requireCurrent(actor);
        DetectionTask task = resolveTaskRead(taskRef);
        AgentActor verified = toVerifiedActor(identity);
        if (executionApi != null) {
            var preview = executionApi.previewRetry(verified, task.getTaskId());
            String cmdId = "agent-retry-" + UUID.randomUUID();
            var receipt = executionApi.retry(verified, cmdId, cmdId,
                    new DetectionExecutionApi.RetryApproval(preview.taskId(), preview.resourceVersion()));
            return new TaskActionResult(receipt.taskId(), displayNumber(task), "RETRY_DETECTION", receipt.status(), "DETECTING",
                    "检测任务已重新派发排队执行");
        }
        if (detectionTaskService == null) throw new IllegalStateException("检测任务服务未就绪");
        long ver = task.getVersion() == null ? 0L : task.getVersion().longValue();
        var resp = com.ruanzhu.doorhandle.framework.security.AgentBusinessInvocation.runAs(verified, ver,
                () -> detectionTaskService.retryTask(task.getTaskId()));
        return new TaskActionResult(task.getTaskId(), displayNumber(task), "RETRY_DETECTION",
                resp == null ? "QUEUED" : resp.getStatus(), resp == null ? "DETECTING" : resp.getFlowStatus(), "已提交重新检测");
    }

    @Override
    public TaskActionResult submitQualityReview(AgentActor actor, String taskRef, String conclusion, String severityLevel,
                                                Integer confirmedDefectCount, Integer falsePositiveCount, String remark) {
        BusinessUserDirectory.Identity identity = requireCurrent(actor);
        if (detectionTaskService == null) throw new IllegalStateException("检测任务服务未就绪");
        DetectionTask task = resolveTaskRead(taskRef);
        var req = new com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionReviewRequest();
        req.setReviewConclusion(conclusion);
        req.setSeverityLevel(severityLevel);
        req.setConfirmedDefectCount(confirmedDefectCount);
        req.setFalsePositiveCount(falsePositiveCount);
        req.setReviewRemark(remark);
        AgentActor verified = toVerifiedActor(identity);
        long ver = task.getVersion() == null ? 0L : task.getVersion().longValue();
        var resp = com.ruanzhu.doorhandle.framework.security.AgentBusinessInvocation.runAs(verified, ver,
                () -> detectionTaskService.reviewTask(task.getTaskId(), req));
        return new TaskActionResult(task.getTaskId(), displayNumber(task), "SUBMIT_QUALITY_REVIEW",
                resp == null ? "REVIEWED" : resp.getReviewStatus(), resp == null ? "CONFIRMED" : resp.getFlowStatus(), "复检结论已提交");
    }

    @Override
    public TaskActionResult submitQualityDisposition(AgentActor actor, String taskRef, String action, Boolean recheckRequired, String remark) {
        BusinessUserDirectory.Identity identity = requireCurrent(actor);
        if (detectionTaskService == null) throw new IllegalStateException("检测任务服务未就绪");
        DetectionTask task = resolveTaskRead(taskRef);
        var req = new com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionDispositionRequest();
        req.setDispositionAction(action == null ? null : action.trim().toUpperCase(Locale.ROOT));
        req.setRecheckRequired(recheckRequired);
        req.setDispositionRemark(remark);
        AgentActor verified = toVerifiedActor(identity);
        long ver = task.getVersion() == null ? 0L : task.getVersion().longValue();
        var resp = com.ruanzhu.doorhandle.framework.security.AgentBusinessInvocation.runAs(verified, ver,
                () -> detectionTaskService.disposeTask(task.getTaskId(), req));
        return new TaskActionResult(task.getTaskId(), displayNumber(task), "SUBMIT_DISPOSITION",
                resp == null ? null : resp.getStatus(), resp == null ? null : resp.getFlowStatus(), "质量处置已完成");
    }

    @Override
    public TaskActionResult submitReworkResult(AgentActor actor, String taskRef, String reworkResult, Boolean recheckRequired, String remark) {
        BusinessUserDirectory.Identity identity = requireCurrent(actor);
        if (detectionTaskService == null) throw new IllegalStateException("检测任务服务未就绪");
        DetectionTask task = resolveTaskRead(taskRef);
        var req = new com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionReworkResultRequest();
        req.setReworkResult(reworkResult == null || reworkResult.isBlank() ? "FIXED" : reworkResult.trim().toUpperCase(Locale.ROOT));
        req.setReworkOperator(identity.username());
        req.setReworkRemark(remark);
        req.setRecheckRequired(recheckRequired);
        AgentActor verified = toVerifiedActor(identity);
        long ver = task.getVersion() == null ? 0L : task.getVersion().longValue();
        var resp = com.ruanzhu.doorhandle.framework.security.AgentBusinessInvocation.runAs(verified, ver,
                () -> detectionTaskService.submitReworkResult(task.getTaskId(), req));
        return new TaskActionResult(task.getTaskId(), displayNumber(task), "SUBMIT_REWORK",
                resp == null ? null : resp.getStatus(), resp == null ? null : resp.getFlowStatus(), "返工结果已提交");
    }

    @Override
    public Map<String, Object> listWorkUnitApplications(AgentActor actor, int page, int size, String keyword) {
        BusinessUserDirectory.Identity identity = requireCurrent(actor);
        if (workUnitService == null) throw new IllegalStateException("任务申领服务未就绪");
        AgentActor verified = toVerifiedActor(identity);
        return com.ruanzhu.doorhandle.framework.security.AgentBusinessInvocation.runAs(verified, null, () -> {
            if (identity.supervisor()) {
                var active = workUnitService.listActive();
                var history = workUnitService.applicationHistory(Math.max(1, page), Math.max(1, Math.min(size, 50)), keyword, null);
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("pending", active.stream().limit(30).map(DetectionOperationsApiImpl::workUnitMap).toList());
                out.put("historyTotal", history == null ? 0 : history.total());
                out.put("historyRecords", history == null ? List.of() : history.records());
                return out;
            }
            var mine = workUnitService.listMine(identity.username());
            return Map.of("records", mine.stream().map(DetectionOperationsApiImpl::workUnitMap).toList(), "total", mine.size());
        });
    }

    @Override
    public Map<String, Object> applyWorkUnit(AgentActor actor, int imageCount, String modelVersion, String remark) {
        BusinessUserDirectory.Identity identity = requireCurrent(actor);
        if (workUnitService == null) throw new IllegalStateException("任务申领服务未就绪");
        var req = new com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionWorkUnitApplyRequest();
        req.setRequestId(UUID.randomUUID());
        req.setImageCount(imageCount);
        req.setStrategy("UNDETECTED_ONLY");
        req.setModelVersion(modelVersion);
        req.setRemark(remark);
        AgentActor verified = toVerifiedActor(identity);
        var saved = com.ruanzhu.doorhandle.framework.security.AgentBusinessInvocation.runAs(verified, null,
                () -> workUnitService.apply(req));
        return workUnitMap(saved);
    }

    @Override
    public Map<String, Object> handleWorkUnitApplication(AgentActor actor, String workUnitId, String action, String uploadTaskRef, String reason) {
        BusinessUserDirectory.Identity identity = requireCurrent(actor);
        if (workUnitService == null) throw new IllegalStateException("任务申领服务未就绪");
        String op = action == null ? "" : action.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("APPROVE", "REJECT", "WITHDRAW").contains(op)) {
            throw new IllegalArgumentException("处理动作仅支持 APPROVE（通过并派单）、REJECT（驳回）或 WITHDRAW（员工撤回）");
        }
        Integer ver = jdbc.queryForObject("SELECT version FROM detection_work_unit WHERE work_unit_id = ? LIMIT 1", Integer.class, workUnitId.trim());
        if (ver == null) throw new BusinessException(404, "领任务申请不存在：" + workUnitId);
        AgentActor verified = toVerifiedActor(identity);
        return com.ruanzhu.doorhandle.framework.security.AgentBusinessInvocation.runAs(verified, ver.longValue(), () -> {
            if ("APPROVE".equals(op)) {
                requireSupervisor(actor);
                DetectionTask batch = resolveUploadBatch(uploadTaskRef);
                String createdTaskId = folderBoard.dispatchApplication(workUnitId.trim(),
                        new FolderTaskBoard.ApplicationDispatch(ver, batch.getTaskId()));
                return Map.of("workUnitId", workUnitId.trim(), "action", "APPROVE", "dispatchedTaskId", createdTaskId,
                        "uploadNumber", Objects.toString(batch.getUploadNumber(), ""));
            }
            var decisionReq = new com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionWorkUnitDecisionRequest(
                    ver, UUID.randomUUID(), reason);
            var updated = "REJECT".equals(op)
                    ? workUnitService.reject(workUnitId.trim(), decisionReq)
                    : workUnitService.withdraw(workUnitId.trim(), decisionReq);
            return workUnitMap(updated);
        });
    }

    @Override
    public List<Map<String, Object>> listDuplicateTickets(AgentActor actor) {
        requireSupervisor(actor);
        if (duplicateTicketService == null) throw new IllegalStateException("重复检测工单服务未就绪");
        return duplicateTicketService.listPending().stream().map(t -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ticketId", t.getTicketId());
            m.put("status", t.getStatus());
            m.put("sha256", t.getSha256());
            m.put("leftTaskId", t.getLeftTaskId());
            m.put("rightTaskId", t.getRightTaskId());
            m.put("leftFolderName", t.getLeftFolderName());
            m.put("rightFolderName", t.getRightFolderName());
            m.put("version", t.getVersion());
            m.put("createdAt", t.getCreatedAt() == null ? null : t.getCreatedAt().toString());
            return m;
        }).toList();
    }

    @Override
    public Map<String, Object> resolveDuplicateTicket(AgentActor actor, String ticketId, String resolution, String comparisonResult) {
        BusinessUserDirectory.Identity identity = requireSupervisor(actor);
        if (duplicateTicketService == null) throw new IllegalStateException("重复检测工单服务未就绪");
        var detail = duplicateTicketService.detail(ticketId.trim());
        int ver = detail.getVersion() == null ? 0 : detail.getVersion();
        var req = new com.ruanzhu.doorhandle.module.detection.dto.detection.DuplicateTicketResolveRequest();
        req.setResolution(resolution == null ? "" : resolution.trim().toUpperCase(Locale.ROOT));
        req.setComparisonResult(comparisonResult == null ? "" : comparisonResult.trim());
        req.setExpectedVersion(ver);
        AgentActor verified = toVerifiedActor(identity);
        var resolved = com.ruanzhu.doorhandle.framework.security.AgentBusinessInvocation.runAs(verified, (long) ver,
                () -> duplicateTicketService.resolve(ticketId.trim(), req, identity.username()));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ticketId", resolved.getTicketId());
        out.put("status", resolved.getStatus());
        out.put("resolution", resolved.getResolution());
        out.put("approvedBy", resolved.getApprovedBy());
        return out;
    }

    @Override
    public Map<String, Object> getDashboardOverview(AgentActor actor, String timeRange) {
        BusinessUserDirectory.Identity identity = requireCurrent(actor);
        if (dashboardService == null) throw new IllegalStateException("统计看板服务未就绪");
        String range = timeRange == null || timeRange.isBlank() ? "month" : timeRange.trim().toLowerCase(Locale.ROOT);
        if (!Set.of("week", "month", "year").contains(range)) range = "month";
        final String finalRange = range;
        AgentActor verified = toVerifiedActor(identity);
        return com.ruanzhu.doorhandle.framework.security.AgentBusinessInvocation.runAs(verified, null, () -> {
            DashboardScope scope = identity.supervisor() ? DashboardScope.COMPANY : DashboardScope.ACCOUNT;
            Map<String, Object> overview = new LinkedHashMap<>();
            overview.put("stats", dashboardService.getStats());
            overview.put("detectionDistribution", dashboardService.getDetectionDistribution());
            overview.put("detectionTrend", dashboardService.getDetectionTrend(finalRange));
            overview.put("regionSummary", dashboardService.getRegionSummary(scope));
            overview.put("modelStats", dashboardService.getModelStats(scope));
            overview.put("qualityDispositionStats", dashboardService.getQualityDispositionStats());
            overview.put("qualityWorkload", dashboardService.getQualityWorkload());
            return overview;
        });
    }

    private DetectionTask resolveTaskRead(String rawRef) {
        if (rawRef == null || rawRef.isBlank()) throw new IllegalArgumentException("请提供任务编号（如 JC-001 / FJ-001）或 taskId");
        String ref = rawRef.trim();
        String normalized = TaskNumbers.normalize(ref);
        QueryWrapper<DetectionTask> query = new QueryWrapper<>();
        if (normalized != null) {
            String legacy = TaskNumbers.legacyVerification(normalized);
            query.and(w -> {
                w.eq("detection_number", normalized).or().eq("verification_number", normalized).or().eq("upload_number", normalized);
                if (legacy != null) w.or().eq("verification_number", legacy);
            });
        } else {
            query.eq("task_id", ref);
        }
        List<DetectionTask> found = taskMapper.selectList(query.orderByDesc("id").last("LIMIT 2"));
        if (found.isEmpty()) throw new BusinessException(404, "未找到对应的检测任务：" + ref);
        return found.get(0);
    }

    private static String displayNumber(DetectionTask task) {
        if (task.getVerificationNumber() != null) return TaskNumbers.display(task.getVerificationNumber());
        if (task.getDetectionNumber() != null) return task.getDetectionNumber();
        if (task.getUploadNumber() != null) return task.getUploadNumber();
        return task.getTaskId();
    }

    private static AgentActor toVerifiedActor(BusinessUserDirectory.Identity identity) {
        return new AgentActor(identity.userId(), identity.username(),
                identity.supervisor() ? AgentActor.Role.SUPERVISOR : AgentActor.Role.INSPECTOR);
    }

    private static Map<String, Object> workUnitMap(com.ruanzhu.doorhandle.module.detection.entity.DetectionWorkUnit u) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("workUnitId", u.getWorkUnitId());
        m.put("applicantUsername", u.getApplicantUserId());
        m.put("assigneeUsername", u.getAssigneeUserId());
        m.put("status", u.getStatus());
        m.put("imageCount", u.getImageCount());
        m.put("modelVersion", u.getModelVersion());
        m.put("version", u.getVersion());
        m.put("remark", u.getRemark());
        return m;
    }

    private DetectionTask resolveUploadBatch(String rawRef) {
        if (rawRef == null || rawRef.isBlank()) throw new IllegalArgumentException("请提供上传批次编号（例如 SC-001）或任务编号");
        String ref = rawRef.trim();
        String normalized = TaskNumbers.normalize(ref);
        QueryWrapper<DetectionTask> query = new QueryWrapper<DetectionTask>()
                .in("task_type", List.of("BATCH", "BATCH_DIRECT"));
        if (normalized != null) {
            query.eq("upload_number", normalized);
        } else {
            query.eq("task_id", ref);
        }
        List<DetectionTask> found = taskMapper.selectList(query.orderByDesc("id").last("LIMIT 2"));
        if (found.isEmpty()) throw new BusinessException(404, "未找到对应的上传批次：" + ref);
        return found.get(0);
    }

    private DetectionTask resolveDetectionTaskForUpdate(String rawRef) {
        if (rawRef == null || rawRef.isBlank()) throw new IllegalArgumentException("请提供检测任务编号（例如 JC-001）或 taskId");
        String ref = rawRef.trim();
        String normalized = TaskNumbers.normalize(ref);
        QueryWrapper<DetectionTask> query = new QueryWrapper<>();
        if (normalized != null) {
            String legacy = TaskNumbers.legacyVerification(normalized);
            query.and(w -> {
                w.eq("detection_number", normalized).or().eq("verification_number", normalized).or().eq("upload_number", normalized);
                if (legacy != null) w.or().eq("verification_number", legacy);
            });
        } else {
            query.eq("task_id", ref);
        }
        List<DetectionTask> found = taskMapper.selectList(query.orderByDesc("id").last("LIMIT 2 FOR UPDATE"));
        if (found.isEmpty()) throw new BusinessException(404, "未找到对应的检测任务：" + ref);
        return found.get(0);
    }

    private AgentUserDirectory.Inspector resolveDetectionOperator(String rawAssignee) {
        String key = resolveLoginUsername(rawAssignee, true);
        return agentUsers.detectionOperator(key);
    }

    private AgentUserDirectory.Inspector resolveQualityInspector(String rawAssignee) {
        String key = resolveLoginUsername(rawAssignee, false);
        return agentUsers.detectionOperator(key);
    }

    private String resolveLoginUsername(String raw, boolean allowSupervisor) {
        if (raw == null || raw.isBlank()) throw new IllegalArgumentException("请提供执行人员的登录账号、工号或姓名");
        String value = raw.trim();
        // 1. Direct exact username match
        List<String> byUsername = jdbc.queryForList(
                "SELECT username FROM users WHERE enabled = 1 AND username = ? LIMIT 2", String.class, value);
        if (byUsername.size() == 1) return byUsername.get(0);

        // 2. Match by employee_number or employee name
        String roleFilter = allowSupervisor
                ? "UPPER(u.role) IN ('INSPECTOR','OPERATOR','SUPERVISOR','ADMIN')"
                : "UPPER(u.role) IN ('INSPECTOR','OPERATOR')";
        List<String> byEmployee = jdbc.queryForList(
                "SELECT u.username FROM users u INNER JOIN employee e ON e.id = u.employee_id "
                        + "WHERE u.enabled = 1 AND e.status = 'ACTIVE' AND " + roleFilter
                        + " AND (e.employee_number = ? OR e.name = ?) LIMIT 3",
                String.class, value, value);
        if (byEmployee.size() == 1) return byEmployee.get(0);
        if (byEmployee.size() > 1) {
            throw new IllegalArgumentException("存在多名同名在岗检测人员，请改传具体员工工号或登录账号");
        }
        throw new IllegalArgumentException("未找到匹配且具备登录资格的在岗检测人员：" + value);
    }

    private String lookupEmployeeDisplayName(long userId) {
        List<String> names = jdbc.queryForList(
                "SELECT e.name FROM users u INNER JOIN employee e ON e.id = u.employee_id WHERE u.id = ? LIMIT 1",
                String.class, userId);
        return names.isEmpty() ? null : names.get(0);
    }

    private BusinessUserDirectory.Identity requireCurrent(AgentActor actor) {
        Objects.requireNonNull(actor, "需要已认证账号");
        BusinessUserDirectory.Identity current = accounts.current(actor.userId(), actor.username());
        if (current == null || current.userId() != actor.userId() || !actor.username().equals(current.username())) {
            throw new SecurityException("当前账号身份已失效");
        }
        return current;
    }

    private BusinessUserDirectory.Identity requireSupervisor(AgentActor actor) {
        Objects.requireNonNull(actor, "需要已认证账号").requireSupervisor();
        BusinessUserDirectory.Identity current = requireCurrent(actor);
        if (!current.supervisor()) throw new SecurityException("此业务操作仅对主管账号开放");
        return current;
    }
}
