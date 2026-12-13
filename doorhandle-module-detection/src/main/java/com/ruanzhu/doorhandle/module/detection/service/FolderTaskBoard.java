package com.ruanzhu.doorhandle.module.detection.service;

import com.ruanzhu.doorhandle.contracts.detection.InspectionTerms;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.agent.AgentUserDirectory;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.contracts.organization.EmployeeAccountNumbers;
import com.ruanzhu.doorhandle.contracts.organization.EmployeeNumberDirectory;
import com.ruanzhu.doorhandle.contracts.organization.EmployeeNumberDirectory.EmployeeLabel;
import com.ruanzhu.doorhandle.module.detection.security.DetectionTaskAccessPolicy;
import com.ruanzhu.doorhandle.module.detection.service.impl.DetectionTaskServiceImpl;
import com.ruanzhu.doorhandle.module.infra.service.OssPreviewStorage;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import com.ruanzhu.doorhandle.module.detection.service.detection.DetectionRetryPolicy;
import com.ruanzhu.doorhandle.module.detection.service.detection.UploadFolders;
import com.ruanzhu.doorhandle.module.detection.service.detection.DetectionUploadMetadataStore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.util.*;

@Service
@RequiredArgsConstructor
public class FolderTaskBoard {
    public record Recipient(String username, long userId, String revision) {}
    public record Create(UUID requestId, String prefix, Recipient recipient) {}
    public record Assign(int version, Recipient recipient) {}
    public record ApplicationDispatch(Integer expectedVersion, String uploadTaskId) {}
    public record Folder(String prefix, List<String> folders, int imagesOnPage, String next) {}

    private final NamedParameterJdbcTemplate db;
    private final OssPreviewStorage storage;
    private final DetectionTaskServiceImpl detection;
    private final DetectionTaskAccessPolicy access;
    private final BusinessUserDirectory users;
    private final EmployeeAccountNumbers staff;
    private final EmployeeNumberDirectory personnel;
    private final AgentUserDirectory employees;
    private final com.ruanzhu.doorhandle.module.infra.service.OssStorageService uploadStorage;
    private final DetectionUploadMetadataStore uploadMetadata;
    private final DetectionWorkUnitAudit workUnitAudit;
    private final DetectionUploadApproval uploadApproval;
    private final ObjectMapper json;
    @Value("${detection.max-images-per-batch:2000}") private int maxImages;

    private static final String SOURCE = " FROM detection_task t LEFT JOIN detection_work_unit w ON w.work_unit_id=t.task_id COLLATE utf8mb4_0900_ai_ci AND w.strategy='OSS_FOLDER' "
            + "LEFT JOIN runtime_state jc ON jc.namespace='BATCH_STAGE' AND jc.owner_id=t.id AND jc.scope_key=t.detection_number ";
    private static final String UPLOAD_TYPES = "t.task_type IN ('BATCH','BATCH_DIRECT')";
    private static final String AWAITING_UPLOAD = "(" + UPLOAD_TYPES + " AND (" + DetectionUploadApproval.USABLE + "))";
    private static final String FORMAL_VERIFICATION_TASK = BusinessDetectionTasks.dispatchedFolderForUpload("t.");
    private static final String FORMAL_VERIFICATION_ONLY = BusinessDetectionTasks.verificationTaskFilter("t.");
    private static final Set<String> BOARD_PHASES = Set.of("READY","DETECTING","VERIFYING","DONE","FAILED","MODEL_DONE");
    private static final Set<String> DETECTION_BOARD_PHASES = Set.of("READY","DETECTING","MODEL_DONE","FAILED");
    private static final Map<String,Set<String>> SUPERVISOR_LISTS = Map.of(
            "detection", Set.of("UPLOADING","READY","DETECTING","FAILED","CANCELLED","MODEL_DONE","WAITING_CHECK","FOLLOW_UP"),
            "verification", Set.of("WAITING_CHECK","VERIFYING","CHECKED","FOLLOW_UP"));
    // Older completed runs can have no verification record. They remain in the detection list.
    private static final String LIST_PHASE = listPhaseSql("t.");
    // Aggregate filters align with the 5 lifecycle stages: 待初次检测 / 初次检测中 / 初次检测完成 / 复检中 / 复检完成.
    private static final String PHASE = phaseFromListPhaseSql(LIST_PHASE, false);
    private static final String UPLOAD_FALLBACK_PHASE =
            "CASE WHEN t.status IN ('UPLOADING','UPLOADED','READY','PENDING') AND COALESCE(t.processed_images,0)=0 "
            + "THEN CASE WHEN (" + DetectionUploadApproval.USABLE + ") THEN 'READY' ELSE NULL END "
            + "ELSE (" + PHASE + ") END";

    private static String listPhaseSql(String alias) {
        return DetectionTaskLifecyclePhases.listPhaseSql(alias);
    }

    private static String boardListPhaseSql(String alias, boolean treatDispatchedReadyAsDetecting) {
        return DetectionTaskLifecyclePhases.boardListPhaseSql(alias, treatDispatchedReadyAsDetecting);
    }

    private static String phaseFromListPhaseSql(String listPhaseExpr, boolean dispatchedChild) {
        return DetectionTaskLifecyclePhases.phaseFromListPhaseSql(listPhaseExpr, dispatchedChild);
    }
    private static final String NO_DETECTION_IMAGES_SQL =
            "CASE WHEN JSON_VALID(t.statistics_json)"
            + " AND JSON_TYPE(JSON_EXTRACT(t.statistics_json,'$.noDetectionImages')) IN ('INTEGER','DOUBLE','DECIMAL')"
            + " THEN CAST(JSON_EXTRACT(t.statistics_json,'$.noDetectionImages') AS UNSIGNED) END";

    private static final String COLUMNS = """
        t.task_id AS taskId,COALESCE(t.detection_number,t.upload_number) AS taskNumber,t.upload_number AS uploadNumber,t.detection_number AS detectionNumber,t.verification_number AS verificationNumber,t.task_type AS taskType,t.image_folder_name AS folder,t.source_oss_prefix AS prefix,
        CAST(t.version AS CHAR) AS mutationVersion,
        t.model_version AS model,t.status AS modelStatus,t.flow_status AS flow,t.review_status AS reviewStatus,
        CASE WHEN t.flow_status='RECHECK_REQUIRED' THEN t.original_image_keys_json END AS recheckOriginalKeys,
        t.total_images AS totalImages,t.processed_images AS processedImages,t.failed_images AS failedImages,
        """ + NO_DETECTION_IMAGES_SQL + """
         AS noDetectionImages,
        t.assignee AS qualityAssignee,t.reviewer AS qualityOperator,t.reviewed_at AS reviewedAt,
        CASE WHEN t.status IN ('UPLOADING','UPLOADED') THEN NULL
             ELSE COALESCE(NULLIF(w.assigned_user_name,''), t.created_by) END AS detector,w.version AS assignmentVersion,
        CASE WHEN t.status IN ('UPLOADING','UPLOADED') THEN NULL
             ELSE COALESCE(
                 NULLIF(w.assignee_user_id,''),
                 NULLIF(JSON_UNQUOTE(JSON_EXTRACT(jc.payload_json,'$.detectorUserId')),'null'),
                 CAST(t.created_user_id AS CHAR)
             ) END AS detectorNameId,
        CASE WHEN t.reviewer_user_id IS NOT NULL OR NULLIF(t.reviewer,'') IS NOT NULL
             THEN t.reviewer_user_id ELSE t.assignee_user_id END AS verifierNameId,
        CASE WHEN w.submitted_at IS NOT NULL AND t.status IN ('COMPLETED','PARTIAL_FAILED') THEN w.assigned_user_name END AS detectionOperator,
        CASE WHEN w.assignee_user_id=CAST(:actor AS CHAR) THEN 1 ELSE 0 END AS mine,
        t.created_at AS createdAt, t.created_by AS creator,
        DATE_FORMAT(t.created_at,'%Y-%m-%d %H:%i:%s') AS registeredAt
        """;

    public PageRows list(String phase, String keyword, String directory, boolean inbox, boolean uploadsOnly, String assignedTaskId, String taskList, String inboxKind, int page, int size) {
        return list(phase, keyword, directory, inbox, uploadsOnly, assignedTaskId, taskList, inboxKind, false, page, size);
    }

