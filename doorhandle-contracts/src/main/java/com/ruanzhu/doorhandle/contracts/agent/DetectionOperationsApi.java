package com.ruanzhu.doorhandle.contracts.agent;

import java.util.List;

/**
 * 智能体可直接执行的检测任务业务流转门面（上传批次查询/审批、初检派单、复检派单）。
 * 所有操作均在服务端重新校验实时角色权限与业务规则（含独立复检规则），并完整写入业务审计日志。
 */
public interface DetectionOperationsApi {

    record UploadBatchItem(
            String taskId,
            String uploadNumber,
            String collectionNumber,
            String folderName,
            int totalImages,
            String status,
            String approvalStatus,
            boolean usable,
            boolean dispatched,
            String uploaderName,
            String createdAt) {}

    record UploadBatchPage(List<UploadBatchItem> items, long total, int page, int size) {}

    record UploadReviewResult(
            String taskId,
            String uploadNumber,
            String approvalStatus,
            int approvalVersion,
            String reason,
            boolean usable) {}

    record DetectionDispatchResult(
            String taskId,
            String detectionNumber,
            String uploadNumber,
            String assigneeUsername,
            String assigneeName,
            int totalImages,
            String status) {}

    record QualityReviewAssignResult(
            String taskId,
            String detectionNumber,
            String verificationNumber,
            String assigneeUsername,
            String qualityStation,
            String dueAt,
            String flowStatus) {}

    UploadBatchPage listUploadBatches(
            AgentActor actor,
            boolean awaitingDispatch,
            String approvalStatus,
            String keyword,
            int page,
            int size);

    UploadReviewResult reviewUploadBatch(AgentActor actor, String taskRef, String decision, String reason);

    DetectionDispatchResult dispatchDetectionTask(AgentActor actor, String uploadTaskRef, String assignee, String remark);

    QualityReviewAssignResult assignQualityReview(
            AgentActor actor,
            String taskRef,
            String assignee,
            String qualityStation,
            String dueAt,
            String remark);
}
