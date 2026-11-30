-- Separate upload / model run / human verification references. No historical keys change.
-- Run once with application writers stopped; reruns preserve every assigned number.
SET NAMES utf8mb4;
DELIMITER $$
DROP PROCEDURE IF EXISTS compact_018_task_numbers$$
CREATE PROCEDURE compact_018_task_numbers()
BEGIN
 IF NOT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='detection_task' AND column_name='upload_number') THEN
  ALTER TABLE detection_task ADD COLUMN upload_number VARCHAR(32) COLLATE utf8mb4_bin NULL, ADD INDEX ix_task_upload_number(upload_number);
 END IF;
 IF NOT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='detection_task' AND column_name='detection_number') THEN
  ALTER TABLE detection_task ADD COLUMN detection_number VARCHAR(32) COLLATE utf8mb4_bin NULL, ADD INDEX ix_task_detection_number(detection_number);
 END IF;
 IF NOT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='detection_task' AND column_name='verification_number') THEN
  ALTER TABLE detection_task ADD COLUMN verification_number VARCHAR(32) COLLATE utf8mb4_bin NULL, ADD INDEX ix_task_verification_number(verification_number);
 END IF;
 IF NOT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='runtime_state' AND column_name='task_stage_number') THEN
  ALTER TABLE runtime_state ADD COLUMN task_stage_number VARCHAR(32) COLLATE utf8mb4_bin GENERATED ALWAYS AS (CASE WHEN namespace='TASK_STAGE' THEN scope_key END) STORED,
    ADD UNIQUE KEY uk_task_stage_number(task_stage_number);
 END IF;
END$$
CALL compact_018_task_numbers()$$
DROP PROCEDURE compact_018_task_numbers$$
DELIMITER ;
START TRANSACTION;
INSERT INTO runtime_state(namespace,owner_id,scope_key,counter_value) VALUES
 ('TASK_NUMBER_SEQUENCE',0,'SC',0),('TASK_NUMBER_SEQUENCE',0,'JC',0),('TASK_NUMBER_SEQUENCE',0,'JY',0)
 ON DUPLICATE KEY UPDATE owner_id=owner_id;

SET @stage_base=(SELECT counter_value FROM runtime_state WHERE namespace='TASK_NUMBER_SEQUENCE' AND owner_id=0 AND scope_key='SC' FOR UPDATE);
DROP TEMPORARY TABLE IF EXISTS task_number_seed;
CREATE TEMPORARY TABLE task_number_seed AS SELECT id, @stage_base+ROW_NUMBER() OVER(ORDER BY id) AS seq FROM detection_task WHERE upload_number IS NULL AND (task_type IN ('BATCH','BATCH_DIRECT'));
UPDATE detection_task t JOIN task_number_seed s ON s.id=t.id SET t.upload_number=CONCAT('SC-',LPAD(CAST(s.seq AS CHAR),GREATEST(3,CHAR_LENGTH(CAST(s.seq AS CHAR))),'0')), t.updated_at=t.updated_at;
UPDATE runtime_state SET counter_value=GREATEST(counter_value,COALESCE((SELECT MAX(seq) FROM task_number_seed),counter_value)) WHERE namespace='TASK_NUMBER_SEQUENCE' AND owner_id=0 AND scope_key='SC';

-- Existing explicit source keys, then unique legacy prefix evidence. Ambiguity stays unlinked.
UPDATE detection_task f JOIN detection_work_unit w ON w.work_unit_id=f.task_id COLLATE utf8mb4_0900_ai_ci AND w.strategy='OSS_FOLDER'
 JOIN detection_task u ON u.task_id=w.source_batch_id COLLATE utf8mb4_0900_ai_ci AND u.task_type IN ('BATCH','BATCH_DIRECT')
 SET f.upload_number=u.upload_number,f.updated_at=f.updated_at WHERE f.task_type='OSS_FOLDER' AND f.upload_number IS NULL;
