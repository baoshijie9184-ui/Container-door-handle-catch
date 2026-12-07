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
}
