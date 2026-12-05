package com.ruanzhu.doorhandle.module.detection.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.module.infra.service.OssStorageService;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class DetectionUploadApprovalTest {
    final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    final BusinessUserDirectory users=mock(BusinessUserDirectory.class);
    final DetectionWorkUnitAudit audit=mock(DetectionWorkUnitAudit.class);
    final OssStorageService storage=mock(OssStorageService.class);
    final DetectionUploadApproval service=new DetectionUploadApproval(jdbc,users,audit,storage,new ObjectMapper());
    final BusinessUserDirectory.Identity employee=new BusinessUserDirectory.Identity(2,"DET-0001",false);
    final BusinessUserDirectory.Identity boss=new BusinessUserDirectory.Identity(1,"SUP-0001",true);
    Map<String,Object> row(String state){
        return new HashMap<>(Map.of("taskId","upload-1","ownerId",2L,"ownerName","DET-0001",
                "prefix","detection/a/","manifest","[\"detection/a/one.jpg\"]","totalImages",1,
                "version",0,"approvalStatus",state,"complete",1,"status","UPLOADING"));
    }
    void load(Map<String,Object> row){when(jdbc.queryForList(contains("ownerId"),any(Object[].class))).thenReturn(List.of(row));}
    DetectionUploadApproval.Decision decision(int version,String reason){return new DetectionUploadApproval.Decision(version,reason);}

    @Test void employeeSubmitsThenSupervisorRejectsAndEmployeeResubmitsBeforeApproval(){
        var row=row("DRAFT");load(row);when(users.authenticated()).thenReturn(employee);
        when(jdbc.update(contains("upload_approval_version=upload_approval_version+1"),any(Object[].class))).thenReturn(1);
        var receipt=service.submit("upload-1",decision(0,null));assertEquals("PENDING",receipt.uploadApprovalStatus());assertFalse(receipt.usable());
        row.put("approvalStatus","PENDING");row.put("version",1);when(users.authenticated()).thenReturn(boss);
        receipt=service.reject("upload-1",decision(1,"采集信息需核对"));assertEquals("REJECTED",receipt.uploadApprovalStatus());assertEquals("采集信息需核对",receipt.uploadApprovalReason());
        row.put("approvalStatus","REJECTED");row.put("version",2);when(users.authenticated()).thenReturn(employee);
        assertEquals(3,service.submit("upload-1",decision(2,null)).uploadApprovalVersion());
        row.put("approvalStatus","PENDING");row.put("version",3);when(users.authenticated()).thenReturn(boss);
        receipt=service.approve("upload-1",decision(3,null));assertTrue(receipt.usable());assertEquals(4,receipt.uploadApprovalVersion());
        verify(audit,times(4)).record(any(),anyString(),eq("upload-1"),anyString(),anyLong());
    }
    @Test void employeeCannotApproveAndSupervisorDoesNotSubmit(){
        when(users.authenticated()).thenReturn(employee);
        assertEquals(403,assertThrows(BusinessException.class,()->service.approve("upload-1",decision(0,null))).getCode());
        when(users.authenticated()).thenReturn(boss);
        assertEquals(403,assertThrows(BusinessException.class,()->service.submit("upload-1",decision(0,null))).getCode());
        verifyNoInteractions(jdbc,audit);
    }
    @Test void foreignEmployeeCannotSubmit(){
        load(row("DRAFT"));when(users.authenticated()).thenReturn(new BusinessUserDirectory.Identity(3,"DET-0002",false));
        assertEquals(404,assertThrows(BusinessException.class,()->service.submit("upload-1",decision(0,null))).getCode());verifyNoInteractions(audit);
    }
    @Test void staleDecisionAndBlankRejectionCannotWrite(){
        load(row("PENDING"));when(users.authenticated()).thenReturn(boss);
        assertEquals(409,assertThrows(BusinessException.class,()->service.approve("upload-1",decision(1,null))).getCode());
        assertEquals(400,assertThrows(BusinessException.class,()->service.reject("upload-1",decision(0," "))).getCode());verifyNoInteractions(audit);
    }
    @ParameterizedTest @ValueSource(strings={"DRAFT","PENDING","REJECTED"})
    void rawPrefixCannotBypassApproval(String state){
        load(row(state));assertEquals(409,assertThrows(BusinessException.class,()->service.requireDispatchable("detection/a/",null)).getCode());
    }
    @Test void approvedBatchMustBeCompleteAndNotPreviouslyDispatched(){
        var row=row("APPROVED");load(row);row.put("complete",0);
        assertThrows(BusinessException.class,()->service.requireDispatchable("detection/a/",null));
        row.put("complete",1);
        when(jdbc.queryForList(contains("SELECT id FROM"),any(Object[].class))).thenReturn(List.of(Map.of("id",7)));
        assertThrows(BusinessException.class,()->service.requireDispatchable("detection/a/",null));
    }
    @Test void prefixWithoutRegisteredBatchIsRejected(){
        assertEquals(409,assertThrows(BusinessException.class,()->service.requireDispatchable("detection/a/sub/",null)).getCode());
    }
    @Test void exactManifestAndRealObjectsAreRequired(){
        load(row("DRAFT"));when(users.authenticated()).thenReturn(employee);
        for(var keys:List.of(List.<String>of(),List.of("detection/a/other.jpg"),List.of("detection/a/one.jpg","detection/a/one.jpg")))
            assertThrows(BusinessException.class,()->service.completeUpload("upload-1",keys,1024));
        assertThrows(BusinessException.class,()->service.completeUpload("upload-1",List.of("detection/a/one.jpg"),1024));
        verifyNoInteractions(audit);
    }
    @Test void completedEmployeeUploadStaysUnavailableAndSupervisorUploadIsUsable(){
        var row=row("DRAFT");load(row);when(users.authenticated()).thenReturn(employee);
        when(storage.objectSize("detection/a/one.jpg")).thenReturn(100L);
        when(jdbc.update(contains("SET status='UPLOADED'"),any(Object[].class))).thenReturn(1);
        assertFalse(service.completeUpload("upload-1",List.of("detection/a/one.jpg"),1024));
        row.put("ownerId",boss.userId());row.put("ownerName",boss.username());when(users.authenticated()).thenReturn(boss);
        assertTrue(service.completeUpload("upload-1",List.of("detection/a/one.jpg"),1024));
    }

    @Test void inspectManifestObjectsPinpointsMissingEmptyOversizeAndSizeMismatchWithoutDroppingValidFiles(){
        String prefix = "CDHC/主管/SUP-0001/SC/SC-015/images/";
        String okKey = prefix + "ok.jpg";
        String missingKey = prefix + "missing.jpg";
        String truncatedKey = prefix + "truncated.jpg";
        String emptyKey = prefix + "empty.jpg";
        String oversizeKey = prefix + "oversize.jpg";

        when(storage.listObjectSizeSnapshot(prefix)).thenReturn(new OssStorageService.ObjectSizeListing(Map.of(
                okKey, 512L,
                truncatedKey, 128L,
                emptyKey, 0L,
                oversizeKey, 2048L
        )));

        var specs = Map.of(
                okKey, new com.ruanzhu.doorhandle.module.detection.service.detection.DetectionUploadPipelineStore.FileSpec(okKey, "ok.jpg", "ok.jpg", "image/jpeg", 512L),
                missingKey, new com.ruanzhu.doorhandle.module.detection.service.detection.DetectionUploadPipelineStore.FileSpec(missingKey, "missing.jpg", "missing.jpg", "image/jpeg", 600L),
                truncatedKey, new com.ruanzhu.doorhandle.module.detection.service.detection.DetectionUploadPipelineStore.FileSpec(truncatedKey, "truncated.jpg", "truncated.jpg", "image/jpeg", 512L),
                emptyKey, new com.ruanzhu.doorhandle.module.detection.service.detection.DetectionUploadPipelineStore.FileSpec(emptyKey, "empty.jpg", "empty.jpg", "image/jpeg", 400L),
                oversizeKey, new com.ruanzhu.doorhandle.module.detection.service.detection.DetectionUploadPipelineStore.FileSpec(oversizeKey, "oversize.jpg", "oversize.jpg", "image/jpeg", 2048L)
        );

        var report = service.inspectManifestObjects(prefix, List.of(okKey, missingKey, truncatedKey, emptyKey, oversizeKey), specs, 1024L);
        assertFalse(report.verified());
        assertEquals(5, report.expectedCount());
        assertEquals(1, report.verifiedCount());
        assertEquals(512L, report.totalVerifiedBytes());
        assertEquals(List.of(okKey), report.verifiedObjectKeys());
        assertEquals(1, report.missingCount());
        assertEquals(1, report.sizeMismatchCount());
        assertEquals(2, report.invalidSizeCount());
        assertEquals(4, report.defectiveFiles().size());
        assertEquals(List.of("MISSING", "SIZE_MISMATCH", "EMPTY", "OVERSIZE"),
                report.defectiveFiles().stream().map(com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadDefectiveFile::getReason).toList());
    }
}