DROP TEMPORARY TABLE IF EXISTS task_upload_lineage;
CREATE TEMPORARY TABLE task_upload_lineage AS
 SELECT f.id,MIN(u.upload_number) AS upload_number FROM detection_task f JOIN detection_task u
 ON BINARY f.source_oss_prefix=BINARY u.source_oss_prefix AND COALESCE(u.source_oss_prefix,'')<>''
 AND u.task_type IN ('BATCH','BATCH_DIRECT') AND u.status<>'CANCELLED'
 WHERE f.task_type='OSS_FOLDER' AND f.upload_number IS NULL
 AND NOT EXISTS(SELECT 1 FROM detection_work_unit x WHERE x.work_unit_id=f.task_id COLLATE utf8mb4_0900_ai_ci AND NULLIF(x.source_batch_id,'') IS NOT NULL)
 GROUP BY f.id HAVING COUNT(*)=1;
UPDATE detection_task f JOIN task_upload_lineage x ON x.id=f.id SET f.upload_number=x.upload_number,f.updated_at=f.updated_at;
DROP TEMPORARY TABLE task_upload_lineage;

SET @stage_base=(SELECT counter_value FROM runtime_state WHERE namespace='TASK_NUMBER_SEQUENCE' AND owner_id=0 AND scope_key='JC' FOR UPDATE);
DROP TEMPORARY TABLE IF EXISTS task_number_seed;
CREATE TEMPORARY TABLE task_number_seed AS SELECT id, @stage_base+ROW_NUMBER() OVER(ORDER BY id) AS seq FROM detection_task WHERE detection_number IS NULL AND (task_type='OSS_FOLDER' OR status NOT IN ('UPLOADING','UPLOADED') OR COALESCE(processed_images,0)>0);
UPDATE detection_task t JOIN task_number_seed s ON s.id=t.id SET t.detection_number=CONCAT('JC-',LPAD(CAST(s.seq AS CHAR),GREATEST(3,CHAR_LENGTH(CAST(s.seq AS CHAR))),'0')), t.updated_at=t.updated_at;
UPDATE runtime_state SET counter_value=GREATEST(counter_value,COALESCE((SELECT MAX(seq) FROM task_number_seed),counter_value)) WHERE namespace='TASK_NUMBER_SEQUENCE' AND owner_id=0 AND scope_key='JC';

SET @stage_base=(SELECT counter_value FROM runtime_state WHERE namespace='TASK_NUMBER_SEQUENCE' AND owner_id=0 AND scope_key='JY' FOR UPDATE);
DROP TEMPORARY TABLE IF EXISTS task_number_seed;
CREATE TEMPORARY TABLE task_number_seed AS SELECT id, @stage_base+ROW_NUMBER() OVER(ORDER BY id) AS seq FROM detection_task WHERE verification_number IS NULL AND (detection_number IS NOT NULL AND ((assigned_at IS NOT NULL AND NULLIF(assignee,'') IS NOT NULL AND status IN ('COMPLETED','PARTIAL_FAILED')) OR (review_status='REVIEWED' AND reviewed_at IS NOT NULL AND NULLIF(review_conclusion,'') IS NOT NULL)));
UPDATE detection_task t JOIN task_number_seed s ON s.id=t.id SET t.verification_number=CONCAT('JY-',LPAD(CAST(s.seq AS CHAR),GREATEST(3,CHAR_LENGTH(CAST(s.seq AS CHAR))),'0')), t.updated_at=t.updated_at;
UPDATE runtime_state SET counter_value=GREATEST(counter_value,COALESCE((SELECT MAX(seq) FROM task_number_seed),counter_value)) WHERE namespace='TASK_NUMBER_SEQUENCE' AND owner_id=0 AND scope_key='JY';

