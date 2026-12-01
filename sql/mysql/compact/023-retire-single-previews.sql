-- Apply with business writers stopped, after a verified backup.
-- A batch containing one image is a formal task. Only legacy standalone previews qualify.
SET NAMES utf8mb4;
DELIMITER $$
DROP PROCEDURE IF EXISTS compact_023_check_previews$$
CREATE PROCEDURE compact_023_check_previews()
BEGIN
  -- Stop if any purported preview also has formal work, completed review, or shared evidence.
  IF EXISTS (SELECT 1 FROM detection_task t WHERE t.task_type='SINGLE' AND
       (t.upload_number IS NOT NULL OR NOT(t.total_images <=> 1) OR t.reviewed_at IS NOT NULL
        OR t.review_conclusion IS NOT NULL OR COALESCE(t.review_status,'PENDING') <> 'PENDING'
        OR t.disposed_at IS NOT NULL OR t.rework_completed_at IS NOT NULL
        OR EXISTS (SELECT 1 FROM quality_report q WHERE BINARY q.task_id=BINARY t.task_id)
        OR EXISTS (SELECT 1 FROM detection_work_unit w WHERE BINARY t.task_id IN
                      (BINARY w.work_unit_id,BINARY w.source_batch_id,BINARY w.batch_id))
        OR EXISTS (SELECT 1 FROM detection_input i WHERE BINARY t.task_id IN
                      (BINARY i.detection_run_id,BINARY i.work_unit_id))
        OR EXISTS (SELECT 1 FROM detection_duplicate_ticket d WHERE BINARY t.task_id IN
                      (BINARY d.left_task_id,BINARY d.right_task_id))
        OR EXISTS (SELECT 1 FROM audit_event a WHERE BINARY t.task_id IN
                      (BINARY a.identity_task_id,BINARY a.resource_id))
        OR EXISTS (SELECT 1 FROM workflow_instance w WHERE BINARY t.task_id IN
                      (BINARY w.identity_task_id,BINARY w.resource_id,BINARY w.detection_pair_task,BINARY w.detection_creation_task))
        OR EXISTS (SELECT 1 FROM runtime_state p JOIN runtime_state child
                      ON child.namespace=p.namespace AND BINARY child.current_ref=BINARY p.scope_key
                     WHERE p.owner_id=t.id AND p.namespace IN ('TASK_STAGE','BATCH_STAGE')
                       AND child.owner_id<>t.id)
        OR EXISTS (SELECT 1 FROM runtime_state f WHERE f.owner_id=t.id AND f.namespace='STAGE_ARCHIVE_FOLDER'
                      AND NOT EXISTS (SELECT 1 FROM runtime_state p WHERE p.namespace='BATCH_STAGE'
                        AND p.owner_id=t.id AND BINARY p.scope_key=BINARY f.scope_key)))) THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='A single preview has formal dependencies; review before retirement';
  END IF;
END$$
CALL compact_023_check_previews()$$

-- This guard overlaps the original triggers so other sessions always retain full protection.
CREATE TRIGGER IF NOT EXISTS compact_023_number_retention BEFORE DELETE ON runtime_state FOR EACH ROW
BEGIN
  IF OLD.namespace IN ('TASK_STAGE','BATCH_STAGE','TASK_NUMBER_SEQUENCE') THEN
    IF OLD.namespace = 'TASK_NUMBER_SEQUENCE'
       OR NOT (IS_USED_LOCK(SHA2(CONCAT(DATABASE(),'/023-preview'),256)) <=> CONNECTION_ID())
       OR NOT EXISTS (SELECT 1 FROM detection_task t
                       WHERE t.id=OLD.owner_id AND t.task_type='SINGLE' AND t.upload_number IS NULL
                         AND t.total_images=1 AND OLD.scope_key REGEXP '^(JC|JY)-'
                         AND BINARY (OLD.payload_json->>'$.taskId')=BINARY t.task_id) THEN
      SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Business numbering and stage history must be retained';
    END IF;
  END IF;
END$$

DROP PROCEDURE IF EXISTS compact_023_retire_previews$$
CREATE PROCEDURE compact_023_retire_previews()
BEGIN
  DECLARE lock_name CHAR(64) DEFAULT SHA2(CONCAT(DATABASE(),'/023-preview'),256);
  DECLARE EXIT HANDLER FOR SQLEXCEPTION
  BEGIN
    ROLLBACK;
    DO RELEASE_LOCK(lock_name);
    RESIGNAL;
  END;
  IF NOT (GET_LOCK(lock_name,0) <=> 1) THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Single preview cleanup is already running';
  END IF;
  START TRANSACTION;
  CALL compact_023_check_previews();

  DELETE r FROM runtime_state r JOIN detection_task t ON r.owner_id=t.id
   WHERE t.task_type='SINGLE' AND r.namespace IN ('STAGE_ARCHIVE_FOLDER','BATCH_STAGE','TASK_STAGE');
  DELETE r FROM runtime_state r JOIN detection_task t ON BINARY r.scope_key=BINARY t.task_id
   WHERE t.task_type='SINGLE' AND r.owner_id=0 AND r.namespace IN
      ('DETECTION_UPLOAD_METADATA','DETECTION_RESULT_METADATA','OSS_UPLOAD_RESERVATION');
  DELETE FROM detection_task WHERE task_type='SINGLE';
  COMMIT;
  DO RELEASE_LOCK(lock_name);
END$$

DROP TRIGGER IF EXISTS compact_task_stage_retention$$
DROP TRIGGER IF EXISTS compact_batch_stage_retention$$
CALL compact_023_retire_previews()$$

CREATE TRIGGER compact_task_stage_retention BEFORE DELETE ON runtime_state FOR EACH ROW
BEGIN
  IF OLD.namespace IN ('TASK_STAGE','TASK_NUMBER_SEQUENCE') THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Business numbering and stage history must be retained';
  END IF;
END$$
CREATE TRIGGER compact_batch_stage_retention BEFORE DELETE ON runtime_state FOR EACH ROW
BEGIN
  IF OLD.namespace='BATCH_STAGE' THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Batch stage history must be retained';
  END IF;
END$$
DROP TRIGGER compact_023_number_retention$$
DROP PROCEDURE compact_023_retire_previews$$
DROP PROCEDURE compact_023_check_previews$$
DELIMITER ;

SET @preview_constraint_sql = IF(EXISTS(
  SELECT 1 FROM information_schema.table_constraints WHERE constraint_schema=DATABASE()
    AND table_name='detection_task' AND constraint_name='ck_detection_task_no_single_preview'),
  'DO 0',
  'ALTER TABLE detection_task ADD CONSTRAINT ck_detection_task_no_single_preview CHECK (UPPER(TRIM(task_type)) <> ''SINGLE'')');
PREPARE preview_stmt FROM @preview_constraint_sql;
EXECUTE preview_stmt;
DEALLOCATE PREPARE preview_stmt;
