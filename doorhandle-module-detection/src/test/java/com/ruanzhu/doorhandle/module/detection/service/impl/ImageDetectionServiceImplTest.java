package com.ruanzhu.doorhandle.module.detection.service.impl;

import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.module.detection.dto.ImageDetectionResponse;
import com.ruanzhu.doorhandle.module.detection.dto.SingleImageDetectionResponse;
import com.ruanzhu.doorhandle.module.detection.entity.DetectionTask;
import com.ruanzhu.doorhandle.module.model.entity.ModelInfo;
import com.ruanzhu.doorhandle.module.detection.mapper.DetectionTaskMapper;
import com.ruanzhu.doorhandle.module.model.mapper.ModelInfoMapper;
import com.ruanzhu.doorhandle.module.detection.security.DetectionTaskAccessPolicy;
import com.ruanzhu.doorhandle.module.detection.service.SingleImagePreviewService;
import com.ruanzhu.doorhandle.module.model.service.ModelService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.never;

@ExtendWith(MockitoExtension.class)
class ImageDetectionServiceImplTest {

    @Mock
    private ModelInfoMapper modelInfoMapper;

    @Mock
    private DetectionTaskMapper detectionTaskMapper;

    @Mock
    private ModelService modelService;

    @Mock
    private SingleImagePreviewService previewService;

    @Mock
    private ImageDetectionAsyncService imageDetectionAsyncService;

    @Spy
    private DetectionTaskAccessPolicy detectionTaskAccessPolicy = new DetectionTaskAccessPolicy();

    @InjectMocks
    private ImageDetectionServiceImpl imageDetectionService;

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        "admin",
                        "N/A",
                        List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        ReflectionTestUtils.setField(imageDetectionService, "maxImagesPerBatch", 200);
        ReflectionTestUtils.setField(imageDetectionService, "maxImageBytes", 10L * 1024L * 1024L);
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void processImageDetectionSchedulesAsyncExecutionInsteadOfRunningInline() {
        ModelInfo modelInfo = new ModelInfo();
        modelInfo.setModelId(7);
        modelInfo.setModelName("demo");
        modelInfo.setModelPath(tempDir.resolve("model.onnx").toString());
        when(modelInfoMapper.selectByModelId(7)).thenReturn(modelInfo);

        ArgumentCaptor<DetectionTask> taskCaptor = ArgumentCaptor.forClass(DetectionTask.class);
        when(detectionTaskMapper.insert(taskCaptor.capture())).thenAnswer(invocation -> {
            DetectionTask task = taskCaptor.getValue();
            ReflectionTestUtils.setField(task, "id", 99L);
            return 1;
        });

        ReflectionTestUtils.setField(imageDetectionService, "imageUploadDir", tempDir.resolve("images").toString());
        ReflectionTestUtils.setField(imageDetectionService, "resultDir", tempDir.resolve("results").toString());
        ReflectionTestUtils.setField(imageDetectionService, "annotatedDir", tempDir.resolve("annotated").toString());
        ReflectionTestUtils.setField(imageDetectionService, "modelsDir", tempDir.resolve("models").toString());
        ReflectionTestUtils.setField(imageDetectionService, "defaultModelFile", "default.onnx");

        MockMultipartFile file = new MockMultipartFile(
                "files",
                "sample.jpg",
                "image/jpeg",
                "demo-image".getBytes()
        );

        ImageDetectionResponse response = imageDetectionService.processImageDetection(
                List.of(file),
                7,
                "COCO",
                0.5f
        );

        assertEquals("QUEUED", response.getStatus());
        assertEquals(99L, response.getId());
        verify(imageDetectionAsyncService, times(1))
                .performDetectionAsync(any(DetectionTask.class), any(List.class), any(ModelInfo.class), any(String.class), any(Float.class));
        assertNotNull(taskCaptor.getValue().getSourceOssPrefix());
    }

