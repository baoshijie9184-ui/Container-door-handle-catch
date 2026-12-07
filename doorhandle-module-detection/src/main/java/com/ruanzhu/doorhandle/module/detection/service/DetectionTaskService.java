package com.ruanzhu.doorhandle.module.detection.service;

import com.ruanzhu.doorhandle.module.detection.dto.detection.CreateDetectionTaskRequest;
import com.ruanzhu.doorhandle.module.detection.dto.detection.CreateDetectionTaskResponse;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionDispositionRequest;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionReworkResultRequest;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionTaskProgressResponse;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionTaskResultResponse;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionTaskAssignmentRequest;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionTaskTraceResponse;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionReviewRequest;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionTaskUploadedRequest;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadContentCheckResponse;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadFinalizeRequest;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadPipelineResponse;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadPresignRequest;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadPresignResponse;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadedFileItem;
import com.ruanzhu.doorhandle.module.detection.dto.detection.ResumeUploadRequest;
import com.ruanzhu.doorhandle.module.detection.dto.detection.ResumeUploadResponse;

import java.util.List;
import java.util.Map;

public interface DetectionTaskService {
    CreateDetectionTaskResponse createTask(CreateDetectionTaskRequest request);

    default DetectionUploadPresignResponse presignUpload(String taskId, DetectionUploadPresignRequest request) {
        throw new UnsupportedOperationException("Presign upload unavailable");
    }

    default DetectionUploadContentCheckResponse verifyUploadContent(String taskId) {
        throw new UnsupportedOperationException("Upload content verification unavailable");
    }

    default DetectionTaskProgressResponse finalizeUpload(String taskId, DetectionUploadFinalizeRequest request) {
        throw new UnsupportedOperationException("Finalize upload metadata unavailable");
    }

    default DetectionUploadPipelineResponse getUploadPipeline(String taskId) {
        throw new UnsupportedOperationException("Upload pipeline inspection unavailable");
    }

    ResumeUploadResponse resumeUpload(String taskId, ResumeUploadRequest request);

    DetectionTaskProgressResponse confirmUploaded(String taskId, DetectionTaskUploadedRequest request);

    DetectionTaskProgressResponse getTaskProgress(String taskId);

    DetectionTaskResultResponse getTaskResult(String taskId);

    DetectionTaskTraceResponse getTaskTrace(String taskId);

    Map<String, Object> getQualityReport(String taskId);

    default Map<String, Object> listTasks(int page, int size, String keyword, String status,
                                          String collector, String deviceName, String region) {
        return listTasks(page, size, keyword, status, collector, deviceName, region, false);
    }

    default Map<String, Object> listTasks(int page, int size, String keyword, String status,
                                          String collector, String deviceName, String region, boolean businessOnly) {
        return listTasks(page, size, keyword, status, collector, deviceName, region, businessOnly, false);
    }

    default Map<String, Object> listTasks(int page, int size, String keyword, String status,
                                          String collector, String deviceName, String region, boolean businessOnly,
                                          boolean completedResults) {
        return listTasks(page, size, keyword, status, collector, deviceName, region, businessOnly, completedResults, null);
    }

    Map<String, Object> listTasks(int page, int size, String keyword, String status,
                                  String collector, String deviceName, String region, boolean businessOnly,
                                  boolean completedResults, String reviewStage);

    Map<String, Object> listQualityQueue(String queue, int page, int size);

    default Map<String, Object> getBatchTraceReport(String batchNo) {
        return getBatchTraceReport(batchNo, 1, 50);
    }

    Map<String, Object> getBatchTraceReport(String batchNo, int page, int size);

    default Map<String, Object> getWorkOrderTraceReport(String workOrderNo) {
        return getWorkOrderTraceReport(workOrderNo, 1, 50);
    }

    Map<String, Object> getWorkOrderTraceReport(String workOrderNo, int page, int size);

    DetectionTaskProgressResponse advanceTaskFlow(String taskId, String targetFlowStatus);

    DetectionTaskProgressResponse assignQualityTask(String taskId, DetectionTaskAssignmentRequest request);

    DetectionTaskProgressResponse reviewTask(String taskId, DetectionReviewRequest request);

    DetectionTaskProgressResponse disposeTask(String taskId, DetectionDispositionRequest request);

    DetectionTaskProgressResponse submitReworkResult(String taskId, DetectionReworkResultRequest request);

    DetectionTaskProgressResponse retryTask(String taskId);

    /** Only called by the confirmed command facade inside its receipt transaction. */
    DetectionTaskProgressResponse retryTaskForAgent(com.ruanzhu.doorhandle.contracts.agent.AgentActor actor, String taskId, String requestId);

    void markUploaded(String taskId, List<DetectionUploadedFileItem> uploadedFiles);

    /** 主管/管理员手动解锁因 Worker 异常中断悬挂的 RUNNING/NEEDS_REVIEW 执行回执，由在线 Worker 自动接管续跑。 */
    default Map<String, Object> reconcileWorkerReceipt(String taskId) {
        throw new UnsupportedOperationException("Worker receipt reconciliation unavailable");
    }
}
