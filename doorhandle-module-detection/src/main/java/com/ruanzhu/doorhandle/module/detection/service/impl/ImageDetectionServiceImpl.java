package com.ruanzhu.doorhandle.module.detection.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.module.detection.dto.ImageDetectionResponse;
import com.ruanzhu.doorhandle.module.detection.dto.SingleImageDetectionResponse;
import com.ruanzhu.doorhandle.module.detection.entity.DetectionTask;
import com.ruanzhu.doorhandle.module.model.entity.ModelInfo;
import com.ruanzhu.doorhandle.module.detection.mapper.DetectionTaskMapper;
import com.ruanzhu.doorhandle.module.model.mapper.ModelInfoMapper;
import com.ruanzhu.doorhandle.module.detection.security.DetectionTaskAccessPolicy;
import com.ruanzhu.doorhandle.module.detection.service.ImageDetectionService;
import com.ruanzhu.doorhandle.module.detection.service.SingleImagePreviewService;
import com.ruanzhu.doorhandle.module.model.service.ModelService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Stream;

@Service
@Transactional
@RequiredArgsConstructor
@Slf4j
public class ImageDetectionServiceImpl implements ImageDetectionService {
    @org.springframework.beans.factory.annotation.Autowired private com.ruanzhu.doorhandle.module.detection.service.TaskStageLedger stageLedger;
    @org.springframework.beans.factory.annotation.Autowired private com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory actors;
    private com.ruanzhu.doorhandle.module.detection.service.DetectionIdentityService identities;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void setIdentities(com.ruanzhu.doorhandle.module.detection.service.DetectionIdentityService value){identities=value;}


    private final ModelInfoMapper modelInfoMapper;
    private final DetectionTaskMapper detectionTaskMapper;
    private final ModelService modelService;
    private final SingleImagePreviewService previewService;
    private final ImageDetectionAsyncService imageDetectionAsyncService;
    private final DetectionTaskAccessPolicy detectionTaskAccessPolicy;

    @Value("${detection.upload-dir:${user.dir}/uploads/images}")
    private String imageUploadDir;

    @Value("${detection.result-dir:${user.dir}/uploads/results}")
    private String resultDir;

    @Value("${detection.annotated-dir:${user.dir}/uploads/annotated}")
    private String annotatedDir;

    @Value("${app.models.dir:${user.dir}/uploads/models}")
    private String modelsDir;

    @Value("${app.default.model:}")
    private String defaultModelFile;

    @Value("${detection.max-images-per-batch:2000}")
    private int maxImagesPerBatch;

    @Value("${detection.max-image-bytes:10485760}")
    private long maxImageBytes;

    @Override
    public ImageDetectionResponse processImageDetection(
            List<MultipartFile> files,
            Integer modelId,
            String outputFormat,
            Float confidenceThreshold
    ) {
        if (files == null || files.isEmpty()) {
            throw new BusinessException("上传图片不能为空");
        }
        validateBatchImages(files);
        if (!"YOLO".equalsIgnoreCase(outputFormat) && !"COCO".equalsIgnoreCase(outputFormat)) {
            throw new BusinessException("不支持的输出格式: " + outputFormat);
        }

        ModelInfo modelInfo = resolveModelInfo(modelId);
        String folderName = "detect_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
                + "_" + UUID.randomUUID().toString().substring(0, 8);
        Path imageFolderPath = Paths.get(imageUploadDir, folderName).toAbsolutePath().normalize();
        Path resultFolderPath = Paths.get(resultDir, folderName).toAbsolutePath().normalize();
        Path annotatedFolderPath = Paths.get(annotatedDir, folderName).toAbsolutePath().normalize();

        try {
            Files.createDirectories(imageFolderPath);
            Files.createDirectories(resultFolderPath);
            Files.createDirectories(annotatedFolderPath);
        } catch (IOException e) {
            throw new BusinessException("创建检测目录失败: " + e.getMessage());
        }

        List<Path> savedImagePaths = saveBatchImages(files, imageFolderPath);

        // 创建 detection_task 记录
        DetectionTask task = new DetectionTask();
        task.setTaskId(buildTaskId());
        task.setTaskType("BATCH_DIRECT");
        task.setStatus("QUEUED");
        task.setStage("QUEUED");
        task.setModelId(modelInfo.getModelId());
        task.setModelVersion(modelInfo.getVersion());
        task.setTotalImages(savedImagePaths.size());
        task.setProcessedImages(0);
        task.setSuccessfulImages(0);
        task.setFailedImages(0);
        task.setSourceOssPrefix(imageFolderPath.toString());
        task.setResultOssPrefix("YOLO".equalsIgnoreCase(outputFormat)
                ? resultFolderPath.toString()
                : resultFolderPath.resolve("result.json").toString());
        task.setThreshold(BigDecimal.valueOf(confidenceThreshold == null ? 0.5f : confidenceThreshold));
        task.setCreatedBy(currentUsername());
        task.setCreatedAt(LocalDateTime.now());
        task.setUpdatedAt(LocalDateTime.now());
        detectionTaskMapper.insert(task);
        if (stageLedger != null) {
            stageLedger.upload(task);
            stageLedger.detection(task);
            stageLedger.recordDetector(task, actors.authenticated().userId());
        }
        if(identities!=null)identities.recordCreation(task);
        if (modelInfo.getModelId() != null) {
            modelService.incrementUsageStats(modelInfo.getModelId(), LocalDateTime.now());
        }

        Runnable dispatch=()->imageDetectionAsyncService.performDetectionAsync(
                task,
                savedImagePaths,
                modelInfo,
                outputFormat,
                confidenceThreshold
        );
        if(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){
                @Override public void afterCommit(){dispatch.run();}});
        else dispatch.run();

