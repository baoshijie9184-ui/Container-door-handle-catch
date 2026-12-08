package com.ruanzhu.doorhandle.module.detection.api;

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
            where.append(" AND t.status IN ('READY','UPLOADED') AND COALESCE(t.processed_images,0)=0 AND t.total_images>0 ")
                 .append(" AND t.upload_approval_status='APPROVED' ")
                 .append(" AND NOT EXISTS (SELECT 1 FROM detection_task f WHERE f.task_type='OSS_FOLDER' AND f.status<>'CANCELLED' AND BINARY f.source_oss_prefix=BINARY t.source_oss_prefix) ");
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
        agentUsers.lockInspector(recipient);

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
        return agentUsers.inspector(key);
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