    @Test
    void deleteDetectionDataRemovesAnnotatedDirectoryAlongsideSourceAndResult() throws Exception {
        Path imageDir = tempDir.resolve("images").resolve("detect_001");
        Path resultDir = tempDir.resolve("results").resolve("detect_001");
        Path annotatedDir = tempDir.resolve("annotated").resolve("detect_001");
        Files.createDirectories(imageDir);
        Files.createDirectories(resultDir);
        Files.createDirectories(annotatedDir);
        Files.writeString(imageDir.resolve("source.jpg"), "src");
        Files.writeString(resultDir.resolve("result.txt"), "result");
        Files.writeString(annotatedDir.resolve("annotated.jpg"), "annotated");

        DetectionTask task = new DetectionTask();
        task.setId(10L);
        task.setTaskType("BATCH_DIRECT");
        task.setSourceOssPrefix(imageDir.toString());
        task.setResultOssPrefix(resultDir.toString());
        when(detectionTaskMapper.selectOne(any())).thenReturn(task);

        imageDetectionService.deleteDetectionData(10L);

        assertFalse(Files.exists(imageDir));
        assertFalse(Files.exists(resultDir));
        assertFalse(Files.exists(annotatedDir));
        verify(detectionTaskMapper).deleteById(10L);
    }

