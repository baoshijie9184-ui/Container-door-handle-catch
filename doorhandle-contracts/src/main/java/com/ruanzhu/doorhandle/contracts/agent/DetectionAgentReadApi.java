package com.ruanzhu.doorhandle.contracts.agent;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** 检测模块向 Agent 提供的只读门面；不返回实体、OSS Key 或内部文件路径。 */
public interface DetectionAgentReadApi {
    record TaskView(String taskId, String status, String flowStatus, String deviceName,
                    Integer totalImages, Integer processedImages, Integer defectCount,
                    String reviewStatus, String reviewConclusion, LocalDateTime createdAt,
                    String taskNumber, String uploadNumber, String detectionNumber, String verificationNumber,
                    boolean historicalSelfReview,
                    String collectionNumber, String detectorAssignee, String reviewAssignee) {
        public TaskView(String taskId, String status, String flowStatus, String deviceName,
                        Integer totalImages, Integer processedImages, Integer defectCount,
                        String reviewStatus, String reviewConclusion, LocalDateTime createdAt,
                        String taskNumber, String uploadNumber, String detectionNumber, String verificationNumber,
                        boolean historicalSelfReview) {
            this(taskId, status, flowStatus, deviceName, totalImages, processedImages, defectCount,
                    reviewStatus, reviewConclusion, createdAt, taskNumber, uploadNumber, detectionNumber, verificationNumber,
                    historicalSelfReview, collectionForUploadOrNull(uploadNumber), null, null);
        }
        public static String collectionForUploadOrNull(String uploadNumber) {
            if (uploadNumber == null || uploadNumber.isBlank()) return null;
            try {
                return TaskNumbers.collectionForUpload(uploadNumber);
            } catch (IllegalArgumentException ignored) {
                return null;
            }
        }
        public TaskView(String taskId,String status,String flowStatus,String deviceName,Integer totalImages,Integer processedImages,Integer defectCount,String reviewStatus,String reviewConclusion,LocalDateTime createdAt,String taskNumber,String uploadNumber,String detectionNumber,String verificationNumber) {
            this(taskId,status,flowStatus,deviceName,totalImages,processedImages,defectCount,reviewStatus,reviewConclusion,createdAt,taskNumber,uploadNumber,detectionNumber,verificationNumber,false);
        }
        public TaskView(String taskId,String status,String flowStatus,String deviceName,Integer totalImages,Integer processedImages,Integer defectCount,String reviewStatus,String reviewConclusion,LocalDateTime createdAt){this(taskId,status,flowStatus,deviceName,totalImages,processedImages,defectCount,reviewStatus,reviewConclusion,createdAt,null,null,null,null);}
    }
    record TaskPage(List<TaskView> items, long total, int page, int size) {}
    record Metrics(Map<String, Object> counts, LocalDateTime from, LocalDateTime to, String scope) {}

    TaskPage tasks(AgentActor actor, int page, int size, boolean qualityOnly);
    TaskView task(AgentActor actor, String taskId);
    Metrics metrics(AgentActor actor, int days);
}
