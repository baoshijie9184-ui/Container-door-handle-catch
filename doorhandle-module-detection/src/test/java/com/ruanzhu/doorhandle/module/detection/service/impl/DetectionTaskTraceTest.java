package com.ruanzhu.doorhandle.module.detection.service.impl;

import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionTaskTraceResponse;
import com.ruanzhu.doorhandle.module.detection.entity.DetectionTask;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

class DetectionTaskTraceTest {

    private DetectionTaskServiceFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new DetectionTaskServiceFixture();
        fixture.setUp();
    }

    @AfterEach
    void tearDown() {
        fixture.tearDown();
    }

    @Test
    void taskHistoryDoesNotExposeRetiredAggregateQueries() {
        var routes = java.util.Arrays.stream(com.ruanzhu.doorhandle.module.detection.controller.DetectionTaskController.class.getDeclaredMethods())
                .map(method -> method.getAnnotation(org.springframework.web.bind.annotation.GetMapping.class))
                .filter(java.util.Objects::nonNull)
                .flatMap(mapping -> java.util.Arrays.stream(mapping.value())).toList();
        org.assertj.core.api.Assertions.assertThat(routes)
                .contains("/{taskId}/trace", "/{taskId}/quality-report")
                .doesNotContain("/batch-trace", "/work-order-trace", "/quality-queue");
    }
    @Test
    void getQualityReportBuildsReportReadyTaskSnapshot() {
        DetectionTask task = new DetectionTask();
        task.setTaskId("det_report");
        task.setWorkflowUuid("wf-report");
        task.setBatchNo("BATCH-20260610");
        task.setWorkOrderNo("WO-20260610-001");
        task.setStatus("COMPLETED");
        task.setFlowStatus("RELEASED");
        task.setModelId(7);
        task.setModelVersion("v2");
        task.setCaptureDate("2026-06-10");
        task.setRegion("上海");
        task.setCollector("张三");
        task.setDeviceName("CAM-01");
        task.setImageFolderName("门把手批次A");
        task.setTotalImages(10);
        task.setSuccessfulImages(9);
        task.setFailedImages(1);
        task.setStatisticsJson("{\"classCounts\":{\"Rusty\":2},\"missDetectionRate\":0.01}");
        task.setReviewStatus("REVIEWED");
        task.setReviewConclusion("NORMAL_RELEASE");
        task.setSeverityLevel("MINOR");
        task.setConfirmedDefectCount(0);
        task.setFalsePositiveCount(2);
        task.setReviewRemark("两处为误报，准予放行");
        task.setReviewer("qa-user");
        task.setReviewedAt(LocalDateTime.of(2026, 6, 10, 11, 0));
        task.setDispositionStatus("DISPOSED");
        task.setDispositionAction("RELEASE");
        task.setDispositionRemark("复检放行");
        task.setDispositionOperator("leader");
        task.setDisposedAt(LocalDateTime.of(2026, 6, 10, 11, 10));
        task.setOriginalImageKeysJson("[\"detection/source/img001.jpg\"]");
        task.setPreviewImageKeysJson("[\"detection/result/img001.jpg\"]");
        task.setResultJsonOssKey("detection/result/result.json");
        task.setCreatedAt(LocalDateTime.of(2026, 6, 10, 10, 0));
        task.setStartedAt(LocalDateTime.of(2026, 6, 10, 10, 2));
        task.setFinishedAt(LocalDateTime.of(2026, 6, 10, 10, 8));

        when(fixture.detectionTaskMapper.selectOne(any())).thenReturn(task);
        when(fixture.ossStorageService.isPreviewConfigured()).thenReturn(true);

        java.util.Map<String, Object> report = fixture.service.getQualityReport("det_report");

        assertEquals("QUALITY_INSPECTION_REPORT", report.get("reportType"));
        assertEquals("det_report", report.get("taskId"));
        assertEquals("WO-20260610-001", report.get("workOrderNo"));
        assertEquals("RELEASED", report.get("flowStatus"));

        @SuppressWarnings("unchecked")
        java.util.Map<String, Object> inspection = (java.util.Map<String, Object>) report.get("inspection");
        assertEquals(10, inspection.get("totalImages"));
        assertEquals(9, inspection.get("successfulImages"));
        assertEquals(1, inspection.get("failedImages"));

        @SuppressWarnings("unchecked")
        java.util.Map<String, Object> review = (java.util.Map<String, Object>) report.get("review");
        assertEquals("REVIEWED", review.get("reviewStatus"));
        assertEquals("NORMAL_RELEASE", review.get("reviewConclusion"));

        @SuppressWarnings("unchecked")
        java.util.Map<String, Object> disposition = (java.util.Map<String, Object>) report.get("disposition");
        assertEquals("DISPOSED", disposition.get("dispositionStatus"));
        assertEquals("RELEASE", disposition.get("dispositionAction"));

        @SuppressWarnings("unchecked")
        java.util.Map<String, Object> evidence = (java.util.Map<String, Object>) report.get("evidence");
        assertEquals(1, ((List<?>) evidence.get("originalImages")).size());
        assertEquals(1, ((List<?>) evidence.get("previewImages")).size());
        assertTrue(((String) evidence.get("resultJsonUrl")).contains("detection%2Fresult%2Fresult.json"));

        assertEquals(5, ((List<?>) report.get("timeline")).size());
    }

    @Test
    void getTaskTraceBuildsEvidenceChainForFinishedReviewedTask() {
        DetectionTask task = new DetectionTask();
        task.setTaskId("det_trace");
        task.setWorkflowUuid("wf-001");
        task.setBatchNo("BATCH-001");
        task.setWorkOrderNo("WO-20260610-001");
        task.setStatus("COMPLETED");
        task.setFlowStatus("CONFIRMED");
        task.setModelId(7);
        task.setModelVersion("v2");
        task.setCaptureDate("2026-06-10");
        task.setRegion("上海");
        task.setCollector("张三");
        task.setDeviceName("CAM-01");
        task.setImageFolderName("门把手批次A");
        task.setSourceOssPrefix("detection/source/");
        task.setResultOssPrefix("detection/result/");
        task.setResultJsonOssKey("detection/result/detection_results.json");
        task.setOriginalImageKeysJson("[\"detection/source/img001.jpg\",\"detection/source/img002.jpg\"]");
        task.setPreviewImageKeysJson("[\"detection/result/img001.jpg\"]");
        task.setReviewAnnotationsJson("{\"archive\":{\"prefix\":\"CDHC/员工/DET-002/FJ/FJ-001/\",\"metadataKey\":\"CDHC/员工/DET-002/FJ/FJ-001/metadata.json\",\"imageKeys\":[\"CDHC/员工/DET-002/FJ/FJ-001/images/0001.jpg\"]}}");
        task.setDefectEvidenceJson("[{\"imageName\":\"img001.jpg\",\"defectType\":\"Rusty\",\"confidence\":0.92,\"area\":3600,\"positionRegion\":\"CENTER\",\"severityLevel\":\"MAJOR\",\"bbox\":{\"x\":12,\"y\":18,\"width\":90,\"height\":40}}]");
        task.setDefectCount(1);
        task.setPrimaryDefectType("Rusty");
        task.setMaxDefectSeverity("MAJOR");
        task.setReviewStatus("REVIEWED");
        task.setReviewConclusion("CONFIRMED_DEFECT");
        task.setSeverityLevel("CRITICAL");
        task.setConfirmedDefectCount(2);
        task.setFalsePositiveCount(1);
        task.setReviewRemark("锈蚀严重，保留一张误报样本");
        task.setReviewer("qa-user");
        task.setCreatedAt(LocalDateTime.of(2026, 6, 10, 9, 0));
        task.setStartedAt(LocalDateTime.of(2026, 6, 10, 9, 5));
        task.setFinishedAt(LocalDateTime.of(2026, 6, 10, 9, 8));
        task.setReviewedAt(LocalDateTime.of(2026, 6, 10, 9, 20));

        when(fixture.detectionTaskMapper.selectOne(any())).thenReturn(task);
        when(fixture.ossStorageService.isPreviewConfigured()).thenReturn(true);

        DetectionTaskTraceResponse response = fixture.service.getTaskTrace("det_trace");

        assertEquals("det_trace", response.getTaskId());
        assertEquals("BATCH-001", response.getBatchNo());
        assertEquals("WO-20260610-001", response.getWorkOrderNo());
        assertEquals("CAM-01", response.getDeviceName());
        assertEquals(7, response.getModelId());
        assertEquals("v2", response.getModelVersion());
        assertEquals(2, response.getOriginalImages().size());
        assertTrue(response.getOriginalImages().get(0).getPreviewUrl().contains("detection%2Fsource%2Fimg001.jpg"));
        assertEquals("detection/result/detection_results.json", response.getResultJsonKey());
        assertTrue(response.getResultJsonUrl().contains("detection%2Fresult%2Fdetection_results.json"));
        assertEquals("CDHC/员工/DET-002/FJ/FJ-001/", response.getReviewOssPrefix());
        assertEquals("CDHC/员工/DET-002/FJ/FJ-001/metadata.json", response.getReviewJsonKey());
        assertTrue(response.getReviewJsonUrl().contains("FJ-001%2Fmetadata.json"));
        assertEquals(1, response.getReviewImages().size());
        assertEquals("CONFIRMED_DEFECT", response.getReviewConclusion());
        assertEquals("CRITICAL", response.getSeverityLevel());
        assertEquals(1, response.getDefectEvidence().size());
        assertEquals("Rusty", response.getDefectEvidence().get(0).get("defectType"));
        assertEquals("CENTER", response.getDefectEvidence().get(0).get("positionRegion"));
        assertEquals(1, response.getDefectCount());
        assertEquals("Rusty", response.getPrimaryDefectType());
        assertEquals("MAJOR", response.getMaxDefectSeverity());
        assertEquals(2, response.getConfirmedDefectCount());
        assertEquals(1, response.getFalsePositiveCount());
        assertEquals(4, response.getTimeline().size());
        assertEquals("结论 确认缺陷，确认缺陷 2 处，误报 1 处", response.getTimeline().get(3).getDescription());
    }
}
