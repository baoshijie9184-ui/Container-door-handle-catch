-- Add approval state to registered image batches without changing detection task state.
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
  AND table_name='detection_task' AND column_name='upload_approval_status'), 'SELECT 1',
  'ALTER TABLE detection_task ADD COLUMN upload_approval_status VARCHAR(16) COLLATE utf8mb4_bin NULL, ALGORITHM=INSTANT');
PREPARE upload_batch_upgrade FROM @ddl;
EXECUTE upload_batch_upgrade;
DEALLOCATE PREPARE upload_batch_upgrade;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
  AND table_name='detection_task' AND column_name='upload_approval_version'), 'SELECT 1',
  'ALTER TABLE detection_task ADD COLUMN upload_approval_version INT NOT NULL DEFAULT 0, ALGORITHM=INSTANT');
PREPARE upload_batch_upgrade FROM @ddl;
EXECUTE upload_batch_upgrade;
DEALLOCATE PREPARE upload_batch_upgrade;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
  AND table_name='detection_task' AND column_name='upload_approval_reason'), 'SELECT 1',
  'ALTER TABLE detection_task ADD COLUMN upload_approval_reason VARCHAR(1000) COLLATE utf8mb4_0900_ai_ci NULL, ALGORITHM=INSTANT');
PREPARE upload_batch_upgrade FROM @ddl;
EXECUTE upload_batch_upgrade;
DEALLOCATE PREPARE upload_batch_upgrade;

-- Only a completed upload with a verified supervisor identity is eligible by default.
-- Other existing uploads retain their data and require an explicit decision before a new dispatch.
UPDATE detection_task t
JOIN users u ON u.id = t.created_user_id AND BINARY u.username = BINARY t.created_by
SET t.upload_approval_status = 'APPROVED', t.updated_at = t.updated_at
WHERE t.task_type IN ('BATCH', 'BATCH_DIRECT')
  AND t.status = 'UPLOADED' AND t.total_images > 0 AND t.source_oss_prefix LIKE 'detection/%/'
  AND u.enabled = TRUE AND u.role IN ('SUPERVISOR', 'ADMIN')
  AND t.upload_approval_status IS NULL AND t.upload_approval_version = 0;