        return ImageDetectionResponse.builder()
                .id(task.getId())
                .status("QUEUED")
                .detectedImagesCount(savedImagePaths.size())
                .modelId(modelInfo.getModelId())
                .resultPath(task.getResultOssPrefix())
                .build();
    }

    @Override
    public List<DetectionTask> getAllDetectionData() {
        LambdaQueryWrapper<DetectionTask> wrapper = new LambdaQueryWrapper<>();
        Authentication authentication = currentAuthentication();
        detectionTaskAccessPolicy.applyScope(wrapper, authentication);
        List<DetectionTask> tasks = detectionTaskMapper.selectList(wrapper);
        tasks.forEach(task -> detectionTaskAccessPolicy.assertCanAccess(task, authentication));
        return tasks;
    }

    @Override
    public DetectionTask getDetectionDataById(Long id) {
        DetectionTask task = detectionTaskMapper.selectById(id);
        if (task != null) {
            detectionTaskAccessPolicy.assertCanAccess(task, currentAuthentication());
        }
        return task;
    }

    @Override
    public void deleteDetectionData(Long id) {
        var query = new LambdaQueryWrapper<DetectionTask>().eq(DetectionTask::getId, id).last("FOR UPDATE");
        DetectionTask task = detectionTaskMapper.selectOne(query);
        if (task == null) {
            throw new BusinessException(404, "检测数据不存在");
        }
        detectionTaskAccessPolicy.assertCanMutate(task, currentAuthentication());
        if (!"BATCH_DIRECT".equals(task.getTaskType()) && !"SINGLE".equals(task.getTaskType())) {
            throw new BusinessException(409, "此记录属于正式业务流程，不能通过兼容接口删除");
        }
        if (task.getSourceOssPrefix() != null) {
            deleteRecursively(Paths.get(task.getSourceOssPrefix()));
        }
        if (task.getResultOssPrefix() != null) {
            deleteRecursively(Paths.get(task.getResultOssPrefix()));
        }
        if (task.getSourceOssPrefix() != null) {
            deleteRecursively(resolveAnnotatedPath(task.getSourceOssPrefix()));
        }
        detectionTaskMapper.deleteById(id);
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public SingleImageDetectionResponse detectImage(MultipartFile imageFile, Integer modelId) {
        String error = validateImageFile(imageFile);
        if (error != null) {
            return SingleImageDetectionResponse.builder().errorMessage(error).build();
        }

        try (var input = imageFile.getInputStream()) {
            var preview = previewService.detect(input, imageFile.getSize(), modelId, 0.5);
            String mime = switch (getExtension(imageFile.getOriginalFilename(), "")) {
                case ".bmp" -> "image/bmp";
                case ".png" -> "image/png";
                case ".webp" -> "image/webp";
                case ".gif" -> "image/gif";
                case ".tif", ".tiff" -> "image/tiff";
                default -> "image/jpeg";
            };
            return SingleImageDetectionResponse.builder()
                    .category(preview.category())
                    .confidence(preview.confidence() == null ? null : preview.confidence().floatValue())
                    .annotatedImagePath("data:image/jpeg;base64," + preview.annotationBase64())
                    .processedImagePath("data:" + mime + ";base64," + Base64.getEncoder().encodeToString(imageFile.getBytes()))
                    .build();
        } catch (IOException errorReadingImage) {
            throw new BusinessException(400, "无法读取图片，请重新选择文件");
        }
    }

    private String buildTaskId() {
        return "det_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
                + "_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    private Authentication currentAuthentication() {
        return SecurityContextHolder.getContext().getAuthentication();
    }

    private String currentUsername() {
        Authentication authentication = currentAuthentication();
        return authentication == null ? null : authentication.getName();
    }

    private List<Path> saveBatchImages(List<MultipartFile> files, Path imageFolderPath) {
        List<Path> savedImagePaths = new ArrayList<>();
        for (MultipartFile file : files) {
            try {
                String targetName = UUID.randomUUID() + getExtension(file.getOriginalFilename(), ".jpg");
                Path targetPath = imageFolderPath.resolve(targetName);
                file.transferTo(targetPath.toFile());
                savedImagePaths.add(targetPath);
            } catch (IOException e) {
                throw new BusinessException("保存图片失败: " + e.getMessage());
            }
        }
        return savedImagePaths;
    }

    private void validateBatchImages(List<MultipartFile> files) {
        if (files.size() > maxImagesPerBatch) {
            throw new BusinessException("单次最多上传 " + maxImagesPerBatch + " 张图片");
        }
        for (MultipartFile file : files) {
            String error = validateImageFile(file);
            if (error != null) {
                throw new BusinessException(error);
            }
        }
    }

    private String validateImageFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            return "上传图片不能为空";
        }
        if (file.getSize() > maxImageBytes) {
            return "图片文件不能超过 " + formatBytes(maxImageBytes);
        }
        String originalFilename = file.getOriginalFilename();
        String extension = getExtension(originalFilename, "");
        if (!List.of(".jpg", ".jpeg", ".jfif", ".png", ".bmp", ".webp", ".gif", ".tif", ".tiff").contains(extension)) {
            return "仅支持 JPG、PNG、BMP、WebP、GIF、TIFF 等常见图片格式";
        }
        String contentType = file.getContentType();
        if (contentType != null && !contentType.isBlank()
                && !"application/octet-stream".equalsIgnoreCase(contentType)
                && !List.of("image/jpeg", "image/pjpeg", "image/png", "image/bmp", "image/x-ms-bmp",
                        "image/webp", "image/gif", "image/tiff", "image/x-tiff").contains(contentType.toLowerCase(Locale.ROOT))) {
            return "图片 Content-Type 不受支持: " + contentType;
        }
        return null;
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

    private ModelInfo resolveModelInfo(Integer modelId) {
        if (modelId != null) {
            ModelInfo modelInfo = modelInfoMapper.selectByModelId(modelId);
            if (modelInfo == null) {
                throw new BusinessException("所选模型不存在");
            }
            return modelInfo;
        }

        if (defaultModelFile != null && !defaultModelFile.isBlank()) {
            Path defaultModelPath = Paths.get(modelsDir, defaultModelFile);
            if (Files.exists(defaultModelPath)) {
                ModelInfo modelInfo = new ModelInfo();
                modelInfo.setModelId(null);
                modelInfo.setModelName(defaultModelFile);
                modelInfo.setModelPath(defaultModelPath.toString());
                return modelInfo;
            }
        }

        List<ModelInfo> allModels = modelService.getAllModels();
        if (allModels == null || allModels.isEmpty()) {
            throw new BusinessException("没有可用的模型");
        }
        return allModels.stream()
                .filter(model -> Boolean.TRUE.equals(model.getIsDefault()))
                .findFirst()
                .orElseGet(() -> allModels.stream()
                        .filter(model -> "PUBLISHED".equals(model.getStatus()))
                        .findFirst()
                        .orElse(allModels.get(0)));
    }

    private Path resolveAnnotatedPath(String sourceOssPrefix) {
        return Paths.get(sourceOssPrefix.replace("images", "annotated"));
    }

    private void deleteRecursively(Path path) {
        try {
            if (path == null || !Files.exists(path)) {
                return;
            }
            if (Files.isDirectory(path)) {
                try (Stream<Path> stream = Files.walk(path)) {
                    stream.sorted(Comparator.reverseOrder())
                            .map(Path::toFile)
                            .forEach(File::delete);
                }
            } else {
                Files.deleteIfExists(path);
            }
        } catch (IOException e) {
            log.warn("删除路径失败: {}", path, e);
        }
    }

    private String getExtension(String originalFilename, String fallbackExtension) {
        if (originalFilename == null) {
            return fallbackExtension;
        }
        int dotIndex = originalFilename.lastIndexOf('.');
        if (dotIndex < 0) {
            return fallbackExtension;
        }
        return originalFilename.substring(dotIndex).toLowerCase(Locale.ROOT);
    }
}