INSERT INTO runtime_state(namespace,owner_id,scope_key,current_ref,state_code,payload_json,created_at,updated_at)
SELECT 'TASK_STAGE',t.id,t.upload_number,NULL,'ACTIVE',
 JSON_OBJECT('schemaVersion',1,'stage','SC','taskId',t.task_id,'uploadNumber',t.upload_number,'detectionNumber',t.detection_number,'origin','HISTORICAL_EVIDENCE','snapshot',JSON_OBJECT('id',t.id,'taskId',t.task_id,'uploadNumber',t.upload_number,'detectionNumber',t.detection_number,'verificationNumber',t.verification_number,'taskType',t.task_type,'workflowUuid',t.workflow_uuid,'status',t.status,'stage',t.stage,'flowStatus',t.flow_status,'modelId',t.model_id,'modelVersion',t.model_version,'threshold',t.threshold,'dispatchId',t.dispatch_id,'sourceOssPrefix',t.source_oss_prefix,'resultOssPrefix',t.result_oss_prefix,'resultJsonOssKey',t.result_json_oss_key,'originalImageKeysJson',CAST(t.original_image_keys_json AS CHAR),'previewImageKeysJson',CAST(t.preview_image_keys_json AS CHAR),'statisticsJson',CAST(t.statistics_json AS CHAR),'defectEvidenceJson',CAST(t.defect_evidence_json AS CHAR),'reviewAnnotationsJson',CAST(t.review_annotations_json AS CHAR),'totalImages',t.total_images,'processedImages',t.processed_images,'successfulImages',t.successful_images,'failedImages',t.failed_images,'defectCount',t.defect_count,'reviewStatus',t.review_status,'reviewConclusion',t.review_conclusion,'severityLevel',t.severity_level,'confirmedDefectCount',t.confirmed_defect_count,'falsePositiveCount',t.false_positive_count,'reviewRemark',t.review_remark,'reviewer',t.reviewer,'reviewedAt',DATE_FORMAT(t.reviewed_at,'%Y-%m-%dT%H:%i:%s.%f'),'assignee',t.assignee,'assignedAt',DATE_FORMAT(t.assigned_at,'%Y-%m-%dT%H:%i:%s.%f'),'createdBy',t.created_by,'createdAt',DATE_FORMAT(t.created_at,'%Y-%m-%dT%H:%i:%s.%f'),'updatedAt',DATE_FORMAT(t.updated_at,'%Y-%m-%dT%H:%i:%s.%f'),'startedAt',DATE_FORMAT(t.started_at,'%Y-%m-%dT%H:%i:%s.%f'),'finishedAt',DATE_FORMAT(t.finished_at,'%Y-%m-%dT%H:%i:%s.%f'),'captureDate',t.capture_date,'region',t.region,'collector',t.collector,'deviceName',t.device_name,'imageFolderName',t.image_folder_name,'batchNo',t.batch_no,'workOrderNo',t.work_order_no,'qualityStation',t.quality_station,'dispositionStatus',t.disposition_status,'dispositionAction',t.disposition_action,'dispositionRemark',t.disposition_remark,'dispositionOperator',t.disposition_operator,'disposedAt',DATE_FORMAT(t.disposed_at,'%Y-%m-%dT%H:%i:%s.%f'),'recheckRequired',t.recheck_required)),UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)
 FROM detection_task t WHERE t.upload_number IS NOT NULL AND (t.task_type IN ('BATCH','BATCH_DIRECT'))
 AND NOT EXISTS(SELECT 1 FROM runtime_state r WHERE r.namespace='TASK_STAGE' AND r.scope_key=t.upload_number);

