-- Apply with business writers stopped and a verified backup of the current database.
SET NAMES utf8mb4;
DELIMITER $$
DROP PROCEDURE IF EXISTS compact_024_capture_devices$$
CREATE PROCEDURE compact_024_capture_devices()
BEGIN
  DECLARE EXIT HANDLER FOR SQLEXCEPTION
  BEGIN
    ROLLBACK;
    RESIGNAL;
  END;
  START TRANSACTION;

  -- Usage is a receipt for the physical unit at the time. Asset numbers were reused.
  -- Resolve identity using the unique serial and model; never infer it from numbering.
  IF EXISTS (SELECT 1 FROM device_management WHERE device_type IS NULL
              OR BINARY device_type NOT IN ('IMAGE_CAPTURE','DETECTION'))
    OR EXISTS (SELECT 1 FROM device_usage WHERE device_type IS NOT NULL
              AND BINARY device_type NOT IN ('IMAGE_CAPTURE','DETECTION'))
    OR EXISTS (SELECT 1 FROM device_usage u JOIN device_management d ON d.id=u.device_id
              WHERE u.device_type IS NULL AND d.device_type='DETECTION' AND
                    (u.serial_number IS NULL OR NOT (BINARY u.serial_number <=> BINARY d.serial_number)))
    OR EXISTS (SELECT 1 FROM device_usage u JOIN device_management s ON BINARY s.serial_number=BINARY u.serial_number
              WHERE u.device_type IS NOT NULL AND (BINARY s.device_type<>BINARY u.device_type
                    OR (u.model_name IS NOT NULL AND NOT (BINARY s.model_name <=> BINARY u.model_name))))
    OR EXISTS (SELECT 1 FROM device_usage u JOIN device_management d ON d.id=u.device_id
              WHERE u.device_type='IMAGE_CAPTURE' AND
                    (d.device_type<>'IMAGE_CAPTURE' OR (u.serial_number IS NOT NULL AND
                     NOT (BINARY u.serial_number <=> BINARY d.serial_number)))
                    AND (u.status IS NULL OR u.status NOT IN ('RETURNED','已归还')))
    OR EXISTS (SELECT 1 FROM device_alert a LEFT JOIN device_management d ON d.id=a.device_id
              WHERE (a.device_type IS NOT NULL AND BINARY a.device_type NOT IN ('IMAGE_CAPTURE','DETECTION'))
                 OR (a.device_type IS NOT NULL AND d.id IS NOT NULL AND a.device_type<>d.device_type))
    OR EXISTS (SELECT 1 FROM runtime_state r LEFT JOIN device_management d
              ON d.id=CAST(r.payload_json->>'$.deviceId' AS UNSIGNED)
              WHERE r.namespace='FIELD_DISPATCH_TASK' AND
                    (COALESCE(r.payload_json->>'$.deviceType','') NOT IN ('IMAGE_CAPTURE','DETECTION')
                     OR (d.id IS NOT NULL AND d.device_type<>r.payload_json->>'$.deviceType'))) THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Unresolved device identity in the inventory or dependent records';
  END IF;

  UPDATE device_usage u JOIN device_management previous ON previous.id=u.device_id
    LEFT JOIN device_management camera ON camera.device_type='IMAGE_CAPTURE'
      AND BINARY camera.serial_number=BINARY u.serial_number AND BINARY camera.model_name=BINARY u.model_name
     SET u.device_id=camera.id, u.version=u.version+1, u.updated_at=u.updated_at
   WHERE u.device_type='IMAGE_CAPTURE' AND u.status IN ('RETURNED','已归还')
     AND (previous.device_type='DETECTION' OR (u.serial_number IS NOT NULL AND
          NOT (BINARY previous.serial_number <=> BINARY u.serial_number)))
     AND NOT (u.device_id <=> camera.id);

  DELETE u FROM device_usage u LEFT JOIN device_management d ON d.id=u.device_id
   WHERE u.device_type='DETECTION' OR (u.device_type IS NULL AND d.device_type='DETECTION');
  DELETE a FROM device_alert a LEFT JOIN device_management d ON d.id=a.device_id
   WHERE a.device_type='DETECTION' OR (a.device_type IS NULL AND d.device_type='DETECTION');
  DELETE FROM runtime_state WHERE namespace='FIELD_DISPATCH_TASK' AND payload_json->>'$.deviceType'='DETECTION';
  DELETE FROM device_management WHERE device_type='DETECTION';
  COMMIT;

  IF NOT EXISTS (SELECT 1 FROM information_schema.table_constraints WHERE constraint_schema=DATABASE()
                 AND table_name='device_management' AND constraint_name='ck_device_capture_only') THEN
    ALTER TABLE device_management ALTER COLUMN device_type SET DEFAULT 'IMAGE_CAPTURE',
      ADD CONSTRAINT ck_device_capture_only CHECK (device_type IS NOT NULL AND BINARY device_type=BINARY 'IMAGE_CAPTURE');
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.table_constraints WHERE constraint_schema=DATABASE()
                 AND table_name='device_usage' AND constraint_name='ck_usage_capture_only') THEN
    ALTER TABLE device_usage ALTER COLUMN device_type SET DEFAULT 'IMAGE_CAPTURE',
      ADD CONSTRAINT ck_usage_capture_only CHECK (BINARY device_type=BINARY 'IMAGE_CAPTURE');
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.table_constraints WHERE constraint_schema=DATABASE()
                 AND table_name='device_alert' AND constraint_name='ck_alert_capture_only') THEN
    ALTER TABLE device_alert ALTER COLUMN device_type SET DEFAULT 'IMAGE_CAPTURE',
      ADD CONSTRAINT ck_alert_capture_only CHECK (BINARY device_type=BINARY 'IMAGE_CAPTURE');
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.table_constraints WHERE constraint_schema=DATABASE()
                 AND table_name='runtime_state' AND constraint_name='ck_field_dispatch_capture_only') THEN
    ALTER TABLE runtime_state ADD CONSTRAINT ck_field_dispatch_capture_only CHECK (
      namespace<>'FIELD_DISPATCH_TASK' OR COALESCE(BINARY (payload_json->>'$.deviceType')=BINARY 'IMAGE_CAPTURE',0));
  END IF;
END$$
CALL compact_024_capture_devices()$$
DROP PROCEDURE compact_024_capture_devices$$
DELIMITER ;
