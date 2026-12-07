package com.ruanzhu.doorhandle.module.detection.service;

import com.aliyun.oss.model.OSSObject;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.module.detection.entity.DetectionTask;
import com.ruanzhu.doorhandle.module.detection.mapper.DetectionTaskMapper;
import com.ruanzhu.doorhandle.module.detection.security.DetectionTaskAccessPolicy;
import com.ruanzhu.doorhandle.module.infra.service.OssPreviewStorage;
import com.ruanzhu.doorhandle.module.model.service.DetectionModelCalls;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ReviewAnnotationsTest {
    final ReviewAnnotations.Target normal=new ReviewAnnotations.Target("Normal",List.of(0.,1.,30.5,40.));
    final ReviewAnnotations.Model model=new ReviewAnnotations.Model("basis",80,60,List.of(normal));

    @Test void allowsSixCategoriesAndFlexibleBoxCounts() {
        for(String label:List.of("Normal","Bent","Deformed","Rusty","Missing","Compromised"))
            assertDoesNotThrow(()->ReviewAnnotations.validate(List.of(new ReviewAnnotations.Target(label,List.of(0.,0.,80.,60.))), model));
        assertDoesNotThrow(()->ReviewAnnotations.validate(List.of(), model));
        assertDoesNotThrow(()->ReviewAnnotations.validate(List.of(
                new ReviewAnnotations.Target("Bent",List.of(0.,0.,20.,20.)),
                new ReviewAnnotations.Target("Rusty",List.of(20.,20.,60.,50.))), model));
    }

    @Test void rejectsMalformedOrOffImageAndExcessiveTargetCount() {
        assertThrows(BusinessException.class,()->ReviewAnnotations.validate(null,model));
        assertThrows(BusinessException.class,()->ReviewAnnotations.validate(Collections.nCopies(301, normal),model));
        assertThrows(BusinessException.class,()->ReviewAnnotations.validate(List.of(new ReviewAnnotations.Target("维修",normal.box())),model));
        for(var box:List.of(List.of(-1.,1.,2.,2.),List.of(5.,1.,5.,2.),List.of(0.,1.,2.,61.),List.of(0.,Double.NaN,2.,2.)))
            assertThrows(BusinessException.class,()->ReviewAnnotations.validate(List.of(new ReviewAnnotations.Target("Bent",box)),model));
    }

    @Test void previewWithModelLoadsTaskOriginalAndInvokesSelectedModel() {
        var taskMapper = mock(DetectionTaskMapper.class);
        var access = mock(DetectionTaskAccessPolicy.class);
        var users = mock(BusinessUserDirectory.class);
        var jdbc = mock(JdbcTemplate.class);
        var tx = mock(TransactionTemplate.class);
        var storage = mock(OssPreviewStorage.class);
        var verification = mock(IndependentVerification.class);
        var previewService = mock(SingleImagePreviewService.class);
        var modelCalls = mock(DetectionModelCalls.class);
        var service = new ReviewAnnotations(taskMapper, access, users, jdbc, tx, new ObjectMapper(),
                storage, verification, previewService, modelCalls);

        var task = new DetectionTask();
        task.setTaskId("det_task_001");
        task.setOriginalImageKeysJson("[\"detection/source/img1.jpg\"]");
        when(taskMapper.selectOne(any())).thenReturn(task);

        var ossObject = new OSSObject();
        ossObject.setObjectContent(new ByteArrayInputStream(new byte[]{1, 2, 3}));
        when(storage.open("detection/source/img1.jpg", false)).thenReturn(ossObject);

        var call = new DetectionModelCalls.Invocation(107, "模型B", "v2", new BigDecimal("0.45"));
        when(modelCalls.invocation(null, 107, new BigDecimal("0.45"), null, null)).thenReturn(call);
        var expected = new SingleImagePreviewService.Preview(107, "模型B", "v2", "Bent", 0.88, 1, null, "YWJj", 0.45,
                800, 600, List.of(new SingleImagePreviewService.DetectionBox("Bent", List.of(10., 20., 200., 300.), 0.88)));
        when(previewService.detect(any(), eq(-1L), eq(call))).thenReturn(expected);

        var actual = service.previewWithModel("det_task_001", "detection/source/img1.jpg", 107, new BigDecimal("0.45"), null);
        assertEquals(expected, actual);
        verify(access).assertCanAccess(eq(task), any());
        assertThrows(BusinessException.class, () -> service.previewWithModel("det_task_001", "detection/source/other.jpg", 107, null, null));
    }

    @Test void diffSingleImageTracksLabelTransitionsRemovalsAdditionsAndBoxMoves() {
        var before = List.of(
                new ReviewAnnotations.Target("Bent", List.of(10., 10., 60., 60.)),
                new ReviewAnnotations.Target("Rusty", List.of(100., 10., 150., 60.)),
                new ReviewAnnotations.Target("Normal", List.of(200., 10., 250., 60.))
        );
        var after = List.of(
                new ReviewAnnotations.Target("Deformed", List.of(12., 10., 62., 60.)), // Bent -> Deformed
                new ReviewAnnotations.Target("Normal", List.of(205., 10., 255., 60.)), // box moved >= 1px
                new ReviewAnnotations.Target("Missing", List.of(300., 10., 350., 60.)) // added
        );

        var summary = ReviewAnnotations.diffSingleImage(before, after);
        assertEquals(1, summary.editedImageCount());
        assertEquals(1, summary.labelChangedCount());
        assertEquals(1, summary.removedCount());
        assertEquals(1, summary.addedCount());
        assertEquals(1, summary.boxAdjustedCount());
        assertEquals(4, summary.totalCorrectionCount());
        assertEquals(List.of(new ReviewAnnotations.LabelTransition("Bent", "Deformed", 1)), summary.transitions());
        assertEquals(List.of(new ReviewAnnotations.LabelCount("Rusty", 1)), summary.removed());
        assertEquals(List.of(new ReviewAnnotations.LabelCount("Missing", 1)), summary.added());
    }

    @Test void summarizeCorrectionsAggregatesAcrossEditedImagesInTask() throws Exception {
        var mapper = new ObjectMapper();
        var service = new ReviewAnnotations(
                mock(DetectionTaskMapper.class), mock(DetectionTaskAccessPolicy.class), mock(BusinessUserDirectory.class),
                mock(JdbcTemplate.class), mock(TransactionTemplate.class), mapper,
                mock(OssPreviewStorage.class), mock(IndependentVerification.class),
                mock(SingleImagePreviewService.class), mock(DetectionModelCalls.class)
        );
        var task = new DetectionTask();
        task.setTaskId("det_task_corr");
        task.setDispatchId("disp-1");
        task.setLastFinishedEventId("evt-1");
        task.setResultJsonOssKey("result/report.json");
        task.setOriginalImageKeysJson("[\"src/a.jpg\",\"src/b.jpg\",\"src/c.jpg\"]");

        String runPrefix = "det_task_corr\ndisp-1\nevt-1\nresult/report.json\n";
        var sha = java.security.MessageDigest.getInstance("SHA-256");
        String keyA = java.util.HexFormat.of().formatHex(sha.digest((runPrefix + "src/a.jpg").getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        sha.reset();
        String keyB = java.util.HexFormat.of().formatHex(sha.digest((runPrefix + "src/b.jpg").getBytes(java.nio.charset.StandardCharsets.UTF_8)));

        var edA = new ReviewAnnotations.Edition(1, 2L, "emp1", "2026-12-07T14:00:00Z", 100, 100,
                List.of(new ReviewAnnotations.Target("Deformed", List.of(10., 10., 50., 50.))),
                List.of(new ReviewAnnotations.Target("Bent", List.of(10., 10., 50., 50.))));
        var edB = new ReviewAnnotations.Edition(1, 2L, "emp1", "2026-12-07T14:01:00Z", 100, 100,
                List.of(new ReviewAnnotations.Target("Deformed", List.of(10., 10., 50., 50.))),
                List.of(new ReviewAnnotations.Target("Bent", List.of(10., 10., 50., 50.)),
                        new ReviewAnnotations.Target("Rusty", List.of(60., 60., 90., 90.))));

        var root = new java.util.LinkedHashMap<String, Object>();
        root.put(keyA, edA);
        root.put(keyB, edB);
        root.put("archive", java.util.Map.of("prefix", "JY/"));
        task.setReviewAnnotationsJson(mapper.writeValueAsString(root));

        var summary = service.summarizeCorrections(task);
        assertEquals(2, summary.editedImageCount());
        assertEquals(2, summary.labelChangedCount());
        assertEquals(1, summary.removedCount());
        assertEquals(0, summary.addedCount());
        assertEquals(3, summary.totalCorrectionCount());
        assertEquals(List.of(new ReviewAnnotations.LabelTransition("Bent", "Deformed", 2)), summary.transitions());
        assertEquals(List.of(new ReviewAnnotations.LabelCount("Rusty", 1)), summary.removed());

        var emptyTask = new DetectionTask();
        emptyTask.setTaskId("det_task_archive_only");
        emptyTask.setOriginalImageKeysJson("[\"src/z.jpg\"]");
        emptyTask.setReviewAnnotationsJson("{\"archive\":{\"prefix\":\"JY/\"}}");
        var dashboard = service.aggregateCorrections(List.of(task, emptyTask));
        assertEquals(1, dashboard.editedTaskCount());
        assertEquals(2, dashboard.editedImageCount());
        assertEquals(2, dashboard.labelChangedCount());
        assertEquals(1, dashboard.removedCount());
        assertEquals(3, dashboard.totalCorrectionCount());
        assertEquals(List.of(new ReviewAnnotations.LabelTransition("Bent", "Deformed", 2)), dashboard.transitions());
    }
}
