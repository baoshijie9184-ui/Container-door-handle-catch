package com.ruanzhu.doorhandle.module.detection.service.impl;

import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.module.detection.dto.detection.CreateDetectionTaskRequest;
import com.ruanzhu.doorhandle.module.detection.dto.detection.CreateDetectionTaskResponse;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionCaptureInfo;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionTaskProgressResponse;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadFileRequest;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadedFileItem;
import com.ruanzhu.doorhandle.module.detection.entity.DetectionTask;
import com.ruanzhu.doorhandle.module.model.entity.ModelInfo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.net.URL;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DetectionTaskUploadTest {

    private DetectionTaskServiceFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new DetectionTaskServiceFixture();
        fixture.setUp();
        Mockito.lenient().doCallRealMethod().when(fixture.detectionTaskMapper).requireCaptureDevice(any());
        Mockito.lenient().when(fixture.detectionTaskMapper.hasCaptureDevice("CAM-001")).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        fixture.tearDown();
    }

    @Test
    void getTaskProgressRejectsTaskOwnedByAnotherUser() {
        DetectionTask task = new DetectionTask();
        task.setTaskType("SINGLE");
        task.setTaskId("det_private");
        task.setCreatedBy("bob");
        when(fixture.detectionTaskMapper.selectOne(any())).thenReturn(task);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("alice", "N/A",
                        List.of(new SimpleGrantedAuthority("ROLE_OPERATOR")))
        );

        org.junit.jupiter.api.Assertions.assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> fixture.service.getTaskProgress("det_private"));
    }

    @Test
    void retiredTaskReferencesReturnNotFound() {
        var missingId = "det_retired";
        assertEquals(404, assertThrows(BusinessException.class, () -> fixture.service.getTaskResult(missingId)).getCode());
        assertEquals(404, assertThrows(BusinessException.class, () -> fixture.service.getTaskProgress(missingId)).getCode());
        assertEquals(404, assertThrows(BusinessException.class, () -> fixture.service.getTaskResult("JC-314")).getCode());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"SINGLE", " single "})
    void singlePreviewCannotCreateAnUploadOrReserveANumber(String type) {
        var request = new CreateDetectionTaskRequest();
        request.setTaskType(type);

        var error = assertThrows(BusinessException.class, () -> fixture.service.createTask(request));

        assertEquals(400, error.getCode());
        assertTrue(error.getMessage().contains("/api/image-detection/preview"));
        Mockito.verifyNoInteractions(fixture.detectionTaskMapper, fixture.ossStorageService, fixture.modelService,
                ReflectionTestUtils.getField(fixture.service, "stageLedger"));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"DEV-0001", "海康Cam01", "CAM-000", "CAM-999"})
    void unregisteredCaptureDeviceCannotReserveAnUpload(String deviceCode) {
        var capture = new DetectionCaptureInfo();
        capture.setRegion("上海");
        capture.setDeviceName(deviceCode);
        var file = new DetectionUploadFileRequest();
        file.setFileName("image.jpg");
        file.setContentType("image/jpeg");
        file.setFileSize(128L);
        var request = new CreateDetectionTaskRequest();
        request.setCaptureInfo(capture);
        request.setFiles(List.of(file));
        when(fixture.ossStorageService.isConfigured()).thenReturn(true);

        var error = assertThrows(BusinessException.class, () -> fixture.service.createTask(request));
        assertEquals(400, error.getCode());
        assertTrue(error.getMessage().contains("已登记的采集设备"));
        Mockito.verifyNoInteractions(fixture.modelService, ReflectionTestUtils.getField(fixture.service, "stageLedger"));
    }

    @Test
    void diskUploadNeedsAnExistingCollectionOrder() {
        var capture = new DetectionCaptureInfo();
        capture.setCaptureDate("2026-11-26");
        capture.setRegion("上海");
        capture.setDeviceName("CAM-001");
        capture.setCollector("COL-073");
        capture.setImageFolderName("硬盘交接原图");
        var file = new DetectionUploadFileRequest();
        file.setFileName("image.jpg");file.setContentType("image/jpeg");file.setFileSize(128L);
        var request = new CreateDetectionTaskRequest();
        request.setCaptureInfo(capture);request.setFiles(List.of(file));
        when(fixture.ossStorageService.isConfigured()).thenReturn(true);
        assertEquals("请选择这批硬盘图片对应的已完成采集派单", assertThrows(BusinessException.class, () -> fixture.service.createTask(request)).getMessage());
        Mockito.verifyNoInteractions(ReflectionTestUtils.getField(fixture.service, "stageLedger"));
    }

    private static DetectionCaptureInfo folderCapture() {
        DetectionCaptureInfo capture = new DetectionCaptureInfo();
        capture.setCaptureDate("2026-05-20");
        capture.setCaptureTime("2026-05-20T17:28:06");
        capture.setRegion("上海");
        capture.setCaptureLocation("总装车间 3 号工位");
        capture.setCollector("张三");
        capture.setDeviceName("CAM-001");
        capture.setImageFolderName("批次A");
        capture.setImageCount(1);
        capture.setStorageDevice("移动硬盘 A");
        capture.setStorageFolder("E:\\采集档案\\批次A");
        return capture;
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"date", "time", "count", "device", "folder", "place", "city", "district", "missingCity"})
    void invalidCaptureDataCannotClaimTheCollectionOrder(String field) {
        var capture = folderCapture();
        switch (field) {
            case "city" -> capture.setRegion("虚构港市");
            case "district" -> capture.setRegion("和平区");
            case "missingCity" -> capture.setRegion(null);
            case "date" -> capture.setCaptureDate("2026-05-19");
            case "time" -> capture.setCaptureTime("2026-02-31T08:00:00");
            case "count" -> capture.setImageCount(2);
            case "device" -> capture.setStorageDevice(" ");
            case "folder" -> capture.setStorageFolder(null);
            case "place" -> capture.setCaptureLocation("");
        }
        var file = new DetectionUploadFileRequest();
        file.setFileName("a.png"); file.setContentType("image/png");
        var request = new CreateDetectionTaskRequest();
        request.setCollectionNumber("CJ-015"); request.setCaptureInfo(capture); request.setFiles(List.of(file));
        when(fixture.ossStorageService.isConfigured()).thenReturn(true);
        assertEquals(400, assertThrows(BusinessException.class, () -> fixture.service.createTask(request)).getCode());
        Mockito.verifyNoInteractions(ReflectionTestUtils.getField(fixture.service, "stageLedger"));
    }

    @Test
    void createTaskBuildsTraceableOssKeyFromCaptureInfoAndRelativePath() throws Exception {
        DetectionCaptureInfo captureInfo = folderCapture();

        DetectionUploadFileRequest file = new DetectionUploadFileRequest();
        file.setFileName("img001.jpg");
        file.setContentType("image/jpeg");
        file.setRelativePath("2026-05-20/上海/张三/CAM-001/批次A/车间A/相机2/img001.jpg");

        CreateDetectionTaskRequest request = new CreateDetectionTaskRequest();
        request.setCollectionNumber("CJ-015");
        request.setTaskType("BATCH");
        request.setCaptureInfo(captureInfo);
        request.setFiles(List.of(file));
        request.setThreshold(BigDecimal.valueOf(0.55));
        request.setSessionId("own-conversation");

        ModelInfo modelInfo = new ModelInfo();
        modelInfo.setModelId(7);
        modelInfo.setVersion("v1");

        when(fixture.ossStorageService.isConfigured()).thenReturn(true);
        when(fixture.ossStorageService.generatePutUrl(any(), any(), any())).thenReturn(new URL("http://example.com/upload"));
        when(fixture.modelService.getAllModels()).thenReturn(List.of(modelInfo));

        CreateDetectionTaskResponse response = fixture.service.createTask(request);

        ArgumentCaptor<DetectionTask> taskCaptor = ArgumentCaptor.forClass(DetectionTask.class);
        verify(fixture.detectionTaskMapper).insert(taskCaptor.capture());
        DetectionTask savedTask = taskCaptor.getValue();
        verify(fixture.detectionNotificationPort).requireOwnedSession(1L, "own-conversation");
        assertEquals(1L, savedTask.getCreatedUserId());
        assertEquals("own-conversation", savedTask.getSessionId());

        assertEquals("上海市", response.getCaptureInfo().getRegion());
        captureInfo.setRegion("上海市");
        assertEquals(captureInfo, response.getCaptureInfo());
        assertEquals("2026-05-20", savedTask.getCaptureDate());
        assertEquals("上海市", savedTask.getRegion());
        assertEquals("张三", savedTask.getCollector());
        assertEquals("CAM-001", savedTask.getDeviceName());
        assertEquals("批次A", savedTask.getImageFolderName());
        assertEquals("CDHC/主管/SUP-001/SC/SC-015/images/", savedTask.getSourceOssPrefix());

        String objectKey = response.getUploadUrls().get(0).getObjectKey();
        assertTrue(objectKey.startsWith(savedTask.getSourceOssPrefix()));
        assertTrue(objectKey.endsWith("车间A/相机2/img001.jpg"));
    }

    @Test
    void createTaskAssignsBatchWorkOrderAndInitialFlowStatus() throws Exception {
        DetectionCaptureInfo captureInfo = folderCapture();

        DetectionUploadFileRequest file = new DetectionUploadFileRequest();
        file.setFileName("img001.jpg");
        file.setContentType("image/jpeg");

        CreateDetectionTaskRequest request = new CreateDetectionTaskRequest();
        request.setCollectionNumber("CJ-015");
        request.setCaptureInfo(captureInfo);
        request.setFiles(List.of(file));

        when(fixture.ossStorageService.isConfigured()).thenReturn(true);
        when(fixture.ossStorageService.generatePutUrl(any(), any(), any())).thenReturn(new URL("http://example.com/upload"));
        when(fixture.modelService.getAllModels()).thenReturn(List.of());

        fixture.service.createTask(request);

        ArgumentCaptor<DetectionTask> taskCaptor = ArgumentCaptor.forClass(DetectionTask.class);
        verify(fixture.detectionTaskMapper).insert(taskCaptor.capture());
        DetectionTask savedTask = taskCaptor.getValue();

        assertEquals("2026-05-20_上海市_CAM-001_批次A", savedTask.getBatchNo());
        assertTrue(savedTask.getWorkOrderNo().startsWith("WO-"));
        assertEquals("UPLOADING", savedTask.getFlowStatus());
    }

    @Test
    void createTaskIncrementsModelUsageStatsWhenModelSelected() throws Exception {
        DetectionCaptureInfo captureInfo = folderCapture();

        DetectionUploadFileRequest file = new DetectionUploadFileRequest();
        file.setFileName("img001.jpg");
        file.setContentType("image/jpeg");
        file.setRelativePath("img001.jpg");

        CreateDetectionTaskRequest request = new CreateDetectionTaskRequest();
        request.setCollectionNumber("CJ-015");
        request.setTaskType("BATCH");
        request.setCaptureInfo(captureInfo);
        request.setFiles(List.of(file));
        request.setModelId(7);

        ModelInfo modelInfo = new ModelInfo();
        modelInfo.setModelId(7);
        modelInfo.setVersion("v1");
        when(fixture.ossStorageService.isConfigured()).thenReturn(true);
        when(fixture.ossStorageService.generatePutUrl(any(), any(), any())).thenReturn(new URL("http://example.com/upload"));
        when(fixture.modelInfoMapper.selectByModelId(7)).thenReturn(modelInfo);

        fixture.service.createTask(request);

        verify(fixture.modelService).incrementUsageStats(eq(7), any(LocalDateTime.class));
    }

    @Test
    void createTaskRejectsOversizedUploadFileBeforeGeneratingUrls() {
        ReflectionTestUtils.setField(fixture.service, "maxImageBytes", 4L);
        DetectionCaptureInfo captureInfo = folderCapture();

        DetectionUploadFileRequest file = new DetectionUploadFileRequest();
        file.setFileName("img001.jpg");
        file.setContentType("image/jpeg");
        file.setFileSize(8L);

        CreateDetectionTaskRequest request = new CreateDetectionTaskRequest();
        request.setCollectionNumber("CJ-015");
        request.setCaptureInfo(captureInfo);
        request.setFiles(List.of(file));

        when(fixture.ossStorageService.isConfigured()).thenReturn(true);

        BusinessException exception = assertThrows(BusinessException.class, () -> fixture.service.createTask(request));

        assertEquals("图片文件不能超过 4B", exception.getMessage());
    }

    @Test
    void createTaskUsesSinglePostPolicyInsteadOfPerFilePutUrlsWhenAvailable() {
        DetectionCaptureInfo captureInfo = folderCapture();
        captureInfo.setImageCount(2);
        DetectionUploadFileRequest file1 = new DetectionUploadFileRequest();
        file1.setFileName("img001.jpg");
        file1.setContentType("image/jpeg");
        file1.setRelativePath("sub/img001.jpg");
        DetectionUploadFileRequest file2 = new DetectionUploadFileRequest();
        file2.setFileName("img002.jpg");
        file2.setContentType("image/jpeg");
        file2.setRelativePath("sub/img002.jpg");

        CreateDetectionTaskRequest request = new CreateDetectionTaskRequest();
        request.setCollectionNumber("CJ-015");
        request.setTaskType("BATCH");
        request.setCaptureInfo(captureInfo);
        request.setFiles(List.of(file1, file2));

        when(fixture.ossStorageService.isConfigured()).thenReturn(true);
        when(fixture.ossStorageService.generatePostPolicy(any(), anyLong(), any()))
                .thenReturn(new com.ruanzhu.doorhandle.module.infra.service.OssStorageService.PostPolicy(
                        "https://bucket.oss-cn-beijing.aliyuncs.com",
                        "/oss-upload/",
                        "CDHC/主管/SUP-001/SC/SC-015/images/",
                        "ak-test",
                        "base64policy",
                        "sig-test",
                        "200",
                        1900000000L,
                        26214400L
                ));

        CreateDetectionTaskResponse response = fixture.service.createTask(request);

        assertNotNull(response.getPostPolicy());
        assertEquals("sig-test", response.getPostPolicy().getSignature());
        assertEquals(2, response.getUploadUrls().size());
        assertNull(response.getUploadUrls().get(0).getPutUrl());
        verify(fixture.ossStorageService, times(1)).generatePostPolicy(any(), anyLong(), any());
        verify(fixture.ossStorageService, never()).generatePutUrl(any(), any(), any());
    }

    @Test
    void createTaskRejectsUnsupportedUploadContentType() {
        DetectionCaptureInfo captureInfo = folderCapture();

        DetectionUploadFileRequest file = new DetectionUploadFileRequest();
        file.setFileName("img001.jpg");
        file.setContentType("text/plain");

        CreateDetectionTaskRequest request = new CreateDetectionTaskRequest();
        request.setCollectionNumber("CJ-015");
        request.setCaptureInfo(captureInfo);
        request.setFiles(List.of(file));

        when(fixture.ossStorageService.isConfigured()).thenReturn(true);

        BusinessException exception = assertThrows(BusinessException.class, () -> fixture.service.createTask(request));

        assertEquals("图片 Content-Type 不受支持: text/plain", exception.getMessage());
    }

    @Test
    void confirmUploadedRejectsObjectKeyOutsideTaskPrefix() {
        DetectionTask task = new DetectionTask();
        task.setTaskType("SINGLE");
        task.setTaskId("det_001");
        task.setStatus("UPLOADING");
        task.setSourceOssPrefix("detection/2026/Original/");
        when(fixture.detectionTaskMapper.selectOne(any())).thenReturn(task);

        DetectionUploadedFileItem item = new DetectionUploadedFileItem();
        item.setFileName("img001.jpg");
        item.setObjectKey("other/2026/Original/img001.jpg");

        com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionTaskUploadedRequest request =
                new com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionTaskUploadedRequest();
        request.setUploadedFiles(List.of(item));

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> fixture.service.confirmUploaded("det_001", request)
        );

        assertEquals("上传文件对象 Key 不属于当前任务", exception.getMessage());
    }

    @Test
    void confirmUploadedRejectsBlankUploadedObjectKeys() {
        DetectionTask task = new DetectionTask();
        task.setTaskType("SINGLE");
        task.setTaskId("det_001");
        task.setStatus("UPLOADING");
        task.setSourceOssPrefix("detection/2026/Original/");
        when(fixture.detectionTaskMapper.selectOne(any())).thenReturn(task);

        DetectionUploadedFileItem blankItem = new DetectionUploadedFileItem();
        blankItem.setFileName("img001.jpg");
        blankItem.setObjectKey(" ");

        com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionTaskUploadedRequest request =
                new com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionTaskUploadedRequest();
        request.setUploadedFiles(Arrays.asList(null, blankItem));

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> fixture.service.confirmUploaded("det_001", request)
        );

        assertEquals("上传文件对象 Key 不能为空", exception.getMessage());
    }

    @Test
    void confirmUploadedDoesNotDispatchTaskAlreadyClaimed() {
        DetectionTask task = new DetectionTask();
        task.setTaskType("SINGLE");
        task.setTaskId("det_uploaded");
        task.setStatus("UPLOADED");
        task.setDispatchId("dispatch-existing");
        when(fixture.detectionTaskMapper.selectOne(any())).thenReturn(task);

        fixture.service.confirmUploaded("det_uploaded", new com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionTaskUploadedRequest());

        verify(fixture.detectionTaskDispatchService, Mockito.never()).dispatchTaskAsync(any());
    }

    @Test
    void confirmUploadedDispatchesOnlyWhenConditionalClaimSucceeds() {
        DetectionTask task = new DetectionTask();
        task.setTaskType("SINGLE");
        task.setId(1L);
        task.setTaskId("det_claim");
        task.setStatus("UPLOADING");
        task.setSourceOssPrefix("detection/task/Original/");
        when(fixture.detectionTaskMapper.selectOne(any())).thenReturn(task);
        when(fixture.detectionTaskMapper.claimUploaded(any())).thenReturn(0);
        DetectionUploadedFileItem item = new DetectionUploadedFileItem();
        item.setFileName("a.jpg");
        item.setObjectKey("detection/task/Original/a.jpg");
        var request = new com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionTaskUploadedRequest();
        request.setUploadedFiles(List.of(item));

        fixture.service.confirmUploaded("det_claim", request);

        verify(fixture.detectionTaskDispatchService, Mockito.never()).dispatchTaskAsync(any());
    }

    @Test
    void retryTaskResetsFailedTaskAndDispatchesAgain() {
        DetectionTask task = new DetectionTask();
        task.setTaskType("SINGLE");
        task.setTaskId("det_retry");
        task.setStatus("FAILED");
        task.setStage("FAILED");
        task.setFlowStatus("FAILED");
        task.setOriginalImageKeysJson("[\"detection/source/img001.jpg\"]");
        task.setResultJsonOssKey("detection/result/result.json");
        task.setPreviewImageKeysJson("[\"detection/result/img001.jpg\"]");
        task.setStatisticsJson("{\"classCounts\":{\"Rusty\":1}}");
        task.setErrorMessage("worker timeout");
        task.setReviewStatus("REVIEWED");
        task.setDispositionStatus("DISPOSED");
        task.setRecheckRequired(true);
        task.setStartedAt(LocalDateTime.of(2026, 6, 10, 10, 0));
        task.setFinishedAt(LocalDateTime.of(2026, 6, 10, 10, 1));

        when(fixture.detectionTaskMapper.selectOne(any())).thenReturn(task);

        when(fixture.detectionTaskMapper.resetForRetry(any())).thenReturn(1);
        DetectionTaskProgressResponse response = fixture.service.retryTask("det_retry");

        assertEquals("UPLOADED", response.getStatus());
        assertEquals("PENDING_DETECTION", response.getFlowStatus());
        assertEquals("重新检测任务已提交", response.getMessage());

        ArgumentCaptor<DetectionTask> taskCaptor = ArgumentCaptor.forClass(DetectionTask.class);
        verify(fixture.detectionTaskMapper).resetForRetry(taskCaptor.capture());
        DetectionTask retriedTask = taskCaptor.getValue();
        assertEquals("UPLOADED", retriedTask.getStatus());
        assertEquals("UPLOADED", retriedTask.getStage());
        assertEquals("PENDING_DETECTION", retriedTask.getFlowStatus());
        assertEquals("PENDING", retriedTask.getReviewStatus());
        assertEquals("PENDING", retriedTask.getDispositionStatus());
        assertEquals(Boolean.FALSE, retriedTask.getRecheckRequired());
        assertEquals(0, retriedTask.getProcessedImages());
        assertEquals(0, retriedTask.getSuccessfulImages());
        assertEquals(0, retriedTask.getFailedImages());
        assertEquals(null, retriedTask.getResultJsonOssKey());
        assertEquals(null, retriedTask.getPreviewImageKeysJson());
        assertEquals(null, retriedTask.getStatisticsJson());
        assertEquals(null, retriedTask.getErrorMessage());
        assertEquals(null, retriedTask.getStartedAt());
        assertEquals(null, retriedTask.getFinishedAt());
        verify(fixture.detectionTaskDispatchService).dispatchTaskAsync("det_retry");
    }

    @Test
    void retryTaskRejectsNonActionableTask() {
        DetectionTask task = new DetectionTask();
        task.setTaskType("SINGLE");
        task.setTaskId("det_done");
        task.setStatus("COMPLETED");
        task.setFlowStatus("RELEASED");
        task.setOriginalImageKeysJson("[\"detection/source/img001.jpg\"]");

        when(fixture.detectionTaskMapper.selectOne(any())).thenReturn(task);

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> fixture.service.retryTask("det_done")
        );

        assertEquals("当前任务状态不支持重新检测", exception.getMessage());
    }

    @Test
    void singleImageConfirmationPreservesExistingDispatch() {
        DetectionTask task = new DetectionTask();
        task.setTaskType("SINGLE");
        task.setTaskId("det_mark_uploaded");
        task.setStatus("UPLOADING");
        task.setStage("UPLOADING");
        task.setFlowStatus("UPLOADING");
        task.setOriginalImageKeysJson("[\"old/key.jpg\"]");
        task.setTotalImages(1);

        DetectionUploadedFileItem uploaded = new DetectionUploadedFileItem();
        uploaded.setFileName("img001.jpg");
        uploaded.setObjectKey("detection/source/img001.jpg");

        when(fixture.detectionTaskMapper.selectOne(any())).thenReturn(task);
        when(fixture.detectionTaskMapper.claimUploaded(any())).thenReturn(1);

        fixture.service.markUploaded("det_mark_uploaded", List.of(uploaded));

        verify(fixture.detectionTaskMapper).claimUploaded(any());
        DetectionTask updatedTask = task;

        assertEquals("UPLOADED", updatedTask.getStatus());
        assertEquals("UPLOADED", updatedTask.getStage());
        assertEquals("PENDING_DETECTION", updatedTask.getFlowStatus());
        assertEquals(1, updatedTask.getTotalImages());
        assertTrue(updatedTask.getOriginalImageKeysJson().contains("detection/source/img001.jpg"));
        assertNotNull(updatedTask.getDispatchId());
        verify(fixture.detectionTaskDispatchService).dispatchTaskAsync("det_mark_uploaded");
    }
    @Test
    void batchConfirmationStoresAvailabilityWithoutDispatch() {
        var task=new DetectionTask();task.setTaskId("batch-upload");task.setTaskType("BATCH");
        task.setStatus("UPLOADING");task.setSourceOssPrefix("detection/a/");
        task.setOriginalImageKeysJson("[\"detection/a/one.jpg\"]");task.setTotalImages(1);
        when(fixture.detectionTaskMapper.selectOne(any())).thenReturn(task);
        var uploaded=new DetectionUploadedFileItem();uploaded.setObjectKey("detection/a/one.jpg");
        fixture.service.markUploaded(task.getTaskId(),List.of(uploaded));
        assertEquals("UPLOADED",task.getStatus());
        org.junit.jupiter.api.Assertions.assertNull(task.getDispatchId());
        verify(fixture.detectionTaskMapper,Mockito.never()).claimUploaded(any());
        verify(fixture.detectionTaskDispatchService,Mockito.never()).dispatchTaskAsync(any());
        var approvals=(com.ruanzhu.doorhandle.module.detection.service.DetectionUploadApproval)
            ReflectionTestUtils.getField(fixture.service,"uploadApproval");
        verify(approvals).completeUpload("batch-upload",List.of("detection/a/one.jpg"),10L*1024L*1024L);
    }

    @Test
    void fiveStagePipelineDecouplesDraftPresignIntegrityVerificationAndDeferredMetadataPersistence() {
        var pipelineStore = Mockito.mock(com.ruanzhu.doorhandle.module.detection.service.detection.DetectionUploadPipelineStore.class);
        var metadataStore = Mockito.mock(com.ruanzhu.doorhandle.module.detection.service.detection.DetectionUploadMetadataStore.class);
        ReflectionTestUtils.setField(fixture.service, "pipelineStore", pipelineStore);
        ReflectionTestUtils.setField(fixture.service, "uploadMetadata", metadataStore);

        DetectionCaptureInfo captureInfo = folderCapture();
        captureInfo.setImageCount(2);
        DetectionUploadFileRequest f1 = new DetectionUploadFileRequest();
        f1.setFileName("a.jpg"); f1.setContentType("image/jpeg"); f1.setRelativePath("a.jpg"); f1.setFileSize(320L);
        DetectionUploadFileRequest f2 = new DetectionUploadFileRequest();
        f2.setFileName("b.jpg"); f2.setContentType("image/jpeg"); f2.setRelativePath("b.jpg"); f2.setFileSize(480L);

        CreateDetectionTaskRequest draftReq = new CreateDetectionTaskRequest();
        draftReq.setCollectionNumber("CJ-015");
        draftReq.setTaskType("BATCH");
        draftReq.setDeferPresign(true);
        draftReq.setCaptureInfo(captureInfo);
        draftReq.setFiles(List.of(f1, f2));

        when(fixture.ossStorageService.isConfigured()).thenReturn(true);

        // Stage 1: Draft creation performs zero OSS network/signing calls.
        CreateDetectionTaskResponse draft = fixture.service.createTask(draftReq);
        assertEquals("DRAFT_CREATED", draft.getPipelineStage());
        assertFalse(Boolean.TRUE.equals(draft.getDraftReused()));
        assertNull(draft.getPostPolicy());
        assertEquals(2, draft.getUploadUrls().size());
        assertNull(draft.getUploadUrls().get(0).getPutUrl());
        verify(fixture.ossStorageService, never()).ensureOwnerFolders(any());
        verify(fixture.ossStorageService, never()).generatePostPolicy(any(), anyLong(), any());
        verify(fixture.ossStorageService, never()).generatePutUrl(any(), any(), any());

        ArgumentCaptor<DetectionTask> savedCaptor = ArgumentCaptor.forClass(DetectionTask.class);
        verify(fixture.detectionTaskMapper).insert(savedCaptor.capture());
        DetectionTask savedTask = savedCaptor.getValue();

        // Stage 1 Retry: Re-submitting same CJ while UPLOADING reuses the unsealed SC draft instead of deadlocking with 409.
        when(fixture.detectionTaskMapper.selectBatchByUploadNumberForUpdate("SC-015")).thenReturn(savedTask);
        CreateDetectionTaskResponse reused = fixture.service.createTask(draftReq);
        assertTrue(Boolean.TRUE.equals(reused.getDraftReused()));
        assertEquals(draft.getTaskId(), reused.getTaskId());

        // Stage 2: Presign issues single PostObject policy and supports targeted objectKeys recovery.
        when(fixture.detectionTaskMapper.selectOne(any())).thenReturn(savedTask);
        when(fixture.ossStorageService.generatePostPolicy(any(), anyLong(), any()))
                .thenReturn(new com.ruanzhu.doorhandle.module.infra.service.OssStorageService.PostPolicy(
                        "https://bucket.oss-cn-beijing.aliyuncs.com", "/oss-upload/",
                        savedTask.getSourceOssPrefix(), "ak", "pol", "sig", "200", 1900000000L, 10485760L
                ));
        var presignReq = new com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadPresignRequest();
        presignReq.setObjectKeys(List.of(draft.getUploadUrls().get(1).getObjectKey()));
        var presigned = fixture.service.presignUpload(draft.getTaskId(), presignReq);
        assertEquals("PRESIGNED", presigned.getPipelineStage());
        assertNotNull(presigned.getPostPolicy());
        assertEquals(1, presigned.getUploadUrls().size());
        assertEquals(draft.getUploadUrls().get(1).getObjectKey(), presigned.getUploadUrls().get(0).getObjectKey());
        verify(fixture.ossStorageService, times(1)).ensureOwnerFolders(savedTask.getSourceOssPrefix());

        // Foreign key outside draft manifest is rejected during presign.
        var badPresign = new com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadPresignRequest();
        badPresign.setObjectKeys(List.of(savedTask.getSourceOssPrefix() + "evil.jpg"));
        assertEquals(409, assertThrows(BusinessException.class,
                () -> fixture.service.presignUpload(draft.getTaskId(), badPresign)).getCode());

        // Stage 4: Content check returns structured defective file diagnostics when incomplete, then CONTENT_VERIFIED when fixed.
        var approvals = (com.ruanzhu.doorhandle.module.detection.service.DetectionUploadApproval)
                ReflectionTestUtils.getField(fixture.service, "uploadApproval");
        String k1 = draft.getUploadUrls().get(0).getObjectKey();
        String k2 = draft.getUploadUrls().get(1).getObjectKey();
        var brokenFile = com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadDefectiveFile.builder()
                .objectKey(k2).fileName("b.jpg").relativePath("b.jpg").reason("SIZE_MISMATCH")
                .expectedBytes(480L).actualBytes(64L).detail("truncated").build();
        when(approvals.inspectManifestObjects(eq(savedTask.getSourceOssPrefix()), any(), any(), anyLong()))
                .thenReturn(new com.ruanzhu.doorhandle.module.detection.service.DetectionUploadApproval.IntegrityReport(
                        false, 2, 1, 320L, 0, 1, 0, List.of(k1), List.of(brokenFile), "字节不一致 1 张"))
                .thenReturn(new com.ruanzhu.doorhandle.module.detection.service.DetectionUploadApproval.IntegrityReport(
                        true, 2, 2, 800L, 0, 0, 0, List.of(k1, k2), List.of(), "校验通过"));

        var failedCheck = fixture.service.verifyUploadContent(draft.getTaskId());
        assertFalse(failedCheck.isVerified());
        assertEquals("INTEGRITY_FAILED", failedCheck.getPipelineStage());
        assertEquals(1, failedCheck.getDefectiveFiles().size());
        assertEquals("SIZE_MISMATCH", failedCheck.getDefectiveFiles().get(0).getReason());

        var passedCheck = fixture.service.verifyUploadContent(draft.getTaskId());
        assertTrue(passedCheck.isVerified());
        assertEquals("CONTENT_VERIFIED", passedCheck.getPipelineStage());

        // Stage 5: Finalize supplements metadata, writes OSS metadata.json first, and if OSS fails with 503 does NOT mark UPLOADED.
        String manifestHash = com.ruanzhu.doorhandle.module.detection.service.detection.DetectionUploadPipelineStore.sha256(
                savedTask.getOriginalImageKeysJson());
        when(pipelineStore.read(draft.getTaskId(), true)).thenReturn(
                new com.ruanzhu.doorhandle.module.detection.service.detection.DetectionUploadPipelineStore.PipelineSnapshot(
                        "CONTENT_VERIFIED", manifestHash, List.of(), 800L, "2026-12-05T14:00:00Z", 1900000000L, null, List.of()));
        Mockito.doThrow(new BusinessException(503, "元数据文件暂未保存到 OSS，请重试上传确认"))
                .doNothing()
                .when(metadataStore).storeInOss(draft.getTaskId(), savedTask.getSourceOssPrefix());

        var finalizeReq = new com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadFinalizeRequest();
        finalizeReq.setMetadata(new com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadMetadata(
                null, "复核后补充备注", List.of()));

        assertEquals(503, assertThrows(BusinessException.class,
                () -> fixture.service.finalizeUpload(draft.getTaskId(), finalizeReq)).getCode());
        assertEquals("UPLOADING", savedTask.getStatus());
        verify(approvals, never()).markVerifiedUploadComplete(draft.getTaskId());

        when(approvals.markVerifiedUploadComplete(draft.getTaskId())).thenReturn(true);
        var finalized = fixture.service.finalizeUpload(draft.getTaskId(), finalizeReq);
        assertEquals("UPLOADED", finalized.getStatus());
        verify(metadataStore, times(2)).supplementBeforeStore(eq(draft.getTaskId()), any());
        verify(approvals, times(1)).markVerifiedUploadComplete(draft.getTaskId());
    }

}