    @Test
    void deleteDetectionDataRejectsForeignTaskBeforeDeletingFilesOrRow() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        "alice",
                        "N/A",
                        List.of(new SimpleGrantedAuthority("ROLE_OPERATOR"))));
        DetectionTask task = new DetectionTask();
        task.setId(10L);
        task.setCreatedBy("bob");
        when(detectionTaskMapper.selectOne(any())).thenReturn(task);

        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> imageDetectionService.deleteDetectionData(10L));
        verify(detectionTaskMapper, never()).deleteById(10L);
    }

    @Test
    void deleteDetectionDataRejectsReadOnlyAndFormalTasksBeforeDeletingFilesOrRow() throws Exception {
        Path image = Files.writeString(tempDir.resolve("source.jpg"), "source");
        DetectionTask task = new DetectionTask();
        task.setId(10L);
        task.setTaskType("OSS_FOLDER");
        task.setSourceOssPrefix(image.toString());
        task.setCreatedBy("bob");
        when(detectionTaskMapper.selectOne(any())).thenReturn(task);

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("alice", "N/A", List.of(new SimpleGrantedAuthority("ROLE_INSPECTOR"))));
        org.mockito.Mockito.doReturn(true).when(detectionTaskAccessPolicy).canAccess(eq(task), any(org.springframework.security.core.Authentication.class));
        assertTrue(detectionTaskAccessPolicy.canAccess(task, SecurityContextHolder.getContext().getAuthentication()));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> imageDetectionService.deleteDetectionData(10L));

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("admin", "N/A", List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        assertEquals(409, assertThrows(BusinessException.class,
                () -> imageDetectionService.deleteDetectionData(10L)).getCode());
        assertTrue(Files.exists(image));
        verify(detectionTaskMapper, never()).deleteById(10L);
    }

    @Test
    void processImageDetectionRejectsTooManyImagesBeforeCreatingTask() {
        ReflectionTestUtils.setField(imageDetectionService, "maxImagesPerBatch", 1);

        MockMultipartFile first = new MockMultipartFile("files", "a.jpg", "image/jpeg", "a".getBytes());
        MockMultipartFile second = new MockMultipartFile("files", "b.jpg", "image/jpeg", "b".getBytes());

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> imageDetectionService.processImageDetection(List.of(first, second), 7, "COCO", 0.5f)
        );

        assertEquals("单次最多上传 1 张图片", exception.getMessage());
    }

    @Test
    void processImageDetectionRejectsUnsupportedImageContentType() {
        MockMultipartFile file = new MockMultipartFile(
                "files",
                "sample.jpg",
                "text/plain",
                "not-image".getBytes()
        );

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> imageDetectionService.processImageDetection(List.of(file), 7, "COCO", 0.5f)
        );

        assertEquals("图片 Content-Type 不受支持: text/plain", exception.getMessage());
    }

    @Test
    void detectImageRejectsOversizedImageWithUserFacingError() {
        ReflectionTestUtils.setField(imageDetectionService, "maxImageBytes", 4L);

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "sample.jpg",
                "image/jpeg",
                "too-large".getBytes()
        );

        SingleImageDetectionResponse response = imageDetectionService.detectImage(file, 7);

        assertEquals("图片文件不能超过 4B", response.getErrorMessage());
    }

    @Test
    void multipartPreviewReturnsImageAndAnnotationWithoutPersistingOrCountingUsage() {
        byte[] content = { 1, 2, 3 };
        var file = servletStyleMultipartFile("imageFile", "original.jpg", content);
        var result = new SingleImagePreviewService.Preview(7, "门把手", "v1", "Bent", 0.73, 1, null, "YWJj", 0.5);
        when(previewService.detect(any(), eq(3L), eq(7), eq(0.5))).thenReturn(result);

        var response = imageDetectionService.detectImage(file, 7);

        assertEquals("Bent", response.getCategory());
        assertEquals(0.73f, response.getConfidence());
        assertEquals("data:image/jpeg;base64,YWJj", response.getAnnotatedImagePath());
        assertEquals("data:image/jpeg;base64," + Base64.getEncoder().encodeToString(content), response.getProcessedImagePath());
        org.mockito.Mockito.verifyNoInteractions(detectionTaskMapper, modelInfoMapper, modelService, imageDetectionAsyncService);
    }

    @Test
    void failedPreviewCreatesNoTaskOrUsage() {
        var file = servletStyleMultipartFile("imageFile", "original.jpg", new byte[] { 1 });
        when(previewService.detect(any(), eq(1L), eq(7), eq(0.5))).thenThrow(new BusinessException(503, "检测暂不可用"));

        assertEquals(503, assertThrows(BusinessException.class, () -> imageDetectionService.detectImage(file, 7)).getCode());
        org.mockito.Mockito.verifyNoInteractions(detectionTaskMapper, modelInfoMapper, modelService, imageDetectionAsyncService);
    }

    @Test
    void processImageDetectionSupportsRelativeUploadDirectoryWithServletMultipartFile() {
        ModelInfo modelInfo = new ModelInfo();
        modelInfo.setModelId(7);
        modelInfo.setModelPath(tempDir.resolve("model.onnx").toString());
        when(modelInfoMapper.selectByModelId(7)).thenReturn(modelInfo);
        when(detectionTaskMapper.insert(any(DetectionTask.class))).thenAnswer(invocation -> {
            DetectionTask task = invocation.getArgument(0);
            ReflectionTestUtils.setField(task, "id", 101L);
            return 1;
        });

        Path workingDirectory = Path.of("").toAbsolutePath().normalize();
        ReflectionTestUtils.setField(imageDetectionService, "imageUploadDir",
                workingDirectory.relativize(tempDir.resolve("images").toAbsolutePath()).toString());
        ReflectionTestUtils.setField(imageDetectionService, "resultDir",
                workingDirectory.relativize(tempDir.resolve("results").toAbsolutePath()).toString());
        ReflectionTestUtils.setField(imageDetectionService, "annotatedDir",
                workingDirectory.relativize(tempDir.resolve("annotated").toAbsolutePath()).toString());

        MockMultipartFile file = servletStyleMultipartFile("files", "sample.jpg", "demo-image".getBytes());

        ImageDetectionResponse response = imageDetectionService.processImageDetection(
                List.of(file), 7, "COCO", 0.5f);

        assertEquals("QUEUED", response.getStatus());
        assertEquals(101L, response.getId());
    }

    private MockMultipartFile servletStyleMultipartFile(String name, String filename, byte[] content) {
        return new MockMultipartFile(name, filename, "image/jpeg", content) {
            @Override
            public void transferTo(File destination) throws IOException {
                if (!destination.isAbsolute()) {
                    throw new IOException(new NoSuchFileException(
                            tempDir.resolve(destination.getPath()).toString()));
                }
                super.transferTo(destination);
            }
        };
    }
}
