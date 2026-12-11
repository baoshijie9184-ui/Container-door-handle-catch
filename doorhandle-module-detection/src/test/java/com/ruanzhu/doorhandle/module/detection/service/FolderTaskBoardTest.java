package com.ruanzhu.doorhandle.module.detection.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.agent.AgentUserDirectory;
import com.ruanzhu.doorhandle.contracts.organization.EmployeeAccountNumbers;
import com.ruanzhu.doorhandle.contracts.organization.EmployeeNumberDirectory;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.module.detection.security.DetectionTaskAccessPolicy;
import com.ruanzhu.doorhandle.module.detection.service.detection.DetectionUploadMetadataStore;
import com.ruanzhu.doorhandle.module.detection.service.impl.DetectionTaskServiceImpl;
import com.ruanzhu.doorhandle.module.infra.service.OssPreviewStorage;
import com.ruanzhu.doorhandle.module.infra.service.OssStorageService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class FolderTaskBoardTest {
    @Test void onlyImageDirectoriesCanBecomeAssignments() {
        for(var path:new String[]{"detection/","detection/采集 01/Original/","CDHC/员工/上传图片/DET-0001/批次/images/"}) FolderTaskBoard.validatePrefix(path);
        for(var path:new String[]{"","other/","detection/../","detection/a//b/","detection/Result/","detection/folder-results/x/","CDHC/主管/检测图片/SUP-0001/","CDHC/员工/复检图片/DET-001/","CDHC/员工/质检图片/DET-001/","CDHC/员工/质检图片/DET-0001/"})
            assertThrows(BusinessException.class,()->FolderTaskBoard.validatePrefix(path));
        assertTrue(FolderTaskBoard.imageKey("图一.JPG"));
        assertFalse(FolderTaskBoard.imageKey("detection_results.json"));
    }

    @Test void verificationRowsAndTotalsExcludeLinkedUploadsButUploadHistoryRemainsAvailable() {
        var db=mock(NamedParameterJdbcTemplate.class);
        var users=mock(BusinessUserDirectory.class);
        var access=mock(DetectionTaskAccessPolicy.class);
        when(access.currentSqlScope("t.")).thenReturn(new DetectionTaskAccessPolicy.SqlScope("1=1",Map.of()));
        when(access.qualityAssigneeSql("t.",":actor",":username")).thenReturn("t.assignee_user_id=:actor");
        when(users.authenticated()).thenReturn(new BusinessUserDirectory.Identity(1L,"SUP-0001",true),
                new BusinessUserDirectory.Identity(2L,"DET-0001",false),
                new BusinessUserDirectory.Identity(1L,"SUP-0001",true));
        when(db.queryForObject(anyString(),any(SqlParameterSource.class),eq(Long.class))).thenReturn(1L);
        when(db.queryForList(anyString(),any(SqlParameterSource.class))).thenReturn(List.of());
        var board=new FolderTaskBoard(db,mock(OssPreviewStorage.class),mock(DetectionTaskServiceImpl.class),
                access,users,mock(EmployeeAccountNumbers.class),mock(EmployeeNumberDirectory.class),
                mock(AgentUserDirectory.class),mock(OssStorageService.class),mock(DetectionUploadMetadataStore.class),
                mock(DetectionWorkUnitAudit.class),mock(DetectionUploadApproval.class),new ObjectMapper());

        board.list("WAITING_CHECK",null,null,false,false,null,"verification",null,1,20);
        board.list(null,null,null,true,false,null,null,"verification",1,20);
        board.uploads("team",null,null,null,false,null,1,20);

        var counts=ArgumentCaptor.forClass(String.class);
        var rows=ArgumentCaptor.forClass(String.class);
        verify(db,times(3)).queryForObject(counts.capture(),any(SqlParameterSource.class),eq(Long.class));
        verify(db,times(3)).queryForList(rows.capture(),any(SqlParameterSource.class));
        for(int i=0;i<2;i++){
            String where=counts.getAllValues().get(i).substring("SELECT COUNT(*)".length());
            assertTrue(where.contains("NOT EXISTS ("));
            assertTrue(where.contains("a.source_batch_id=t.task_id"));
            assertTrue(where.contains("BINARY t.source_oss_prefix=BINARY f.source_oss_prefix"));
            assertTrue(rows.getAllValues().get(i).contains(where));
        }
        assertTrue(counts.getAllValues().get(1).contains("t.assignee_user_id=:actor"));
        assertTrue(counts.getAllValues().get(1).contains("'FOLLOW_UP'"));
        assertFalse(counts.getAllValues().get(2).contains("a.source_batch_id=t.task_id"));
        assertTrue(rows.getAllValues().get(2).contains("AS formalVerificationTaskId"));

        var missingImages = new HashMap<String,Object>(Map.of("flow","RECHECK_REQUIRED","recheckOriginalKeys","[]"));
        var verifiedImages = new HashMap<String,Object>(Map.of("flow","RECHECK_REQUIRED","recheckOriginalKeys","[\"detection/Original/images/01.jpg\"]"));
        when(db.queryForList(anyString(),any(SqlParameterSource.class))).thenReturn(List.of(missingImages,verifiedImages));
        var followUp = board.list("FOLLOW_UP",null,null,false,false,null,"verification",null,1,20).items();
        assertTrue(followUp.get(0).get("recheckBlockedReason").toString().contains("原图清单"));
        assertNull(followUp.get(1).get("recheckBlockedReason"));
        assertFalse(followUp.get(0).containsKey("recheckOriginalKeys"));
        assertFalse(followUp.get(1).containsKey("recheckOriginalKeys"));
    }

    @Test void uploadRecordsExposeEffectiveLifecycleStageAndOperatorLabels() {
        var db = mock(NamedParameterJdbcTemplate.class);
        var users = mock(BusinessUserDirectory.class);
        var access = mock(DetectionTaskAccessPolicy.class);
        var staff = mock(EmployeeAccountNumbers.class);
        var personnel = mock(EmployeeNumberDirectory.class);
        when(access.currentSqlScope("t.")).thenReturn(new DetectionTaskAccessPolicy.SqlScope("1=1", Map.of()));
        when(users.authenticated()).thenReturn(new BusinessUserDirectory.Identity(1L, "SUP-001", true));
        when(db.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class))).thenReturn(2L);

        var dispatchedUpload = new HashMap<String, Object>();
        dispatchedUpload.put("taskId", "upload_1");
        dispatchedUpload.put("uploadNumber", "SC-343");
        dispatchedUpload.put("canReadTask", 1);
        dispatchedUpload.put("prefix", "detection/SC-343/");
        dispatchedUpload.put("listPhase", "READY");
        dispatchedUpload.put("modelStatus", "UPLOADED");
        dispatchedUpload.put("reviewStatus", "PENDING");
        dispatchedUpload.put("recordedId", 1L);
        dispatchedUpload.put("recordedName", "SUP-001");
        dispatchedUpload.put("usable", 0);

        var reviewingUpload = new HashMap<String, Object>();
        reviewingUpload.put("taskId", "upload_2");
        reviewingUpload.put("uploadNumber", "SC-014");
        reviewingUpload.put("canReadTask", 1);
        reviewingUpload.put("prefix", "detection/SC-014/");
        reviewingUpload.put("listPhase", "VERIFYING");
        reviewingUpload.put("modelStatus", "COMPLETED");
        reviewingUpload.put("reviewStatus", "PENDING");
        reviewingUpload.put("recordedId", 2L);
        reviewingUpload.put("recordedName", "DET-080");
        reviewingUpload.put("rawAssigneeId", 33L);
        reviewingUpload.put("rawAssignee", "DET-004");
        reviewingUpload.put("usable", 0);

        var childRun = new HashMap<String, Object>();
        childRun.put("prefix", "detection/SC-343/");
        childRun.put("childTaskId", "det_folder_343");
        childRun.put("childAssignmentVersion", 2);
        childRun.put("childWorkUnitStatus", "ASSIGNED");
        childRun.put("listPhase", "CHECKED");
        childRun.put("modelStatus", "COMPLETED");
        childRun.put("reviewStatus", "REVIEWED");
        childRun.put("wuAssigneeId", "20");
        childRun.put("wuAssigneeName", "DET-001");
        childRun.put("reviewerId", 1L);
        childRun.put("reviewer", "SUP-001");

        when(db.queryForList(anyString(), any(SqlParameterSource.class)))
                .thenReturn(List.of(dispatchedUpload, reviewingUpload))
                .thenReturn(List.of())
                .thenReturn(List.of(childRun));
        when(staff.resolve(anySet(), anySet())).thenReturn(List.of(
                new EmployeeAccountNumbers.BoundAccount(1L, "SUP-001", new EmployeeNumberDirectory.EmployeeLabel("SUP-001", "张主管")),
                new EmployeeAccountNumbers.BoundAccount(2L, "DET-080", new EmployeeNumberDirectory.EmployeeLabel("DET-080", "周检")),
                new EmployeeAccountNumbers.BoundAccount(20L, "DET-001", new EmployeeNumberDirectory.EmployeeLabel("DET-001", "张三")),
                new EmployeeAccountNumbers.BoundAccount(33L, "DET-004", new EmployeeNumberDirectory.EmployeeLabel("DET-004", "李四"))
        ));
        when(personnel.findByNumbers(anySet())).thenReturn(List.of());

        var board = new FolderTaskBoard(db, mock(OssPreviewStorage.class), mock(DetectionTaskServiceImpl.class),
                access, users, staff, personnel, mock(AgentUserDirectory.class), mock(OssStorageService.class),
                mock(DetectionUploadMetadataStore.class), mock(DetectionWorkUnitAudit.class),
                mock(DetectionUploadApproval.class), new ObjectMapper());

        var items = board.uploads("team", null, null, null, false, null, 1, 20).items();
        assertEquals(2, items.size());
        assertEquals(true, items.get(0).get("dispatched"));
        assertEquals("det_folder_343", items.get(0).get("dispatchedTaskId"));
        assertEquals(2, items.get(0).get("childAssignmentVersion"));
        assertEquals("ASSIGNED", items.get(0).get("childWorkUnitStatus"));
        assertEquals("CHECKED", items.get(0).get("effectiveListPhase"));
        assertEquals("DONE", items.get(0).get("phase"));
        assertEquals("张三", items.get(0).get("detectorName"));
        assertEquals("DET-001", items.get(0).get("detectorEmployeeNumber"));
        assertEquals("张主管", items.get(0).get("verifierName"));
        assertEquals("SUP-001", items.get(0).get("verifierEmployeeNumber"));
        assertFalse(items.get(0).containsKey("rawAssignee"));

        assertEquals(false, items.get(1).get("dispatched"));
        assertEquals("VERIFYING", items.get(1).get("effectiveListPhase"));
        assertEquals("VERIFYING", items.get(1).get("phase"));
        assertEquals("周检", items.get(1).get("detectorName"));
        assertEquals("DET-080", items.get(1).get("detectorEmployeeNumber"));
        assertEquals("李四", items.get(1).get("verifierName"));
        assertEquals("DET-004", items.get(1).get("verifierEmployeeNumber"));
    }

    @Test void awaitingDispatchUploadsHandleRowsWithoutAssigneeOrReviewer() {
        var db = mock(NamedParameterJdbcTemplate.class);
        var users = mock(BusinessUserDirectory.class);
        var access = mock(DetectionTaskAccessPolicy.class);
        var staff = mock(EmployeeAccountNumbers.class);
        var personnel = mock(EmployeeNumberDirectory.class);
        when(access.currentSqlScope("t.")).thenReturn(new DetectionTaskAccessPolicy.SqlScope("1=1", Map.of()));
        when(users.authenticated()).thenReturn(new BusinessUserDirectory.Identity(1L, "SUP-001", true));
        when(db.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class))).thenReturn(1L);

        var awaitingUpload = new HashMap<String, Object>();
        awaitingUpload.put("taskId", "upload_ready_1");
        awaitingUpload.put("uploadNumber", "SC-280");
        awaitingUpload.put("canReadTask", 1);
        awaitingUpload.put("prefix", "detection/SC-280/");
        awaitingUpload.put("listPhase", "READY");
        awaitingUpload.put("modelStatus", "UPLOADED");
        awaitingUpload.put("reviewStatus", null);
        awaitingUpload.put("recordedId", 1L);
        awaitingUpload.put("recordedName", "SUP-001");
        awaitingUpload.put("rawAssigneeId", null);
        awaitingUpload.put("rawAssignee", null);
        awaitingUpload.put("rawReviewerId", null);
        awaitingUpload.put("rawReviewer", null);
        awaitingUpload.put("usable", 1);

        when(db.queryForList(anyString(), any(SqlParameterSource.class)))
                .thenReturn(List.of(awaitingUpload))
                .thenReturn(List.of())
                .thenReturn(List.of());
        when(staff.resolve(anySet(), anySet())).thenReturn(List.of(
                new EmployeeAccountNumbers.BoundAccount(1L, "SUP-001", new EmployeeNumberDirectory.EmployeeLabel("SUP-001", "张主管"))
        ));
        when(personnel.findByNumbers(anySet())).thenReturn(List.of());

        var board = new FolderTaskBoard(db, mock(OssPreviewStorage.class), mock(DetectionTaskServiceImpl.class),
                access, users, staff, personnel, mock(AgentUserDirectory.class), mock(OssStorageService.class),
                mock(DetectionUploadMetadataStore.class), mock(DetectionWorkUnitAudit.class),
                mock(DetectionUploadApproval.class), new ObjectMapper());

        var items = board.uploads("team", null, null, null, true, null, 1, 20).items();
        assertEquals(1, items.size());
        assertEquals(false, items.get(0).get("dispatched"));
        assertEquals("READY", items.get(0).get("effectiveListPhase"));
        assertEquals(true, items.get(0).get("usable"));
        assertEquals(false, items.get(0).get("canDispatchReview"));
        assertNull(items.get(0).get("verifierName"));

        var countSql = ArgumentCaptor.forClass(String.class);
        verify(db).queryForObject(countSql.capture(), any(SqlParameterSource.class), eq(Long.class));
        assertTrue(countSql.getValue().contains("c.flow_status IN ('PENDING_REVIEW'"));
        assertTrue(countSql.getValue().contains("COALESCE(c.assignee,'')='' AND c.assignee_user_id IS NULL"));
    }

    @Test void awaitingDispatchUploadsExposeCanDispatchReviewForCompletedUnassignedChild() {
        var db = mock(NamedParameterJdbcTemplate.class);
        var users = mock(BusinessUserDirectory.class);
        var access = mock(DetectionTaskAccessPolicy.class);
        var staff = mock(EmployeeAccountNumbers.class);
        var personnel = mock(EmployeeNumberDirectory.class);
        when(access.currentSqlScope("t.")).thenReturn(new DetectionTaskAccessPolicy.SqlScope("1=1", Map.of()));
        when(users.authenticated()).thenReturn(new BusinessUserDirectory.Identity(1L, "SUP-001", true));
        when(db.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class))).thenReturn(1L);

        var uploadRow = new HashMap<String, Object>();
        uploadRow.put("taskId", "upload_343");
        uploadRow.put("uploadNumber", "SC-343");
        uploadRow.put("canReadTask", 1);
        uploadRow.put("prefix", "detection/SC-343/");
        uploadRow.put("listPhase", "READY");
        uploadRow.put("modelStatus", "UPLOADED");
        uploadRow.put("rawFlowStatus", null);
        uploadRow.put("reviewStatus", null);
        uploadRow.put("recordedId", 1L);
        uploadRow.put("recordedName", "SUP-001");
        uploadRow.put("usable", 0);

        var childRow = new HashMap<String, Object>();
        childRow.put("prefix", "detection/SC-343/");
        childRow.put("childTaskId", "det_folder_343");
        childRow.put("childAssignmentVersion", 1);
        childRow.put("childWorkUnitStatus", "COMPLETED");
        childRow.put("listPhase", "WAITING_CHECK");
        childRow.put("modelStatus", "COMPLETED");
        childRow.put("flowStatus", "PENDING_REVIEW");
        childRow.put("reviewStatus", "PENDING");
        childRow.put("wuAssigneeId", "2");
        childRow.put("wuAssigneeName", "DET-001");
        childRow.put("assigneeId", null);
        childRow.put("assignee", null);

        when(db.queryForList(anyString(), any(SqlParameterSource.class)))
                .thenReturn(List.of(uploadRow))
                .thenReturn(List.of())
                .thenReturn(List.of(childRow));
        when(staff.resolve(anySet(), anySet())).thenReturn(List.of(
                new EmployeeAccountNumbers.BoundAccount(1L, "SUP-001", new EmployeeNumberDirectory.EmployeeLabel("SUP-001", "张主管")),
                new EmployeeAccountNumbers.BoundAccount(2L, "DET-001", new EmployeeNumberDirectory.EmployeeLabel("DET-001", "张三"))
        ));
        when(personnel.findByNumbers(anySet())).thenReturn(List.of());

        var board = new FolderTaskBoard(db, mock(OssPreviewStorage.class), mock(DetectionTaskServiceImpl.class),
                access, users, staff, personnel, mock(AgentUserDirectory.class), mock(OssStorageService.class),
                mock(DetectionUploadMetadataStore.class), mock(DetectionWorkUnitAudit.class),
                mock(DetectionUploadApproval.class), new ObjectMapper());

        var items = board.uploads("team", null, null, null, true, null, 1, 20).items();
        assertEquals(1, items.size());
        assertEquals(true, items.get(0).get("dispatched"));
        assertEquals("det_folder_343", items.get(0).get("dispatchedTaskId"));
        assertEquals(false, items.get(0).get("usable"));
        assertEquals(true, items.get(0).get("canDispatchReview"));
        assertEquals("MODEL_DONE", items.get(0).get("phase"));
    }

    @Test void legacyVerificationNumbersDisplayAsFjAndSearchMatchesBoth() {
        var db = mock(NamedParameterJdbcTemplate.class);
        var users = mock(BusinessUserDirectory.class);
        var access = mock(DetectionTaskAccessPolicy.class);
        var staff = mock(EmployeeAccountNumbers.class);
        var personnel = mock(EmployeeNumberDirectory.class);
        when(access.currentSqlScope("t.")).thenReturn(new DetectionTaskAccessPolicy.SqlScope("1=1", Map.of()));
        when(access.qualityAssigneeSql("t.", ":actor", ":username")).thenReturn("t.assignee_user_id=:actor");
        when(users.authenticated()).thenReturn(new BusinessUserDirectory.Identity(1L, "SUP-001", true));
        when(db.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class))).thenReturn(1L);

        var row = new HashMap<String, Object>();
        row.put("taskId", "task_343");
        row.put("taskNumber", "JC-343");
        row.put("uploadNumber", "SC-343");
        row.put("detectionNumber", "JC-343");
        row.put("verificationNumber", "JY-343");
        row.put("flow", "CONFIRMED");
        when(db.queryForList(anyString(), any(SqlParameterSource.class))).thenReturn(List.of(row));
        when(staff.resolve(anySet(), anySet())).thenReturn(List.of());
        when(personnel.findByNumbers(anySet())).thenReturn(List.of());

        var board = new FolderTaskBoard(db, mock(OssPreviewStorage.class), mock(DetectionTaskServiceImpl.class),
                access, users, staff, personnel, mock(AgentUserDirectory.class), mock(OssStorageService.class),
                mock(DetectionUploadMetadataStore.class), mock(DetectionWorkUnitAudit.class),
                mock(DetectionUploadApproval.class), new ObjectMapper());

        var items = board.list(null, "FJ-343", null, false, false, null, "verification", null, 1, 20).items();
        assertEquals(1, items.size());
        assertEquals("FJ-343", items.get(0).get("verificationNumber"));
        assertEquals("FJ-343", items.get(0).get("taskNumber"));
        assertEquals("FJ-343", items.get(0).get("folder"));

        var params = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(db).queryForObject(anyString(), params.capture(), eq(Long.class));
        assertEquals("FJ-343", params.getValue().getValue("q"));
        assertEquals("JY-343", params.getValue().getValue("qLegacy"));
    }

    @Test void uploadPhaseFilterUsesEffectiveChildStageAndMapsWaitingCheckToModelDone() {
        var db = mock(NamedParameterJdbcTemplate.class);
        var users = mock(BusinessUserDirectory.class);
        var access = mock(DetectionTaskAccessPolicy.class);
        when(access.currentSqlScope("t.")).thenReturn(new DetectionTaskAccessPolicy.SqlScope("1=1", Map.of()));
        when(access.currentSqlScope("c.")).thenReturn(new DetectionTaskAccessPolicy.SqlScope("1=1", Map.of()));
        when(users.authenticated()).thenReturn(new BusinessUserDirectory.Identity(1L, "SUP-001", true));
        when(db.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class))).thenReturn(0L);
        when(db.queryForList(anyString(), any(SqlParameterSource.class))).thenReturn(List.of());

        var board = new FolderTaskBoard(db, mock(OssPreviewStorage.class), mock(DetectionTaskServiceImpl.class),
                access, users, mock(EmployeeAccountNumbers.class), mock(EmployeeNumberDirectory.class),
                mock(AgentUserDirectory.class), mock(OssStorageService.class), mock(DetectionUploadMetadataStore.class),
                mock(DetectionWorkUnitAudit.class), mock(DetectionUploadApproval.class), new ObjectMapper());

        board.uploads("team", null, null, "MODEL_DONE", false, null, 1, 20);

        var countSql = ArgumentCaptor.forClass(String.class);
        var params = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(db).queryForObject(countSql.capture(), params.capture(), eq(Long.class));
        String sql = countSql.getValue();
        assertTrue(sql.contains("COALESCE((SELECT CASE ("));
        assertTrue(sql.contains("c.task_type='OSS_FOLDER' AND c.status<>'CANCELLED'"));
        assertTrue(sql.contains("WHEN 'WAITING_CHECK' THEN 'MODEL_DONE'"));
        assertTrue(sql.contains("WHEN 'READY' THEN 'DETECTING'"));
        assertTrue(sql.contains("WHEN 'CHECKED' THEN 'DONE'"));
        assertTrue(sql.contains("t.upload_approval_status='APPROVED'"));
        assertEquals("MODEL_DONE", params.getValue().getValue("phase"));
    }

    @Test void supervisorDetectionTaskListIncludesWaitingCheckAsModelDoneAndAlignsWithBoardPhases() {
        var db = mock(NamedParameterJdbcTemplate.class);
        var users = mock(BusinessUserDirectory.class);
        var access = mock(DetectionTaskAccessPolicy.class);
        when(access.currentSqlScope("t.")).thenReturn(new DetectionTaskAccessPolicy.SqlScope("1=1", Map.of()));
        when(access.qualityAssigneeSql("t.", ":actor", ":username")).thenReturn("t.assignee_user_id=:actor");
        when(users.authenticated()).thenReturn(new BusinessUserDirectory.Identity(1L, "SUP-001", true));
        when(db.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class))).thenReturn(0L);
        when(db.queryForList(anyString(), any(SqlParameterSource.class))).thenReturn(List.of());

        var board = new FolderTaskBoard(db, mock(OssPreviewStorage.class), mock(DetectionTaskServiceImpl.class),
                access, users, mock(EmployeeAccountNumbers.class), mock(EmployeeNumberDirectory.class),
                mock(AgentUserDirectory.class), mock(OssStorageService.class), mock(DetectionUploadMetadataStore.class),
                mock(DetectionWorkUnitAudit.class), mock(DetectionUploadApproval.class), new ObjectMapper());

        board.list("MODEL_DONE", null, null, false, false, null, "detection", null, 1, 20);

        var countSql = ArgumentCaptor.forClass(String.class);
        var params = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(db).queryForObject(countSql.capture(), params.capture(), eq(Long.class));
        String sql = countSql.getValue();
        assertTrue(sql.contains("WHEN 'WAITING_CHECK' THEN 'MODEL_DONE'"));
        assertTrue(sql.contains("WHEN 'FOLLOW_UP' THEN 'MODEL_DONE'"));
        assertEquals("MODEL_DONE", params.getValue().getValue("phase"));
        @SuppressWarnings("unchecked")
        var listPhases = (java.util.Set<String>) params.getValue().getValue("listPhases");
        assertTrue(listPhases.contains("WAITING_CHECK"));
        assertTrue(listPhases.contains("FOLLOW_UP"));
        assertTrue(listPhases.contains("READY"));
        assertTrue(listPhases.contains("DETECTING"));
        assertFalse(listPhases.contains("VERIFYING"));
        assertFalse(listPhases.contains("CHECKED"));
    }

    @Test void readPageShortCircuitsEmptyAndOutOfRangePagesWithoutDataQuery() {
        var db = mock(NamedParameterJdbcTemplate.class);
        var users = mock(BusinessUserDirectory.class);
        var access = mock(DetectionTaskAccessPolicy.class);
        var staff = mock(EmployeeAccountNumbers.class);
        when(access.currentSqlScope("t.")).thenReturn(new DetectionTaskAccessPolicy.SqlScope("1=1", Map.of()));
        when(access.qualityAssigneeSql("t.", ":actor", ":username")).thenReturn("t.assignee_user_id=:actor");
        when(users.authenticated()).thenReturn(new BusinessUserDirectory.Identity(1L, "SUP-001", true));
        when(db.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class))).thenReturn(0L, 15L);

        var board = new FolderTaskBoard(db, mock(OssPreviewStorage.class), mock(DetectionTaskServiceImpl.class),
                access, users, staff, mock(EmployeeNumberDirectory.class), mock(AgentUserDirectory.class),
                mock(OssStorageService.class), mock(DetectionUploadMetadataStore.class),
                mock(DetectionWorkUnitAudit.class), mock(DetectionUploadApproval.class), new ObjectMapper());

        var empty = board.list(null, null, null, false, false, null, null, null, 1, 20);
        assertEquals(0L, empty.total());
        assertTrue(empty.items().isEmpty());

        var beyond = board.list(null, null, null, false, false, null, null, null, 3, 20);
        assertEquals(15L, beyond.total());
        assertTrue(beyond.items().isEmpty());

        verify(db, never()).queryForList(anyString(), any(SqlParameterSource.class));
        verifyNoInteractions(staff);
    }

    @Test void supervisorBoardIncludesUsableAwaitingUploadsInReadyAndMovesDispatchedReadyFoldersToDetecting() {
        var db = mock(NamedParameterJdbcTemplate.class);
        var users = mock(BusinessUserDirectory.class);
        var access = mock(DetectionTaskAccessPolicy.class);
        var staff = mock(EmployeeAccountNumbers.class);
        var personnel = mock(EmployeeNumberDirectory.class);
        when(access.currentSqlScope("t.")).thenReturn(new DetectionTaskAccessPolicy.SqlScope("1=1", Map.of()));
        when(access.qualityAssigneeSql("t.", ":actor", ":username")).thenReturn("t.assignee_user_id=:actor");
        when(users.authenticated()).thenReturn(new BusinessUserDirectory.Identity(1L, "SUP-001", true));
        when(db.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class))).thenReturn(1L);

        var awaitingUpload = new HashMap<String, Object>();
        awaitingUpload.put("taskId", "upload_327");
        awaitingUpload.put("taskNumber", "SC-327");
        awaitingUpload.put("uploadNumber", "SC-327");
        awaitingUpload.put("taskType", "BATCH");
        awaitingUpload.put("modelStatus", "UPLOADED");
        awaitingUpload.put("phase", "READY");
        awaitingUpload.put("listPhase", "READY");
        awaitingUpload.put("usable", 1);
        when(db.queryForList(anyString(), any(SqlParameterSource.class))).thenReturn(List.of(awaitingUpload));
        when(staff.resolve(anySet(), anySet())).thenReturn(List.of());

        var board = new FolderTaskBoard(db, mock(OssPreviewStorage.class), mock(DetectionTaskServiceImpl.class),
                access, users, staff, personnel, mock(AgentUserDirectory.class), mock(OssStorageService.class),
                mock(DetectionUploadMetadataStore.class), mock(DetectionWorkUnitAudit.class),
                mock(DetectionUploadApproval.class), new ObjectMapper());

        var items = board.list("READY", null, null, false, false, null, null, null, 1, 20).items();
        assertEquals(1, items.size());
        assertEquals(true, items.get(0).get("usable"));

        var countSql = ArgumentCaptor.forClass(String.class);
        var rowsSql = ArgumentCaptor.forClass(String.class);
        verify(db).queryForObject(countSql.capture(), any(SqlParameterSource.class), eq(Long.class));
        verify(db, times(2)).queryForList(rowsSql.capture(), any(SqlParameterSource.class));
        String sql = countSql.getValue();
        assertTrue(sql.contains("t.task_type='OSS_FOLDER' AND t.status IN ('READY','PENDING','UPLOADING') THEN 'DETECTING'"));
        assertTrue(sql.contains("t.upload_approval_status='APPROVED'"));
        assertTrue(rowsSql.getAllValues().get(0).contains("AS noDetectionImages"));
        assertTrue(rowsSql.getAllValues().get(0).contains("$.detectorUserId"));
        assertTrue(rowsSql.getAllValues().get(1).contains("FROM quality_report"));
    }

    @Test void uploadsExposeEffectiveProcessedAndMissedImageCountsFromDispatchedChildOrUploadRow() {
        var db = mock(NamedParameterJdbcTemplate.class);
        var users = mock(BusinessUserDirectory.class);
        var access = mock(DetectionTaskAccessPolicy.class);
        var staff = mock(EmployeeAccountNumbers.class);
        var personnel = mock(EmployeeNumberDirectory.class);
        when(access.currentSqlScope("t.")).thenReturn(new DetectionTaskAccessPolicy.SqlScope("1=1", Map.of()));
        when(access.currentTaskReadSqlScope("t.")).thenReturn(new DetectionTaskAccessPolicy.SqlScope("1=1", Map.of()));
        when(users.authenticated()).thenReturn(new BusinessUserDirectory.Identity(1L, "SUP-001", true));
        when(db.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class))).thenReturn(2L);

        var dispatchedUpload = new HashMap<String, Object>();
        dispatchedUpload.put("taskId", "upload_343");
        dispatchedUpload.put("uploadNumber", "SC-343");
        dispatchedUpload.put("prefix", "detection/SC-343/");
        dispatchedUpload.put("canReadTask", 1);
        dispatchedUpload.put("totalImages", 744);
        dispatchedUpload.put("processedImages", 0);
        dispatchedUpload.put("failedImages", 0);
        dispatchedUpload.put("noDetectionImages", null);
        dispatchedUpload.put("modelStatus", "UPLOADED");
        dispatchedUpload.put("listPhase", "READY");
        dispatchedUpload.put("usable", 0);

        var directUpload = new HashMap<String, Object>();
        directUpload.put("taskId", "upload_100");
        directUpload.put("uploadNumber", "SC-100");
        directUpload.put("prefix", "detection/SC-100/");
        directUpload.put("canReadTask", 1);
        directUpload.put("totalImages", 200);
        directUpload.put("processedImages", 200);
        directUpload.put("failedImages", 0);
        directUpload.put("noDetectionImages", 5L);
        directUpload.put("modelStatus", "COMPLETED");
        directUpload.put("listPhase", "CHECKED");
        directUpload.put("reviewStatus", "REVIEWED");
        directUpload.put("usable", 0);

        var child = new HashMap<String, Object>();
        child.put("prefix", "detection/SC-343/");
        child.put("childTaskId", "det_folder_343");
        child.put("listPhase", "WAITING_CHECK");
        child.put("modelStatus", "COMPLETED");
        child.put("reviewStatus", "PENDING");
        child.put("totalImages", 744);
        child.put("processedImages", 744);
        child.put("failedImages", 0);
        child.put("noDetectionImages", 12L);

        when(db.queryForList(anyString(), any(SqlParameterSource.class)))
                .thenReturn(List.of(dispatchedUpload, directUpload))
                .thenReturn(List.of())
                .thenReturn(List.of(child));
        when(staff.resolve(anySet(), anySet())).thenReturn(List.of());
        when(personnel.findByNumbers(any())).thenReturn(List.of());

        var board = new FolderTaskBoard(db, mock(OssPreviewStorage.class), mock(DetectionTaskServiceImpl.class),
                access, users, staff, personnel, mock(AgentUserDirectory.class), mock(OssStorageService.class),
                mock(DetectionUploadMetadataStore.class), mock(DetectionWorkUnitAudit.class),
                mock(DetectionUploadApproval.class), new ObjectMapper());

        var items = board.uploads("team", null, null, null, false, null, 1, 5).items();
        assertEquals(2, items.size());
        assertEquals(744, items.get(0).get("effectiveProcessedImages"));
        assertEquals(744, items.get(0).get("effectiveTotalImages"));
        assertEquals(12L, items.get(0).get("noDetectionImages"));
        assertEquals(200, items.get(1).get("effectiveProcessedImages"));
        assertEquals(200, items.get(1).get("effectiveTotalImages"));
        assertEquals(5L, items.get(1).get("noDetectionImages"));

        var sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(db, times(4)).queryForList(sqlCaptor.capture(), any(SqlParameterSource.class));
        assertTrue(sqlCaptor.getAllValues().get(0).contains("AS noDetectionImages"));
        assertTrue(sqlCaptor.getAllValues().get(2).contains("AS noDetectionImages"));
        assertTrue(sqlCaptor.getAllValues().get(3).contains("FROM quality_report"));
    }
}
