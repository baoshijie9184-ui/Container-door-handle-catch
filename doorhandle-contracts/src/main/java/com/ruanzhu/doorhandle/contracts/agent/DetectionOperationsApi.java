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

    record TaskActionResult(String taskId, String taskNumber, String action, String status, String flowStatus, String message) {}

    default UploadReviewResult submitUploadBatch(AgentActor actor, String taskRef) {
        throw new UnsupportedOperationException("提交上传批次未接入");
    }

    default TaskActionResult reassignDetectionTask(AgentActor actor, String taskRef, String assignee) {
        throw new UnsupportedOperationException("改派初检任务未接入");
    }

    default TaskActionResult startDetectionTask(AgentActor actor, String taskRef, Integer modelId, java.math.BigDecimal threshold) {
        throw new UnsupportedOperationException("启动模型检测未接入");
    }

    default TaskActionResult retryDetectionTask(AgentActor actor, String taskRef) {
        throw new UnsupportedOperationException("重跑检测任务未接入");
    }

    default TaskActionResult submitQualityReview(AgentActor actor, String taskRef, String conclusion, String severityLevel,
                                                 Integer confirmedDefectCount, Integer falsePositiveCount, String remark) {
        throw new UnsupportedOperationException("提交复检结论未接入");
    }

    default TaskActionResult submitQualityDisposition(AgentActor actor, String taskRef, String action, Boolean recheckRequired, String remark) {
        throw new UnsupportedOperationException("提交质量处置未接入");
    }

    default TaskActionResult submitReworkResult(AgentActor actor, String taskRef, String reworkResult, Boolean recheckRequired, String remark) {
        throw new UnsupportedOperationException("提交返工结果未接入");
    }

    default java.util.Map<String, Object> listWorkUnitApplications(AgentActor actor, int page, int size, String keyword) {
        throw new UnsupportedOperationException("任务申领列表未接入");
    }

    default java.util.Map<String, Object> applyWorkUnit(AgentActor actor, int imageCount, String modelVersion, String remark) {
        throw new UnsupportedOperationException("提交任务申领未接入");
    }

    default java.util.Map<String, Object> handleWorkUnitApplication(AgentActor actor, String workUnitId, String action, String uploadTaskRef, String reason) {
        throw new UnsupportedOperationException("审批任务申领未接入");
    }

    default java.util.List<java.util.Map<String, Object>> listDuplicateTickets(AgentActor actor) {
        throw new UnsupportedOperationException("重复检测工单查询未接入");
    }

    default java.util.Map<String, Object> resolveDuplicateTicket(AgentActor actor, String ticketId, String resolution, String comparisonResult) {
        throw new UnsupportedOperationException("处理重复检测工单未接入");
    }

    default java.util.Map<String, Object> getDashboardOverview(AgentActor actor, String timeRange) {
        throw new UnsupportedOperationException("首页统计总览未接入");
    }
}