    public PageRows list(String phase, String keyword, String directory, boolean inbox, boolean uploadsOnly, String assignedTaskId, String taskList, String inboxKind, boolean mineOnly, int page, int size) {
        var actor = users.authenticated();
        var scope = access.currentSqlScope("t.");
        var args = new MapSqlParameterSource(scope.parameters()).addValue("actor",actor.userId()).addValue("username",actor.username());
        String qualityAssignee = access.qualityAssigneeSql("t.",":actor",":username");
        boolean includeAwaitingUploads = !uploadsOnly && !inbox && !mineOnly && actor.supervisor() && !"verification".equals(taskList);
        String boardListPhase = boardListPhaseSql("t.", includeAwaitingUploads);
        String boardPhase = phaseFromListPhaseSql(boardListPhase, false);
        String where = " WHERE ("+scope.predicate()+" OR w.assignee_user_id=CAST(:actor AS CHAR))";
        if (mineOnly) {
            String personalTask = "(w.assignee_user_id=CAST(:actor AS CHAR)"
                    + " OR " + qualityAssignee
                    + " OR t.reviewer_user_id=:actor"
                    + " OR (t.reviewer_user_id IS NULL AND BINARY t.reviewer=BINARY :username))";
            where += " AND " + personalTask;
        }
        if (!uploadsOnly) {
            String hiddenUpload = includeAwaitingUploads
                    ? "(" + UPLOAD_TYPES + " AND t.status IN ('UPLOADING','UPLOADED') AND COALESCE(t.processed_images,0)=0 AND NOT " + AWAITING_UPLOAD + ")"
                    : "(" + UPLOAD_TYPES + " AND t.status IN ('UPLOADING','UPLOADED') AND COALESCE(t.processed_images,0)=0)";
            where += " AND (t.task_type IS NULL OR NOT " + hiddenUpload + ")";
            if (includeAwaitingUploads) where += " AND " + FORMAL_VERIFICATION_ONLY;
        }
        String otherDetector = "1=1";
        String columns = COLUMNS+", CASE WHEN "+otherDetector+" THEN 1 ELSE 0 END AS independentVerifier"+", CASE WHEN "+qualityAssignee+" THEN 1 ELSE 0 END AS qualityMine, "
                +"CASE WHEN "+TaskStageLedger.HISTORICAL_SELF_REVIEW+" THEN 1 ELSE 0 END AS historicalSelfReview, "
                +boardPhase+" AS phase, "+boardListPhase+" AS listPhase";
        if (includeAwaitingUploads) {
            columns += ", COALESCE(" + AWAITING_UPLOAD + ", FALSE) AS usable";
        }
        String filterPhase = boardPhase;
        Set<String> allowedPhases = BOARD_PHASES;
        if (taskList != null || inbox) where += " AND " + BusinessDetectionTasks.filter("t.");
        if (taskList != null) {
            if (!actor.supervisor()) throw new BusinessException(403,"仅主管可查看企业任务列表");
            Set<String> listPhases = SUPERVISOR_LISTS.get(taskList);
            if (listPhases == null) throw bad("未知任务列表");
            if ("detection".equals(taskList)) {
                allowedPhases = DETECTION_BOARD_PHASES;
                filterPhase = boardPhase;
            } else {
                allowedPhases = listPhases;
                filterPhase = boardListPhase;
                where += " AND "+FORMAL_VERIFICATION_ONLY;
            }
            where += " AND ("+boardListPhase+") IN (:listPhases)";
            args.addValue("listPhases", listPhases);
        }
        if (assignedTaskId != null) {
            where += " AND t.task_id=:assignedTaskId AND w.assignee_user_id=CAST(:actor AS CHAR)";
            args.addValue("assignedTaskId",assignedTaskId);
        }
        if (uploadsOnly) where += " AND "+UPLOAD_TYPES;
        if (directory != null && !directory.isBlank()) {
            validatePrefix(directory);
            where += " AND BINARY t.source_oss_prefix=BINARY :directory";
            args.addValue("directory",directory);
        }
        if (inboxKind != null && (!inbox || !Set.of("detection","verification").contains(inboxKind)))
            throw bad("未知待办类型");
        if (inbox) {
            String detect = "(w.assignee_user_id=CAST(:actor AS CHAR) AND t.status IN ('READY','FAILED') AND COALESCE(t.flow_status,'')<>'RECHECK_REQUIRED')";
            String verify = "("+qualityAssignee+" AND ("
                    +"(t.status IN ('COMPLETED','PARTIAL_FAILED') AND t.flow_status IN ('PENDING_REVIEW','REVIEWING') AND t.review_status='PENDING' AND "+otherDetector+")"
                    +" OR ("+LIST_PHASE+")='FOLLOW_UP') AND "+FORMAL_VERIFICATION_ONLY+")";
            String pending = inboxKind == null ? detect+" OR "+verify : "detection".equals(inboxKind) ? detect : verify;
            where += " AND ("+pending+")";
        }
        if (phase != null && !phase.isBlank()) {
            if (!allowedPhases.contains(phase)) throw bad("未知任务阶段");
            where += " AND ("+filterPhase+")=:phase"; args.addValue("phase",phase);
        }
        if (keyword != null && !keyword.isBlank()) {
            if(keyword.length()>255) throw bad("搜索内容过长");
            String normalizedQ = Objects.requireNonNullElse(com.ruanzhu.doorhandle.contracts.agent.TaskNumbers.normalize(keyword), keyword.strip());
            String legacyQ = legacySearchKeyword(keyword, normalizedQ);
            where+="""
                 AND (LOCATE(:q,t.task_id)>0 OR LOCATE(UPPER(:q),t.upload_number)>0 OR LOCATE(UPPER(:q),t.detection_number)>0 OR LOCATE(UPPER(:q),t.verification_number)>0 OR LOCATE(UPPER(:qLegacy),t.verification_number)>0 OR EXISTS(SELECT 1 FROM runtime_state sn WHERE sn.namespace='BATCH_STAGE' AND sn.owner_id=t.id AND sn.scope_key IN (UPPER(:q),UPPER(:qLegacy))) OR (LOCATE(:q,t.image_folder_name)>0 OR LOCATE(:q,t.registered_folder_name)>0 OR EXISTS(SELECT 1 FROM runtime_state original WHERE original.namespace='ORIGINAL_BATCH_REFERENCE' AND original.owner_id=t.id AND original.scope_key='SOURCE' AND (LOCATE(:q,original.payload_json->>'$.folder')>0 OR LOCATE(:q,original.payload_json->>'$.batchNo')>0))) OR LOCATE(:q,t.source_oss_prefix)>0
                   OR LOCATE(:q,t.created_by)>0 OR LOCATE(:q,w.assigned_user_name)>0 OR LOCATE(:q,t.assignee)>0
                   OR LOCATE(:q,t.reviewer)>0 OR EXISTS (SELECT 1 FROM detection_work_unit a
                       WHERE a.work_unit_id=:q AND a.batch_id=w.work_unit_id AND a.strategy<>'OSS_FOLDER'))
                """;
            args.addValue("q", normalizedQ).addValue("qLegacy", legacyQ);
        }
        var result = readPage(columns,SOURCE,where,args,page,size);
        populateStageNames(result.items());
        populateReportApproval(result.items());
        result.items().forEach(FolderTaskBoard::normalizeVerificationNumber);
        if("verification".equals(taskList)||"verification".equals(inboxKind))result.items().forEach(row->{if(row.get("verificationNumber")!=null)row.put("taskNumber",row.get("verificationNumber"));});
        for (var row : result.items()) {
            row.computeIfPresent("historicalSelfReview", (key, flag) -> flag instanceof Number n && n.intValue() == 1);
            var originalKeys = (String)row.remove("recheckOriginalKeys");
            if (row.get("taskNumber") != null) row.put("folder", row.get("taskNumber"));
            if ("RECHECK_REQUIRED".equals(row.get("flow"))) {
                row.put("recheckBlockedReason", DetectionRetryPolicy.originalImageEvidenceReason(originalKeys,json));
            }
            if (row.containsKey("usable")) {
                row.put("usable", DetectionUploadApproval.flag(row.get("usable")));
            }
        }
        return result;
    }

    private static final Set<String> REVIEW_ASSIGNABLE_FLOWS = Set.of(
            "PENDING_REVIEW", "REVIEWING", "CONFIRMED", "REWORK_REQUIRED", "RECHECK_REQUIRED", "HOLD");

    private static String awaitingReviewDispatchSql(String alias) {
        return alias + "status IN ('COMPLETED','PARTIAL_FAILED')"
                + " AND COALESCE(" + alias + "review_status,'') NOT IN ('REVIEWED','SKIPPED')"
                + " AND " + alias + "flow_status IN ('PENDING_REVIEW','REVIEWING','CONFIRMED','REWORK_REQUIRED','RECHECK_REQUIRED','HOLD')"
                + " AND COALESCE(" + alias + "assignee,'')='' AND " + alias + "assignee_user_id IS NULL";
    }

    private static String awaitingReviewChildExistsSql(String childReadable) {
        return "EXISTS (SELECT 1 FROM detection_task c WHERE c.task_type='OSS_FOLDER' AND c.status<>'CANCELLED'"
                + " AND t.source_oss_prefix IS NOT NULL AND t.source_oss_prefix<>''"
                + " AND BINARY c.source_oss_prefix=BINARY t.source_oss_prefix"
                + " AND NOT EXISTS (SELECT 1 FROM detection_task newer WHERE newer.task_type='OSS_FOLDER'"
                + " AND newer.status<>'CANCELLED' AND BINARY newer.source_oss_prefix=BINARY c.source_oss_prefix AND newer.id>c.id)"
                + " AND " + childReadable + " AND " + awaitingReviewDispatchSql("c.") + ")";
    }

