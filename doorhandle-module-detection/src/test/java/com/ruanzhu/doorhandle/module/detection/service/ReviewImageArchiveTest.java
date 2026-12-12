package com.ruanzhu.doorhandle.module.detection.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.module.detection.entity.DetectionTask;
import com.ruanzhu.doorhandle.module.infra.service.OssStorageService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import java.io.InputStream;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.junit.jupiter.api.Assertions.*;

class ReviewImageArchiveTest {
    @Test void savesActualReviewerAndEditedImageBeforePublishingReference() throws Exception {
        var users=mock(BusinessUserDirectory.class);var annotations=mock(ReviewAnnotations.class);
        var oss=mock(OssStorageService.class);var db=mock(JdbcTemplate.class);var json=new ObjectMapper();
        when(users.authenticated()).thenReturn(new BusinessUserDirectory.Identity(7,"reviewer",true));
        when(users.employeeNumber(7)).thenReturn("SUP-0002");
        var task=new DetectionTask();task.setId(1L);task.setTaskId("det_one");task.setCreatedBy("DET-0001");
        task.setUploadNumber("SC-003");task.setDetectionNumber("JC-004");task.setVerificationNumber("FJ-005");
        task.setOriginalImageKeysJson("[\"detection/old/source.jpg\"]");task.setConfirmedDefectCount(1);task.setFalsePositiveCount(0);
        byte[] bytes={1,2,3};
        when(annotations.exportImage(eq(task),eq("detection/old/source.jpg"),any())).thenReturn(new ReviewAnnotations.Exported(bytes,2,List.of()));
        var writes=new LinkedHashMap<String,byte[]>();
        doAnswer(call->{writes.put(call.getArgument(0),((InputStream)call.getArgument(1)).readAllBytes());return null;})
                .when(oss).putObject(anyString(),any(),anyLong(),anyString());
        when(db.update(anyString(),any(Object[].class))).thenReturn(1);
        var service=new ReviewImageArchive(users,annotations,oss,db,json);service.archive(task);
        assertEquals(2,writes.size());
        var image=writes.keySet().iterator().next();
        assertTrue(image.startsWith("CDHC/主管/SUP-002/FJ/FJ-005/"));
        assertArrayEquals(bytes,writes.get(image));
        var metadata=json.readTree(writes.values().stream().skip(1).findFirst().orElseThrow());
        assertEquals("复检图片",metadata.path("stage").asText());
        assertEquals("SUP-0002",metadata.path("operator").path("employeeNumber").asText());
        assertEquals(2,metadata.path("images").get(0).path("annotationRevision").asInt());
        var order=inOrder(oss,db);order.verify(oss,times(2)).putObject(anyString(),any(),anyLong(),anyString());
        order.verify(db).update(anyString(),any(Object[].class));
        reset(oss,db);
        doThrow(new RuntimeException("offline")).when(oss).putObject(anyString(),any(),anyLong(),anyString());
        assertThrows(BusinessException.class,()->service.archive(task));
        verifyNoInteractions(db);
    }

    @Test void archiveAsyncRunsInBackgroundAndSavesReference() throws Exception {
        var users=mock(BusinessUserDirectory.class);var annotations=mock(ReviewAnnotations.class);
        var oss=mock(OssStorageService.class);var db=mock(JdbcTemplate.class);var json=new ObjectMapper();
        when(users.authenticated()).thenReturn(new BusinessUserDirectory.Identity(7,"reviewer",true));
        when(users.employeeNumber(7)).thenReturn("SUP-0002");
        var task=new DetectionTask();task.setId(2L);task.setTaskId("det_async");task.setCreatedBy("DET-0001");
        task.setUploadNumber("SC-003");task.setDetectionNumber("JC-004");task.setVerificationNumber("FJ-006");
        task.setOriginalImageKeysJson("[]");task.setConfirmedDefectCount(0);task.setFalsePositiveCount(0);
        var latch=new java.util.concurrent.CountDownLatch(1);
        when(db.update(anyString(),any(Object[].class))).thenAnswer(inv->{latch.countDown();return 1;});
        var service=new ReviewImageArchive(users,annotations,oss,db,json);
        service.archiveAsync(task);
        assertTrue(latch.await(5, java.util.concurrent.TimeUnit.SECONDS));
        verify(oss,times(1)).putObject(contains("metadata.json"),any(),anyLong(),eq("application/json"));
        verify(db,times(1)).update(anyString(),any(Object[].class));
    }
}
