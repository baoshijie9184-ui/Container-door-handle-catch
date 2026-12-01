-- Apply with inventory writers stopped. Device IDs, serials and business snapshots stay intact.
-- The register uses owner_id for the original device ID, current_ref for the assigned
-- number and payload_json.legacyDeviceCode for the original code. It survives retirement.
SET NAMES utf8mb4;
DELIMITER $$
DROP PROCEDURE IF EXISTS compact_025_number_cameras$$
CREATE PROCEDURE compact_025_number_cameras()
BEGIN
  DECLARE last_number INT;
  DECLARE pending INT;
  DECLARE EXIT HANDLER FOR SQLEXCEPTION BEGIN ROLLBACK; RESIGNAL; END;
  START TRANSACTION;
  INSERT INTO runtime_state(namespace,owner_id,scope_key,counter_value)
    SELECT 'CAPTURE_DEVICE_SEQUENCE',0,'CAM',0 WHERE NOT EXISTS (
      SELECT 1 FROM runtime_state WHERE namespace='CAPTURE_DEVICE_SEQUENCE' AND owner_id=0 AND scope_key='CAM');
  SELECT counter_value INTO last_number FROM runtime_state
   WHERE namespace='CAPTURE_DEVICE_SEQUENCE' AND owner_id=0 AND scope_key='CAM' FOR UPDATE;
  IF last_number IS NULL OR last_number NOT BETWEEN 0 AND 999 OR
     EXISTS (SELECT 1 FROM device_management d LEFT JOIN runtime_state n
               ON n.namespace='CAPTURE_DEVICE_NUMBER' AND n.owner_id=d.id AND n.scope_key=''
              WHERE NOT (d.device_type <=> 'IMAGE_CAPTURE') OR
                    (n.owner_id IS NULL AND (d.device_code='' OR UPPER(d.device_code) LIKE 'CAM-%')) OR
                    (n.owner_id IS NOT NULL AND NOT (BINARY n.current_ref <=> BINARY d.device_code))) OR
     EXISTS (SELECT 1 FROM runtime_state WHERE namespace='CAPTURE_DEVICE_NUMBER'
              AND (scope_key<>'' OR current_ref IS NULL OR NOT REGEXP_LIKE(current_ref,'^CAM-[0-9]{3}$','c')
                   OR CAST(RIGHT(current_ref,3) AS UNSIGNED) NOT BETWEEN 1 AND last_number)) THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Unexpected capture device identity; numbering aborted';
  END IF;
  DROP TEMPORARY TABLE IF EXISTS compact_camera_seed;
  CREATE TEMPORARY TABLE compact_camera_seed (
    id BIGINT PRIMARY KEY, old_code VARCHAR(50) NOT NULL, seq INT NOT NULL UNIQUE
  ) ENGINE=InnoDB;
  INSERT INTO compact_camera_seed
    SELECT d.id,d.device_code,last_number + ROW_NUMBER() OVER (ORDER BY d.id) FROM device_management d
     WHERE NOT EXISTS (SELECT 1 FROM runtime_state n WHERE n.namespace='CAPTURE_DEVICE_NUMBER'
                        AND n.owner_id=d.id AND n.scope_key='');
  SELECT COUNT(*) INTO pending FROM compact_camera_seed;
  IF last_number+pending>999 THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Capture device number range exhausted';
  END IF;
  INSERT INTO runtime_state(namespace,owner_id,scope_key,current_ref,payload_json,created_at)
    SELECT 'CAPTURE_DEVICE_NUMBER',id,'',CONCAT('CAM-',LPAD(seq,3,'0')),JSON_OBJECT('legacyDeviceCode',old_code),UTC_TIMESTAMP(6)
      FROM compact_camera_seed;
  UPDATE device_management d JOIN compact_camera_seed s ON s.id=d.id
     SET d.device_code=CONCAT('CAM-',LPAD(s.seq,3,'0')),d.version=d.version+1,d.updated_at=d.updated_at;
  UPDATE runtime_state SET counter_value=last_number+pending WHERE namespace='CAPTURE_DEVICE_SEQUENCE'
     AND owner_id=0 AND scope_key='CAM' AND pending>0;
  DROP TEMPORARY TABLE compact_camera_seed;
  COMMIT;
END$$
CALL compact_025_number_cameras()$$
DROP PROCEDURE compact_025_number_cameras$$

ALTER TABLE device_management ALTER COLUMN device_code SET DEFAULT ''$$

CREATE TRIGGER IF NOT EXISTS compact_025_issue_camera BEFORE INSERT ON device_management FOR EACH ROW
BEGIN
  DECLARE issued INT;
  IF COALESCE(NEW.device_code,'')<>'' THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Capture device numbers are assigned on registration';
  END IF;
  UPDATE runtime_state SET counter_value=counter_value+1
   WHERE namespace='CAPTURE_DEVICE_SEQUENCE' AND owner_id=0 AND scope_key='CAM' AND counter_value BETWEEN 0 AND 998;
  IF ROW_COUNT()<>1 THEN
    SIGNAL SQLSTATE '45000' SET MYSQL_ERRNO=30025, MESSAGE_TEXT='Capture device number range exhausted';
  END IF;
  SELECT counter_value INTO issued FROM runtime_state
   WHERE namespace='CAPTURE_DEVICE_SEQUENCE' AND owner_id=0 AND scope_key='CAM' FOR UPDATE;
  SET NEW.device_code=CONCAT('CAM-',LPAD(issued,3,'0'));
END$$
CREATE TRIGGER IF NOT EXISTS compact_025_record_camera AFTER INSERT ON device_management FOR EACH ROW
BEGIN
  INSERT INTO runtime_state(namespace,owner_id,scope_key,current_ref,created_at)
   VALUES('CAPTURE_DEVICE_NUMBER',NEW.id,'',NEW.device_code,UTC_TIMESTAMP(6));
END$$
CREATE TRIGGER IF NOT EXISTS compact_025_keep_camera BEFORE UPDATE ON device_management FOR EACH ROW
BEGIN
  IF NEW.id<>OLD.id OR NOT (BINARY NEW.device_code <=> BINARY OLD.device_code) THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Assigned capture device identity is immutable';
  END IF;
END$$
CREATE TRIGGER IF NOT EXISTS compact_025_keep_register BEFORE UPDATE ON runtime_state FOR EACH ROW
BEGIN
  IF OLD.namespace='CAPTURE_DEVICE_NUMBER' OR (OLD.namespace='CAPTURE_DEVICE_SEQUENCE' AND
     (NEW.namespace<>OLD.namespace OR NEW.owner_id<>OLD.owner_id OR NEW.scope_key<>OLD.scope_key
      OR NEW.counter_value IS NULL OR NEW.counter_value NOT BETWEEN OLD.counter_value AND 999)) THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Capture device numbers must be retained';
  END IF;
END$$
CREATE TRIGGER IF NOT EXISTS compact_025_retain_register BEFORE DELETE ON runtime_state FOR EACH ROW
BEGIN
  IF OLD.namespace IN ('CAPTURE_DEVICE_NUMBER','CAPTURE_DEVICE_SEQUENCE') THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Capture device numbers must be retained';
  END IF;
END$$
DELIMITER ;