    public PageRows uploads(String scope, String uploader, String keyword, String phase, boolean awaitingDispatch,
                            String approvalStatus, int page, int size) {
        var actor = users.authenticated();
        if (scope == null) scope = actor.supervisor() ? "team" : "mine";
        if (!Set.of("mine","team").contains(scope)) throw bad("未知上传记录范围");
        if (awaitingDispatch && !actor.supervisor()) throw new BusinessException(403,"仅主管可查看待派文件夹");
        var taskScope = access.currentSqlScope("t.");
        String readable = "("+taskScope.predicate()+")";
        var args = new MapSqlParameterSource(taskScope.parameters());
        String childReadable = "1=1";
        if (awaitingDispatch || (phase != null && !phase.isBlank())) {
            var childScope = taskReadScope("c.");
            if (childScope != null) {
                childReadable = "(" + childScope.predicate() + ")";
                childScope.parameters().forEach(args::addValue);
            }
        }
        String where = " WHERE "+UPLOAD_TYPES;
        if (awaitingDispatch) {
            String awaitingReview = "(" + readable + " AND (" + awaitingReviewChildExistsSql(childReadable)
                    + " OR (NOT (" + DetectionUploadApproval.OCCUPIED + ") AND " + awaitingReviewDispatchSql("t.") + ")))";
            where += " AND ((" + DetectionUploadApproval.USABLE + ") OR " + awaitingReview + ")";
        }
        if (approvalStatus != null && !approvalStatus.isBlank()) {
            if (!DetectionUploadApproval.STATUSES.contains(approvalStatus)) throw bad("未知批次审批状态");
            where += " AND " + readable + " AND (" + DetectionUploadApproval.COMPLETE + ") AND NOT ("
                    + DetectionUploadApproval.OCCUPIED + ") AND " + DetectionUploadApproval.STATUS + "=:approvalStatus";
            args.addValue("approvalStatus", approvalStatus);
        }
        if (scope.equals("mine")) {
            where += " AND (t.created_user_id=:ownerId OR (t.created_user_id IS NULL AND BINARY t.created_by=BINARY :ownerName))";
            args.addValue("ownerId",actor.userId()).addValue("ownerName",actor.username());
        }
        if (uploader != null && !uploader.isBlank()) {
            if (uploader.length()>64) throw bad("上传账号过长");
            String name = uploader.strip();
            var matches=personnel.findByNumbers(List.of(name));
            if (matches.isEmpty()) return new PageRows(0,List.of());
            String number=matches.get(0).employeeNumber();
            var owner=staff.resolve(List.of(),List.of(number)).stream().filter(a->number.equals(a.employee().employeeNumber())).findFirst();
            where += " AND (t.created_user_id=:uploaderId OR (t.created_user_id IS NULL AND BINARY t.created_by=BINARY :number))";
            args.addValue("number",number).addValue("uploaderId",owner.map(EmployeeAccountNumbers.BoundAccount::userId).orElse(null));
        }
        if (keyword != null && !keyword.isBlank()) {
            if (keyword.length()>255) throw bad("搜索内容过长");
            String byDispatch = com.ruanzhu.doorhandle.contracts.agent.TaskNumbers.uploadForCollection(keyword);
            if (byDispatch != null) {
                where += " AND t.upload_number=:collectionUpload";
                args.addValue("collectionUpload", byDispatch);
            } else {
                String normalizedQ = Objects.requireNonNullElse(com.ruanzhu.doorhandle.contracts.agent.TaskNumbers.normalize(keyword), keyword.strip());
                String legacyQ = legacySearchKeyword(keyword, normalizedQ);
                where += " AND (LOCATE(:q,t.task_id)>0 OR LOCATE(UPPER(:q),t.upload_number)>0 OR LOCATE(UPPER(:q),t.detection_number)>0 OR LOCATE(UPPER(:q),t.verification_number)>0 OR LOCATE(UPPER(:qLegacy),t.verification_number)>0 OR EXISTS(SELECT 1 FROM runtime_state sn WHERE sn.namespace='BATCH_STAGE' AND sn.owner_id=t.id AND sn.scope_key IN (UPPER(:q),UPPER(:qLegacy))) OR (LOCATE(:q,t.image_folder_name)>0 OR LOCATE(:q,t.registered_folder_name)>0 OR EXISTS(SELECT 1 FROM runtime_state original WHERE original.namespace='ORIGINAL_BATCH_REFERENCE' AND original.owner_id=t.id AND original.scope_key='SOURCE' AND (LOCATE(:q,original.payload_json->>'$.folder')>0 OR LOCATE(:q,original.payload_json->>'$.batchNo')>0))) OR LOCATE(:q,t.created_by)>0 OR ("+readable+" AND LOCATE(:q,t.source_oss_prefix)>0))";
                args.addValue("q", normalizedQ).addValue("qLegacy", legacyQ);
            }
        }
        String effectiveUploadPhase = UPLOAD_FALLBACK_PHASE;
        if (phase != null && !phase.isBlank()) {
            if (!BOARD_PHASES.contains(phase)) throw bad("未知任务阶段");
            effectiveUploadPhase = "COALESCE((SELECT " + phaseFromListPhaseSql(listPhaseSql("c."), true)
                    + " FROM detection_task c WHERE c.task_type='OSS_FOLDER' AND c.status<>'CANCELLED'"
                    + " AND t.source_oss_prefix IS NOT NULL AND t.source_oss_prefix<>''"
                    + " AND BINARY c.source_oss_prefix=BINARY t.source_oss_prefix AND " + childReadable
                    + " ORDER BY c.id DESC LIMIT 1), " + UPLOAD_FALLBACK_PHASE + ")";
            where += " AND " + readable + " AND (" + effectiveUploadPhase + ")=:phase";
            args.addValue("phase", phase);
        }
        // Shared rows expose upload registration only. Folder paths and processing data follow task read access.
        String permitted = "CASE WHEN "+readable+" THEN ";
        String columns = """
            t.task_id AS taskId,COALESCE(t.detection_number,t.upload_number) AS taskNumber,t.upload_number AS uploadNumber,t.detection_number AS detectionNumber,t.verification_number AS verificationNumber,t.task_type AS taskType,t.image_folder_name AS folder,t.created_by AS recordedName,t.created_user_id AS recordedId,t.total_images AS totalImages,
            DATE_FORMAT(t.created_at,'%Y-%m-%d %H:%i:%s') AS registeredAt,
            (t.status='UPLOADING') AS uploadPending,
            """+permitted+"1 ELSE 0 END AS canReadTask, "
            +permitted+"t.source_oss_prefix END AS prefix, "+permitted+effectiveUploadPhase+" END AS phase, "
            +permitted+LIST_PHASE+" END AS listPhase, "+permitted+"t.status END AS modelStatus, "
            +permitted+"t.flow_status END AS rawFlowStatus, "
            +permitted+"t.review_status END AS reviewStatus, "
            +permitted+"t.processed_images END AS processedImages, "+permitted+"t.failed_images END AS failedImages, "
            +permitted+NO_DETECTION_IMAGES_SQL+" END AS noDetectionImages, "
            +permitted+"COALESCE(("+DetectionUploadApproval.USABLE+"),FALSE) END AS usable, "
            +permitted+"("+DetectionUploadApproval.REASON+") END AS availabilityReason, "
            +permitted+"t.upload_approval_version END AS uploadApprovalVersion, "
            +permitted+"t.upload_approval_reason END AS uploadApprovalReason, "
            +permitted+"CASE WHEN ("+DetectionUploadApproval.COMPLETE+") THEN "+DetectionUploadApproval.STATUS
            +" ELSE t.upload_approval_status END END AS uploadApprovalStatus, "
            +permitted+"t.assignee_user_id END AS rawAssigneeId, "
            +permitted+"t.assignee END AS rawAssignee, "
            +permitted+"t.reviewer_user_id END AS rawReviewerId, "
            +permitted+"t.reviewer END AS rawReviewer, "
            +permitted+"(SELECT NULLIF(JSON_UNQUOTE(JSON_EXTRACT(jc.payload_json,'$.detectorUserId')),'null')"
            +" FROM runtime_state jc WHERE jc.namespace='BATCH_STAGE' AND jc.owner_id=t.id AND jc.scope_key=t.detection_number LIMIT 1) END AS rawDetectorId";
        if (actor.supervisor()) {
            columns += ", "+permitted+"("+FORMAL_VERIFICATION_TASK+" ORDER BY f.id DESC LIMIT 1) END AS formalVerificationTaskId";
        }
        var result=readPage(columns," FROM detection_task t",where,args,page,size);
        populateUploaderLabels(result.items());
        addUploadChains(result.items());
        populateUploadLifecycleStages(result.items(), actor);
        populateReportApproval(result.items());
        result.items().forEach(row -> {
            normalizeVerificationNumber(row);
            row.put("taskNumber", row.get("uploadNumber"));
            if (row.get("uploadNumber") instanceof String upload)
                row.put("collectionNumber", com.ruanzhu.doorhandle.contracts.agent.TaskNumbers.collectionForUpload(upload));
        });
        for (var row : result.items()) {
            if (row.get("uploadNumber") != null) row.put("folder",row.get("uploadNumber"));
            if (!permittedRow(row)) row.put("folder", shortName((String) row.get("folder")));
            else row.put("usable", DetectionUploadApproval.flag(row.get("usable")));
        }
        if (!actor.supervisor() && !result.items().isEmpty()) addMyDetectionTasks(result.items(), actor.userId());
        return result;
    }

