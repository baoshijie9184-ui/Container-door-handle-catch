package com.ruanzhu.doorhandle.module.detection.service.impl;

import com.ruanzhu.doorhandle.contracts.detection.CollectionCities;
import com.ruanzhu.doorhandle.module.detection.service.RegisteredRegionNames;
import com.ruanzhu.doorhandle.module.detection.service.InspectionTerms;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.contracts.agent.TaskNumbers;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.module.infra.config.properties.OssProperties;
import com.ruanzhu.doorhandle.module.detection.dto.detection.CreateDetectionTaskRequest;
import com.ruanzhu.doorhandle.module.detection.dto.detection.CreateDetectionTaskResponse;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionCaptureInfo;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionDispositionRequest;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionPreviewImage;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionReworkResultRequest;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionReviewRequest;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionTaskAssignmentRequest;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionTaskTraceResponse;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionTraceEvent;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionTraceImage;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionTaskProgressResponse;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionTaskResultResponse;
import com.ruanzhu.doorhandle.module.detection.dto.detection.ModelMaintenance;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionTaskUploadedRequest;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadContentCheckResponse;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadDefectiveFile;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadFileRequest;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadFinalizeRequest;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadPipelineResponse;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadPostPolicy;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadPresignRequest;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadPresignResponse;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadUrlItem;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadedFileItem;
import com.ruanzhu.doorhandle.contracts.detection.DetectionTaskCreatedEvent;
import com.ruanzhu.doorhandle.contracts.detection.DetectionTaskEventCaptureInfo;
import com.ruanzhu.doorhandle.contracts.detection.DetectionTaskFinishedEvent;
import com.ruanzhu.doorhandle.module.detection.dto.detection.RemoteDetectionTaskResponse;
import com.ruanzhu.doorhandle.module.detection.dto.detection.ResumeUploadRequest;
import com.ruanzhu.doorhandle.module.detection.dto.detection.ResumeUploadResponse;
import com.ruanzhu.doorhandle.module.detection.entity.DetectionTask;
import com.ruanzhu.doorhandle.module.model.entity.ModelInfo;
import com.ruanzhu.doorhandle.module.detection.mapper.DetectionTaskMapper;
import com.ruanzhu.doorhandle.module.model.mapper.ModelInfoMapper;
import com.ruanzhu.doorhandle.module.detection.service.BusinessDetectionTasks;
import com.ruanzhu.doorhandle.module.detection.service.DashboardScope;
import com.ruanzhu.doorhandle.contracts.detection.DetectionNotificationPort;
import com.ruanzhu.doorhandle.module.detection.service.DetectionTaskDispatchService;
import com.ruanzhu.doorhandle.module.detection.service.DetectionTaskLifecyclePhases;
import com.ruanzhu.doorhandle.module.detection.service.DetectionTaskService;
import com.ruanzhu.doorhandle.module.detection.service.DetectionTraceQuery;
import com.ruanzhu.doorhandle.module.detection.service.detection.UploadFolders;
import com.ruanzhu.doorhandle.module.detection.service.detection.DetectionUploadMetadataStore;
import com.ruanzhu.doorhandle.module.detection.service.detection.DetectionUploadPipelineStore;
import com.ruanzhu.doorhandle.module.model.service.ModelService;
import com.ruanzhu.doorhandle.module.infra.service.OssStorageService;
import com.ruanzhu.doorhandle.module.detection.security.DetectionTaskAccessPolicy;
import com.ruanzhu.doorhandle.module.detection.service.detection.DetectionQualityWorkflow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@Transactional
@RequiredArgsConstructor
@Slf4j
public class DetectionTaskServiceImpl implements DetectionTaskService {
    private com.ruanzhu.doorhandle.module.detection.service.DetectionSystemChanges systemChanges;
    @org.springframework.beans.factory.annotation.Autowired
    public void systemChanges(com.ruanzhu.doorhandle.module.detection.service.DetectionSystemChanges value){systemChanges=value;}
    private com.ruanzhu.doorhandle.module.detection.service.DetectionIdentityService identities;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void setIdentities(com.ruanzhu.doorhandle.module.detection.service.DetectionIdentityService value){identities=value;}
    @org.springframework.beans.factory.annotation.Autowired
    private com.ruanzhu.doorhandle.module.detection.service.TaskStageLedger stageLedger;
    @org.springframework.beans.factory.annotation.Autowired
    private com.ruanzhu.doorhandle.module.detection.service.IndependentVerification verification;
    private void saveIdentity(DetectionTask task){if(identities!=null)identities.sync(task);if(stageLedger!=null)stageLedger.capture(task);}
    @org.springframework.beans.factory.annotation.Value("${detection.assignment-writes-enabled:true}") private boolean assignmentWrites=true;
    private com.ruanzhu.doorhandle.contracts.agent.AgentUserDirectory assignmentUsers;
    private com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory assignmentActors;
    @org.springframework.beans.factory.annotation.Autowired
    public void setAssignmentDirectory(com.ruanzhu.doorhandle.contracts.agent.AgentUserDirectory users,com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory actors){assignmentUsers=users;assignmentActors=actors;}
    private com.ruanzhu.doorhandle.module.detection.service.detection.DetectionDispatchOutbox outbox;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void setOutbox(com.ruanzhu.doorhandle.module.detection.service.detection.DetectionDispatchOutbox value){outbox=value;}
    private com.ruanzhu.doorhandle.module.detection.service.ReviewImageArchive reviewArchive;
    @org.springframework.beans.factory.annotation.Autowired
    public void setReviewArchive(com.ruanzhu.doorhandle.module.detection.service.ReviewImageArchive archive){reviewArchive=archive;}
    private com.ruanzhu.doorhandle.module.detection.service.ReviewAnnotations reviewAnnotations;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void setReviewAnnotations(com.ruanzhu.doorhandle.module.detection.service.ReviewAnnotations value){reviewAnnotations=value;}
    private void dispatch(DetectionTask task){
        dispatch(task,null,null,false);
    }
    private void dispatch(DetectionTask task,com.ruanzhu.doorhandle.contracts.agent.AgentActor actor,String requestId,boolean repeatedAttempt){
        if(stageLedger!=null)stageLedger.detection(task);
        var operator = actor == null ? assignmentActors.authenticated() : assignmentActors.current(actor.userId(), actor.username());
        if (stageLedger != null) stageLedger.recordDetector(task, operator.userId());
        String archive=UploadFolders.detection(operator.supervisor(),assignmentActors.employeeNumber(operator.userId()),
                task.getDetectionNumber());
        ossStorageService.ensureOwnerFolders(archive);
        task.setResultOssPrefix(repeatedAttempt ? UploadFolders.attempt(archive,task.getDispatchId()) : archive);
        if(detectionTaskMapper.updateById(task)!=1)throw new BusinessException("检测存储目录保存失败");
        if(outbox!=null){
            task.setStatus("QUEUED");task.setStage("QUEUED");
            if(detectionTaskMapper.updateById(task)!=1)throw new BusinessException("检测排队状态保存失败");
            if(stageLedger!=null)stageLedger.capture(task);
            if(actor==null)outbox.enqueue(buildCreatedEvent(task));else outbox.enqueue(buildCreatedEvent(task),actor,requestId);
            return;
        }
        if(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()){
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){
                @Override public void afterCommit(){detectionTaskDispatchService.dispatchTaskAsync(task.getTaskId());}
            });
        }else detectionTaskDispatchService.dispatchTaskAsync(task.getTaskId());
    }


    private static final Set<String> SUPPORTED_REVIEW_CONCLUSIONS = Set.of(
            "CONFIRMED_DEFECT", "FALSE_POSITIVE", "NORMAL_RELEASE", "NEEDS_RECHECK"
    );
    private static final Set<String> SUPPORTED_SEVERITY_LEVELS = Set.of("MINOR", "MAJOR", "CRITICAL");
    private static final Set<String> SUPPORTED_DISPOSITION_ACTIONS = Set.of(
            "RELEASE", "REWORK", "RECHECK", "HOLD", "SCRAP"
    );
    private static final Set<String> SUPPORTED_UPLOAD_IMAGE_CONTENT_TYPES = Set.of(
            "image/jpeg", "image/pjpeg", "image/png", "image/bmp", "image/x-ms-bmp",
            "image/webp", "image/gif", "image/tiff", "image/x-tiff", "application/octet-stream"
    );
    private static final Set<String> SUPPORTED_UPLOAD_IMAGE_EXTENSIONS = Set.of(
            ".jpg", ".jpeg", ".jfif", ".png", ".bmp", ".webp", ".gif", ".tif", ".tiff"
    );
    private static final Set<String> AFTER_UPLOAD = Set.of("UPLOADED", "QUEUED", "DETECTING", "RUNNING", "COMPLETED", "PARTIAL_FAILED");

    private final DetectionTaskMapper detectionTaskMapper;
    private final ModelInfoMapper modelInfoMapper;
    private final ModelService modelService;
    private final OssStorageService ossStorageService;
    private final OssProperties ossProperties;
    private final DetectionTaskDispatchService detectionTaskDispatchService;
    private final DetectionNotificationPort detectionNotificationPort;
    private final ObjectMapper objectMapper;
    private final DetectionTaskAccessPolicy accessPolicy;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private DetectionUploadMetadataStore uploadMetadata;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private DetectionUploadPipelineStore pipelineStore;

    @org.springframework.beans.factory.annotation.Autowired
    private com.ruanzhu.doorhandle.module.detection.service.DetectionUploadApproval uploadApproval;

    @org.springframework.beans.factory.annotation.Autowired
    private DetectionTraceQuery traceQuery;

    @Value("${detection.max-images-per-batch:2000}")
    private int maxImagesPerBatch;

    @Value("${detection.max-image-bytes:10485760}")
    private long maxImageBytes;

    public void registerFolder(String taskId, String prefix, List<String> keys, String creator) { registerFolder(taskId,prefix,keys,creator,null); }
    public void registerFolder(String taskId, String prefix, List<String> keys, String creator,String sourceUpload) {
        var model = resolveModelInfo(null);
        if (model == null) throw new BusinessException(409, "尚未配置默认检测模型");
        var task = new DetectionTask();
        task.setTaskId(taskId);
        task.setWorkflowUuid(UUID.randomUUID().toString());
        task.setTaskType("OSS_FOLDER");
        task.setStatus("READY");
        task.setStage("READY");
        task.setFlowStatus("PENDING_DETECTION");
        task.setReviewStatus("PENDING");
        task.setWorkOrderNo(buildWorkOrderNo());
        String[] parts = UploadFolders.originalDirectory(prefix).split("/");
        String name = parts[parts.length-1];
        if (parts.length > 2 && (name.equalsIgnoreCase("Original") || name.equalsIgnoreCase("originals"))) name = parts[parts.length-2];
        if (sourceUpload != null) {
            var source=detectionTaskMapper.selectOne(new LambdaQueryWrapper<DetectionTask>()
                    .select(DetectionTask::getImageFolderName,
                            DetectionTask::getCaptureDate,
                            DetectionTask::getRegion,
                            DetectionTask::getCollector,
                            DetectionTask::getDeviceName)
                    .eq(DetectionTask::getTaskId,sourceUpload));
            if (source!=null) {
                if (StringUtils.hasText(source.getImageFolderName())) name=source.getImageFolderName();
                if (StringUtils.hasText(source.getCaptureDate())) task.setCaptureDate(source.getCaptureDate());
                if (StringUtils.hasText(source.getRegion())) task.setRegion(source.getRegion());
                if (StringUtils.hasText(source.getCollector())) task.setCollector(source.getCollector());
                if (StringUtils.hasText(source.getDeviceName())) task.setDeviceName(source.getDeviceName());
            }
        }
        task.setImageFolderName(name.substring(0,Math.min(name.length(),128)));
        task.setSourceOssPrefix(prefix);
        task.setOriginalImageKeysJson(writeJson(keys));
        task.setTotalImages(keys.size());
        task.setProcessedImages(0);
        task.setSuccessfulImages(0);
        task.setFailedImages(0);
        task.setModelId(model.getModelId());
        task.setModelVersion(model.getVersion());
        task.setThreshold(BigDecimal.valueOf(.5));
        task.setCreatedBy(creator);
        task.setCreatedAt(LocalDateTime.now());
        task.setUpdatedAt(task.getCreatedAt());
        detectionTaskMapper.insert(task);
        if(stageLedger!=null){if(sourceUpload!=null)stageLedger.linkUpload(task,sourceUpload);stageLedger.detection(task);}
        if (identities != null) identities.recordCreation(task);
    }

    /** The board has locked the assignment and verified the employee before calling this method. */
    public void dispatchAssignedFolder(String taskId) {
        dispatchAssignedFolder(taskId, null, null, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    private com.ruanzhu.doorhandle.module.model.service.DetectionModelCalls modelCalls;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    public void dispatchAssignedFolder(String taskId, String callConfigId, Integer modelId, BigDecimal threshold) {
        var task = getTaskForSystemLocked(taskId);
        if (!"OSS_FOLDER".equals(task.getTaskType()) || !Set.of("READY","FAILED").contains(task.getStatus()))
            throw new BusinessException(409, "任务已启动，请刷新进度");
        if (DetectionQualityWorkflow.recheckRequired(task))throw new BusinessException(409, "请由复检员工或主管从待跟进入口重新检测");
        var call = modelCalls.invocation(callConfigId, modelId, threshold, task.getModelId(), task.getThreshold());
        if ("FAILED".equals(task.getStatus()) && (!java.util.Objects.equals(task.getModelId(), call.modelId())
                || !java.util.Objects.equals(task.getModelVersion(), call.version())
                || task.getThreshold() == null || task.getThreshold().compareTo(call.threshold()) != 0))
            throw new BusinessException(409, "重试需要沿用原检测参数");
        task.setModelId(call.modelId());
        task.setModelVersion(call.version());
        task.setThreshold(call.threshold());
        if ("FAILED".equals(task.getStatus())) {
            retryPreparedTask(task,null,null);
            return;
        }
        task.setDispatchId(UUID.randomUUID().toString());
        task.setFlowStatus("DETECTING");
        task.setProcessedImages(0);
        task.setSuccessfulImages(0);
        task.setFailedImages(0);
        task.setUpdatedAt(LocalDateTime.now());
        dispatch(task);
    }

    @Override
    @CacheEvict(cacheNames = {"detection-task", "dashboard", "model"}, allEntries = true)
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DETECTION",action="createTask")
    public CreateDetectionTaskResponse createTask(CreateDetectionTaskRequest request) {
        String taskType = StringUtils.hasText(request.getTaskType()) ? request.getTaskType().strip() : "BATCH";
        if ("SINGLE".equalsIgnoreCase(taskType)) {
            throw new BusinessException(400, "单图检测请使用单图预览入口 /api/image-detection/preview");
        }
        if (!"BATCH".equalsIgnoreCase(taskType)) {
            throw new BusinessException(400, "请从图片上传或文件夹派单入口创建");
        }
        if (!ossStorageService.isConfigured()) {
            throw new BusinessException("OSS 未配置，暂时无法创建云端检测任务");
        }
        if (request.getMetadata() != null && uploadMetadata == null) {
            throw new BusinessException(503, "上传元数据暂不可登记");
        }
        if (request.getFiles() == null || request.getFiles().isEmpty()) {
            throw new BusinessException("请至少选择一张图片");
        }
        validateUploadFiles(request.getFiles());

        DetectionCaptureInfo captureInfo = normalizeCaptureInfo(request.getCaptureInfo());
        detectionTaskMapper.requireCaptureDevice(captureInfo.getDeviceName());
        if (request.getMetadata() != null && request.getMetadata().images() != null) {
            request.getMetadata().images().stream().filter(Objects::nonNull)
                    .filter(image -> image.attributes() != null && image.attributes().containsKey("采集设备"))
                    .map(image -> image.attributes().get("采集设备")).distinct()
                    .filter(code -> !captureInfo.getDeviceName().equals(code))
                    .forEach(detectionTaskMapper::requireCaptureDevice);
        }
        ModelInfo modelInfo = resolveModelInfo(request.getModelId());
        LocalDateTime now = LocalDateTime.now();
        var uploader = diskUploader();
        String sessionId = request.getSessionId();
        if (StringUtils.hasText(sessionId)) detectionNotificationPort.requireOwnedSession(uploader.userId(), sessionId);
        String uploaderNumber = assignmentActors.employeeNumber(uploader.userId());
        if (!StringUtils.hasText(request.getCollectionNumber()))
            throw new BusinessException(400, "请选择这批硬盘图片对应的已完成采集派单");
        requireFolderDetails(request.getCaptureInfo(), captureInfo, request.getFiles().size());

        boolean deferPresign = Boolean.TRUE.equals(request.getDeferPresign());
        String expectedUploadNumber = TaskNumbers.uploadForCollection(request.getCollectionNumber());
        DetectionTask reusableDraft = null;
        if (deferPresign && expectedUploadNumber != null) {
            DetectionTask existing = detectionTaskMapper.selectBatchByUploadNumberForUpdate(expectedUploadNumber);
            if (existing != null
                    && "UPLOADING".equals(existing.getStatus())
                    && isOwnedByUploader(existing, uploader)) {
                stageLedger.verifyDraftCollection(request.getCollectionNumber(), expectedUploadNumber,
                        captureInfo.getCollector(), captureInfo.getDeviceName(), captureInfo.getRegion());
                reusableDraft = existing;
            }
        }

        boolean draftReused = reusableDraft != null;
        String taskId = draftReused ? reusableDraft.getTaskId() : buildTaskId();
        String uploadNumber = draftReused
                ? expectedUploadNumber
                : stageLedger.reserveForCollection(taskId, request.getCollectionNumber(),
                        captureInfo.getCollector(), captureInfo.getDeviceName(), captureInfo.getRegion());
        String uploadPrefix = UploadFolders.batch(uploader.supervisor(), uploaderNumber, uploadNumber);
        DetectionUploadPostPolicy postPolicy = null;
        if (!deferPresign) {
            ossStorageService.ensureOwnerFolders(uploadPrefix);
            postPolicy = buildUploadPostPolicy(uploadPrefix);
        }

        List<String> originalKeys = new ArrayList<>();
        List<DetectionUploadUrlItem> uploadUrls = new ArrayList<>();
        List<DetectionUploadPipelineStore.FileSpec> fileSpecs = new ArrayList<>(request.getFiles().size());
        var uniqueKeys = new java.util.HashSet<String>();
        String root = request.getMetadata() == null ? null : request.getMetadata().rootDirectory();
        for (int i = 0; i < request.getFiles().size(); i++) {
            DetectionUploadFileRequest file = request.getFiles().get(i);
            String relativeInPrefix = uploadImagePath(file, root);
            String objectKey = uploadPrefix + relativeInPrefix;
            if (objectKey.getBytes(StandardCharsets.UTF_8).length > 1023) {
                throw new BusinessException(400, "图片路径过长，请缩短文件名或目录名");
            }
            if (!uniqueKeys.add(objectKey)) {
                throw new BusinessException(400, "图片在本批次中的路径重复，请调整重名文件");
            }
            originalKeys.add(objectKey);
            fileSpecs.add(new DetectionUploadPipelineStore.FileSpec(
                    objectKey,
                    file.getFileName(),
                    StringUtils.hasText(file.getRelativePath()) ? file.getRelativePath() : relativeInPrefix,
                    file.getContentType(),
                    file.getFileSize()
            ));
            String putUrl = null;
            if (!deferPresign && postPolicy == null) {
                URL signedPut = ossStorageService.generatePutUrl(
                        objectKey,
                        file.getContentType(),
                        Duration.ofMinutes(ossProperties.getUploadUrlExpireMinutes())
                );
                putUrl = signedPut == null ? null : signedPut.toString();
            }
            uploadUrls.add(DetectionUploadUrlItem.builder()
                    .fileName(file.getFileName())
                    .objectKey(objectKey)
                    .putUrl(putUrl)
                    .build());
        }

        String manifestJson = writeJson(originalKeys);
        DetectionTask task;
        if (draftReused) {
            task = reusableDraft;
            task.setFlowStatus("UPLOADING");
            task.setStatus("UPLOADING");
            task.setStage("UPLOADING");
            task.setModelId(modelInfo != null ? modelInfo.getModelId() : null);
            task.setModelVersion(modelInfo != null ? modelInfo.getVersion() : null);
            task.setThreshold(request.getThreshold() == null ? BigDecimal.valueOf(0.5) : request.getThreshold());
            task.setCaptureDate(captureInfo.getCaptureDate());
            task.setRegion(captureInfo.getRegion());
            task.setCollector(captureInfo.getCollector());
            task.setDeviceName(captureInfo.getDeviceName());
            task.setTotalImages(request.getFiles().size());
            task.setProcessedImages(0);
            task.setSuccessfulImages(0);
            task.setFailedImages(0);
            task.setSourceOssPrefix(uploadPrefix);
            task.setOriginalImageKeysJson(manifestJson);
            task.setSessionId(StringUtils.hasText(sessionId) ? sessionId : null);
            task.setErrorMessage(null);
            task.setUpdatedAt(now);
            if (detectionTaskMapper.updateById(task) != 1) {
                throw new BusinessException(409, "上传草稿状态已变化，请刷新后重试");
            }
            stageLedger.capture(task);
        } else {
            String workflowUuid = UUID.randomUUID().toString();
            task = new DetectionTask();
            task.setTaskId(taskId);
            task.setVersion(0L);
            task.setWorkflowUuid(workflowUuid);
            task.setTaskType("BATCH");
            task.setBatchNo(buildBatchNo(captureInfo));
            task.setWorkOrderNo(buildWorkOrderNo());
            task.setFlowStatus("UPLOADING");
            task.setReviewStatus("PENDING");
            task.setStatus("UPLOADING");
            task.setStage("UPLOADING");
            task.setModelId(modelInfo != null ? modelInfo.getModelId() : null);
            task.setModelVersion(modelInfo != null ? modelInfo.getVersion() : null);
            task.setThreshold(request.getThreshold() == null ? BigDecimal.valueOf(0.5) : request.getThreshold());
            task.setCaptureDate(captureInfo.getCaptureDate());
            task.setRegion(captureInfo.getRegion());
            task.setCollector(captureInfo.getCollector());
            task.setDeviceName(captureInfo.getDeviceName());
            task.setImageFolderName(captureInfo.getImageFolderName());
            task.setTotalImages(request.getFiles().size());
            task.setProcessedImages(0);
            task.setSuccessfulImages(0);
            task.setFailedImages(0);
            task.setSourceOssPrefix(uploadPrefix);
            task.setOriginalImageKeysJson(manifestJson);
            task.setSessionId(StringUtils.hasText(sessionId) ? sessionId : null);
            task.bindCreator(uploader.userId(), uploader.username());
            task.setCreatedAt(now);
            task.setUpdatedAt(now);
            detectionTaskMapper.insert(task);
            stageLedger.upload(task);
            if (identities != null) identities.recordCreation(task);
            if (modelInfo != null && modelInfo.getModelId() != null) {
                modelService.incrementUsageStats(modelInfo.getModelId(), now);
            }
        }

        if (uploadMetadata != null) {
            var imagePaths = originalKeys.stream().map(key -> key.substring(uploadPrefix.length())).toList();
            if (request.getMetadata() == null) {
                uploadMetadata.save(taskId, captureInfo, imagePaths);
            } else {
                uploadMetadata.save(taskId, captureInfo, request.getFiles(), request.getMetadata(), imagePaths);
            }
        }
        String pipelineStage = deferPresign
                ? DetectionUploadPipelineStore.STAGE_DRAFT_CREATED
                : DetectionUploadPipelineStore.STAGE_PRESIGNED;
        if (pipelineStore != null) {
            pipelineStore.recordDraft(
                    taskId,
                    manifestJson,
                    fileSpecs,
                    postPolicy == null ? null : postPolicy.getExpireEpochSeconds(),
                    !deferPresign
            );
        }

        long resolvedVersion = task.getVersion() == null ? 0L : task.getVersion();
        return CreateDetectionTaskResponse.builder()
                .taskId(taskId)
                .taskNumber(task.displayNumber())
                .uploadNumber(task.getUploadNumber()).detectionNumber(task.getDetectionNumber()).verificationNumber(TaskNumbers.display(task.getVerificationNumber()))
                .version(Long.toString(resolvedVersion))
                .workflowUuid(task.getWorkflowUuid())
                .status(task.getStatus())
                .batchNo(task.getBatchNo())
                .workOrderNo(task.getWorkOrderNo())
                .flowStatus(task.getFlowStatus())
                .uploadPrefix(uploadPrefix)
                .pipelineStage(pipelineStage)
                .draftReused(draftReused)
                .captureInfo(captureInfo)
                .postPolicy(postPolicy)
                .uploadUrls(uploadUrls)
                .build();
    }

    private static boolean isOwnedByUploader(DetectionTask task, com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory.Identity uploader) {
        if (task == null || uploader == null) return false;
        if (task.getCreatedUserId() != null) {
            return task.getCreatedUserId().longValue() == uploader.userId();
        }
        return Objects.equals(task.getCreatedBy(), uploader.username());
    }

    private DetectionUploadPostPolicy buildUploadPostPolicy(String uploadPrefix) {
        int configuredMinutes = ossProperties == null || ossProperties.getUploadUrlExpireMinutes() == null
                ? 30
                : Math.max(ossProperties.getUploadUrlExpireMinutes(), 30);
        long maxBytes = maxImageBytes > 0 ? maxImageBytes : 26_214_400L;
        OssStorageService.PostPolicy issued = ossStorageService.generatePostPolicy(
                uploadPrefix,
                maxBytes,
                Duration.ofMinutes(configuredMinutes)
        );
        if (issued == null) return null;
        return DetectionUploadPostPolicy.builder()
                .host(issued.host())
                .proxyPath(issued.proxyPath())
                .dir(issued.dir())
                .accessKeyId(issued.accessKeyId())
                .policy(issued.policy())
                .signature(issued.signature())
                .successActionStatus(issued.successActionStatus())
                .expireEpochSeconds(issued.expireEpochSeconds())
                .maxFileBytes(issued.maxFileBytes())
                .build();
    }

    private com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory.Identity diskUploader() {
        var actor = assignmentActors.authenticated();
        if (!actor.supervisor()) assignmentActors.lockDetectionEmployee(actor.userId(), actor.username());
        return actor;
    }

    @Override
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DETECTION",action="presignUpload")
    public DetectionUploadPresignResponse presignUpload(String taskId, DetectionUploadPresignRequest request) {
        DetectionTask task = getTask(taskId);
        accessPolicy.assertCanMutate(task, SecurityContextHolder.getContext().getAuthentication());
        if (Set.of("BATCH", "BATCH_DIRECT").contains(task.getTaskType())) {
            diskUploader();
        }
        if (!"UPLOADING".equals(task.getStatus())) {
            throw new BusinessException(409, "批次当前状态无需申请预签名: " + task.getStatus());
        }
        if (!ossStorageService.isConfigured()) {
            throw new BusinessException(503, "OSS 未配置或暂不可用，请检查配置后重新申请预签名");
        }
        String uploadPrefix = task.getSourceOssPrefix();
        ossStorageService.ensureOwnerFolders(uploadPrefix);

        List<String> registered = readJsonList(task.getOriginalImageKeysJson());
        var registeredSet = new java.util.HashSet<>(registered);
        var pipelineSnapshot = pipelineStore == null ? null : pipelineStore.read(taskId, false);
        var specsByKey = pipelineSnapshot == null ? Map.<String, DetectionUploadPipelineStore.FileSpec>of() : pipelineSnapshot.filesByKey();

        DetectionUploadPostPolicy postPolicy = buildUploadPostPolicy(uploadPrefix);
        List<DetectionUploadUrlItem> uploadUrls = new ArrayList<>();

        if (request != null && request.getFiles() != null && !request.getFiles().isEmpty()) {
            validateUploadFiles(request.getFiles());
            var metadata = uploadMetadata == null ? null : uploadMetadata.read(taskId);
            String root = metadata == null ? null : metadata.document().path("rootDirectory").asText(null);
            for (DetectionUploadFileRequest file : request.getFiles()) {
                String objectKey = uploadPrefix + uploadImagePath(file, root);
                if (!registeredSet.contains(objectKey)) {
                    throw new BusinessException(409, "申请签名的图片必须属于草稿登记的原图清单");
                }
                uploadUrls.add(signSingleTarget(objectKey, file.getFileName(), file.getContentType(), postPolicy));
            }
        } else {
            List<String> targetKeys = (request != null && request.getObjectKeys() != null && !request.getObjectKeys().isEmpty())
                    ? request.getObjectKeys()
                    : registered;
            for (String objectKey : targetKeys) {
                if (!StringUtils.hasText(objectKey) || !registeredSet.contains(objectKey)) {
                    throw new BusinessException(409, "申请签名的对象不属于当前草稿清单");
                }
                var spec = specsByKey.get(objectKey);
                String fileName = spec != null && StringUtils.hasText(spec.fileName())
                        ? spec.fileName()
                        : objectKey.substring(objectKey.lastIndexOf('/') + 1);
                String contentType = spec != null && StringUtils.hasText(spec.contentType())
                        ? spec.contentType()
                        : inferImageContentType(fileName);
                uploadUrls.add(signSingleTarget(objectKey, fileName, contentType, postPolicy));
            }
        }

        if (pipelineStore != null) {
            pipelineStore.recordPresigned(taskId, task.getOriginalImageKeysJson(),
                    postPolicy == null ? null : postPolicy.getExpireEpochSeconds());
        }

        return DetectionUploadPresignResponse.builder()
                .taskId(taskId)
                .taskNumber(task.displayNumber())
                .uploadNumber(task.getUploadNumber())
                .version(task.getVersion() == null ? null : task.getVersion().toString())
                .uploadPrefix(uploadPrefix)
                .pipelineStage(DetectionUploadPipelineStore.STAGE_PRESIGNED)
                .postPolicy(postPolicy)
                .uploadUrls(uploadUrls)
                .build();
    }

    private DetectionUploadUrlItem signSingleTarget(String objectKey, String fileName, String contentType,
                                                    DetectionUploadPostPolicy postPolicy) {
        String putUrl = null;
        if (postPolicy == null) {
            URL signedPut = ossStorageService.generatePutUrl(
                    objectKey,
                    contentType,
                    Duration.ofMinutes(ossProperties.getUploadUrlExpireMinutes())
            );
            putUrl = signedPut == null ? null : signedPut.toString();
        }
        return DetectionUploadUrlItem.builder()
                .fileName(fileName)
                .objectKey(objectKey)
                .putUrl(putUrl)
                .build();
    }

    private static String inferImageContentType(String fileName) {
        if (fileName == null) return "image/jpeg";
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".bmp")) return "image/bmp";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".tif") || lower.endsWith(".tiff")) return "image/tiff";
        return "image/jpeg";
    }

    @Override
    public DetectionUploadContentCheckResponse verifyUploadContent(String taskId) {
        DetectionTask task = getTaskForSystemLocked(taskId);
        accessPolicy.assertCanMutate(task, SecurityContextHolder.getContext().getAuthentication());
        if (Set.of("BATCH", "BATCH_DIRECT").contains(task.getTaskType())) {
            diskUploader();
        }
        List<String> expectedKeys = readJsonList(task.getOriginalImageKeysJson());
        if ("UPLOADED".equals(task.getStatus())) {
            return DetectionUploadContentCheckResponse.builder()
                    .taskId(taskId)
                    .uploadNumber(task.getUploadNumber())
                    .pipelineStage(DetectionUploadPipelineStore.STAGE_COMPLETED)
                    .verified(true)
                    .expectedCount(expectedKeys.size())
                    .verifiedCount(expectedKeys.size())
                    .totalVerifiedBytes(0L)
                    .verifiedObjectKeys(expectedKeys)
                    .defectiveFiles(List.of())
                    .message("批次已完成内容确认与元数据落盘")
                    .build();
        }
        if (!"UPLOADING".equals(task.getStatus())) {
            throw new BusinessException(409, "当前批次状态不支持内容完整性确认: " + task.getStatus());
        }
        var snapshot = pipelineStore == null ? null : pipelineStore.read(taskId, true);
        var specsByKey = snapshot == null ? Map.<String, DetectionUploadPipelineStore.FileSpec>of() : snapshot.filesByKey();
        var report = uploadApproval.inspectManifestObjects(
                task.getSourceOssPrefix(), expectedKeys, specsByKey, maxImageBytes);
        String nextStage = report.verified()
                ? DetectionUploadPipelineStore.STAGE_CONTENT_VERIFIED
                : DetectionUploadPipelineStore.STAGE_INTEGRITY_FAILED;
        if (pipelineStore != null) {
            pipelineStore.recordVerification(
                    taskId,
                    task.getOriginalImageKeysJson(),
                    report.verified(),
                    report.totalVerifiedBytes(),
                    report.defectiveFiles(),
                    report.message()
            );
        }
        return DetectionUploadContentCheckResponse.builder()
                .taskId(taskId)
                .uploadNumber(task.getUploadNumber())
                .pipelineStage(nextStage)
                .verified(report.verified())
                .expectedCount(report.expectedCount())
                .verifiedCount(report.verifiedCount())
                .totalVerifiedBytes(report.totalVerifiedBytes())
                .missingCount(report.missingCount())
                .sizeMismatchCount(report.sizeMismatchCount())
                .invalidSizeCount(report.invalidSizeCount())
                .verifiedObjectKeys(report.verifiedObjectKeys())
                .defectiveFiles(report.defectiveFiles())
                .message(report.message())
                .build();
    }

    @Override
    @CacheEvict(cacheNames = {"detection-task", "dashboard", "model"}, allEntries = true)
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DETECTION",action="finalizeUpload")
    public DetectionTaskProgressResponse finalizeUpload(String taskId, DetectionUploadFinalizeRequest request) {
        DetectionTask task = getTaskForSystemLocked(taskId);
        accessPolicy.assertCanMutate(task, SecurityContextHolder.getContext().getAuthentication());
        if ("OSS_FOLDER".equals(task.getTaskType())) {
            throw new BusinessException(409, "请由受派员工从任务列表启动检测");
        }
        if (!Set.of("BATCH", "BATCH_DIRECT").contains(task.getTaskType())) {
            throw new BusinessException(400, "仅原图上传批次支持元数据后置落盘");
        }
        diskUploader();
        if ("UPLOADED".equals(task.getStatus())) {
            storeUploadMetadata(task);
            return buildProgressResponse(task, "批次已上传，请查看当前状态");
        }
        if (!"UPLOADING".equals(task.getStatus())) {
            throw new BusinessException(409, "此批次不支持重新确认上传");
        }

        List<String> expectedKeys = readJsonList(task.getOriginalImageKeysJson());
        if (request != null && request.getUploadedFiles() != null && !request.getUploadedFiles().isEmpty()) {
            var submitted = validateUploadedKeys(task, request.getUploadedFiles());
            if (submitted.size() != expectedKeys.size()
                    || !new java.util.HashSet<>(submitted).equals(new java.util.HashSet<>(expectedKeys))) {
                throw new BusinessException(409, "提交的文件清单与草稿登记的原图清单不一致");
            }
        }

        String manifestHash = DetectionUploadPipelineStore.sha256(task.getOriginalImageKeysJson());
        var snapshot = pipelineStore == null ? null : pipelineStore.read(taskId, true);
        boolean alreadyVerified = snapshot != null
                && DetectionUploadPipelineStore.STAGE_CONTENT_VERIFIED.equals(snapshot.stage())
                && manifestHash.equals(snapshot.manifestSha256());
        if (!alreadyVerified) {
            var specsByKey = snapshot == null ? Map.<String, DetectionUploadPipelineStore.FileSpec>of() : snapshot.filesByKey();
            var report = uploadApproval.inspectManifestObjects(
                    task.getSourceOssPrefix(), expectedKeys, specsByKey, maxImageBytes);
            if (!report.verified()) {
                throw new BusinessException(409, report.message());
            }
            if (pipelineStore != null) {
                pipelineStore.recordVerification(taskId, task.getOriginalImageKeysJson(), true,
                        report.totalVerifiedBytes(), List.of(), report.message());
            }
        }

        if (request != null && request.getMetadata() != null && uploadMetadata != null) {
            if (request.getMetadata().images() != null) {
                request.getMetadata().images().stream().filter(Objects::nonNull)
                        .filter(image -> image.attributes() != null && image.attributes().containsKey("采集设备"))
                        .map(image -> image.attributes().get("采集设备")).distinct()
                        .filter(code -> !Objects.equals(task.getDeviceName(), code))
                        .forEach(detectionTaskMapper::requireCaptureDevice);
            }
            uploadMetadata.supplementBeforeStore(taskId, request.getMetadata());
        }

        // 阶段 5：先完成 OSS metadata.json 落盘；若 OSS 写入瞬时失败则回滚，阶段 4 已提交的 CONTENT_VERIFIED 回执仍保留可直接重试阶段 5。
        storeUploadMetadata(task);

        boolean usable = uploadApproval.markVerifiedUploadComplete(taskId);
        stageLedger.confirmCollectionUpload(task);
        if (pipelineStore != null) {
            pipelineStore.recordCompleted(taskId, task.getOriginalImageKeysJson());
        }
        task.setStatus("UPLOADED");
        task.setStage("UPLOADED");
        task.setFlowStatus("PENDING_DETECTION");
        return buildProgressResponse(task, usable ? "批次已上传，可用于检测派单" : "批次已上传，请提交使用申请");
    }

    @Override
    @Transactional(readOnly = true)
    public DetectionUploadPipelineResponse getUploadPipeline(String taskId) {
        DetectionTask task = getTask(taskId);
        accessPolicy.assertCanMutate(task, SecurityContextHolder.getContext().getAuthentication());
        List<String> expectedKeys = readJsonList(task.getOriginalImageKeysJson());
        var snapshot = pipelineStore == null ? null : pipelineStore.read(taskId, false);
        if ("UPLOADED".equals(task.getStatus()) || AFTER_UPLOAD.contains(task.getStatus())) {
            return DetectionUploadPipelineResponse.builder()
                    .taskId(taskId)
                    .uploadNumber(task.getUploadNumber())
                    .status(task.getStatus())
                    .version(task.getVersion() == null ? null : task.getVersion().toString())
                    .uploadPrefix(task.getSourceOssPrefix())
                    .pipelineStage(DetectionUploadPipelineStore.STAGE_COMPLETED)
                    .totalImages(expectedKeys.size())
                    .verifiedCount(expectedKeys.size())
                    .verifiedObjectKeys(expectedKeys)
                    .defectiveFiles(List.of())
                    .build();
        }
        String stage = snapshot == null ? DetectionUploadPipelineStore.STAGE_DRAFT_CREATED : snapshot.stage();
        List<String> verifiedKeys = List.of();
        List<DetectionUploadDefectiveFile> defective = snapshot == null ? List.of() : snapshot.defectiveFiles();
        if ("UPLOADING".equals(task.getStatus()) && ossStorageService.isConfigured() && !expectedKeys.isEmpty()) {
            try {
                var specsByKey = snapshot == null ? Map.<String, DetectionUploadPipelineStore.FileSpec>of() : snapshot.filesByKey();
                var live = uploadApproval.inspectManifestObjects(
                        task.getSourceOssPrefix(), expectedKeys, specsByKey, maxImageBytes);
                verifiedKeys = live.verifiedObjectKeys();
            } catch (RuntimeException ignored) {
                // Keep stored pipeline snapshot even when OSS inspection is transiently unreachable.
            }
        }
        return DetectionUploadPipelineResponse.builder()
                .taskId(taskId)
                .uploadNumber(task.getUploadNumber())
                .status(task.getStatus())
                .version(task.getVersion() == null ? null : task.getVersion().toString())
                .uploadPrefix(task.getSourceOssPrefix())
                .pipelineStage(stage)
                .totalImages(expectedKeys.size())
                .verifiedCount(verifiedKeys.size())
                .verifiedObjectKeys(verifiedKeys)
                .defectiveFiles(defective)
                .lastError(snapshot == null ? null : snapshot.lastError())
                .expireEpochSeconds(snapshot == null ? null : snapshot.expireEpochSeconds())
                .build();
    }

    @Override
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DETECTION",action="resumeUpload")
    public ResumeUploadResponse resumeUpload(String taskId, ResumeUploadRequest request) {
        DetectionTask task = getTask(taskId);
        accessPolicy.assertCanMutate(task,SecurityContextHolder.getContext().getAuthentication());
        if ("BATCH".equals(task.getTaskType())) diskUploader();
        if (!"UPLOADING".equals(task.getStatus())) {
            throw new BusinessException("任务状态不支持续传，当前状态: " + task.getStatus());
        }

        String uploadPrefix = task.getSourceOssPrefix();
        validateUploadFiles(request.getFiles());
        var registered=readJsonList(task.getOriginalImageKeysJson());
        var metadata = uploadMetadata == null ? null : uploadMetadata.read(taskId);
        String root = metadata == null ? null : metadata.document().path("rootDirectory").asText(null);
        DetectionUploadPostPolicy postPolicy = buildUploadPostPolicy(uploadPrefix);
        List<DetectionUploadUrlItem> uploadUrls = new ArrayList<>();
        for (DetectionUploadFileRequest file : request.getFiles()) {
            String objectKey = uploadPrefix + uploadImagePath(file, root);
            if(!registered.contains(objectKey))throw new BusinessException(409,"续传图片必须属于登记时的原图清单");
            String putUrl = null;
            if (postPolicy == null) {
                URL signedPut = ossStorageService.generatePutUrl(
                        objectKey,
                        file.getContentType(),
                        Duration.ofMinutes(ossProperties.getUploadUrlExpireMinutes())
                );
                putUrl = signedPut == null ? null : signedPut.toString();
            }
            uploadUrls.add(DetectionUploadUrlItem.builder()
                    .fileName(file.getFileName())
                    .objectKey(objectKey)
                    .putUrl(putUrl)
                    .build());
        }

        return ResumeUploadResponse.builder()
                .taskId(taskId)
                .taskNumber(task.displayNumber())
                .uploadNumber(task.getUploadNumber()).detectionNumber(task.getDetectionNumber()).verificationNumber(TaskNumbers.display(task.getVerificationNumber()))
                .version(task.getVersion() == null ? null : task.getVersion().toString())
                .postPolicy(postPolicy)
                .uploadUrls(uploadUrls)
                .build();
    }

    @Override
    @CacheEvict(cacheNames = {"detection-task", "dashboard", "model"}, allEntries = true)
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DETECTION",action="confirmUploaded")
    public DetectionTaskProgressResponse confirmUploaded(String taskId, DetectionTaskUploadedRequest request) {
        DetectionTask task = getTaskForSystemLocked(taskId);
        accessPolicy.assertCanMutate(task,SecurityContextHolder.getContext().getAuthentication());
        if ("OSS_FOLDER".equals(task.getTaskType())) throw new BusinessException(409, "请由受派员工从任务列表启动检测");
        if (Set.of("BATCH","BATCH_DIRECT").contains(task.getTaskType())) {
            diskUploader();
            if ("UPLOADED".equals(task.getStatus())) return buildProgressResponse(task,"批次已上传，请查看当前状态");
            if (!"UPLOADING".equals(task.getStatus())) throw new BusinessException(409,"此批次不支持重新确认上传");
            if(request==null || request.getUploadedFiles()==null || request.getUploadedFiles().isEmpty())throw new BusinessException(400,"上传文件不能为空");
            var keys=validateUploadedKeys(task,request.getUploadedFiles());
            boolean usable=uploadApproval.completeUpload(taskId,keys,maxImageBytes);
            stageLedger.confirmCollectionUpload(task);
            storeUploadMetadata(task);
            task.setStatus("UPLOADED");task.setStage("UPLOADED");task.setFlowStatus("PENDING_DETECTION");
            return buildProgressResponse(task,usable?"批次已上传，可用于检测派单":"批次已上传，请提交使用申请");
        }
        if (!Set.of("UPLOADING", "FAILED").contains(task.getStatus())) {
            if (AFTER_UPLOAD.contains(task.getStatus())) storeUploadMetadata(task);
            return buildProgressResponse(task, "任务已进入检测阶段");
        }
        if (request == null || request.getUploadedFiles() == null || request.getUploadedFiles().isEmpty()) {
            throw new BusinessException("上传文件不能为空");
        }
        List<String> uploadedKeys = validateUploadedKeys(task, request.getUploadedFiles());
        String uploadedKeysJson = writeJson(uploadedKeys);
        Integer modelId = request.getModelId() != null ? request.getModelId() : task.getModelId();
        ModelInfo modelInfo = resolveModelInfo(modelId);
        String modelVersion = modelInfo != null ? modelInfo.getVersion() : null;
        BigDecimal threshold = request.getThreshold() == null ? task.getThreshold() : request.getThreshold();
        String dispatchId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();

        boolean repeatedAttempt="FAILED".equals(task.getStatus());
        DetectionTask claim = new DetectionTask();
        claim.setTaskId(taskId);
        claim.setOriginalImageKeysJson(uploadedKeysJson);
        claim.setModelId(modelId);
        claim.setModelVersion(modelVersion);
        claim.setThreshold(threshold);
        claim.setTotalImages(uploadedKeys.size());
        claim.setDispatchId(dispatchId);
        claim.setUpdatedAt(now);
        if (detectionTaskMapper.claimUploaded(claim) != 1) {
            return buildProgressResponse(getTask(taskId), "任务已进入检测阶段");
        }

        storeUploadMetadata(task);

        task.setOriginalImageKeysJson(uploadedKeysJson);
        task.setModelId(modelId);
        task.setModelVersion(modelVersion);
        task.setThreshold(threshold);
        task.setTotalImages(uploadedKeys.size());
        task.setStatus("UPLOADED");
        task.setStage("UPLOADED");
        task.setFlowStatus("PENDING_DETECTION");
        task.setDispatchId(dispatchId);
        task.setLastFinishedEventId(null);
        task.setErrorMessage(null);
        task.setUpdatedAt(now);

        dispatch(task,null,null,repeatedAttempt);
        return buildProgressResponse(task, "原图上传完成，已开始提交远程检测任务");
    }

    private void storeUploadMetadata(DetectionTask task) {
        if (uploadMetadata != null) {
            uploadMetadata.storeInOss(task.getTaskId(), task.getSourceOssPrefix());
        }
    }

    @Override
    public DetectionTaskProgressResponse getTaskProgress(String taskId) {
        DetectionTask task = getTask(taskId);
        var response=buildProgressResponse(task, null);
        String number=TaskNumbers.normalize(taskId);
        if(number!=null) {
            response.setTaskNumber(number);
            response.setFolderName(number);
            response.setImageFolderName(number);
        }
        return response;
    }

    @Override
    public DetectionTaskResultResponse getTaskResult(String taskId) {
        DetectionTask task = getTask(taskId);
        List<String> previewKeys = readJsonList(task.getPreviewImageKeysJson());
        List<String> originalKeys = readJsonList(task.getOriginalImageKeysJson());
        Map<String, String> originalByName = originalKeys.stream().collect(Collectors.toMap(
                this::extractFileName,
                key -> key,
                (left, right) -> "",
                LinkedHashMap::new
        ));

        List<DetectionPreviewImage> previewImages = previewKeys.stream()
                .limit(9)
                .map(key -> {
                    String imageName = extractFileName(key);
                    String originalKey = originalByName.get(imageName);
                    return DetectionPreviewImage.builder()
                            .imageName(imageName)
                            .originalKey(originalKey)
                            .annotatedUrl(signUrl(key))
                            .originalUrl(signUrl(originalKey))
                            .build();
                })
                .toList();

        return DetectionTaskResultResponse.builder()
                .historicalSelfReview(isHistoricalSelfReview(task))
                .taskId(task.getTaskId())
                .taskNumber(task.displayNumber())
                .uploadNumber(task.getUploadNumber()).detectionNumber(task.getDetectionNumber()).verificationNumber(TaskNumbers.display(task.getVerificationNumber()))
                .status(task.getStatus())
                .batchNo(task.getBatchNo())
                .workOrderNo(task.getWorkOrderNo())
                .flowStatus(task.getFlowStatus())
                .qualityActions(qualityActionsForCurrentActor(task))
                .qualityStation(InspectionTerms.reviewStation(task.getQualityStation()))
                .assignee(task.getAssignee())
                .claimCandidateUserIds(currentClaimCandidates(task))
                .claimReadOnly(accessPolicy.readOnlyCandidate(task))
                .assignmentRemark(task.getAssignmentRemark())
                .assignmentRevision(assignmentRevision(task))
                .assignedAt(formatDateTime(task.getAssignedAt()))
                .dueAt(formatDateTime(task.getDueAt()))
                .captureInfo(buildCaptureInfo(task))
                .totalImages(defaultInt(task.getTotalImages()))
                .successfulImages(defaultInt(task.getSuccessfulImages()))
                .failedImages(defaultInt(task.getFailedImages()))
                .statistics(readJsonMap(task.getStatisticsJson()))
                .defectEvidence(readJsonMapList(task.getDefectEvidenceJson()))
                .defectCount(defaultInt(task.getDefectCount()))
                .primaryDefectType(task.getPrimaryDefectType())
                .maxDefectSeverity(task.getMaxDefectSeverity())
                .previewImages(previewImages)
                .resultJsonUrl(signUrl(task.getResultJsonOssKey()))
                .sourceOssPrefix(task.getSourceOssPrefix())
                .resultOssPrefix(task.getResultOssPrefix())
                .detectionStartedAt(formatDateTime(task.getStartedAt()))
                .detectionFinishedAt(formatDateTime(task.getFinishedAt()))
                .errorMessage(task.getErrorMessage())
                .reviewStatus(task.getReviewStatus())
                .reviewConclusion(task.getReviewConclusion())
                .severityLevel(task.getSeverityLevel())
                .confirmedDefectCount(defaultInt(task.getConfirmedDefectCount()))
                .falsePositiveCount(defaultInt(task.getFalsePositiveCount()))
                .reviewRemark(task.getReviewRemark())
                .reviewer(task.getReviewer())
                .reviewedAt(formatDateTime(task.getReviewedAt()))
                .dispositionStatus(task.getDispositionStatus())
                .dispositionAction(task.getDispositionAction())
                .dispositionRemark(task.getDispositionRemark())
                .dispositionOperator(task.getDispositionOperator())
                .disposedAt(formatDateTime(task.getDisposedAt()))
                .recheckRequired(Boolean.TRUE.equals(task.getRecheckRequired()))
                .reworkResult(task.getReworkResult())
                .reworkOperator(task.getReworkOperator())
                .reworkRemark(task.getReworkRemark())
                .reworkCompletedAt(formatDateTime(task.getReworkCompletedAt()))
                .build();
    }

    @Override
    public DetectionTaskTraceResponse getTaskTrace(String taskId) {
        DetectionTask task = getTask(taskId);
        var response=buildTraceResponse(task);
        String number=TaskNumbers.normalize(taskId);
        if(number!=null) {
            response.setTaskNumber(number);
            response.setImageFolderName(number);
        }
        return response;
    }

    @Override
    public java.util.Map<String, Object> getQualityReport(String taskId) {
        DetectionTask task = getTask(taskId);
        List<DetectionTraceImage> originalImages = buildTraceImages(readJsonList(task.getOriginalImageKeysJson()));
        List<DetectionTraceImage> previewImages = buildTraceImages(readJsonList(task.getPreviewImageKeysJson()));
        var reviewArchive = resolveReviewArchive(task);
        List<DetectionTraceImage> reviewImages = reviewArchive == null
                ? Collections.emptyList()
                : buildTraceImages(reviewArchive.imageKeys());

        java.util.Map<String, Object> report = new LinkedHashMap<>();
        report.put("reportType", "QUALITY_INSPECTION_REPORT");
        report.put("taskId", task.getTaskId());
        report.put("taskNumber",task.displayNumber());
        report.put("uploadNumber",task.getUploadNumber());report.put("detectionNumber",task.getDetectionNumber());report.put("verificationNumber",TaskNumbers.display(task.getVerificationNumber()));
        report.put("workflowUuid", task.getWorkflowUuid());
        report.put("batchNo", task.getBatchNo());
        report.put("workOrderNo", task.getWorkOrderNo());
        report.put("status", task.getStatus());
        report.put("flowStatus", task.getFlowStatus());
        report.put("generatedAt", formatDateTime(LocalDateTime.now()));
        report.put("capture", buildReportCaptureSection(task));
        report.put("model", buildReportModelSection(task));
        report.put("inspection", buildReportInspectionSection(task));
        report.put("assignment", buildReportAssignmentSection(task));
        report.put("review", buildReportReviewSection(task, reviewArchive));
        report.put("disposition", buildReportDispositionSection(task));
        report.put("rework", buildReportReworkSection(task));
        report.put("evidence", buildReportEvidenceSection(task, originalImages, previewImages, reviewArchive, reviewImages));
        report.put("timeline", buildTraceTimeline(task));
        return report;
    }

    private com.ruanzhu.doorhandle.module.detection.service.TaskStageLedger.ReviewArchiveRef resolveReviewArchive(DetectionTask task) {
        if (task != null && StringUtils.hasText(task.getReviewAnnotationsJson())) {
            try {
                var archive = objectMapper.readTree(task.getReviewAnnotationsJson()).path("archive");
                if (archive.isObject()) {
                    String rawPrefix = archive.path("prefix").asText("").trim();
                    String prefix = rawPrefix.isEmpty() ? null : (rawPrefix.endsWith("/") ? rawPrefix : rawPrefix + "/");
                    String rawMeta = archive.path("metadataKey").asText("").trim();
                    String metadataKey = !rawMeta.isEmpty() ? rawMeta : (prefix != null ? prefix + "metadata.json" : null);
                    List<String> imageKeys = new ArrayList<>();
                    for (var node : archive.path("imageKeys")) {
                        if (node.isTextual() && StringUtils.hasText(node.asText())) {
                            imageKeys.add(node.asText().trim());
                        }
                    }
                    if (StringUtils.hasText(prefix) || StringUtils.hasText(metadataKey) || !imageKeys.isEmpty()) {
                        return new com.ruanzhu.doorhandle.module.detection.service.TaskStageLedger.ReviewArchiveRef(
                                prefix, metadataKey, List.copyOf(imageKeys));
                    }
                }
            } catch (JsonProcessingException ex) {
                log.warn("解析复检存储 JSON 失败: taskId={}", task.getTaskId(), ex);
            }
        }
        return stageLedger == null ? null : stageLedger.reviewArchive(task);
    }

    private DetectionTaskTraceResponse buildTraceResponse(DetectionTask task) {
        List<DetectionTraceImage> originalImages = buildTraceImages(readJsonList(task.getOriginalImageKeysJson()));
        List<DetectionTraceImage> previewImages = buildTraceImages(readJsonList(task.getPreviewImageKeysJson()));
        var reviewArchive = resolveReviewArchive(task);
        List<DetectionTraceImage> reviewImages = reviewArchive == null
                ? Collections.emptyList()
                : buildTraceImages(reviewArchive.imageKeys());

        return DetectionTaskTraceResponse.builder()
                .historicalSelfReview(isHistoricalSelfReview(task))
                .collectionNumber(task.getUploadNumber() == null ? null : com.ruanzhu.doorhandle.contracts.agent.TaskNumbers.collectionForUpload(task.getUploadNumber()))
                .stageHistory(stageLedger==null?List.of():stageLedger.history(task))
                .taskId(task.getTaskId())
                .taskNumber(task.displayNumber())
                .uploadNumber(task.getUploadNumber()).detectionNumber(task.getDetectionNumber()).verificationNumber(TaskNumbers.display(task.getVerificationNumber()))
                .version(task.getVersion() == null ? null : task.getVersion().toString())
                .workflowUuid(task.getWorkflowUuid())
                .batchNo(task.getBatchNo())
                .workOrderNo(task.getWorkOrderNo())
                .flowStatus(task.getFlowStatus())
                .qualityStation(InspectionTerms.reviewStation(task.getQualityStation()))
                .assignee(task.getAssignee())
                .claimCandidateUserIds(currentClaimCandidates(task))
                .claimReadOnly(accessPolicy.readOnlyCandidate(task))
                .assignmentRemark(task.getAssignmentRemark())
                .assignmentRevision(assignmentRevision(task))
                .assignedAt(formatDateTime(task.getAssignedAt()))
                .dueAt(formatDateTime(task.getDueAt()))
                .status(task.getStatus())
                .captureDate(task.getCaptureDate())
                .region(RegisteredRegionNames.lookup(task.getRegion()))
                .collector(task.getCollector())
                .deviceName(task.getDeviceName())
                .imageFolderName(task.folderNumberOrName())
                .modelId(task.getModelId())
                .modelVersion(resolveDisplayModelName(task))
                .threshold(task.getThreshold())
                .totalImages(defaultInt(task.getTotalImages()))
                .successfulImages(defaultInt(task.getSuccessfulImages()))
                .failedImages(defaultInt(task.getFailedImages()))
                .sourceOssPrefix(task.getSourceOssPrefix())
                .resultOssPrefix(task.getResultOssPrefix())
                .resultJsonKey(task.getResultJsonOssKey())
                .resultJsonUrl(signUrl(task.getResultJsonOssKey()))
                .reviewOssPrefix(reviewArchive == null ? null : reviewArchive.prefix())
                .reviewJsonKey(reviewArchive == null ? null : reviewArchive.metadataKey())
                .reviewJsonUrl(reviewArchive == null ? null : signUrl(reviewArchive.metadataKey()))
                .originalImages(originalImages)
                .previewImages(previewImages)
                .reviewImages(reviewImages)
                .statistics(readJsonMap(task.getStatisticsJson()))
                .defectEvidence(readJsonMapList(task.getDefectEvidenceJson()))
                .defectCount(defaultInt(task.getDefectCount()))
                .primaryDefectType(task.getPrimaryDefectType())
                .maxDefectSeverity(task.getMaxDefectSeverity())
                .reviewStatus(task.getReviewStatus())
                .reviewConclusion(task.getReviewConclusion())
                .severityLevel(task.getSeverityLevel())
                .confirmedDefectCount(defaultInt(task.getConfirmedDefectCount()))
                .falsePositiveCount(defaultInt(task.getFalsePositiveCount()))
                .reviewRemark(task.getReviewRemark())
                .reviewer(task.getReviewer())
                .reviewedAt(formatDateTime(task.getReviewedAt()))
                .reviewCorrections(reviewAnnotations == null ? null : reviewAnnotations.summarizeCorrections(task))
                .dispositionStatus(task.getDispositionStatus())
                .dispositionAction(task.getDispositionAction())
                .dispositionRemark(task.getDispositionRemark())
                .dispositionOperator(task.getDispositionOperator())
                .disposedAt(formatDateTime(task.getDisposedAt()))
                .recheckRequired(Boolean.TRUE.equals(task.getRecheckRequired()))
                .reworkResult(task.getReworkResult())
                .reworkOperator(task.getReworkOperator())
                .reworkRemark(task.getReworkRemark())
                .reworkCompletedAt(formatDateTime(task.getReworkCompletedAt()))
                .timeline(buildTraceTimeline(task))
                .build();
    }

    private static final Set<String> LIST_EXCLUDED_COLUMNS = Set.of(
            "preview_image_keys_json", "review_annotations_json", "statistics_json", "defect_evidence_json");

    private static void applyListProjection(LambdaQueryWrapper<DetectionTask> wrapper) {
        if (com.baomidou.mybatisplus.core.metadata.TableInfoHelper.getTableInfo(DetectionTask.class) != null) {
            wrapper.select(DetectionTask.class, info -> !LIST_EXCLUDED_COLUMNS.contains(info.getColumn()));
        }
    }

    @Override
    public java.util.Map<String, Object> listTasks(int page, int size, String keyword, String status,
                                                    String collector, String deviceName, String region, boolean businessOnly,
                                                    boolean completedResults, String reviewStage) {
        var taskPage = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<DetectionTask>(page, size);
        // Count the same scoped rows directly. Rewriting MySQL JSON, CASE and lineage predicates can time out in JSqlParser.
        taskPage.setOptimizeCountSql(!StringUtils.hasText(keyword) && !StringUtils.hasText(reviewStage));
        LambdaQueryWrapper<DetectionTask> wrapper = new LambdaQueryWrapper<DetectionTask>()
                .orderByDesc(DetectionTask::getCreatedAt, DetectionTask::getId);
        applyListProjection(wrapper);
        if (completedResults) {
            var scope = DashboardScope.ACCOUNT.forCompletedResults(accessPolicy, "detection_task.");
            var parameters = new ArrayList<>();
            String predicate = scope.predicate();
            for (var parameter : scope.parameters().entrySet()) {
                predicate = predicate.replaceAll(":" + parameter.getKey() + "\\b", "{" + parameters.size() + "}");
                parameters.add(parameter.getValue());
            }
            wrapper.in(DetectionTask::getStatus, "COMPLETED", "PARTIAL_FAILED").apply(predicate, parameters.toArray());
        } else {
            applyOwnerFilter(wrapper);
            if (businessOnly) wrapper.apply(BusinessDetectionTasks.FILTER);
        }

        // 关键字搜索：任务ID、文件夹名、批次号或工单号
        String taskNumber = TaskNumbers.normalize(keyword);
        if (taskNumber != null) {
            String legacyVerification = TaskNumbers.legacyVerification(taskNumber);
            wrapper.and(w -> {
                w.eq(DetectionTask::getUploadNumber, taskNumber)
                        .or().eq(DetectionTask::getDetectionNumber, taskNumber)
                        .or().eq(DetectionTask::getVerificationNumber, taskNumber)
                        .or().apply("id IN (SELECT owner_id FROM runtime_state WHERE namespace='BATCH_STAGE' AND scope_key={0})", taskNumber);
                if (legacyVerification != null) {
                    w.or().eq(DetectionTask::getVerificationNumber, legacyVerification)
                            .or().apply("id IN (SELECT owner_id FROM runtime_state WHERE namespace='BATCH_STAGE' AND scope_key={0})", legacyVerification);
                }
                if (taskNumber.startsWith("SC-")) {
                    w.or().apply(BusinessDetectionTasks.formalTaskForBatchNumber("detection_task."), taskNumber);
                }
            });
        } else if (org.springframework.util.StringUtils.hasText(keyword)) {
            wrapper.and(w -> w
                    .like(DetectionTask::getTaskId, keyword)
                    .or()
                    .like(DetectionTask::getImageFolderName, keyword)
                    .or().apply("EXISTS (SELECT 1 FROM runtime_state original WHERE original.namespace='ORIGINAL_BATCH_REFERENCE' AND original.owner_id=detection_task.id AND original.scope_key='SOURCE' AND (LOCATE({0},original.payload_json->>'$.batchNo')>0 OR LOCATE({0},original.payload_json->>'$.folder')>0))",keyword)
                    .or()
                    .like(DetectionTask::getBatchNo, keyword)
                    .or()
                    .like(DetectionTask::getWorkOrderNo, keyword)
                    .or().apply(BusinessDetectionTasks.formalTaskForBatchNumber("detection_task."), keyword));
        }

        // 状态过滤
        if (org.springframework.util.StringUtils.hasText(status)) {
            wrapper.eq(DetectionTask::getStatus, status.toUpperCase());
        }

        // 复用全站 5 个检测生命周期阶段过滤（待初次检测 / 初次检测中 / 初次检测完成 / 复检中 / 复检完成），兼容历史阶段参数
        if (org.springframework.util.StringUtils.hasText(reviewStage)) {
            String normalizedStage = DetectionTaskLifecyclePhases.normalizeRecordStage(reviewStage);
            if (normalizedStage == null) {
                throw new BusinessException(400, "不支持的记录阶段筛选: " + reviewStage);
            }
            wrapper.apply("(" + DetectionTaskLifecyclePhases.boardPhaseSql("detection_task.", true) + ") = {0}",
                    normalizedStage);
        }

        // 采集人过滤
        if (org.springframework.util.StringUtils.hasText(collector)) {
            wrapper.like(DetectionTask::getCollector, collector);
        }

        // 设备名过滤
        if (org.springframework.util.StringUtils.hasText(deviceName)) {
            wrapper.like(DetectionTask::getDeviceName, deviceName);
        }

        // 地区过滤
        if (org.springframework.util.StringUtils.hasText(region)) {
            String city = requireCollectionCity(region);
            wrapper.in(DetectionTask::getRegion, city, city.substring(0, city.length() - 1));
        }

        detectionTaskMapper.selectPage(taskPage, wrapper);
        var tasks = taskPage.getRecords();
        var selfReviews = historicalSelfReviewNumbers(tasks);
        var records = tasks.stream().map(task -> buildProgressResponse(task, null, selfReviews)).toList();

        java.util.Map<String, Object> result = new java.util.HashMap<>();
        result.put("records", records);
        result.put("total", taskPage.getTotal());
        return result;
    }

    @Override
    public java.util.Map<String, Object> listQualityQueue(String queue, int page, int size) {
        String normalizedQueue = normalizeQualityQueue(queue);
        com.baomidou.mybatisplus.core.metadata.IPage<DetectionTask> taskPage = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(page, size);
        LambdaQueryWrapper<DetectionTask> wrapper = new LambdaQueryWrapper<DetectionTask>()
                .orderByDesc(DetectionTask::getUpdatedAt)
                .orderByDesc(DetectionTask::getCreatedAt)
                .orderByDesc(DetectionTask::getId);
        applyListProjection(wrapper);
        applyOwnerFilter(wrapper);
        wrapper.apply(BusinessDetectionTasks.FILTER);
        wrapper.apply(BusinessDetectionTasks.verificationTaskFilter("detection_task."));
        applyQualityQueueFilter(wrapper, normalizedQueue);

        detectionTaskMapper.selectPage(taskPage, wrapper);
        var tasks = taskPage.getRecords();
        var selfReviews = historicalSelfReviewNumbers(tasks);
        var records = tasks.stream().map(task -> buildProgressResponse(task, null, selfReviews)).toList();

        java.util.Map<String, Object> result = new java.util.HashMap<>();
        result.put("queue", normalizedQueue);
        result.put("records", records);
        result.put("total", taskPage.getTotal());
        return result;
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> getBatchTraceReport(String batchNo, int page, int size) {
        return buildTraceReport(true, batchNo, page, size);
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> getWorkOrderTraceReport(String workOrderNo, int page, int size) {
        return buildTraceReport(false, workOrderNo, page, size);
    }

    private Map<String, Object> buildTraceReport(boolean batch, String reference, int page, int size) {
        if (!StringUtils.hasText(reference)) {
            throw new BusinessException(batch ? "批次号不能为空" : "工单号不能为空");
        }
        if (page < 1 || size < 1 || size > 100) throw new BusinessException(400, "请输入有效的追溯页码和每页条数");
        String normalized = reference.trim();
        var snapshot = traceQuery.read(batch, normalized, page, size);
        var rows = snapshot.summaryRows();
        if (rows.isEmpty()) {
            throw new BusinessException(404, (batch ? "批次不存在: " : "工单不存在: ") + normalized);
        }

        var tasks = rows.stream().map(DetectionTraceQuery.Row::task).toList();
        var effective = batch ? effectiveBatchTraceTasks(rows) : tasks;
        var summary = batch ? buildBatchSummary(tasks, rows.stream().filter(row -> row.sourceTaskId() == null)
                .findFirst().orElse(rows.get(0)).task()) : buildWorkOrderSummary(tasks);
        summary.put("formalTaskCount", rows.stream().filter(row -> "FORMAL_TASK".equals(row.traceRole())).count());
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("reportType", batch ? "BATCH_TRACE_REPORT" : "WORK_ORDER_TRACE_REPORT");
        report.put(batch ? "batchNo" : "workOrderNo", normalized);
        report.put("generatedAt", formatDateTime(LocalDateTime.now()));
        report.put("page", page);
        report.put("size", size);
        report.put("total", tasks.size());
        report.put("summary", summary);
        report.put("inspection", buildBatchInspection(effective));
        report.put("quality", buildBatchQuality(effective));
        report.put("distribution", buildBatchDistribution(effective));
        report.put("timeRange", buildBatchTimeRange(tasks));
        var selfReviews = historicalSelfReviewNumbers(snapshot.pageRows().stream().map(DetectionTraceQuery.Row::task).toList());
        report.put("records", snapshot.pageRows().stream().map(row -> {
            var progress = buildProgressResponse(row.task(), null, selfReviews);
            progress.setTraceRole(row.traceRole());
            progress.setSourceTaskId(row.sourceTaskId());
            return progress;
        }).toList());
        return report;
    }

    private List<DetectionTask> effectiveBatchTraceTasks(List<DetectionTraceQuery.Row> rows) {
        Map<String, DetectionTask> currentFormalTasks = new LinkedHashMap<>();
        for (var row : rows) {
            if (row.sourceTaskId() != null) currentFormalTasks.put(row.sourceTaskId(), row.task());
        }
        var results = rows.stream().filter(row -> row.sourceTaskId() == null
                        && !currentFormalTasks.containsKey(row.task().getTaskId()))
                .map(DetectionTraceQuery.Row::task).collect(Collectors.toCollection(ArrayList::new));
        results.addAll(currentFormalTasks.values());
        return results;
    }

    @Override
    @CacheEvict(cacheNames = {"detection-task", "dashboard"}, allEntries = true)
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DETECTION",action="advanceTaskFlow",supervisorOnly=true)
    public DetectionTaskProgressResponse advanceTaskFlow(String taskId, String targetFlowStatus) {
        if (!accessPolicy.isAdmin(SecurityContextHolder.getContext().getAuthentication())) {
            throw new BusinessException(403, "仅主管可以完结任务");
        }
        DetectionTask task = getTaskForQualityMutation(taskId);
        String normalizedTarget = normalizeFlowStatus(targetFlowStatus);
        DetectionQualityWorkflow.assertGenericTransition(task, normalizedTarget);
        if (normalizedTarget.equals(task.getFlowStatus())) {
            return buildProgressResponse(task, "任务已经完成，未再次变更");
        }

        task.setFlowStatus(normalizedTarget);
        task.setUpdatedAt(LocalDateTime.now());
        detectionTaskMapper.updateById(task);
        saveIdentity(task);
        return buildProgressResponse(task, "任务已流转到 " + normalizedTarget);
    }

    @Override
    @CacheEvict(cacheNames = {"detection-task", "dashboard"}, allEntries = true)
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DETECTION",action="assignQualityTask",supervisorOnly=true)
    public DetectionTaskProgressResponse assignQualityTask(String taskId, DetectionTaskAssignmentRequest request) {
        if(!assignmentWrites)throw new BusinessException(503,"当前兼容模式暂停复检派单，请保留草稿并查询已有结果");
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        var query=new LambdaQueryWrapper<DetectionTask>().eq(DetectionTask::getTaskId,taskId);
        accessPolicy.applyScope(query,authentication);query.last("FOR UPDATE");
        DetectionTask task=detectionTaskMapper.selectOne(query);
        if(task==null)throw new BusinessException("任务不存在或无访问权限");
        var operator=assignmentActors.authenticated();
        assignmentUsers.assertSupervisor(new com.ruanzhu.doorhandle.contracts.agent.AgentActor(operator.userId(),operator.username(),operator.supervisor()?com.ruanzhu.doorhandle.contracts.agent.AgentActor.Role.SUPERVISOR:com.ruanzhu.doorhandle.contracts.agent.AgentActor.Role.INSPECTOR));
        String nextFlow = DetectionQualityWorkflow.assignedFlow(task);
        if (request == null || !StringUtils.hasText(request.getAssignee())) {
            throw new BusinessException("请选择复检员工");
        }
        var recipient=assignmentUsers.detectionOperator(request.getAssignee().trim());
        verification.check(taskId, recipient.userId());
        var identity=identities==null?null:identities.assignmentIdentity(taskId);
        if(identity!=null && (request.getAssigneeUserId()==null||request.getAssigneeRevision()==null||request.getExpectedAssignmentRevision()==null))
            throw new BusinessException(409,"分派需要已核对的账号和任务版本，请刷新后重新选择复检员工");
        if(request.getExpectedAssignmentRevision()!=null && (identity==null||!Objects.equals(request.getExpectedAssignmentRevision(),identity.revision())))
            throw new BusinessException(409,"分派版本已变化，请刷新任务后重新确认");
        if((request.getAssigneeUserId()!=null||request.getAssigneeRevision()!=null)
                &&(!Objects.equals(request.getAssigneeUserId(),recipient.userId())||!Objects.equals(request.getAssigneeRevision(),recipient.revision())))
            throw new com.ruanzhu.doorhandle.contracts.agent.DetectionAssignmentApi.ResourceChanged();
        assignmentUsers.lockDetectionOperator(recipient);

        LocalDateTime now = LocalDateTime.now();
        boolean reassigned = StringUtils.hasText(task.getAssignee());
        if(stageLedger!=null)stageLedger.verification(task);
        task.setQualityStation(StringUtils.hasText(request.getQualityStation()) ? InspectionTerms.reviewStation(request.getQualityStation().trim()) : null);
        task.setAssignee(request.getAssignee().trim());
        task.setAssignmentRemark(request.getAssignmentRemark());
        task.setAssignedAt(now);
        task.setDueAt(parseDateTime(request.getDueAt(), null));
        task.setFlowStatus(nextFlow);
        task.setUpdatedAt(now);
        detectionTaskMapper.updateById(task);
        detectionTaskMapper.clearClaimCandidates(taskId);task.setClaimCandidateIds(null);
        if(identities!=null)identities.recordAssignment(task,recipient);
        else if(detectionTaskMapper.bindQualityAssignment(taskId,recipient.userId(),recipient.username(),operator.userId(),operator.username())!=1)
            throw new BusinessException(409,"复检员工登记失败，请刷新任务后重试");
        saveIdentity(task);
        return buildProgressResponse(task, reassigned ? "复检任务已改派" : "复检任务已分派");
    }

    @Override
    @CacheEvict(cacheNames = {"detection-task", "dashboard"}, allEntries = true)
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DETECTION",action="reviewTask")
    public DetectionTaskProgressResponse reviewTask(String taskId, DetectionReviewRequest request) {
        DetectionTask task = getTaskForQualityMutation(taskId);
        DetectionQualityWorkflow.assertReviewable(task);
        verification.check(taskId, assignmentActors.authenticated().userId());

        String reviewConclusion = normalizeReviewConclusion(request == null ? null : request.getReviewConclusion());
        String severityLevel = normalizeSeverityLevel(request == null ? null : request.getSeverityLevel());
        int confirmedDefectCount = defaultInt(request == null ? null : request.getConfirmedDefectCount());
        int falsePositiveCount = defaultInt(request == null ? null : request.getFalsePositiveCount());
        validateReviewPayload(reviewConclusion, severityLevel, confirmedDefectCount, falsePositiveCount);

        if(stageLedger!=null)stageLedger.verification(task);
        task.setReviewStatus("REVIEWED");
        task.setReviewConclusion(reviewConclusion);
        task.setSeverityLevel(severityLevel);
        task.setConfirmedDefectCount(confirmedDefectCount);
        task.setFalsePositiveCount(falsePositiveCount);
        task.setReviewRemark(request == null ? null : request.getReviewRemark());
        task.setReviewer(resolveCurrentUsername());
        task.setReviewedAt(LocalDateTime.now());
        task.setFlowStatus("CONFIRMED");
        task.setUpdatedAt(LocalDateTime.now());
        detectionTaskMapper.updateById(task);
        if(identities!=null)identities.recordPerformed(task,"reviewer");
        saveIdentity(task);
        reviewArchive.archiveAsync(task);
        return buildProgressResponse(task, "复检已完成（复检归档已在后台异步保存）");
    }

    @Override
    @CacheEvict(cacheNames = {"detection-task", "dashboard"}, allEntries = true)
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DETECTION",action="disposeTask")
    public DetectionTaskProgressResponse disposeTask(String taskId, DetectionDispositionRequest request) {
        DetectionTask task = getTaskForQualityMutation(taskId);
        String action = normalizeDispositionAction(request == null ? null : request.getDispositionAction());
        boolean recheck = "RECHECK".equals(action)
                || Boolean.TRUE.equals(request == null ? null : request.getRecheckRequired());
        DetectionQualityWorkflow.assertDisposition(task, action, recheck);

        LocalDateTime now = LocalDateTime.now();
        task.setDispositionStatus("DISPOSED");
        task.setDispositionAction(action);
        task.setDispositionRemark(request == null ? null : request.getDispositionRemark());
        task.setDispositionOperator(resolveCurrentUsername());
        task.setDisposedAt(now);
        task.setRecheckRequired(recheck);
        task.setFlowStatus(resolveDispositionFlowStatus(action));
        task.setUpdatedAt(now);
        detectionTaskMapper.updateById(task);
        if(identities!=null)identities.recordPerformed(task,"disposition");
        saveIdentity(task);

        return buildProgressResponse(task, "复检处置已完成: " + action);
    }

    @Override
    @CacheEvict(cacheNames = {"detection-task", "dashboard"}, allEntries = true)
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DETECTION",action="submitReworkResult")
    public DetectionTaskProgressResponse submitReworkResult(String taskId, DetectionReworkResultRequest request) {
        DetectionTask task = getTaskForQualityMutation(taskId);
        if (request == null || !StringUtils.hasText(request.getReworkResult())) {
            throw new BusinessException("返工结果不能为空");
        }

        LocalDateTime now = LocalDateTime.now();
        boolean recheckRequired = Boolean.TRUE.equals(request.getRecheckRequired());
        DetectionQualityWorkflow.assertRework(task, recheckRequired);
        task.setReworkResult(request.getReworkResult().trim());
        task.setReworkOperator(resolveCurrentUsername());
        task.setReworkRemark(request.getReworkRemark());
        task.setReworkCompletedAt(now);
        task.setRecheckRequired(recheckRequired);
        task.setReviewStatus("PENDING");
        task.setDispositionStatus(null);
        task.setDispositionAction(null);
        task.setDispositionRemark(null);
        task.setDispositionOperator(null);
        task.setDisposedAt(null);
        task.setFlowStatus(recheckRequired ? "RECHECK_REQUIRED" : "PENDING_REVIEW");
        task.setUpdatedAt(now);
        detectionTaskMapper.updateById(task);
        if(detectionTaskMapper.clearDispositionForRework(task.getTaskId())!=1)throw new BusinessException("返工后的处置状态清空未确认");
        if(identities!=null)identities.clearPerformed(task,"disposition");
        if(identities!=null)identities.recordPerformed(task,"rework");
        saveIdentity(task);
        return buildProgressResponse(task, recheckRequired ? "返工结果已提交，等待重新检测" : "返工结果已提交，等待复检");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> reconcileWorkerReceipt(String taskId) {
        DetectionTask task = getTaskForSystemLocked(taskId);
        accessPolicy.assertCanAccess(task, SecurityContextHolder.getContext().getAuthentication());
        if (!Set.of("QUEUED", "DETECTING").contains(task.getStatus())) {
            throw new BusinessException(409, "当前任务状态为 " + task.getStatus() + "，无需解锁 Worker 回执");
        }
        if (jdbcTemplate == null) {
            throw new BusinessException(503, "当前运行环境不支持回执解锁");
        }
        int released = jdbcTemplate.update(
                "UPDATE workflow_instance " +
                        "SET status='RUNNING', updated_at=DATE_SUB(UTC_TIMESTAMP(6), INTERVAL 1 DAY), revision=revision+1 " +
                        "WHERE kind='DETECTION_WORKER' AND resource_id=? AND status IN ('RUNNING','NEEDS_REVIEW')",
                taskId
        );
        Map<String, Object> receipt = new LinkedHashMap<>();
        receipt.put("taskId", taskId);
        receipt.put("detectionNumber", task.getDetectionNumber());
        receipt.put("taskStatus", task.getStatus());
        receipt.put("releasedReceipts", released);
        receipt.put("message", released > 0
                ? "已释放悬挂 Worker 执行回执，在线检测 Worker 将在数秒内自动接管续跑"
                : "未发现悬挂中的 Worker 执行回执");
        return receipt;
    }

    @Override
    @CacheEvict(cacheNames = {"detection-task", "dashboard", "model"}, allEntries = true)
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DETECTION",action="retryTask")
    public DetectionTaskProgressResponse retryTask(String taskId) {
        DetectionTask task = getTaskForSystemLocked(taskId);
        accessPolicy.assertCanRetry(task,SecurityContextHolder.getContext().getAuthentication());
        uploadApproval.requireExistingModelRun(taskId);
        validateRetryable(task);
        return retryPreparedTask(task,null,null);
    }

    @Override
    @CacheEvict(cacheNames = {"detection-task", "dashboard", "model"}, allEntries = true)
    public DetectionTaskProgressResponse retryTaskForAgent(com.ruanzhu.doorhandle.contracts.agent.AgentActor actor,String taskId,String requestId) {
        if(outbox==null || !org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Agent 检测重试必须使用同事务消息与命令回执");
        var query=new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<DetectionTask>().eq("task_id",taskId);
        accessPolicy.applyScope(query,actor);query.last("FOR UPDATE");
        var task=detectionTaskMapper.selectOne(query);
        if(task==null)throw new SecurityException("任务不存在或无访问权限");
        accessPolicy.assertCanRetry(task,actor);
        uploadApproval.requireExistingModelRun(taskId);
        validateRetryable(task);
        return retryPreparedTask(task,actor,requestId);
    }

    private DetectionTaskProgressResponse retryPreparedTask(DetectionTask task,com.ruanzhu.doorhandle.contracts.agent.AgentActor actor,String requestId) {
        LocalDateTime now = LocalDateTime.now();
        boolean recheck=DetectionQualityWorkflow.recheckRequired(task);
        boolean newRound=recheck || Set.of("COMPLETED","PARTIAL_FAILED").contains(task.getStatus());
        if(stageLedger!=null && newRound)stageLedger.nextDetection(task);
        task.setStatus("UPLOADED");
        task.setStage("UPLOADED");
        task.setFlowStatus("PENDING_DETECTION");
        task.setProcessedImages(0);
        task.setSuccessfulImages(0);
        task.setFailedImages(0);
        task.setResultOssPrefix(null);
        task.setResultJsonOssKey(null);
        task.setPreviewImageKeysJson(null);
        task.setStatisticsJson(null);
        task.setDefectEvidenceJson(null);
        task.setDefectCount(0);
        task.setPrimaryDefectType(null);
        task.setMaxDefectSeverity(null);
        task.setErrorMessage(null);
        task.setReviewStatus("PENDING");
        task.setReviewAnnotationsJson(null);
        task.setAssignee(null);
        task.setAssignedAt(null);
        task.setClaimCandidateIds(null);
        task.setReviewConclusion(null);
        task.setSeverityLevel(null);
        task.setConfirmedDefectCount(0);
        task.setFalsePositiveCount(0);
        task.setReviewRemark(null);
        task.setReviewer(null);
        task.setReviewedAt(null);
        task.setDispositionStatus("PENDING");
        task.setDispositionAction(null);
        task.setDispositionRemark(null);
        task.setDispositionOperator(null);
        task.setDisposedAt(null);
        task.setRecheckRequired(recheck);
        task.setStartedAt(null);
        task.setFinishedAt(null);
        task.setDispatchId(UUID.randomUUID().toString());
        task.setLastFinishedEventId(null);
        task.setUpdatedAt(now);
        if(detectionTaskMapper.resetForRetry(task)!=1)throw new BusinessException("重新检测状态保存失败");
        if(recheck && "OSS_FOLDER".equals(task.getTaskType()))detectionTaskMapper.beginFolderRecheck(task.getTaskId(),now);
        if(identities!=null)identities.clearPerformed(task,"reviewer","disposition");
        saveIdentity(task);

        dispatch(task,actor,requestId,!newRound);
        return buildProgressResponse(task, "重新检测任务已提交");
    }

    @Override
    @CacheEvict(cacheNames = {"detection-task", "dashboard"}, allEntries = true)
    @com.ruanzhu.doorhandle.contracts.agent.BusinessMutation(domain="DETECTION",action="markUploaded")
    public void markUploaded(String taskId, List<DetectionUploadedFileItem> uploadedFiles) {
        DetectionTaskUploadedRequest request = new DetectionTaskUploadedRequest();
        request.setUploadedFiles(uploadedFiles);
        confirmUploaded(taskId, request);
    }

    public DetectionCaptureInfo buildCaptureInfo(DetectionTask task) {
        DetectionCaptureInfo captureInfo = new DetectionCaptureInfo();
        captureInfo.setCaptureDate(task.getCaptureDate());
        captureInfo.setRegion(RegisteredRegionNames.lookup(task.getRegion()));
        captureInfo.setCollector(task.getCollector());
        captureInfo.setDeviceName(task.getDeviceName());
        captureInfo.setImageFolderName(task.getImageFolderName());
        return captureInfo;
    }

    public DetectionTaskCreatedEvent buildCreatedEvent(DetectionTask task) {
        return DetectionTaskCreatedEvent.builder()
                .eventId(UUID.randomUUID().toString())
                .uploadNumber(task.getUploadNumber()).detectionNumber(task.getDetectionNumber())
                .eventType("DETECTION_TASK_CREATED")
                .eventTime(OffsetDateTime.now(ZoneOffset.ofHours(8)).toString())
                .taskId(task.getTaskId())
                .dispatchId(task.getDispatchId())
                .bucketName(getBucketName())
                .sourcePrefix(task.getSourceOssPrefix())
                .resultPrefix(task.getResultOssPrefix())
                .originalKeys(readJsonList(task.getOriginalImageKeysJson()))
                .captureInfo(toEventCaptureInfo(task))
                .modelId(task.getModelId())
                .threshold(task.getThreshold())
                .build();
    }

    @CacheEvict(cacheNames = {"detection-task", "dashboard", "model"}, allEntries = true)
    public void completeTask(String taskId, RemoteDetectionTaskResponse response) {
        DetectionTask task = getTaskForSystem(taskId);
        applyFinishedEvent(DetectionTaskFinishedEvent.builder()
                .eventId(UUID.randomUUID().toString())
                .taskId(taskId)
                .dispatchId(task.getDispatchId())
                .status(response != null ? response.getStatus() : null)
                .resultOssPrefix(response != null ? response.getResultOssPrefix() : null)
                .resultJsonKey(response != null ? response.getResultJsonKey() : null)
                .previewKeys(response != null ? response.getPreviewKeys() : Collections.emptyList())
                .statistics(response != null ? response.getStatistics() : Collections.emptyMap())
                .defectEvidence(response != null ? response.getDefectEvidence() : Collections.emptyList())
                .totalImages(response != null ? response.getTotalImages() : null)
                .successfulImages(response != null ? response.getSuccessfulImages() : 0)
                .failedImages(response != null ? response.getFailedImages() : 0)
                .errorMessage(response != null ? response.getErrorMessage() : null)
                .build());
    }

    @Transactional
    @CacheEvict(cacheNames = {"detection-task", "dashboard"}, allEntries = true)
    public void applyFinishedEvent(DetectionTaskFinishedEvent event) {
        DetectionTask task = getTaskForSystemLocked(event.getTaskId());
        boolean staleDispatch = !Objects.equals(StringUtils.hasText(task.getDispatchId())?task.getDispatchId():null,
                StringUtils.hasText(event.getDispatchId())?event.getDispatchId():null);
        boolean duplicateEvent = StringUtils.hasText(event.getEventId())
                && Objects.equals(task.getLastFinishedEventId(), event.getEventId());
        boolean terminal=java.util.Set.of("COMPLETED","PARTIAL_FAILED","FAILED","CANCELLED").contains(Objects.toString(task.getStatus(),""));
        if (staleDispatch || duplicateEvent || terminal) {
            log.info("忽略过期或重复的检测完成事件: taskId={}, dispatchId={}, eventId={}",
                    event.getTaskId(), event.getDispatchId(), event.getEventId());
            return;
        }
        var before=systemChanges==null?null:systemChanges.before(task.getTaskId());
        task.setStage("UPLOADING_RESULT");
        task.setStatus("UPLOADING_RESULT");
        task.setUpdatedAt(LocalDateTime.now());
        if (StringUtils.hasText(event.getEventId())) {
            task.setLastFinishedEventId(event.getEventId());
        }
        if(detectionTaskMapper.updateById(task)!=1)throw new IllegalStateException("检测结果中间状态未保存");
        saveIdentity(task);

        task.setProcessedImages(event.getTotalImages() != null ? event.getTotalImages() : task.getTotalImages());
        task.setSuccessfulImages(event.getSuccessfulImages() != null ? event.getSuccessfulImages() : 0);
        task.setFailedImages(event.getFailedImages() != null ? event.getFailedImages() : 0);
        task.setResultJsonOssKey(event.getResultJsonKey());
        task.setResultOssPrefix(event.getResultOssPrefix());
        task.setPreviewImageKeysJson(writeJson(event.getPreviewKeys() != null ? event.getPreviewKeys() : Collections.emptyList()));
        task.setStatisticsJson(writeJson(event.getStatistics() != null ? event.getStatistics() : Collections.emptyMap()));
        applyDefectEvidence(task, event);
        task.setErrorMessage(fitErrorMessage(event.getErrorMessage()));
        task.setStartedAt(parseDateTime(event.getStartedAt(), task.getStartedAt()));
        task.setFinishedAt(parseFinishedAt(event.getFinishedAt()));
        task.setUpdatedAt(LocalDateTime.now());

        String remoteStatus = event.getStatus();
        boolean hasQualityDecision = hasQualityDecision(task);
        if ("partial_failed".equalsIgnoreCase(remoteStatus)) {
            task.setStatus("PARTIAL_FAILED");
            task.setStage("PARTIAL_FAILED");
            resetQualityWorkflowIfUnreviewed(task, hasQualityDecision);
        } else if ("success".equalsIgnoreCase(remoteStatus) || "completed".equalsIgnoreCase(remoteStatus)) {
            task.setStatus("COMPLETED");
            task.setStage("COMPLETED");
            resetQualityWorkflowIfUnreviewed(task, hasQualityDecision);
        } else {
            task.setStatus("FAILED");
            task.setStage("FAILED");
            task.setFlowStatus(Boolean.TRUE.equals(task.getRecheckRequired()) ? "RECHECK_REQUIRED" : "FAILED");
            if (!StringUtils.hasText(task.getErrorMessage())) {
                task.setErrorMessage("远程检测服务返回失败状态");
            }
        }
        if(detectionTaskMapper.updateById(task)!=1)throw new IllegalStateException("检测完成状态未保存");
        finishFolderAssignment(task);
        saveIdentity(task);
        if(systemChanges!=null)systemChanges.record(before,com.ruanzhu.doorhandle.contracts.collaboration.SystemChangeAuditApi.Component.DETECTION_WORKER,
                event.getEventId(),"SYSTEM_"+task.getStatus(),task);

        // Completion is observable only after the required business/audit commit.
        if(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){
                @Override public void afterCommit(){notifyDetectionCompleted(task);}});
        else notifyDetectionCompleted(task);
    }

    private void finishFolderAssignment(DetectionTask task) {
        if (!"OSS_FOLDER".equals(task.getTaskType())) return;
        String status = "FAILED".equals(task.getStatus()) ? "FAILED" : "COMPLETED";
        detectionTaskMapper.finishFolderAssignment(task.getTaskId(),status,defaultInt(task.getSuccessfulImages()),task.getFinishedAt());
    }

    private void notifyDetectionCompleted(DetectionTask task) {
        String sessionId = task.getSessionId();
        if (!StringUtils.hasText(sessionId)) return;
        if (task.getCreatedUserId() == null) {
            log.warn("检测完成通知缺少已核实的创建账号: taskId={}", task.getTaskId());
            return;
        }

        try {
            String statusLabel;
            if ("COMPLETED".equals(task.getStatus())) {
                statusLabel = "已完成";
            } else if ("PARTIAL_FAILED".equals(task.getStatus())) {
                statusLabel = "部分失败";
            } else {
                statusLabel = "失败";
            }

            String msg = "检测任务「" + task.getTaskId() + "」" + statusLabel + "。\n\n"
                    + "任务信息：\n"
                    + "- 工作流UUID：`" + task.getWorkflowUuid() + "`\n"
                    + "- 图片总数：" + (task.getTotalImages() != null ? task.getTotalImages() : 0) + "\n"
                    + "- 成功：" + (task.getSuccessfulImages() != null ? task.getSuccessfulImages() : 0) + "\n"
                    + "- 失败：" + (task.getFailedImages() != null ? task.getFailedImages() : 0) + "\n\n"
                    + "你可以输入「查看任务 " + task.getTaskId() + "」查看详情。";

            detectionNotificationPort.notifyTaskCompleted(task.getCreatedUserId(), sessionId, msg);
            log.info("检测完成通知已发送: taskId={}, sessionId={}", task.getTaskId(), sessionId);
        } catch (Exception e) {
            log.error("发送检测完成通知失败: taskId={}, sessionId={}", task.getTaskId(), sessionId, e);
        }
    }

    @CacheEvict(cacheNames = {"detection-task", "dashboard"}, allEntries = true)
    public void failTask(String taskId, String errorMessage) {
        DetectionTask task = getTaskForSystemLocked(taskId);
        failLocked(task,errorMessage);
    }
    /** A delayed dispatch failure cannot fail a newer retry of the same task. */
    public void failTask(String taskId,String expectedDispatchId,String errorMessage){
        DetectionTask task=getTaskForSystemLocked(taskId);
        if(!Objects.equals(task.getDispatchId(),expectedDispatchId))return;
        failLocked(task,errorMessage);
    }
    private void failLocked(DetectionTask task,String errorMessage){
        if(java.util.Set.of("COMPLETED","PARTIAL_FAILED","FAILED","CANCELLED").contains(Objects.toString(task.getStatus(),"")))return;
        var before=systemChanges==null?null:systemChanges.before(task.getTaskId());
        task.setStatus("FAILED");
        task.setStage("FAILED");
        if(Boolean.TRUE.equals(task.getRecheckRequired()))task.setFlowStatus("RECHECK_REQUIRED");
        task.setErrorMessage(fitErrorMessage(errorMessage));
        task.setFinishedAt(LocalDateTime.now());
        task.setUpdatedAt(LocalDateTime.now());
        if(detectionTaskMapper.updateById(task)!=1)throw new IllegalStateException("检测失败状态未保存");
        finishFolderAssignment(task);
        saveIdentity(task);
        if(systemChanges!=null)systemChanges.record(before,com.ruanzhu.doorhandle.contracts.collaboration.SystemChangeAuditApi.Component.DETECTION_WORKER,
                null,"SYSTEM_FAILED",task);
    }

    private static String fitErrorMessage(String message) {
        // Keep the task summary within its VARCHAR(500) column without splitting a Unicode character.
        int limit = 500;
        if (message == null || message.codePointCount(0, message.length()) <= limit) {
            return message;
        }
        return message.substring(0, message.offsetByCodePoints(0, limit));
    }

    public List<String> readJsonList(String json) {
        if (!StringUtils.hasText(json)) {
            return Collections.emptyList();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {});
        } catch (JsonProcessingException ex) {
            log.warn("解析列表 JSON 失败: {}", json, ex);
            return Collections.emptyList();
        }
    }

    private List<DetectionTraceImage> buildTraceImages(List<String> objectKeys) {
        return objectKeys.stream()
                .map(key -> DetectionTraceImage.builder()
                        .imageName(extractFileName(key))
                        .objectKey(key)
                        .previewUrl(signUrl(key))
                        .build())
                .toList();
    }

    private String resolveDisplayModelName(DetectionTask task) {
        if (task != null && task.getModelId() != null && modelInfoMapper != null) {
            try {
                ModelInfo info = modelInfoMapper.selectByModelId(task.getModelId());
                if (info != null && StringUtils.hasText(info.getModelName())) {
                    return info.getModelName();
                }
            } catch (Exception ignored) {
                // fallback to recorded modelVersion
            }
        }
        return task == null ? null : task.getModelVersion();
    }

    private List<DetectionTraceEvent> buildTraceTimeline(DetectionTask task) {
        List<DetectionTraceEvent> events = new ArrayList<>();
        String taskRef = StringUtils.hasText(task.getDetectionNumber()) ? task.getDetectionNumber()
                : StringUtils.hasText(task.getUploadNumber()) ? task.getUploadNumber()
                : task.getImageFolderName();
        addTraceEvent(events, "CREATED", "任务创建", task.getCreatedAt(), task.getCreatedBy(),
                "创建任务 " + safeText(taskRef));
        addTraceEvent(events, "DISPATCHED", "开始初次检测", task.getStartedAt(), "检测服务",
                "模型 " + safeText(resolveDisplayModelName(task)) + " 开始推理");
        addTraceEvent(events, "FINISHED", "初次检测完成", task.getFinishedAt(), "检测服务",
                "成功 " + defaultInt(task.getSuccessfulImages()) + " 张，失败 " + defaultInt(task.getFailedImages()) + " 张");
        addTraceEvent(events, "ASSIGNED", "复检派单", task.getAssignedAt(), task.getAssignee(),
                "站点 " + safeText(InspectionTerms.reviewStation(task.getQualityStation())) + "，截止 " + safeText(formatDateTime(task.getDueAt())));
        addTraceEvent(events, "REVIEWED", "复检", task.getReviewedAt(), task.getReviewer(),
                "结论 " + safeText(InspectionTerms.reviewConclusion(task.getReviewConclusion()))
                        + "，确认缺陷 " + defaultInt(task.getConfirmedDefectCount())
                        + " 处，误报 " + defaultInt(task.getFalsePositiveCount()) + " 处");
        addTraceEvent(events, "DISPOSED", "复检处置", task.getDisposedAt(), task.getDispositionOperator(),
                "动作 " + safeText(InspectionTerms.dispositionAction(task.getDispositionAction())) + "，备注 " + safeText(task.getDispositionRemark()));
        addTraceEvent(events, "REWORK_COMPLETED", "返工回填", task.getReworkCompletedAt(), task.getReworkOperator(),
                "结果 " + safeText(InspectionTerms.reworkResult(task.getReworkResult())) + "，重新检测 " + (Boolean.TRUE.equals(task.getRecheckRequired()) ? "需要" : "不需要"));
        return events;
    }

    private void addTraceEvent(List<DetectionTraceEvent> events, String eventType, String eventName,
                               LocalDateTime occurredAt, String operator, String description) {
        if (occurredAt == null) {
            return;
        }
        events.add(DetectionTraceEvent.builder()
                .eventType(eventType)
                .eventName(eventName)
                .occurredAt(formatDateTime(occurredAt))
                .operator(StringUtils.hasText(operator) ? operator : "系统")
                .description(description)
                .build());
    }

    private java.util.Map<String, Object> buildReportCaptureSection(DetectionTask task) {
        java.util.Map<String, Object> capture = new LinkedHashMap<>();
        capture.put("captureDate", task.getCaptureDate());
        capture.put("region", RegisteredRegionNames.lookup(task.getRegion()));
        capture.put("collector", task.getCollector());
        capture.put("deviceName", task.getDeviceName());
        capture.put("imageFolderName", task.getImageFolderName());
        capture.put("sourceOssPrefix", task.getSourceOssPrefix());
        return capture;
    }

    private java.util.Map<String, Object> buildReportModelSection(DetectionTask task) {
        java.util.Map<String, Object> model = new LinkedHashMap<>();
        model.put("modelId", task.getModelId());
        model.put("modelVersion", resolveDisplayModelName(task));
        model.put("threshold", task.getThreshold());
        return model;
    }

    private java.util.Map<String, Object> buildReportInspectionSection(DetectionTask task) {
        java.util.Map<String, Object> inspection = new LinkedHashMap<>();
        inspection.put("totalImages", defaultInt(task.getTotalImages()));
        inspection.put("successfulImages", defaultInt(task.getSuccessfulImages()));
        inspection.put("failedImages", defaultInt(task.getFailedImages()));
        var statistics = readJsonMap(task.getStatisticsJson());
        inspection.put("statistics", statistics);
        inspection.put("modelMaintenance", ModelMaintenance.from(statistics));
        inspection.put("defectCount", defaultInt(task.getDefectCount()));
        inspection.put("primaryDefectType", task.getPrimaryDefectType());
        inspection.put("maxDefectSeverity", task.getMaxDefectSeverity());
        inspection.put("resultOssPrefix", task.getResultOssPrefix());
        inspection.put("detectionStartedAt", formatDateTime(task.getStartedAt()));
        inspection.put("detectionFinishedAt", formatDateTime(task.getFinishedAt()));
        inspection.put("errorMessage", task.getErrorMessage());
        return inspection;
    }

    private boolean isHistoricalSelfReview(DetectionTask task) {
        return stageLedger != null && stageLedger.historicalSelfReview(task);
    }

    private java.util.Map<String, Object> buildReportReviewSection(
            DetectionTask task,
            com.ruanzhu.doorhandle.module.detection.service.TaskStageLedger.ReviewArchiveRef reviewArchive) {
        java.util.Map<String, Object> review = new LinkedHashMap<>();
        review.put("historicalSelfReview", isHistoricalSelfReview(task));
        review.put("reviewStatus", task.getReviewStatus());
        review.put("reviewStatusLabel", InspectionTerms.reviewStatus(task.getReviewStatus()));
        review.put("reviewConclusion", task.getReviewConclusion());
        review.put("reviewConclusionLabel", InspectionTerms.reviewConclusion(task.getReviewConclusion()));
        review.put("confirmedDefectCount", defaultInt(task.getConfirmedDefectCount()));
        review.put("falsePositiveCount", defaultInt(task.getFalsePositiveCount()));
        review.put("reviewRemark", task.getReviewRemark());
        review.put("reviewer", task.getReviewer());
        review.put("reviewedAt", formatDateTime(task.getReviewedAt()));
        review.put("reviewOssPrefix", reviewArchive == null ? null : reviewArchive.prefix());
        review.put("reviewJsonKey", reviewArchive == null ? null : reviewArchive.metadataKey());
        return review;
    }

    private java.util.Map<String, Object> buildReportAssignmentSection(DetectionTask task) {
        java.util.Map<String, Object> assignment = new LinkedHashMap<>();
        assignment.put("qualityStation", InspectionTerms.reviewStation(task.getQualityStation()));
        assignment.put("assignee", task.getAssignee());
        assignment.put("assignmentRemark", task.getAssignmentRemark());
        assignment.put("assignedAt", formatDateTime(task.getAssignedAt()));
        assignment.put("dueAt", formatDateTime(task.getDueAt()));
        return assignment;
    }

    private java.util.Map<String, Object> buildReportDispositionSection(DetectionTask task) {
        java.util.Map<String, Object> disposition = new LinkedHashMap<>();
        disposition.put("dispositionStatus", task.getDispositionStatus());
        disposition.put("dispositionAction", task.getDispositionAction());
        disposition.put("dispositionActionLabel", InspectionTerms.dispositionAction(task.getDispositionAction()));
        disposition.put("dispositionRemark", task.getDispositionRemark());
        disposition.put("dispositionOperator", task.getDispositionOperator());
        disposition.put("disposedAt", formatDateTime(task.getDisposedAt()));
        disposition.put("recheckRequired", Boolean.TRUE.equals(task.getRecheckRequired()));
        return disposition;
    }

    private java.util.Map<String, Object> buildReportReworkSection(DetectionTask task) {
        java.util.Map<String, Object> rework = new LinkedHashMap<>();
        rework.put("reworkResult", task.getReworkResult());
        rework.put("reworkResultLabel", InspectionTerms.reworkResult(task.getReworkResult()));
        rework.put("reworkOperator", task.getReworkOperator());
        rework.put("reworkRemark", task.getReworkRemark());
        rework.put("reworkCompletedAt", formatDateTime(task.getReworkCompletedAt()));
        rework.put("recheckRequired", Boolean.TRUE.equals(task.getRecheckRequired()));
        return rework;
    }

    private java.util.Map<String, Object> buildReportEvidenceSection(
            DetectionTask task,
            List<DetectionTraceImage> originalImages,
            List<DetectionTraceImage> previewImages,
            com.ruanzhu.doorhandle.module.detection.service.TaskStageLedger.ReviewArchiveRef reviewArchive,
            List<DetectionTraceImage> reviewImages) {
        java.util.Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("resultJsonKey", task.getResultJsonOssKey());
        evidence.put("resultJsonUrl", signUrl(task.getResultJsonOssKey()));
        evidence.put("reviewOssPrefix", reviewArchive == null ? null : reviewArchive.prefix());
        evidence.put("reviewJsonKey", reviewArchive == null ? null : reviewArchive.metadataKey());
        evidence.put("reviewJsonUrl", reviewArchive == null ? null : signUrl(reviewArchive.metadataKey()));
        evidence.put("originalImages", originalImages);
        evidence.put("previewImages", previewImages);
        evidence.put("reviewImages", reviewImages);
        evidence.put("defectEvidence", readJsonMapList(task.getDefectEvidenceJson()));
        return evidence;
    }

    private java.util.Map<String, Object> buildBatchSummary(List<DetectionTask> tasks, DetectionTask first) {
        java.util.Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("taskCount", tasks.size());
        summary.put("captureDate", first.getCaptureDate());
        summary.put("region", RegisteredRegionNames.lookup(first.getRegion()));
        summary.put("collector", first.getCollector());
        summary.put("workOrders", distinctTexts(tasks.stream().map(DetectionTask::getWorkOrderNo).toList()));
        summary.put("devices", distinctTexts(tasks.stream().map(DetectionTask::getDeviceName).toList()));
        summary.put("models", distinctTexts(tasks.stream()
                .map(task -> task.getModelId() == null ? null : task.getModelId() + "/" + safeText(task.getModelVersion()))
                .toList()));
        summary.put("sourcePrefixes", distinctTexts(tasks.stream().map(DetectionTask::getSourceOssPrefix).toList()));
        summary.put("resultPrefixes", distinctTexts(tasks.stream().map(DetectionTask::getResultOssPrefix).toList()));
        return summary;
    }

    private java.util.Map<String, Object> buildWorkOrderSummary(List<DetectionTask> tasks) {
        DetectionTask first = tasks.get(0);
        java.util.Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("taskCount", tasks.size());
        summary.put("captureDate", first.getCaptureDate());
        summary.put("regions", distinctTexts(tasks.stream().map(DetectionTask::getRegion).toList()));
        summary.put("collectors", distinctTexts(tasks.stream().map(DetectionTask::getCollector).toList()));
        summary.put("batchNos", distinctTexts(tasks.stream().map(DetectionTask::getBatchNo).toList()));
        summary.put("devices", distinctTexts(tasks.stream().map(DetectionTask::getDeviceName).toList()));
        summary.put("models", distinctTexts(tasks.stream()
                .map(task -> task.getModelId() == null ? null : task.getModelId() + "/" + safeText(task.getModelVersion()))
                .toList()));
        summary.put("sourcePrefixes", distinctTexts(tasks.stream().map(DetectionTask::getSourceOssPrefix).toList()));
        summary.put("resultPrefixes", distinctTexts(tasks.stream().map(DetectionTask::getResultOssPrefix).toList()));
        return summary;
    }

    private java.util.Map<String, Object> buildBatchInspection(List<DetectionTask> tasks) {
        int totalImages = tasks.stream().mapToInt(task -> defaultInt(task.getTotalImages())).sum();
        int processedImages = tasks.stream().mapToInt(task -> defaultInt(task.getProcessedImages())).sum();
        int successfulImages = tasks.stream().mapToInt(task -> defaultInt(task.getSuccessfulImages())).sum();
        int failedImages = tasks.stream().mapToInt(task -> defaultInt(task.getFailedImages())).sum();
        int defectCount = tasks.stream().mapToInt(task -> defaultInt(task.getDefectCount())).sum();
        int confirmedDefects = tasks.stream().mapToInt(task -> defaultInt(task.getConfirmedDefectCount())).sum();
        int falsePositives = tasks.stream().mapToInt(task -> defaultInt(task.getFalsePositiveCount())).sum();

        java.util.Map<String, Object> inspection = new LinkedHashMap<>();
        inspection.put("totalImages", totalImages);
        inspection.put("processedImages", processedImages);
        inspection.put("successfulImages", successfulImages);
        inspection.put("failedImages", failedImages);
        inspection.put("defectCount", defectCount);
        inspection.put("confirmedDefectCount", confirmedDefects);
        inspection.put("falsePositiveCount", falsePositives);
        inspection.put("defectRate", totalImages == 0 ? 0.0 : defectCount * 1.0 / totalImages);
        inspection.put("successRate", totalImages == 0 ? 0.0 : successfulImages * 1.0 / totalImages);
        return inspection;
    }

    private java.util.Map<String, Object> buildBatchQuality(List<DetectionTask> tasks) {
        long pendingReview = tasks.stream().filter(task -> "PENDING".equals(task.getReviewStatus())).count();
        long reviewed = tasks.stream().filter(task -> "REVIEWED".equals(task.getReviewStatus())).count();
        long disposed = tasks.stream().filter(task -> "DISPOSED".equals(task.getDispositionStatus())).count();
        long reworkRequired = tasks.stream().filter(task -> "REWORK_REQUIRED".equals(task.getFlowStatus())).count();
        long recheckRequired = tasks.stream()
                .filter(task -> "RECHECK_REQUIRED".equals(task.getFlowStatus()) || Boolean.TRUE.equals(task.getRecheckRequired()))
                .count();
        long closed = tasks.stream().filter(this::isFinalQualityClosed).count();

        java.util.Map<String, Object> quality = new LinkedHashMap<>();
        quality.put("pendingReview", pendingReview);
        quality.put("reviewed", reviewed);
        quality.put("disposed", disposed);
        quality.put("reworkRequired", reworkRequired);
        quality.put("recheckRequired", recheckRequired);
        quality.put("closed", closed);
        quality.put("reviewCompletionRate", tasks.isEmpty() ? 0.0 : reviewed * 1.0 / tasks.size());
        quality.put("closureRate", tasks.isEmpty() ? 0.0 : closed * 1.0 / tasks.size());
        return quality;
    }

    private java.util.Map<String, Object> buildBatchDistribution(List<DetectionTask> tasks) {
        java.util.Map<String, Object> distribution = new LinkedHashMap<>();
        distribution.put("status", countByText(tasks.stream().map(DetectionTask::getStatus).toList()));
        distribution.put("flowStatus", countByText(tasks.stream().map(DetectionTask::getFlowStatus).toList()));
        distribution.put("defectType", countByText(tasks.stream().map(DetectionTask::getPrimaryDefectType).toList()));
        distribution.put("severity", countByText(tasks.stream().map(DetectionTask::getMaxDefectSeverity).toList()));
        distribution.put("device", countByText(tasks.stream().map(DetectionTask::getDeviceName).toList()));
        distribution.put("model", countByText(tasks.stream()
                .map(task -> task.getModelId() == null ? null : String.valueOf(task.getModelId()))
                .toList()));
        return distribution;
    }

    private java.util.Map<String, Object> buildBatchTimeRange(List<DetectionTask> tasks) {
        java.util.Map<String, Object> timeRange = new LinkedHashMap<>();
        timeRange.put("createdFrom", formatDateTime(minTime(tasks.stream().map(DetectionTask::getCreatedAt).toList())));
        timeRange.put("createdTo", formatDateTime(maxTime(tasks.stream().map(DetectionTask::getCreatedAt).toList())));
        timeRange.put("startedFrom", formatDateTime(minTime(tasks.stream().map(DetectionTask::getStartedAt).toList())));
        timeRange.put("finishedTo", formatDateTime(maxTime(tasks.stream().map(DetectionTask::getFinishedAt).toList())));
        timeRange.put("lastUpdatedAt", formatDateTime(maxTime(tasks.stream().map(DetectionTask::getUpdatedAt).toList())));
        return timeRange;
    }

    private String safeText(String value) {
        return StringUtils.hasText(value) ? value : "--";
    }

    public String getBucketName() {
        return ossStorageService.getBucketName();
    }

    private Set<String> historicalSelfReviewNumbers(List<DetectionTask> tasks) {
        return stageLedger == null ? Set.of() : stageLedger.historicalSelfReviewNumbers(tasks);
    }

    private DetectionTaskProgressResponse buildProgressResponse(DetectionTask task, String messageOverride) {
        return buildProgressResponse(task, messageOverride, historicalSelfReviewNumbers(List.of(task)));
    }

    private DetectionTaskProgressResponse buildProgressResponse(DetectionTask task, String messageOverride, Set<String> selfReviews) {
        LocalDateTime updatedAt = task.getUpdatedAt() != null ? task.getUpdatedAt() : task.getCreatedAt();
        String folderName = task.folderNumberOrName();
        var identity=identities==null?null:identities.assignmentIdentity(task.getTaskId());
        return DetectionTaskProgressResponse.builder()
                .historicalSelfReview("REVIEWED".equals(task.getReviewStatus()) && task.getDetectionNumber() != null
                        && selfReviews.contains(task.getDetectionNumber()))
                .taskId(task.getTaskId())
                .taskNumber(task.displayNumber())
                .uploadNumber(task.getUploadNumber()).detectionNumber(task.getDetectionNumber()).verificationNumber(TaskNumbers.display(task.getVerificationNumber()))
                .taskType(task.getTaskType())
                .version(task.getVersion() == null ? null : task.getVersion().toString())
                .workflowUuid(task.getWorkflowUuid())
                .status(task.getStatus())
                .stage(task.getStage())
                .batchNo(task.getBatchNo())
                .workOrderNo(task.getWorkOrderNo())
                .flowStatus(task.getFlowStatus())
                .qualityActions(qualityActionsForCurrentActor(task))
                .qualityStation(InspectionTerms.reviewStation(task.getQualityStation()))
                .assignee(task.getAssignee())
                .claimCandidateUserIds(currentClaimCandidates(task))
                .claimReadOnly(accessPolicy.readOnlyCandidate(task))
                .assignmentRevision(identity==null?null:identity.revision())
                .assignmentRemark(task.getAssignmentRemark())
                .assignedAt(formatDateTime(task.getAssignedAt()))
                .dueAt(formatDateTime(task.getDueAt()))
                .progressPercent(resolveProgressPercent(task))
                .totalImages(defaultInt(task.getTotalImages()))
                .processedImages(defaultInt(task.getProcessedImages()))
                .successfulImages(defaultInt(task.getSuccessfulImages()))
                .failedImages(defaultInt(task.getFailedImages()))
                .defectCount(defaultInt(task.getDefectCount()))
                .primaryDefectType(task.getPrimaryDefectType())
                .maxDefectSeverity(task.getMaxDefectSeverity())
                .message(StringUtils.hasText(messageOverride) ? messageOverride : resolveProgressMessage(task))
                .createdAt(task.getCreatedAt() != null ? task.getCreatedAt().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")) : null)
                .updatedAt(updatedAt == null ? null : updatedAt.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")))
                .finishedAt(task.getFinishedAt() != null ? task.getFinishedAt().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")) : null)
                .folderName(folderName)
                .errorMessage(task.getErrorMessage())
                .reviewStatus(task.getReviewStatus())
                .reviewConclusion(task.getReviewConclusion())
                .severityLevel(task.getSeverityLevel())
                .confirmedDefectCount(defaultInt(task.getConfirmedDefectCount()))
                .falsePositiveCount(defaultInt(task.getFalsePositiveCount()))
                .reviewRemark(task.getReviewRemark())
                .reviewer(task.getReviewer())
                .reviewedAt(formatDateTime(task.getReviewedAt()))
                .dispositionStatus(task.getDispositionStatus())
                .dispositionAction(task.getDispositionAction())
                .dispositionRemark(task.getDispositionRemark())
                .dispositionOperator(task.getDispositionOperator())
                .disposedAt(formatDateTime(task.getDisposedAt()))
                .recheckRequired(Boolean.TRUE.equals(task.getRecheckRequired()))
                .reworkResult(task.getReworkResult())
                .reworkOperator(task.getReworkOperator())
                .reworkRemark(task.getReworkRemark())
                .reworkCompletedAt(formatDateTime(task.getReworkCompletedAt()))
                .captureDate(task.getCaptureDate())
                .region(RegisteredRegionNames.lookup(task.getRegion()))
                .collector(task.getCollector())
                .deviceName(task.getDeviceName())
                .imageFolderName(task.folderNumberOrName())
                .sourceOssPrefix(task.getSourceOssPrefix())
                .build();
    }

    private Long assignmentRevision(DetectionTask task){
        var identity=identities==null?null:identities.assignmentIdentity(task.getTaskId());
        return identity==null?null:identity.revision();
    }

    private int resolveProgressPercent(DetectionTask task) {
        if ("COMPLETED".equals(task.getStatus()) || "PARTIAL_FAILED".equals(task.getStatus())) {
            return 100;
        }
        if ("FAILED".equals(task.getStatus())) {
            return 100;
        }
        return switch (task.getStatus() == null ? "" : task.getStatus()) {
            case "UPLOADING" -> 25;
            case "UPLOADED" -> 34;
            case "QUEUED" -> 40;
            case "DETECTING" -> 65;
            case "UPLOADING_RESULT" -> 90;
            default -> 0;
        };
    }

    private String resolveProgressMessage(DetectionTask task) {
        if (StringUtils.hasText(task.getErrorMessage())) {
            return task.getErrorMessage();
        }
        return switch (task.getStatus() == null ? "" : task.getStatus()) {
            case "UPLOADING" -> "正在上传图片到 OSS，请等待上传完成";
            case "UPLOADED" -> "已交给模型处理";
            case "QUEUED" -> "已交给模型处理，等待检测服务调度";
            case "DETECTING" -> "模型正在检测";
            case "UPLOADING_RESULT" -> "模型正在检测，即将完成";
            case "COMPLETED" -> "检测完成";
            case "PARTIAL_FAILED" -> "检测完成（部分失败）";
            case "FAILED" -> "检测失败";
            default -> "任务已创建";
        };
    }

    private DetectionTask getTask(String taskId) {
        String number=TaskNumbers.normalize(taskId);
        DetectionTask snapshot=number==null||stageLedger==null?null:stageLedger.snapshot(number);
        if(number!=null && snapshot==null)throw new BusinessException(404,"任务不存在或无访问权限");
        DetectionTask task=getTaskForSystem(snapshot==null?taskId:snapshot.getTaskId());
        accessPolicy.assertCanAccess(task, SecurityContextHolder.getContext().getAuthentication());
        // Old references are tied to their original result, never silently relabel the latest run.
        if(snapshot!=null && !TaskNumbers.sameReference(number,task.getUploadNumber()) && !TaskNumbers.sameReference(number,task.getDetectionNumber()) && !TaskNumbers.sameReference(number,task.getVerificationNumber()))return snapshot;
        return task;
    }
    /** Serialize business decisions against the same current, authorized task row. */
    private List<String> currentClaimCandidates(DetectionTask task) {
        var ids=com.ruanzhu.doorhandle.module.detection.security.DetectionClaimCandidates.read(task.getClaimCandidateIds());
        if (ids.isEmpty()) return ids;
        Long detector=verification.detector(task.getTaskId());
        if (detector==null) return List.of();
        return ids.stream().filter(id -> !id.equals(detector.toString())).toList();
    }

    private DetectionTask getTaskForQualityMutation(String taskId) {
        var query = new LambdaQueryWrapper<DetectionTask>().eq(DetectionTask::getTaskId, taskId);
        accessPolicy.applyScope(query, SecurityContextHolder.getContext().getAuthentication());
        query.last("FOR UPDATE");
        DetectionTask task = detectionTaskMapper.selectOne(query);
        if (task == null) throw new BusinessException(404, "任务不存在或无访问权限");
        accessPolicy.assertCanOperateQuality(task,SecurityContextHolder.getContext().getAuthentication());
        return task;
    }

    private List<com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionQualityAction> qualityActionsForCurrentActor(DetectionTask task) {
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        boolean supervisor=accessPolicy.isAdmin(authentication);
        boolean quality=supervisor||accessPolicy.canOperateQuality(task,authentication);
        return DetectionQualityWorkflow.actions(task,objectMapper).stream().map(action -> {
            if (quality && action.stateAllowed() && "REVIEW".equals(action.action())) {
                String reason = com.ruanzhu.doorhandle.module.detection.service.IndependentVerification.blockedReason(
                        verification.detector(task.getTaskId()), assignmentActors.authenticated().userId());
                if (reason != null) return new com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionQualityAction("REVIEW",false,false,reason);
            }
            if(action.supervisorRequired()?supervisor:quality)return action;
            return new com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionQualityAction(
                    action.action(),false,action.supervisorRequired(),action.supervisorRequired()
                    ?"仅主管可办理":"仅当前复检员工或主管可办理");
        }).toList();
    }

    private DetectionTask getTaskForSystem(String taskId) {
        DetectionTask task = detectionTaskMapper.selectOne(new LambdaQueryWrapper<DetectionTask>()
                .eq(DetectionTask::getTaskId, taskId)
                .last("limit 1"));
        if (task == null) {
            throw new BusinessException(404, "检测任务不存在");
        }
        return task;
    }

    private DetectionTask getTaskForSystemLocked(String taskId) {
        DetectionTask task = detectionTaskMapper.selectOne(new LambdaQueryWrapper<DetectionTask>()
                .eq(DetectionTask::getTaskId, taskId)
                .last("limit 1 for update"));
        if (task == null) {
            throw new BusinessException(404, "检测任务不存在");
        }
        return task;
    }

    private void applyOwnerFilter(LambdaQueryWrapper<DetectionTask> wrapper) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        accessPolicy.applyScope(wrapper, authentication);
    }

    private ModelInfo resolveModelInfo(Integer modelId) {
        if (modelId != null) {
            ModelInfo modelInfo = modelInfoMapper.selectByModelId(modelId);
            if (modelInfo == null) {
                throw new BusinessException("所选模型不存在");
            }
            return modelInfo;
        }
        List<ModelInfo> allModels = modelService.getAllModels();
        if (allModels == null || allModels.isEmpty()) {
            return null;
        }
        return allModels.stream()
                .filter(model -> Boolean.TRUE.equals(model.getIsDefault()))
                .findFirst()
                .orElseGet(() -> allModels.stream()
                        .filter(model -> "PUBLISHED".equals(model.getStatus()))
                        .findFirst()
                        .orElse(allModels.get(0)));
    }

    private String buildTaskId() {
        return "det_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
                + "_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    private String buildWorkOrderNo() {
        return "WO-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
                + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 6).toUpperCase(Locale.ROOT);
    }

    private String buildBatchNo(DetectionCaptureInfo captureInfo) {
        return String.join("_",
                captureInfo.getCaptureDate(),
                captureInfo.getRegion() == null ? "unknown-region" : captureInfo.getRegion(),
                captureInfo.getDeviceName(),
                captureInfo.getImageFolderName()
        );
    }

    private static String requireCollectionCity(String value) {
        String city = CollectionCities.canonical(value);
        if (city == null) throw new BusinessException(400, CollectionCities.INVALID);
        return city;
    }

    private DetectionCaptureInfo normalizeCaptureInfo(DetectionCaptureInfo source) {
        DetectionCaptureInfo target = new DetectionCaptureInfo();
        target.setCaptureDate(normalizePathSegment(source == null ? null : source.getCaptureDate(), "unknown-date"));
        target.setRegion(requireCollectionCity(source == null ? null : source.getRegion()));
        target.setCollector(normalizePathSegment(source == null ? null : source.getCollector(), "unknown-collector"));
        target.setDeviceName(source == null ? null : source.getDeviceName());
        target.setImageFolderName(normalizePathSegment(source == null ? null : source.getImageFolderName(), "unknown-folder"));
        return target;
    }

    private void requireFolderDetails(DetectionCaptureInfo source, DetectionCaptureInfo target, int imageCount) {
        String time = requiredCaptureText(source.getCaptureTime(), 19, "采集时间");
        try {
            var captureTime = LocalDateTime.parse(time, DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss")
                    .withResolverStyle(java.time.format.ResolverStyle.STRICT));
            if (!captureTime.toLocalDate().toString().equals(target.getCaptureDate()))
                throw new BusinessException(400, "采集时间与采集日期不一致");
        } catch (java.time.DateTimeException invalid) {
            throw new BusinessException(400, "请填写有效的采集日期和时间");
        }
        if (!Integer.valueOf(imageCount).equals(source.getImageCount()))
            throw new BusinessException(400, "采集照片数须与所选文件夹中的 " + imageCount + " 张图片一致");
        target.setCaptureTime(time);
        target.setImageCount(imageCount);
        target.setCaptureLocation(requiredCaptureText(source.getCaptureLocation(), 200, "采集地点"));
        target.setStorageDevice(requiredCaptureText(source.getStorageDevice(), 128, "存储设备"));
        target.setStorageFolder(requiredCaptureText(source.getStorageFolder(), 1024, "设备内文件夹位置"));
    }

    private static String requiredCaptureText(String value, int maxLength, String label) {
        if (!StringUtils.hasText(value)) throw new BusinessException(400, "请填写" + label);
        String text = value.strip();
        if (text.length() > maxLength || text.chars().anyMatch(Character::isISOControl))
            throw new BusinessException(400, label + "须为 " + maxLength + " 字以内的单行文本");
        return text;
    }

    private String normalizeFlowStatus(String targetFlowStatus) {
        if (!StringUtils.hasText(targetFlowStatus)) {
            throw new BusinessException("目标流转状态不能为空");
        }
        return targetFlowStatus.trim().toUpperCase(Locale.ROOT);
    }

    private String normalizeReviewValue(String value, String fallback) {
        return StringUtils.hasText(value) ? value.trim().toUpperCase(Locale.ROOT) : fallback;
    }

    private String normalizeReviewConclusion(String value) {
        String normalized = normalizeReviewValue(value, "CONFIRMED_DEFECT");
        return switch (normalized) {
            case "PASS" -> "NORMAL_RELEASE";
            case "DEFECT", "REJECT", "DEFECT_CONFIRMED" -> "CONFIRMED_DEFECT";
            case "RECHECK", "RECHECK_REQUIRED" -> "NEEDS_RECHECK";
            default -> normalized;
        };
    }

    private String normalizeSeverityLevel(String value) {
        String normalized = normalizeReviewValue(value, "MINOR");
        return switch (normalized) {
            case "NONE", "LOW" -> "MINOR";
            case "MEDIUM" -> "MAJOR";
            case "HIGH" -> "CRITICAL";
            default -> normalized;
        };
    }

    private void validateReviewPayload(String reviewConclusion, String severityLevel,
                                       int confirmedDefectCount, int falsePositiveCount) {
        if (!SUPPORTED_REVIEW_CONCLUSIONS.contains(reviewConclusion)) {
            throw new BusinessException("不支持的复检结论: " + reviewConclusion);
        }
        if (!SUPPORTED_SEVERITY_LEVELS.contains(severityLevel)) {
            throw new BusinessException("不支持的严重等级: " + severityLevel);
        }
        if (confirmedDefectCount < 0 || falsePositiveCount < 0) {
            throw new BusinessException("复检数量不能为负数");
        }
    }

    private String normalizeDispositionAction(String value) {
        if (!StringUtils.hasText(value)) {
            throw new BusinessException("处置动作不能为空");
        }
        String action = value.trim().toUpperCase(Locale.ROOT);
        if (!SUPPORTED_DISPOSITION_ACTIONS.contains(action)) {
            throw new BusinessException("不支持的处置动作: " + action);
        }
        return action;
    }

    private void validateRetryable(DetectionTask task) {
        if ("OSS_FOLDER".equals(task.getTaskType()) && !DetectionQualityWorkflow.recheckRequired(task))
            throw new BusinessException(409, "请由受派员工从任务列表重试");
        com.ruanzhu.doorhandle.module.detection.service.detection.DetectionRetryPolicy.assertEligible(task,objectMapper);
    }

    private String resolveDispositionFlowStatus(String action) {
        // The chosen action determines the current phase. A future recheck must not skip rework.
        return switch (action) {
            case "RELEASE" -> "RELEASED";
            case "REWORK" -> "REWORK_REQUIRED";
            case "RECHECK" -> "RECHECK_REQUIRED";
            case "HOLD" -> "HOLD";
            case "SCRAP" -> "SCRAPPED";
            default -> throw new BusinessException(400, "不支持的处置动作");
        };
    }

    private boolean hasQualityDecision(DetectionTask task) {
        return "REVIEWED".equals(task.getReviewStatus()) || isQualityDisposed(task);
    }

    private boolean isQualityDisposed(DetectionTask task) {
        return isFinalQualityClosed(task)
                || ("DISPOSED".equals(task.getDispositionStatus()) && !isReopenedQualityFlow(task));
    }

    private boolean isFinalQualityClosed(DetectionTask task) {
        String flowStatus = task.getFlowStatus();
        return "RELEASED".equals(flowStatus) || "SCRAPPED".equals(flowStatus) || "ARCHIVED".equals(flowStatus);
    }

    private boolean isReopenedQualityFlow(DetectionTask task) {
        String flowStatus = task.getFlowStatus();
        return "PENDING_REVIEW".equals(flowStatus) || "RECHECK_REQUIRED".equals(flowStatus);
    }

    private void resetQualityWorkflowIfUnreviewed(DetectionTask task, boolean hasQualityDecision) {
        if (hasQualityDecision) {
            return;
        }
        task.setFlowStatus("PENDING_REVIEW");
        task.setReviewStatus("PENDING");
        task.setDispositionStatus(null);
        task.setRecheckRequired(false);
    }

    private void applyDefectEvidence(DetectionTask task, DetectionTaskFinishedEvent event) {
        List<Map<String, Object>> defectEvidence = resolveDefectEvidence(event);
        task.setDefectEvidenceJson(writeJson(defectEvidence));
        task.setDefectCount(defectEvidence.size());
        task.setPrimaryDefectType(resolvePrimaryDefectType(defectEvidence));
        task.setMaxDefectSeverity(resolveMaxDefectSeverity(defectEvidence));
    }

    private List<Map<String, Object>> resolveDefectEvidence(DetectionTaskFinishedEvent event) {
        if (event.getDefectEvidence() != null) {
            return normalizeDefectEvidence(event.getDefectEvidence());
        }
        Object fromStatistics = event.getStatistics() == null ? null : event.getStatistics().get("defectEvidence");
        if (fromStatistics instanceof List<?> list) {
            List<Map<String, Object>> defects = new ArrayList<>();
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    defects.add(toStringKeyMap(map));
                }
            }
            return normalizeDefectEvidence(defects);
        }
        return Collections.emptyList();
    }

    private List<Map<String, Object>> normalizeDefectEvidence(List<Map<String, Object>> defectEvidence) {
        if (defectEvidence == null || defectEvidence.isEmpty()) {
            return Collections.emptyList();
        }
        return defectEvidence.stream()
                .map(this::normalizeDefectItem)
                .filter(item -> StringUtils.hasText(asString(item.get("defectType"))))
                .toList();
    }

    private Map<String, Object> normalizeDefectItem(Map<String, Object> source) {
        Map<String, Object> target = new LinkedHashMap<>();
        target.put("imageName", asString(source.get("imageName")));
        target.put("sourceKey", asString(source.get("sourceKey")));
        target.put("previewKey", asString(source.get("previewKey")));
        target.put("defectType", normalizeDefectType(source));
        target.put("confidence", source.get("confidence"));
        target.put("area", source.get("area"));
        target.put("positionRegion", normalizePositionRegion(source));
        target.put("severityLevel", normalizeEvidenceSeverity(source));
        Object bbox = source.get("bbox");
        if (bbox instanceof Map<?, ?> map) {
            target.put("bbox", toStringKeyMap(map));
        }
        return target;
    }

    private String normalizeDefectType(Map<String, Object> source) {
        String value = asString(source.get("defectType"));
        if (!StringUtils.hasText(value)) {
            value = asString(source.get("label"));
        }
        if (!StringUtils.hasText(value)) {
            value = asString(source.get("category"));
        }
        return value;
    }

    private String normalizePositionRegion(Map<String, Object> source) {
        String value = asString(source.get("positionRegion"));
        if (!StringUtils.hasText(value)) {
            value = asString(source.get("region"));
        }
        return StringUtils.hasText(value) ? value.toUpperCase(Locale.ROOT) : "UNKNOWN";
    }

    private String normalizeEvidenceSeverity(Map<String, Object> source) {
        String value = asString(source.get("severityLevel"));
        if (!StringUtils.hasText(value)) {
            value = asString(source.get("severity"));
        }
        return StringUtils.hasText(value) ? value.toUpperCase(Locale.ROOT) : "MINOR";
    }

    private String resolvePrimaryDefectType(List<Map<String, Object>> defectEvidence) {
        if (defectEvidence.isEmpty()) {
            return null;
        }
        Map<String, Long> counts = defectEvidence.stream()
                .map(item -> asString(item.get("defectType")))
                .filter(StringUtils::hasText)
                .collect(Collectors.groupingBy(type -> type, LinkedHashMap::new, Collectors.counting()));
        return counts.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse(null);
    }

    private String resolveMaxDefectSeverity(List<Map<String, Object>> defectEvidence) {
        return defectEvidence.stream()
                .map(item -> asString(item.get("severityLevel")))
                .filter(StringUtils::hasText)
                .max((left, right) -> Integer.compare(severityRank(left), severityRank(right)))
                .orElse(null);
    }

    private int severityRank(String severity) {
        return switch (severity.toUpperCase(Locale.ROOT)) {
            case "CRITICAL" -> 3;
            case "MAJOR" -> 2;
            case "MINOR" -> 1;
            default -> 0;
        };
    }

    private String normalizeQualityQueue(String queue) {
        if (!StringUtils.hasText(queue)) {
            throw new BusinessException("请选择复检任务范围");
        }
        String normalizedQueue = queue.trim().toUpperCase(Locale.ROOT);
        Set<String> supportedQueues = Set.of(
                "PENDING_REVIEW",
                "PENDING_DISPOSITION",
                "RECHECK_REQUIRED",
                "REWORK_REQUIRED",
                "HOLD",
                "FAILED",
                "ALL_ACTIONABLE"
        );
        if (!supportedQueues.contains(normalizedQueue)) {
            throw new BusinessException("不支持的复检任务范围: " + normalizedQueue);
        }
        return normalizedQueue;
    }

    private void applyQualityQueueFilter(LambdaQueryWrapper<DetectionTask> wrapper, String queue) {
        switch (queue) {
            case "PENDING_REVIEW" -> wrapper
                    .in(DetectionTask::getStatus, List.of("COMPLETED", "PARTIAL_FAILED"))
                    .eq(DetectionTask::getReviewStatus, "PENDING");
            case "PENDING_DISPOSITION" -> wrapper
                    .eq(DetectionTask::getReviewStatus, "REVIEWED")
                    .and(w -> w.isNull(DetectionTask::getDispositionStatus)
                            .or()
                            .eq(DetectionTask::getDispositionStatus, "PENDING"));
            case "RECHECK_REQUIRED" -> wrapper
                    .and(w -> w.eq(DetectionTask::getFlowStatus, "RECHECK_REQUIRED")
                            .or()
                            .eq(DetectionTask::getRecheckRequired, true));
            case "REWORK_REQUIRED" -> wrapper.eq(DetectionTask::getFlowStatus, "REWORK_REQUIRED");
            case "HOLD" -> wrapper.eq(DetectionTask::getFlowStatus, "HOLD");
            case "FAILED" -> wrapper
                    .and(w -> w.eq(DetectionTask::getStatus, "FAILED")
                            .or()
                            .eq(DetectionTask::getFlowStatus, "FAILED"));
            case "ALL_ACTIONABLE" -> wrapper.and(w -> w
                    .in(DetectionTask::getFlowStatus, List.of("PENDING_REVIEW", "RECHECK_REQUIRED", "REWORK_REQUIRED", "HOLD", "FAILED"))
                    .or()
                    .eq(DetectionTask::getReviewStatus, "PENDING")
                    .or()
                    .eq(DetectionTask::getStatus, "FAILED")
                    .or()
                    .and(inner -> inner.eq(DetectionTask::getReviewStatus, "REVIEWED")
                            .and(disposition -> disposition.isNull(DetectionTask::getDispositionStatus)
                                    .or()
                                    .eq(DetectionTask::getDispositionStatus, "PENDING"))));
            default -> throw new BusinessException("不支持的复检任务范围: " + queue);
        }
    }

    private void validateUploadFiles(List<DetectionUploadFileRequest> files) {
        if (files == null || files.isEmpty()) {
            throw new BusinessException("请至少选择一张图片");
        }
        if (files.size() > maxImagesPerBatch) {
            throw new BusinessException("单次最多上传 " + maxImagesPerBatch + " 张图片");
        }
        for (DetectionUploadFileRequest file : files) {
            if (file == null || !StringUtils.hasText(file.getFileName())) {
                throw new BusinessException("文件名不能为空");
            }
            String extension = extractExtension(file.getFileName());
            if (!SUPPORTED_UPLOAD_IMAGE_EXTENSIONS.contains(extension)) {
                throw new BusinessException("仅支持 JPG、PNG、BMP、WebP、GIF、TIFF 等常见图片格式");
            }
            String contentType = file.getContentType();
            if (StringUtils.hasText(contentType)
                    && !SUPPORTED_UPLOAD_IMAGE_CONTENT_TYPES.contains(contentType.toLowerCase(Locale.ROOT))) {
                throw new BusinessException("图片 Content-Type 不受支持: " + contentType);
            }
            Long fileSize = file.getFileSize();
            if (fileSize != null && fileSize > maxImageBytes) {
                throw new BusinessException("图片文件不能超过 " + formatBytes(maxImageBytes));
            }
        }
    }

    private List<String> validateUploadedKeys(DetectionTask task, List<DetectionUploadedFileItem> uploadedFiles) {
        String sourcePrefix = task.getSourceOssPrefix();
        List<String> uploadedKeys = uploadedFiles.stream()
                .map(item -> item == null ? null : item.getObjectKey())
                .filter(StringUtils::hasText)
                .peek(key -> {
                    if (StringUtils.hasText(sourcePrefix) && !key.startsWith(sourcePrefix)) {
                        throw new BusinessException("上传文件对象 Key 不属于当前任务");
                    }
                    String extension = extractExtension(key);
                    if (!SUPPORTED_UPLOAD_IMAGE_EXTENSIONS.contains(extension)) {
                        throw new BusinessException("仅支持 JPG、PNG、BMP、WebP、GIF、TIFF 等常见图片格式");
                    }
                })
                .toList();
        if (uploadedKeys.isEmpty()) {
            throw new BusinessException("上传文件对象 Key 不能为空");
        }
        return uploadedKeys;
    }

    private String extractExtension(String fileName) {
        if (!StringUtils.hasText(fileName)) {
            return "";
        }
        int queryIndex = fileName.indexOf('?');
        String cleanName = queryIndex >= 0 ? fileName.substring(0, queryIndex) : fileName;
        int dotIndex = cleanName.lastIndexOf('.');
        return dotIndex >= 0 ? cleanName.substring(dotIndex).toLowerCase(Locale.ROOT) : "";
    }

    private String formatBytes(long bytes) {
        if (bytes >= 1024L * 1024L) {
            return (bytes / 1024L / 1024L) + "MB";
        }
        if (bytes >= 1024L) {
            return (bytes / 1024L) + "KB";
        }
        return bytes + "B";
    }

    private String uploadImagePath(DetectionUploadFileRequest file, String root) {
        if (StringUtils.hasText(root)) return DetectionUploadMetadataStore.relativeImagePath(file, root);
        // Registrations made before the chosen root was recorded used the five-part capture layout.
        List<String> segments = extractRelativeObjectSegments(file);
        return String.join("/", segments);
    }

    private List<String> extractRelativeObjectSegments(DetectionUploadFileRequest file) {
        String rawPath = StringUtils.hasText(file.getRelativePath()) ? file.getRelativePath() : file.getFileName();
        rawPath = Normalizer.normalize(rawPath, Normalizer.Form.NFKC).replace("\\", "/");

        List<String> rawSegments = new ArrayList<>();
        for (String segment : rawPath.split("/")) {
            if (StringUtils.hasText(segment)) {
                rawSegments.add(segment.trim());
            }
        }

        List<String> relativeSegments = rawSegments.size() > 5
                ? new ArrayList<>(rawSegments.subList(5, rawSegments.size()))
                : new ArrayList<>();

        String normalizedFileName = normalizePathSegment(file.getFileName(), "image.jpg");
        if (relativeSegments.isEmpty()) {
            relativeSegments.add(normalizedFileName);
        } else {
            relativeSegments.set(relativeSegments.size() - 1, normalizedFileName);
        }

        List<String> sanitizedSegments = new ArrayList<>();
        for (String segment : relativeSegments) {
            sanitizedSegments.add(normalizePathSegment(segment, "unknown"));
        }

        if (sanitizedSegments.isEmpty()) {
            sanitizedSegments.add("image.jpg");
        }
        return sanitizedSegments;
    }

    private String normalizePathSegment(String input, String fallback) {
        String value = StringUtils.hasText(input) ? input.trim() : fallback;
        value = Normalizer.normalize(value, Normalizer.Form.NFKC);
        value = value.replace("\\", "_").replace("/", "_");
        value = value.replaceAll("[\\r\\n\\t]+", "_");
        value = value.replaceAll("[<>:\"|?*]+", "_");
        value = value.replaceAll("^\\.+", "");
        value = value.replaceAll("\\s{2,}", " ");
        if (!StringUtils.hasText(value)) {
            return fallback;
        }
        return value;
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new BusinessException("序列化任务数据失败: " + ex.getMessage());
        }
    }

    private Map<String, Object> readJsonMap(String json) {
        if (!StringUtils.hasText(json)) {
            return Collections.emptyMap();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (JsonProcessingException ex) {
            log.warn("解析统计 JSON 失败: {}", json, ex);
            return Collections.emptyMap();
        }
    }

    private List<Map<String, Object>> readJsonMapList(String json) {
        if (!StringUtils.hasText(json)) {
            return Collections.emptyList();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<Map<String, Object>>>() {});
        } catch (JsonProcessingException ex) {
            log.warn("解析缺陷证据 JSON 失败: {}", json, ex);
            return Collections.emptyList();
        }
    }

    private Map<String, Object> toStringKeyMap(Map<?, ?> source) {
        Map<String, Object> target = new LinkedHashMap<>();
        source.forEach((key, value) -> target.put(String.valueOf(key), value));
        return target;
    }

    private List<String> distinctTexts(List<String> values) {
        if (values == null || values.isEmpty()) {
            return Collections.emptyList();
        }
        return values.stream()
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
    }

    private Map<String, Long> countByText(List<String> values) {
        if (values == null || values.isEmpty()) {
            return Collections.emptyMap();
        }
        return values.stream()
                .filter(StringUtils::hasText)
                .collect(Collectors.groupingBy(value -> value, LinkedHashMap::new, Collectors.counting()));
    }

    private LocalDateTime minTime(List<LocalDateTime> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        return values.stream()
                .filter(java.util.Objects::nonNull)
                .min(LocalDateTime::compareTo)
                .orElse(null);
    }

    private LocalDateTime maxTime(List<LocalDateTime> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        return values.stream()
                .filter(java.util.Objects::nonNull)
                .max(LocalDateTime::compareTo)
                .orElse(null);
    }

    private String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private String signUrl(String objectKey) {
        if (!StringUtils.hasText(objectKey) || !ossStorageService.isPreviewConfigured()) {
            return null;
        }
        return "/api/oss/preview?key=" + URLEncoder.encode(objectKey, StandardCharsets.UTF_8);
    }

    private String extractFileName(String objectKey) {
        if (!StringUtils.hasText(objectKey)) {
            return "";
        }
        int lastSlash = objectKey.lastIndexOf('/');
        return lastSlash >= 0 ? objectKey.substring(lastSlash + 1) : objectKey;
    }

    private String formatDateTime(LocalDateTime value) {
        if (value == null) {
            return null;
        }
        return value.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
    }

    private DetectionTaskEventCaptureInfo toEventCaptureInfo(DetectionTask task) {
        return DetectionTaskEventCaptureInfo.builder()
                .captureDate(task.getCaptureDate())
                .region(Objects.toString(RegisteredRegionNames.lookup(task.getRegion()), ""))
                .collector(task.getCollector())
                .deviceName(task.getDeviceName())
                .imageFolderName(task.folderNumberOrName())
                .build();
    }

    private LocalDateTime parseFinishedAt(String finishedAt) {
        return parseDateTime(finishedAt, LocalDateTime.now());
    }

    private LocalDateTime parseDateTime(String value, LocalDateTime fallback) {
        if (!StringUtils.hasText(value)) {
            return fallback;
        }
        try {
            return OffsetDateTime.parse(value).toLocalDateTime();
        } catch (Exception ex) {
            log.warn("解析 Kafka 时间失败: {}", value, ex);
            return fallback;
        }
    }

    private String resolveCurrentUsername() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !StringUtils.hasText(authentication.getName())) {
            return "anonymous";
        }
        return authentication.getName();
    }

    private int defaultInt(Integer value) {
        return value == null ? 0 : value;
    }
}