INSERT INTO runtime_state(namespace,owner_id,scope_key,current_ref,state_code,payload_json,created_at,updated_at)
SELECT 'TASK_STAGE',t.id,t.detection_number,t.upload_number,'ACTIVE',
 JSON_OBJECT('schemaVersion',1,'stage','JC','taskId',t.task_id,'uploadNumber',t.upload_number,'detectionNumber',t.detection_number,'origin','HISTORICAL_EVIDENCE','snapshot',JSON_OBJECT('id',t.id,'taskId',t.task_id,'uploadNumber',t.upload_number,'detectionNumber',t.detection_number,'verificationNumber',t.verification_number,'taskType',t.task_type,'workflowUuid',t.workflow_uuid,'status',t.status,'stage',t.stage,'flowStatus',t.flow_status,'modelId',t.model_id,'modelVersion',t.model_version,'threshold',t.threshold,'dispatchId',t.dispatch_id,'sourceOssPrefix',t.source_oss_prefix,'resultOssPrefix',t.result_oss_prefix,'resultJsonOssKey',t.result_json_oss_key,'originalImageKeysJson',CAST(t.original_image_keys_json AS CHAR),'previewImageKeysJson',CAST(t.preview_image_keys_json AS CHAR),'statisticsJson',CAST(t.statistics_json AS CHAR),'defectEvidenceJson',CAST(t.defect_evidence_json AS CHAR),'reviewAnnotationsJson',CAST(t.review_annotations_json AS CHAR),'totalImages',t.total_images,'processedImages',t.processed_images,'successfulImages',t.successful_images,'failedImages',t.failed_images,'defectCount',t.defect_count,'reviewStatus',t.review_status,'reviewConclusion',t.review_conclusion,'severityLevel',t.severity_level,'confirmedDefectCount',t.confirmed_defect_count,'falsePositiveCount',t.false_positive_count,'reviewRemark',t.review_remark,'reviewer',t.reviewer,'reviewedAt',DATE_FORMAT(t.reviewed_at,'%Y-%m-%dT%H:%i:%s.%f'),'assignee',t.assignee,'assignedAt',DATE_FORMAT(t.assigned_at,'%Y-%m-%dT%H:%i:%s.%f'),'createdBy',t.created_by,'createdAt',DATE_FORMAT(t.created_at,'%Y-%m-%dT%H:%i:%s.%f'),'updatedAt',DATE_FORMAT(t.updated_at,'%Y-%m-%dT%H:%i:%s.%f'),'startedAt',DATE_FORMAT(t.started_at,'%Y-%m-%dT%H:%i:%s.%f'),'finishedAt',DATE_FORMAT(t.finished_at,'%Y-%m-%dT%H:%i:%s.%f'),'captureDate',t.capture_date,'region',t.region,'collector',t.collector,'deviceName',t.device_name,'imageFolderName',t.image_folder_name,'batchNo',t.batch_no,'workOrderNo',t.work_order_no,'qualityStation',t.quality_station,'dispositionStatus',t.disposition_status,'dispositionAction',t.disposition_action,'dispositionRemark',t.disposition_remark,'dispositionOperator',t.disposition_operator,'disposedAt',DATE_FORMAT(t.disposed_at,'%Y-%m-%dT%H:%i:%s.%f'),'recheckRequired',t.recheck_required)),UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)
 FROM detection_task t WHERE t.detection_number IS NOT NULL AND (TRUE)
 AND NOT EXISTS(SELECT 1 FROM runtime_state r WHERE r.namespace='TASK_STAGE' AND r.scope_key=t.detection_number);