    private void addUploadChains(List<Map<String,Object>> rows) {
        var uploads = rows.stream().map(row -> (String) row.get("uploadNumber"))
                .filter(Objects::nonNull).distinct().toList();
        if (uploads.isEmpty()) return;
        var scope = access.currentSqlScope("t.");
        var args = new MapSqlParameterSource(scope.parameters()).addValue("uploads", uploads);
        var latest = new HashMap<String,Map<String,Object>>();
        for (var run : db.queryForList("""
                SELECT t.upload_number AS uploadNumber,t.detection_number AS detectionNumber,
                       t.verification_number AS verificationNumber
                  FROM detection_task t
                 WHERE t.upload_number IN (:uploads) AND t.detection_number IS NOT NULL AND (
                """ + scope.predicate() + ") ORDER BY t.id DESC", args))
            latest.putIfAbsent((String) run.get("uploadNumber"), run);
        for (var row : rows) {
            if (!(row.get("uploadNumber") instanceof String number)) continue;
            var chain = new ArrayList<String>();
            chain.add(com.ruanzhu.doorhandle.contracts.agent.TaskNumbers.collectionForUpload(number));
            chain.add(number);
            var run = latest.get(number);
            if (run != null) {
                chain.add((String) run.get("detectionNumber"));
                if (run.get("verificationNumber") instanceof String verification)
                    chain.add(com.ruanzhu.doorhandle.contracts.agent.TaskNumbers.display(verification));
            }
            row.put("stageNumbers", chain);
        }
    }

    private void populateUploadLifecycleStages(List<Map<String,Object>> rows, BusinessUserDirectory.Identity actor) {
        if (rows.isEmpty()) return;
        var prefixes = rows.stream()
                .filter(FolderTaskBoard::permittedRow)
                .map(row -> row.get("prefix"))
                .filter(p -> p instanceof String s && !s.isBlank())
                .map(String.class::cast)
                .distinct()
                .toList();
        var latestChildByPrefix = new HashMap<String,Map<String,Object>>();
        if (!prefixes.isEmpty()) {
            var scope = taskReadScope("t.");
            var args = new MapSqlParameterSource(scope.parameters()).addValue("prefixes", prefixes);
            String sql = """
                    SELECT t.source_oss_prefix AS prefix,
                           t.task_id AS childTaskId,
                           w.version AS childAssignmentVersion,
                           w.status AS childWorkUnitStatus,
                           %s AS listPhase,
                           t.status AS modelStatus,
                           t.flow_status AS flowStatus,
                           t.review_status AS reviewStatus,
                           t.total_images AS totalImages,
                           t.processed_images AS processedImages,
                           t.failed_images AS failedImages,
                           %s AS noDetectionImages,
                           w.assignee_user_id AS wuAssigneeId,
                           w.assigned_user_name AS wuAssigneeName,
                           t.assignee_user_id AS assigneeId,
                           t.assignee AS assignee,
                           t.reviewer_user_id AS reviewerId,
                           t.reviewer AS reviewer,
                           t.created_user_id AS createdId,
                           t.created_by AS createdBy
                      FROM detection_task t
                      LEFT JOIN detection_work_unit w ON w.work_unit_id=t.task_id COLLATE utf8mb4_0900_ai_ci AND w.strategy='OSS_FOLDER'
                     WHERE t.task_type='OSS_FOLDER' AND t.status<>'CANCELLED'
                       AND BINARY t.source_oss_prefix IN (:prefixes)
                       AND (%s)
                     ORDER BY t.id DESC
                    """.formatted(LIST_PHASE, NO_DETECTION_IMAGES_SQL, scope.predicate());
            for (var child : db.queryForList(sql, args)) {
                if (child.get("prefix") instanceof String prefix) {
                    latestChildByPrefix.putIfAbsent(prefix, child);
                }
            }
        }
        var ids = new HashSet<Long>();
        var accounts = new HashSet<String>();
        for (var row : rows) {
            Object rawAssigneeId = row.get("rawAssigneeId");
            Object rawAssignee = row.get("rawAssignee");
            Object rawReviewerId = row.get("rawReviewerId");
            Object rawReviewer = row.get("rawReviewer");
            Object rawDetectorId = row.get("rawDetectorId");
            if (!permittedRow(row)) continue;
            var child = row.get("prefix") instanceof String prefix ? latestChildByPrefix.get(prefix) : null;
            if (child != null) {
                collectBoth(child.get("wuAssigneeId"), child.get("wuAssigneeName"), ids, accounts);
                collectBoth(child.get("assigneeId"), child.get("assignee"), ids, accounts);
                collectBoth(child.get("reviewerId"), child.get("reviewer"), ids, accounts);
                collectBoth(child.get("createdId"), child.get("createdBy"), ids, accounts);
            } else {
                collectBoth(rawDetectorId, null, ids, accounts);
                collectBoth(rawAssigneeId, rawAssignee, ids, accounts);
                collectBoth(rawReviewerId, rawReviewer, ids, accounts);
            }
        }
        var labels = ids.isEmpty() && accounts.isEmpty()
                ? new EmployeeLabels(Map.of(), Map.of())
                : resolveLabels(ids, accounts);
        for (var row : rows) {
            Object rawAssigneeId = row.remove("rawAssigneeId");
            Object rawAssignee = row.remove("rawAssignee");
            Object rawReviewerId = row.remove("rawReviewerId");
            Object rawReviewer = row.remove("rawReviewer");
            Object rawDetectorId = row.remove("rawDetectorId");
            Object rawFlowStatus = row.remove("rawFlowStatus");
            if (!permittedRow(row)) continue;
            var child = row.get("prefix") instanceof String prefix ? latestChildByPrefix.get(prefix) : null;
            boolean dispatched = child != null;
            Object effListPhase = dispatched ? child.get("listPhase") : row.get("listPhase");
            Object effModelStatus = dispatched ? child.get("modelStatus") : row.get("modelStatus");
            Object effFlowStatus = dispatched ? child.get("flowStatus") : rawFlowStatus;
            Object effReviewStatus = dispatched ? child.get("reviewStatus") : row.get("reviewStatus");
            boolean hasReviewAssignee = dispatched
                    ? child.get("assigneeId") != null || (child.get("assignee") instanceof String a && !a.isBlank())
                    : rawAssigneeId != null || (rawAssignee instanceof String a && !a.isBlank());
            boolean canDispatchReview = Set.of("COMPLETED", "PARTIAL_FAILED").contains(Objects.toString(effModelStatus, ""))
                    && !Set.of("REVIEWED", "SKIPPED").contains(Objects.toString(effReviewStatus, ""))
                    && REVIEW_ASSIGNABLE_FLOWS.contains(Objects.toString(effFlowStatus, ""))
                    && !hasReviewAssignee;
            row.put("dispatched", dispatched);
            if (dispatched) {
                row.put("dispatchedTaskId", child.get("childTaskId"));
                row.put("childAssignmentVersion", child.get("childAssignmentVersion"));
                row.put("childWorkUnitStatus", child.get("childWorkUnitStatus"));
                if (actor != null && actor.supervisor()
                        && Objects.equals(Long.toString(actor.userId()), Objects.toString(child.get("wuAssigneeId"), null))) {
                    row.put("myDetectionTaskId", child.get("childTaskId"));
                    row.put("myDetectionStatus", child.get("modelStatus"));
                }
            }
            row.put("effectiveListPhase", effListPhase);
            row.put("effectiveModelStatus", effModelStatus);
            row.put("effectiveFlowStatus", effFlowStatus);
            row.put("effectiveReviewStatus", effReviewStatus);
            row.put("canDispatchReview", canDispatchReview);
            row.put("effectiveTotalImages", dispatched && child.get("totalImages") != null ? child.get("totalImages") : row.get("totalImages"));
            row.put("effectiveProcessedImages", dispatched ? child.get("processedImages") : row.get("processedImages"));
            row.put("effectiveFailedImages", dispatched ? child.get("failedImages") : row.get("failedImages"));
            row.put("noDetectionImages", dispatched ? child.get("noDetectionImages") : row.get("noDetectionImages"));
            row.put("phase", effectiveBoardPhase(dispatched, effListPhase, row.get("usable")));

            EmployeeLabel detector = null;
            EmployeeLabel verifier = null;
            if (dispatched) {
                detector = firstLabel(labels,
                        child.get("wuAssigneeId"), child.get("wuAssigneeName"),
                        child.get("assigneeId"), child.get("assignee"),
                        child.get("createdId"), child.get("createdBy"));
                verifier = firstLabel(labels,
                        child.get("reviewerId"), child.get("reviewer"),
                        child.get("assigneeId"), child.get("assignee"));
            } else {
                boolean verifyingWithoutReviewer = "VERIFYING".equals(effListPhase)
                        && rawReviewerId == null
                        && (!(rawReviewer instanceof String r) || r.isBlank());
                if (verifyingWithoutReviewer) {
                    detector = firstLabel(labels, rawDetectorId, null);
                    if (detector == null && row.get("creator") instanceof String num && !num.isBlank()) {
                        detector = new EmployeeLabel(num, row.get("creatorName") instanceof String n ? n : null);
                    }
                    verifier = firstLabel(labels, rawAssigneeId, rawAssignee);
                } else {
                    detector = firstLabel(labels, rawDetectorId, null, rawAssigneeId, rawAssignee);
                    if (detector == null && row.get("creator") instanceof String num && !num.isBlank()) {
                        detector = new EmployeeLabel(num, row.get("creatorName") instanceof String n ? n : null);
                    }
                    verifier = firstLabel(labels,
                            rawReviewerId, rawReviewer,
                            rawAssigneeId, rawAssignee);
                }
            }
            row.put("detectorName", name(detector));
            row.put("detectorEmployeeNumber", detector == null ? null : detector.employeeNumber());
            row.put("verifierName", name(verifier));
            row.put("verifierEmployeeNumber", verifier == null ? null : verifier.employeeNumber());
        }
    }

    private DetectionTaskAccessPolicy.SqlScope taskReadScope(String alias) {
        var scope = access.currentTaskReadSqlScope(alias);
        return scope != null ? scope : access.currentSqlScope(alias);
    }

    private static String effectiveBoardPhase(boolean dispatched, Object effListPhase, Object usable) {
        if (!(effListPhase instanceof String stage)) return null;
        return switch (stage) {
            case "WAITING_CHECK", "FOLLOW_UP", "MODEL_DONE" -> "MODEL_DONE";
            case "CHECKED" -> "DONE";
            case "VERIFYING" -> "VERIFYING";
            case "FAILED", "CANCELLED" -> "FAILED";
            case "READY", "UPLOADING" -> dispatched ? "DETECTING" : (DetectionUploadApproval.flag(usable) ? "READY" : null);
            default -> "DETECTING";
        };
    }

    private static void collectBoth(Object id, Object account, Set<Long> ids, Set<String> accounts) {
        Long identifier = accountId(id);
        if (identifier != null) ids.add(identifier);
        if (account instanceof String value && !value.isBlank()) accounts.add(value);
    }

    private static EmployeeLabel firstLabel(EmployeeLabels labels, Object... pairs) {
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            if (pairs[i] == null && pairs[i + 1] == null) continue;
            EmployeeLabel found = labels.find(pairs[i], pairs[i + 1]);
            if (found == null && pairs[i + 1] instanceof String text && !text.isBlank()) {
                found = labels.find(null, text);
            }
            if (found != null) return found;
        }
        return null;
    }

    private void populateUploaderLabels(List<Map<String,Object>> rows) {
        if (rows.isEmpty()) return;
        var ids=new HashSet<Long>();
        var names=new HashSet<String>();
        for (var row:rows) {
            collectPerson(row.get("recordedId"), row.get("recordedName"), ids, names);
        }
        var labels = resolveLabels(ids, names);
        for (var row:rows) {
            var uploaderLabel = labels.find(row.remove("recordedId"), row.remove("recordedName"));
            row.put("creator",uploaderLabel == null ? null : uploaderLabel.employeeNumber());
            row.put("creatorName",name(uploaderLabel));
        }
    }

    private void populateStageNames(List<Map<String,Object>> rows) {
        if (rows.isEmpty()) return;
        var ids = new HashSet<Long>();
        var accounts = new HashSet<String>();
        for (var row : rows) {
            collectPerson(row.get("detectorNameId"), row.get("detector"), ids, accounts);
            collectPerson(row.get("verifierNameId"), verifierAccount(row), ids, accounts);
        }
        var labels = resolveLabels(ids, accounts);
        for (var row : rows) {
            var detector = labels.find(row.remove("detectorNameId"), row.get("detector"));
            var verifier = labels.find(row.remove("verifierNameId"), verifierAccount(row));
            row.put("detectorName", name(detector));
            row.put("detectorEmployeeNumber", detector == null ? null : detector.employeeNumber());
            row.put("verifierName", name(verifier));
            row.put("verifierEmployeeNumber", verifier == null ? null : verifier.employeeNumber());
        }
    }

    private static Object verifierAccount(Map<String,Object> row) {
        return row.get("qualityOperator") instanceof String reviewer && !reviewer.isBlank() ? reviewer : row.get("qualityAssignee");
    }

    private static void collectPerson(Object id, Object account, Set<Long> ids, Set<String> accounts) {
        Long identifier = accountId(id);
        if (identifier != null) ids.add(identifier);
        else if (account instanceof String value && !value.isBlank()) accounts.add(value);
    }

    private static Long accountId(Object id) {
        if (id instanceof Number number) return number.longValue();
        if (id instanceof String value) {
            try { return Long.valueOf(value); } catch (NumberFormatException legacy) { return null; }
        }
        return null;
    }

    private static String name(EmployeeLabel label) {
        return label == null ? null : label.name();
    }

    private record EmployeeLabels(Map<Long,EmployeeLabel> byId, Map<String,EmployeeLabel> byAccount) {
        EmployeeLabel find(Object id, Object account) {
            Long identifier = accountId(id);
            if (identifier != null) return byId.get(identifier);
            return account == null ? null : byAccount.get(account);
        }
    }

    private EmployeeLabels resolveLabels(Set<Long> ids, Set<String> names) {
        var byId=new HashMap<Long,EmployeeLabel>();
        var byName=new HashMap<String,EmployeeLabel>();
        for (var person:staff.resolve(ids,names)) {
            byId.put(person.userId(),person.employee());
            byName.put(person.username(),person.employee());
        }
        names.removeAll(byName.keySet());
        for (var employee:personnel.findByNumbers(names)) byName.put(employee.employeeNumber(),employee);
        return new EmployeeLabels(byId, byName);
    }

    private static boolean permittedRow(Map<String,Object> row) {
        Object value = row.get("canReadTask");
        return Boolean.TRUE.equals(value) || value instanceof Number n && n.intValue() != 0;
    }

    private static String shortName(String name) {
        if (name == null) return null;
        String[] parts = name.replace((char) 92, '/').split("/");
        int i = parts.length - 1;
        if (i > 0 && parts[i].matches("(?i)originals?")) i--;
        return i < 0 ? null : parts[i].strip();
    }

    @Transactional(readOnly = true)
    public Map<String,Object> folderMetadata(String taskId) {
        var actor = users.authenticated();
        var scope = access.currentSqlScope("t.");
        var args = new MapSqlParameterSource(scope.parameters()).addValue("actor",actor.userId()).addValue("id",taskId);
        String readable = "(" + scope.predicate() + " OR w.assignee_user_id=CAST(:actor AS CHAR))";
        // Keep shared upload registration public within the board. Only task readers get capture and storage details.
        // A dispatched folder can inherit its upload registration only when the exact OSS prefix identifies one upload.
        String sql = """
                SELECT t.task_id AS taskId, t.upload_number AS uploadNumber,t.detection_number AS detectionNumber,t.verification_number AS verificationNumber, COALESCE(t.detection_number,t.upload_number) AS taskNumber, t.image_folder_name AS folder, t.total_images AS totalImages,
                       CASE WHEN t.task_type='OSS_FOLDER' THEN u.created_user_id ELSE t.created_user_id END AS recordedId,
                       CASE WHEN t.task_type='OSS_FOLDER' THEN u.created_by ELSE t.created_by END AS recordedName,
                       DATE_FORMAT(COALESCE(u.created_at,t.created_at),'%%Y-%%m-%%d %%H:%%i:%%s') AS registeredAt,
                       CASE WHEN %1$s THEN 1 ELSE 0 END AS canReadTask,
                       CASE WHEN %1$s THEN t.source_oss_prefix END AS prefix,
                       CASE WHEN %1$s THEN t.task_type END AS taskType,
                       CASE WHEN %1$s THEN t.result_json_oss_key END AS detectionMetadataKey,
                       CASE WHEN %1$s THEN JSON_EXTRACT(t.review_annotations_json,'$.archive') END AS reviewArchiveJson,
                       CASE WHEN %1$s THEN COALESCE(NULLIF(u.capture_date,''),t.capture_date) END AS captureDate,
                       CASE WHEN %1$s THEN COALESCE(NULLIF(u.region,''),t.region) END AS city,
                       CASE WHEN %1$s THEN COALESCE(NULLIF(u.collector,''),t.collector) END AS collector,
                       CASE WHEN %1$s THEN COALESCE(NULLIF(u.device_name,''),t.device_name) END AS device,
                       CASE WHEN %1$s THEN COALESCE(u.task_id,t.task_id) END AS metadataTaskId,
                       CASE WHEN %1$s THEN COALESCE(u.upload_number,t.upload_number,u.registered_folder_name) END AS uploadFolder
                %2$s
                LEFT JOIN detection_task u ON t.task_type='OSS_FOLDER' AND t.source_oss_prefix<>'' AND u.id=(
                    SELECT CASE WHEN COUNT(*)=1 THEN MIN(s.id) END FROM detection_task s
                    WHERE s.task_type IN ('BATCH','SINGLE','BATCH_DIRECT') AND BINARY s.source_oss_prefix=BINARY t.source_oss_prefix)
                WHERE t.task_id=:id AND (%3$s OR %1$s)
                """.formatted(readable,SOURCE,UPLOAD_TYPES);
        var rows = db.queryForList(sql,args);
        if (rows.isEmpty()) throw new BusinessException(404,"文件夹登记不存在或无权查看");
        populateUploaderLabels(rows);
        var row = rows.get(0);
        normalizeVerificationNumber(row);
        Object archive = row.remove("reviewArchiveJson");
        if (archive != null) {
            try { row.put("reviewArchive",json.readTree(archive.toString())); }
            catch (java.io.IOException invalid) { throw new BusinessException(409,"复检存储信息无法读取"); }
        }
        if (row.get("uploadNumber") instanceof String upload) {
            if ("OSS_FOLDER".equals(row.get("taskType"))) {
                row.put("stageNumbers", java.util.stream.Stream.of(
                        com.ruanzhu.doorhandle.contracts.agent.TaskNumbers.collectionForUpload(upload),
                        upload, row.get("detectionNumber"), row.get("verificationNumber")).filter(Objects::nonNull).toList());
            } else {
                addUploadChains(List.of(row));
            }
        }
        row.computeIfPresent("city", (key, raw) -> RegisteredRegionNames.lookup((String) raw));
        String metadataTaskId = (String) row.remove("metadataTaskId");
        if (metadataTaskId != null) {
            var metadata = uploadMetadata.read(metadataTaskId);
            if (metadata != null) {
                if (row.get("city") == null) {
                    String city = RegisteredRegionNames.lookup(metadata.document().path("captureInfo").path("region").asText());
                    if (city != null) row.put("city", city);
                }
                var document = metadata.document();
                String note = document.path("notes").asText("");
                if (note.startsWith("已关联历史质检批次（工单 ") && document instanceof com.fasterxml.jackson.databind.node.ObjectNode original) {
                    document = original.deepCopy().put("notes", "已关联历史检测批次" + note.substring("已关联历史质检批次".length()));
                }
                row.put("metadataJson", document);
                if (metadata.storedInOss() && UploadFolders.isImagePrefix((String) row.get("prefix"))) row.put("metadataOssKey", UploadFolders.metadataKey((String) row.get("prefix")));
            }
        }
        row.put("folder",shortName((String) row.get("folder")));
        row.put("uploadFolder",shortName((String) row.get("uploadFolder")));
        if (permittedRow(row)) {
            var numbers = java.util.stream.Stream.of("uploadNumber","detectionNumber","verificationNumber")
                    .map(row::get).filter(String.class::isInstance).map(String.class::cast)
                    .flatMap(value -> {
                        var variants = com.ruanzhu.doorhandle.contracts.agent.TaskNumbers.lookupVariants(value);
                        return variants.isEmpty() ? java.util.stream.Stream.of(value) : variants.stream();
                    }).distinct().toList();
            if (!numbers.isEmpty()) {
                var folders = db.queryForList("""
                        SELECT scope_key AS number, current_ref AS prefix,
                               JSON_LENGTH(payload_json,'$.images') AS imageCount
                        FROM runtime_state WHERE namespace='STAGE_ARCHIVE_FOLDER' AND scope_key IN (:numbers)
                        ORDER BY FIELD(LEFT(scope_key,2),'SC','JC','FJ','JY')
                        """, new MapSqlParameterSource("numbers",numbers));
                for (var folder : folders) {
                    if (folder.get("number") instanceof String num) {
                        folder.put("number", com.ruanzhu.doorhandle.contracts.agent.TaskNumbers.display(num));
                    }
                    String prefix = (String) folder.get("prefix");
                    if (Objects.equals(folder.get("number"), row.get("uploadNumber"))) {
                        row.put("prefix",prefix+"images/");
                        row.put("metadataOssKey",prefix+"metadata.json");
                    } else if (Objects.equals(folder.get("number"), row.get("detectionNumber")) && row.get("detectionMetadataKey") != null) {
                        row.put("detectionMetadataKey",prefix+"metadata.json");
                    } else if (Objects.equals(folder.get("number"), row.get("verificationNumber")) && row.get("reviewArchive") == null && prefix != null && !prefix.isBlank()) {
                        String normalizedPrefix = prefix.endsWith("/") ? prefix : prefix + "/";
                        row.put("reviewArchive", Map.of("prefix", normalizedPrefix, "metadataKey", normalizedPrefix + "metadata.json"));
                    }
                }
                row.put("stageFolders", folders);
            }
            var reportRows = db.queryForList("""
                    SELECT report_id AS reportId, title, status, owner_user_id AS ownerUserId, owner_username AS ownerUsername,
                           narrative, DATE_FORMAT(submitted_at,'%Y-%m-%d %H:%i:%s') AS submittedAt,
                           decider_username AS deciderUsername, DATE_FORMAT(decided_at,'%Y-%m-%d %H:%i:%s') AS decidedAt,
                           decision_reason AS decisionReason, snapshot_sha256 AS snapshotSha256,
                           DATE_FORMAT(updated_at,'%Y-%m-%d %H:%i:%s') AS updatedAt
                    FROM quality_report
                    WHERE task_id = :id
                    ORDER BY CASE status WHEN 'APPROVED' THEN 0 WHEN 'SUBMITTED' THEN 1 WHEN 'DRAFT' THEN 2 ELSE 3 END,
                             updated_at DESC, id DESC
                    """, new MapSqlParameterSource("id", taskId));
            Map<String, Object> initialReport = null;
            Map<String, Object> reviewReport = null;
            for (var r : reportRows) {
                String status = Objects.toString(r.get("status"), "");
                Object ownerId = r.get("ownerUserId");
                boolean isOwn = ownerId instanceof Number n && n.longValue() == actor.userId();
                if ("DRAFT".equals(status) && !actor.supervisor() && !isOwn) continue;
                String rawTitle = Objects.toString(r.get("title"), "").trim();
                boolean isInitial = rawTitle.startsWith("【初检报告】") || rawTitle.startsWith("[初检报告]") || rawTitle.startsWith("初次检测报告");
                var entry = new LinkedHashMap<String, Object>();
                entry.put("reportId", r.get("reportId"));
                entry.put("stage", isInitial ? "INITIAL" : "REVIEW");
                entry.put("title", InspectionTerms.reportTitle(rawTitle));
                entry.put("status", status);
                entry.put("ownerUsername", r.get("ownerUsername"));
                entry.put("narrative", r.get("narrative"));
                if (r.get("submittedAt") != null) entry.put("submittedAt", r.get("submittedAt"));
                if (r.get("deciderUsername") != null) entry.put("deciderUsername", r.get("deciderUsername"));
                if (r.get("decidedAt") != null) entry.put("decidedAt", r.get("decidedAt"));
                if (r.get("decisionReason") != null) entry.put("decisionReason", r.get("decisionReason"));
                if (r.get("snapshotSha256") != null) entry.put("snapshotSha256", r.get("snapshotSha256"));
                if (r.get("updatedAt") != null) entry.put("updatedAt", r.get("updatedAt"));
                if (isInitial) {
                    if (initialReport == null) initialReport = entry;
                } else {
                    if (reviewReport == null) reviewReport = entry;
                }
            }
            if (initialReport != null || reviewReport != null) {
                var stageReports = new LinkedHashMap<String, Object>();
                if (initialReport != null) stageReports.put("initial", initialReport);
                if (reviewReport != null) stageReports.put("review", reviewReport);
                row.put("stageReports", stageReports);
            }
        }
        return row;
    }

    private static void normalizeVerificationNumber(Map<String, Object> row) {
        if (row.get("verificationNumber") instanceof String verification) {
            row.put("verificationNumber", com.ruanzhu.doorhandle.contracts.agent.TaskNumbers.display(verification));
        }
    }

    private static String legacySearchKeyword(String raw, String normalized) {
        String legacy = com.ruanzhu.doorhandle.contracts.agent.TaskNumbers.legacyVerification(normalized);
        if (legacy != null) return legacy;
        String stripped = raw.strip();
        String upper = stripped.toUpperCase(Locale.ROOT);
        if (upper.startsWith("FJ-")) return "JY-" + stripped.substring(3);
        if ("FJ".equals(upper)) return "JY";
        return normalized;
    }

    private void addMyDetectionTasks(List<Map<String,Object>> uploads, long userId) {
        var byUploadId = new HashMap<String,Map<String,Object>>();
        for (var upload : uploads) byUploadId.put((String) upload.get("taskId"), upload);
        // Folder dispatch uses the full, case-sensitive OSS prefix. Only the signed-in detector's work is eligible.
        String sql = """
            SELECT uploadId, detectionId, detectionStatus FROM (
                SELECT u.task_id AS uploadId, f.task_id AS detectionId, f.status AS detectionStatus,
                       ROW_NUMBER() OVER (PARTITION BY u.task_id ORDER BY
                           CASE WHEN f.status IN ('READY','FAILED') THEN 0
                                WHEN f.status IN ('COMPLETED','PARTIAL_FAILED','CANCELLED') THEN 2 ELSE 1 END,
                           f.created_at DESC, f.id DESC) AS priority
                FROM detection_work_unit w
                JOIN detection_task f ON w.work_unit_id=f.task_id COLLATE utf8mb4_0900_ai_ci AND f.task_type='OSS_FOLDER'
                JOIN detection_task u ON BINARY u.source_oss_prefix=BINARY f.source_oss_prefix
                WHERE w.strategy='OSS_FOLDER' AND w.assignee_user_id=:employeeId
                  AND u.task_id IN (:uploads) AND u.source_oss_prefix<>''
            ) candidates WHERE priority=1
            """;
        var params = new MapSqlParameterSource("employeeId", Long.toString(userId)).addValue("uploads", byUploadId.keySet());
        for (var task : db.queryForList(sql, params)) {
            var upload = byUploadId.get(task.get("uploadId"));
            upload.put("myDetectionTaskId", task.get("detectionId"));
            upload.put("myDetectionStatus", task.get("detectionStatus"));
        }
    }

    public record PageRows(long total, List<Map<String,Object>> items) {}
    private PageRows readPage(String columns, String from, String where, MapSqlParameterSource args, int page, int size) {
        Long totalCount = db.queryForObject("SELECT COUNT(*)"+from+where,args,Long.class);
        long count = totalCount == null ? 0L : totalCount;
        long offset = ((long)page-1)*size;
        if (count <= 0L || offset >= count) {
            return new PageRows(count, List.of());
        }
        args.addValue("size",size).addValue("offset",offset);
        var rows=db.queryForList("SELECT "+columns+from+where+
            " ORDER BY t.created_at DESC,t.id DESC LIMIT :size OFFSET :offset",args);
        return new PageRows(count,rows);
    }

    private void supervisor() {
        if (!users.authenticated().supervisor()) throw new BusinessException(403,"仅主管可管理文件夹派单");
    }
    static void validatePrefix(String prefix) {
        if(prefix==null || !(prefix.startsWith("detection/") || prefix.startsWith("CDHC/")) || !prefix.endsWith("/") || prefix.length()>255 ||
           prefix.chars().anyMatch(Character::isISOControl) || prefix.contains("\\") || prefix.contains("//"))
            throw bad("请选择 CDHC 下的上传图片目录");
        String[] segments=prefix.split("/");
        if (segments.length>=4 && UploadFolders.ROOT.equals(segments[0])
                && Set.of("JC","FJ","JY").contains(segments[3])) throw bad("请选择 SC 原图目录");
        for(String part:segments) {
            if(Set.of(".","..","result","results","folder-results",UploadFolders.DETECTION,UploadFolders.REVIEW,"质检图片").contains(part.toLowerCase(Locale.ROOT))) throw bad("请选择原图目录");
        }
    }
    static boolean imageKey(String key) {
        return key.toLowerCase(Locale.ROOT).matches(".*\\.(jpg|jpeg|jfif|png|bmp|webp|gif|tif|tiff)$");
    }
    private com.aliyun.oss.model.ObjectListing objects(String prefix,String marker) {
        try { return storage.listFolder(prefix,marker); }
        catch (com.aliyun.oss.OSSException e) { throw new BusinessException(502,"OSS 目录读取失败（"+e.getErrorCode()+"）"); }
        catch (com.aliyun.oss.ClientException | IllegalStateException e) { throw new BusinessException(503,"无法连接 OSS 图片目录"); }
    }
    public Folder folders(String prefix,String marker) {
        supervisor();
        String root=UploadFolders.root(uploadStorage.normalizeBasePrefix());
        if(prefix==null) prefix=root;
        validatePrefix(prefix);
        if(root.equals(prefix)) return new Folder(root,List.of(root+UploadFolders.SUPERVISORS+"/",root+UploadFolders.STAFF+"/"),0,null);
        if(marker!=null && (!marker.startsWith(prefix)||marker.length()>1024)) throw bad("目录分页位置无效");
        var list=objects(prefix,marker);
        var folders=list.getCommonPrefixes().stream().filter(path->{
            try {validatePrefix(path);return true;} catch(BusinessException ignored){return false;}
        }).toList();
        return new Folder(prefix,folders,(int)list.getObjectSummaries().stream().filter(o->imageKey(o.getKey())).count(),
            list.isTruncated()?list.getNextMarker():null);
    }
    private List<String> manifest(DetectionUploadApproval.Source source) {
        try {
            var manifest = json.readTree(source.manifest());
            if (manifest != null && manifest.isArray() && manifest.size() == source.totalImages()
                    && !manifest.isEmpty() && manifest.size() <= maxImages) {
                var keys = new LinkedHashSet<String>();
                for (var key : manifest) {
                    if (!key.isTextual() || !key.asText().startsWith(source.prefix()) || !imageKey(key.asText())
                            || !keys.add(key.asText())) throw bad("当前批次的原图清单无效");
                }
                return List.copyOf(keys);
            }
        } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
            throw bad("当前批次的原图清单无效");
        }
        throw bad("无法核对批次的完整原图清单或图片数量超过单任务上限");
    }
    private AgentUserDirectory.Inspector recipient(Recipient value) {
        if(value==null || value.username()==null || value.revision()==null) throw bad("请选择检测人员");
        return employees.lockDetectionOperator(new AgentUserDirectory.Inspector(value.userId(),value.username(),value.revision()));
    }
    @Transactional
    public String create(Create request) {
        supervisor();
        if(request==null || request.requestId()==null)throw bad("缺少派单编号");
        validatePrefix(request.prefix());
        String id="det_folder_"+request.requestId().toString().replace("-","");
        return createFolder(id, request.prefix(), users.authenticated(), recipient(request.recipient()), maxImages, null);
    }

    @Transactional
    public String createForActor(BusinessUserDirectory.Identity actor, UUID requestId, String prefix, AgentUserDirectory.Inspector employee) {
        if (actor == null || !actor.supervisor()) throw new BusinessException(403, "仅主管可管理文件夹派单");
        if (requestId == null) throw bad("缺少派单编号");
        validatePrefix(prefix);
        String id = "det_folder_" + requestId.toString().replace("-", "");
        return createFolder(id, prefix, actor, employees.lockDetectionOperator(employee), maxImages, null);
    }

    @Transactional
    public String dispatchApplication(String workUnitId, ApplicationDispatch request) {
        var actor = users.authenticated();
        if (!actor.supervisor()) throw new BusinessException(403,"仅主管可管理文件夹派单");
        if (request == null || request.expectedVersion() == null || request.expectedVersion() < 0
                || request.uploadTaskId() == null || request.uploadTaskId().isBlank() || request.uploadTaskId().length() > 64
                || !workUnitId.matches("WU-[a-f0-9]{32}")) {
            throw bad("请选择上传批次并核对领任务申请版本");
        }
        var jdbc = db.getJdbcTemplate();
        var applications = jdbc.queryForList("""
            SELECT applicant_user_id,assignee_user_id,status,version,image_count,source_batch_id,batch_id
            FROM detection_work_unit WHERE work_unit_id=? AND strategy<>'OSS_FOLDER' FOR UPDATE
            """, workUnitId);
        if (applications.isEmpty()) throw new BusinessException(404, "领任务申请不存在");
        var application = applications.get(0);
        var applicationId = UUID.nameUUIDFromBytes(("folder-application:" + workUnitId).getBytes(StandardCharsets.UTF_8));
        String id = "det_folder_" + applicationId.toString().replace("-", "");
        if (id.equals(application.get("batch_id")) && request.uploadTaskId().equals(application.get("source_batch_id"))) {
            return id;
        }
        String applicant = (String) application.get("applicant_user_id");
        Object assignee = application.get("assignee_user_id");
        String status = (String) application.get("status");
        boolean assignable = ("WAITING".equals(status) && assignee == null)
                || ("ASSIGNED".equals(status) && applicant.equals(assignee));
        if (!assignable || application.get("batch_id") != null || application.get("source_batch_id") != null
                || !request.expectedVersion().equals(((Number) application.get("version")).intValue())
                || Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM detection_input WHERE work_unit_id=?)", Boolean.class, workUnitId))) {
            throw new BusinessException(409, "领任务申请已变化或已有图片，请刷新核对");
        }
        var employee = employees.lockInspector(employees.inspector(applicant));
        var uploads = jdbc.queryForList("""
            SELECT source_oss_prefix FROM detection_task
            WHERE task_id=? AND task_type IN ('BATCH','BATCH_DIRECT')
            """, request.uploadTaskId());
        if (uploads.isEmpty()) throw new BusinessException(409, "上传批次已变化或图片尚未上传完成");
        var upload = uploads.get(0);
        String prefix = (String) upload.get("source_oss_prefix");
        validatePrefix(prefix);
        int requestedCount = ((Number) application.get("image_count")).intValue();
        createFolder(id, prefix, actor, employee, requestedCount, request.uploadTaskId());
        jdbc.update("""
            UPDATE detection_work_unit SET source_batch_id=?,batch_id=?,assignee_user_id=?,assigned_user_name=?,
              status='ASSIGNED',assigned_at=COALESCE(assigned_at,NOW()),version=version+1 WHERE work_unit_id=?
            """, request.uploadTaskId(), id, employee.username(), employee.username(), workUnitId);
        workUnitAudit.record(actor, "DETECTION_APPLICATION_APPROVED", workUnitId, applicationId.toString(),
                request.expectedVersion().longValue() + 1);
        return id;
    }

    private String createFolder(String id, String prefix, BusinessUserDirectory.Identity actor,
                                AgentUserDirectory.Inspector employee, int requestedCount, String sourceId) {
        var jdbc=db.getJdbcTemplate();
        // A retry reuses the same work unit and never replaces its original manifest.
        jdbc.update("""
            INSERT INTO detection_work_unit(work_unit_id,applicant_user_id,assignee_user_id,assigned_user_name,
              strategy,status,image_count,assigned_at) VALUES(?,?,?,?,'OSS_FOLDER','ASSIGNED',0,NOW())
              ON DUPLICATE KEY UPDATE id=id
            """, id,Long.toString(actor.userId()),Long.toString(employee.userId()),employee.username());
        var prior=jdbc.queryForList("SELECT source_oss_prefix,created_by FROM detection_task WHERE task_id=? FOR UPDATE",id);
        if(!prior.isEmpty()) {
            var row=prior.get(0);
            if(!prefix.equals(row.get("source_oss_prefix")) || !actor.username().equals(row.get("created_by")) ||
                !Long.toString(employee.userId()).equals(jdbc.queryForObject("SELECT assignee_user_id FROM detection_work_unit WHERE work_unit_id=?",String.class,id)))
                throw new BusinessException(409,"派单编号已使用，请刷新");
            return id;
        }
        var source = uploadApproval.requireDispatchable(prefix, sourceId);
        var keys = manifest(source);
        if (keys.size() > requestedCount) throw bad("原图批次的图片数量超过申请上限，请选择较小的批次");
        detection.registerFolder(id,prefix,keys,actor.username(),source.taskId());
        jdbc.update("UPDATE detection_work_unit SET image_count=?,source_batch_id=?,batch_id=? WHERE work_unit_id=?",keys.size(),source.taskId(),id,id);
        workUnitAudit.record(actor, "DETECTION_FOLDER_ASSIGNED", id, id, 0);
        return id;
    }
    @Transactional
    public void assign(String id,Assign request) {
        var actor = users.authenticated();
        if (!actor.supervisor()) throw new BusinessException(403,"仅主管可管理文件夹派单");
        var to=recipient(request.recipient());
        int changed=db.getJdbcTemplate().update("""
            UPDATE detection_work_unit SET assignee_user_id=?,assigned_user_name=?,assigned_at=NOW(),version=version+1
            WHERE work_unit_id=? AND strategy='OSS_FOLDER' AND status='ASSIGNED' AND version=?
            """,Long.toString(to.userId()),to.username(),id,request.version());
        if(changed!=1) throw new BusinessException(409,"任务已经启动或分派已变化，请刷新");
        workUnitAudit.record(actor, "DETECTION_FOLDER_REASSIGNED", id, id + ":" + request.version(), request.version() + 1L);
    }
    @Transactional
    public void start(String id,int version,String callConfigId,Integer modelId,java.math.BigDecimal threshold) {
        var actor=users.authenticated();
        var jdbc=db.getJdbcTemplate();
        var rows=jdbc.queryForList("SELECT * FROM detection_work_unit WHERE work_unit_id=? AND strategy='OSS_FOLDER' AND assignee_user_id=? FOR UPDATE",id,Long.toString(actor.userId()));
        if(rows.isEmpty())throw new BusinessException(403,"仅受派检测人员可启动模型");
        var unit=rows.get(0);
        if(((Number)unit.get("version")).intValue()!=version)throw new BusinessException(409,"任务已更新，请刷新");
        detection.dispatchAssignedFolder(id,callConfigId,modelId,threshold);
        jdbc.update("UPDATE detection_work_unit SET status='PROCESSING',submitted_at=NOW(),completed_at=NULL,completed_count=0,assigned_user_name=?,version=version+1 WHERE work_unit_id=?",actor.username(),id);
    }
    private void populateReportApproval(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) return;
        var taskIds = new LinkedHashSet<String>();
        for (var row : rows) {
            for (String key : List.of("dispatchedTaskId", "formalVerificationTaskId", "taskId")) {
                if (row.get(key) instanceof String id && !id.isBlank()) taskIds.add(id);
            }
        }
        if (taskIds.isEmpty()) return;
        List<Map<String, Object>> reportRows;
        try {
            reportRows = db.queryForList("""
                    SELECT report_id AS reportId, task_id AS taskId, title, status, version,
                           owner_username AS ownerUsername, decider_username AS deciderUsername,
                           DATE_FORMAT(decided_at,'%Y-%m-%d %H:%i:%s') AS decidedAt,
                           decision_reason AS decisionReason
                      FROM quality_report
                     WHERE task_id IN (:taskIds)
                     ORDER BY CASE status WHEN 'APPROVED' THEN 0 WHEN 'SUBMITTED' THEN 1 WHEN 'REJECTED' THEN 2 WHEN 'DRAFT' THEN 3 ELSE 4 END,
                              updated_at DESC, id DESC
                    """, new MapSqlParameterSource("taskIds", taskIds));
        } catch (org.springframework.dao.DataAccessException ignored) {
            return;
        }
        var reviewByTask = new HashMap<String, Map<String, Object>>();
        var initialByTask = new HashMap<String, Map<String, Object>>();
        for (var r : reportRows) {
            String tid = r.get("taskId") instanceof String s ? s : null;
            if (tid == null) continue;
            String title = Objects.toString(r.get("title"), "").trim();
            boolean isInitial = title.startsWith("【初检报告】") || title.startsWith("[初检报告]")
                    || title.startsWith("初次检测报告") || title.contains("初检报告");
            if (isInitial) {
                initialByTask.putIfAbsent(tid, r);
            } else {
                reviewByTask.putIfAbsent(tid, r);
            }
        }
        for (var row : rows) {
            Map<String, Object> review = null;
            Map<String, Object> initial = null;
            for (String key : List.of("dispatchedTaskId", "formalVerificationTaskId", "taskId")) {
                if (row.get(key) instanceof String id && !id.isBlank()) {
                    if (review == null) review = reviewByTask.get(id);
                    if (initial == null) initial = initialByTask.get(id);
                }
            }
            row.put("initialReportStatus", initial != null ? "SAVED" : "NONE");
            if (review != null) {
                row.put("reportApprovalStatus", review.get("status"));
                row.put("latestReportId", review.get("reportId"));
                row.put("latestReportOwner", review.get("ownerUsername"));
                row.put("latestReportDecider", review.get("deciderUsername"));
                row.put("latestReportDecidedAt", review.get("decidedAt"));
                row.put("latestReportDecisionReason", review.get("decisionReason"));
            } else {
                row.put("reportApprovalStatus", "NONE");
            }
        }
    }

    private static BusinessException bad(String reason){return new BusinessException(400,reason);}
}