INSERT INTO runtime_state(namespace,owner_id,scope_key,current_ref,state_code,payload_json,created_at,updated_at)
SELECT 'TASK_STAGE',t.id,t.verification_number,t.detection_number,'ACTIVE',
 JSON_OBJECT('schemaVersion',1,'stage','JY','taskId',t.task_id,'uploadNumber',t.upload_number,'detectionNumber',t.detection_number,'origin','HISTORICAL_EVIDENCE','snapshot',JSON_OBJECT('id',t.id,'taskId',t.task_id,'uploadNumber',t.upload_number,'detectionNumber',t.detection_number,'verificationNumber',t.verification_number,'taskType',t.task_type,'workflowUuid',t.workflow_uuid,'status',t.status,'stage',t.stage,'flowStatus',t.flow_status,'modelId',t.model_id,'modelVersion',t.model_version,'threshold',t.threshold,'dispatchId',t.dispatch_id,'sourceOssPrefix',t.source_oss_prefix,'resultOssPrefix',t.result_oss_prefix,'resultJsonOssKey',t.result_json_oss_key,'originalImageKeysJson',CAST(t.original_image_keys_json AS CHAR),'previewImageKeysJson',CAST(t.preview_image_keys_json AS CHAR),'statisticsJson',CAST(t.statistics_json AS CHAR),'defectEvidenceJson',CAST(t.defect_evidence_json AS CHAR),'reviewAnnotationsJson',CAST(t.review_annotations_json AS CHAR),'totalImages',t.total_images,'processedImages',t.processed_images,'successfulImages',t.successful_images,'failedImages',t.failed_images,'defectCount',t.defect_count,'reviewStatus',t.review_status,'reviewConclusion',t.review_conclusion,'severityLevel',t.severity_level,'confirmedDefectCount',t.confirmed_defect_count,'falsePositiveCount',t.false_positive_count,'reviewRemark',t.review_remark,'reviewer',t.reviewer,'reviewedAt',DATE_FORMAT(t.reviewed_at,'%Y-%m-%dT%H:%i:%s.%f'),'assignee',t.assignee,'assignedAt',DATE_FORMAT(t.assigned_at,'%Y-%m-%dT%H:%i:%s.%f'),'createdBy',t.created_by,'createdAt',DATE_FORMAT(t.created_at,'%Y-%m-%dT%H:%i:%s.%f'),'updatedAt',DATE_FORMAT(t.updated_at,'%Y-%m-%dT%H:%i:%s.%f'),'startedAt',DATE_FORMAT(t.started_at,'%Y-%m-%dT%H:%i:%s.%f'),'finishedAt',DATE_FORMAT(t.finished_at,'%Y-%m-%dT%H:%i:%s.%f'),'captureDate',t.capture_date,'region',t.region,'collector',t.collector,'deviceName',t.device_name,'imageFolderName',t.image_folder_name,'batchNo',t.batch_no,'workOrderNo',t.work_order_no,'qualityStation',t.quality_station,'dispositionStatus',t.disposition_status,'dispositionAction',t.disposition_action,'dispositionRemark',t.disposition_remark,'dispositionOperator',t.disposition_operator,'disposedAt',DATE_FORMAT(t.disposed_at,'%Y-%m-%dT%H:%i:%s.%f'),'recheckRequired',t.recheck_required)),UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)
 FROM detection_task t WHERE t.verification_number IS NOT NULL AND (TRUE)
 AND NOT EXISTS(SELECT 1 FROM runtime_state r WHERE r.namespace='TASK_STAGE' AND r.scope_key=t.verification_number);

DROP TEMPORARY TABLE task_number_seed;
COMMIT;
DELIMITER $$
DROP TRIGGER IF EXISTS compact_task_stage_immutable$$
CREATE TRIGGER compact_task_stage_immutable BEFORE UPDATE ON runtime_state FOR EACH ROW
BEGIN
 IF OLD.namespace='TASK_STAGE' AND (NEW.namespace<>OLD.namespace OR NEW.owner_id<>OLD.owner_id OR BINARY NEW.scope_key<>BINARY OLD.scope_key OR NOT(NEW.current_ref<=>OLD.current_ref) OR (OLD.state_code='SEALED' AND (NOT(NEW.payload_json<=>OLD.payload_json) OR NEW.state_code<>'SEALED'))) THEN
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Task stage identity and sealed evidence are immutable';
 END IF;
 IF OLD.namespace='TASK_NUMBER_SEQUENCE' AND (NEW.namespace<>OLD.namespace OR NEW.owner_id<>OLD.owner_id OR NEW.scope_key<>OLD.scope_key OR NEW.counter_value<OLD.counter_value) THEN
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Business number sequences never move backwards';
 END IF;
END$$
DROP TRIGGER IF EXISTS compact_task_stage_retention$$
CREATE TRIGGER compact_task_stage_retention BEFORE DELETE ON runtime_state FOR EACH ROW
BEGIN
 IF OLD.namespace IN ('TASK_STAGE','TASK_NUMBER_SEQUENCE') THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Business numbering and stage history must be retained'; END IF;
END$$
DELIMITER ;
