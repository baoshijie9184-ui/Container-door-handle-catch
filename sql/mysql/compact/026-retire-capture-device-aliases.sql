-- Apply after 025 with business writers paused. Preserve original batch identifiers and object keys.
SET NAMES utf8mb4;
DELIMITER $$
-- Keep the number allocator protected throughout the transition, including after an interrupted run.
CREATE TRIGGER IF NOT EXISTS compact_026_guard_register BEFORE UPDATE ON runtime_state FOR EACH ROW
BEGIN
  IF OLD.namespace='CAPTURE_DEVICE_NUMBER' AND NOT (
       (IS_USED_LOCK(CONCAT(DATABASE(),'.cam026')) <=> CONNECTION_ID())
       AND NEW.namespace=OLD.namespace AND NEW.owner_id=OLD.owner_id AND BINARY NEW.scope_key=BINARY OLD.scope_key
       AND BINARY NEW.current_ref=BINARY OLD.current_ref AND NEW.created_at<=>OLD.created_at
       AND COALESCE(JSON_CONTAINS_PATH(OLD.payload_json,'one','$.legacyDeviceCode'),0)=1
       AND CAST(NEW.payload_json AS JSON) <=> JSON_REMOVE(OLD.payload_json,'$.legacyDeviceCode')
  ) THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Capture device numbers must be retained';
  END IF;
  IF OLD.namespace='CAPTURE_DEVICE_SEQUENCE' AND
     (NEW.namespace<>OLD.namespace OR NEW.owner_id<>OLD.owner_id OR NEW.scope_key<>OLD.scope_key
      OR NEW.counter_value IS NULL OR NEW.counter_value NOT BETWEEN OLD.counter_value AND 999) THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Capture device numbers must be retained';
  END IF;
END$$
DROP TRIGGER IF EXISTS compact_025_keep_register$$

DROP PROCEDURE IF EXISTS compact_026_retire_aliases$$
CREATE PROCEDURE compact_026_retire_aliases()
BEGIN
  DECLARE item INT DEFAULT 0;
  DECLARE items INT DEFAULT 0;
  DECLARE attribute_path VARCHAR(80);
  DECLARE EXIT HANDLER FOR SQLEXCEPTION
  BEGIN
    ROLLBACK;
    DO RELEASE_LOCK(CONCAT(DATABASE(),'.cam026'));
    RESIGNAL;
  END;
  IF COALESCE(GET_LOCK(CONCAT(DATABASE(),'.cam026'),0),0)<>1 THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Capture device migration already running';
  END IF;
  START TRANSACTION;
  DROP TEMPORARY TABLE IF EXISTS compact_camera_names;
  CREATE TEMPORARY TABLE compact_camera_names(
    name VARCHAR(100) COLLATE utf8mb4_bin PRIMARY KEY, cam VARCHAR(50) NOT NULL
  ) ENGINE=InnoDB;
  INSERT INTO compact_camera_names SELECT current_ref,current_ref FROM runtime_state WHERE namespace='CAPTURE_DEVICE_NUMBER';
  INSERT INTO compact_camera_names SELECT payload_json->>'$.legacyDeviceCode',current_ref FROM runtime_state
    WHERE namespace='CAPTURE_DEVICE_NUMBER' AND JSON_TYPE(payload_json->'$.legacyDeviceCode')='STRING';

  IF EXISTS (SELECT 1 FROM device_management d LEFT JOIN runtime_state n ON n.namespace='CAPTURE_DEVICE_NUMBER'
      AND n.scope_key='' AND n.owner_id=d.id WHERE NOT(BINARY d.device_code <=> BINARY n.current_ref)) OR
     EXISTS (SELECT 1 FROM device_usage u LEFT JOIN runtime_state n ON n.namespace='CAPTURE_DEVICE_NUMBER'
      AND n.scope_key='' AND n.owner_id=u.device_id WHERE u.device_id IS NOT NULL AND n.current_ref IS NULL) THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Missing capture device registration';
  END IF;

  -- A detached receipt can carry the same retired code as a different physical camera.
  -- Only its original device ID or an already-issued CAM number is valid evidence.
  UPDATE device_usage u LEFT JOIN runtime_state n ON n.namespace='CAPTURE_DEVICE_NUMBER' AND n.scope_key=''
    AND (u.device_id=n.owner_id OR (u.device_id IS NULL AND BINARY u.device_code=BINARY n.current_ref))
    SET u.device_code=n.current_ref,u.version=u.version+1,u.updated_at=u.updated_at
    WHERE NOT(BINARY u.device_code <=> BINARY n.current_ref);

  UPDATE device_alert a LEFT JOIN runtime_state n ON n.namespace='CAPTURE_DEVICE_NUMBER' AND n.scope_key='' AND n.owner_id=a.device_id
    LEFT JOIN compact_camera_names m ON m.name=BINARY a.device_code
    SET a.runtime_snapshot_json=IF(JSON_TYPE(JSON_EXTRACT(a.runtime_snapshot_json,'$.deviceCode'))='STRING',
          JSON_SET(a.runtime_snapshot_json,'$.deviceCode',COALESCE(n.current_ref,m.cam)),a.runtime_snapshot_json),
        a.device_code=COALESCE(n.current_ref,m.cam),a.version=a.version+1,a.updated_at=a.updated_at
    WHERE NOT(BINARY a.device_code <=> BINARY COALESCE(n.current_ref,m.cam)) OR
      (JSON_TYPE(JSON_EXTRACT(a.runtime_snapshot_json,'$.deviceCode'))='STRING' AND
       NOT(BINARY JSON_UNQUOTE(JSON_EXTRACT(a.runtime_snapshot_json,'$.deviceCode')) <=> BINARY COALESCE(n.current_ref,m.cam)));

  UPDATE runtime_state r LEFT JOIN runtime_state n ON n.namespace='CAPTURE_DEVICE_NUMBER' AND n.scope_key=''
      AND n.owner_id=CAST(NULLIF(r.payload_json->>'$.deviceId','null') AS UNSIGNED)
    LEFT JOIN compact_camera_names m ON m.name=BINARY(r.payload_json->>'$.deviceCode')
    SET r.payload_json=JSON_SET(r.payload_json,'$.deviceCode',COALESCE(n.current_ref,m.cam)),
        r.revision=r.revision+1,r.updated_at=r.updated_at
    WHERE r.namespace='FIELD_DISPATCH_TASK' AND JSON_TYPE(r.payload_json->'$.deviceCode')='STRING'
      AND NOT(BINARY(r.payload_json->>'$.deviceCode') <=> BINARY COALESCE(n.current_ref,m.cam));

  -- A report signs the entire task, including its version. Keep its pre-migration verification evidence.
  INSERT INTO runtime_state(namespace,owner_id,scope_key,payload_json)
    SELECT 'REPORT_CAPTURE_RENUMBER',0,t.task_id,JSON_OBJECT(
      'before',JSON_OBJECT('version',t.version,'deviceName',t.device_name),
      'after',JSON_OBJECT('version',t.version+1,'deviceName',m.cam))
    FROM detection_task t LEFT JOIN compact_camera_names m ON m.name=BINARY t.device_name
    WHERE NOT(BINARY t.device_name <=> BINARY m.cam) AND EXISTS(SELECT 1 FROM quality_report q WHERE q.task_id=t.task_id);
  UPDATE detection_task t LEFT JOIN compact_camera_names m ON m.name=BINARY t.device_name
    SET t.device_name=m.cam,t.version=t.version+1,t.updated_at=t.updated_at
    WHERE NOT(BINARY t.device_name <=> BINARY m.cam);

  UPDATE runtime_state r LEFT JOIN compact_camera_names m ON m.name=BINARY(r.payload_json->>'$.snapshot.deviceName')
    SET r.payload_json=JSON_SET(r.payload_json,'$.snapshot.deviceName',m.cam),r.revision=r.revision+1,r.updated_at=r.updated_at
    WHERE r.namespace IN ('TASK_STAGE','BATCH_STAGE') AND r.state_code='ACTIVE'
      AND JSON_TYPE(r.payload_json->'$.snapshot.deviceName')='STRING'
      AND NOT(BINARY(r.payload_json->>'$.snapshot.deviceName') <=> BINARY m.cam);

  DROP TEMPORARY TABLE IF EXISTS compact_camera_metadata;
  CREATE TEMPORARY TABLE compact_camera_metadata(
    task_key VARCHAR(255) COLLATE utf8mb4_bin PRIMARY KEY, doc JSON NOT NULL
  ) ENGINE=InnoDB;
  INSERT INTO compact_camera_metadata SELECT scope_key,payload_json FROM runtime_state
    WHERE namespace='DETECTION_UPLOAD_METADATA' AND owner_id=0;
  UPDATE compact_camera_metadata u LEFT JOIN compact_camera_names m ON m.name=BINARY(u.doc->>'$.captureInfo.deviceName')
    SET u.doc=JSON_SET(u.doc,'$.captureInfo.deviceName',m.cam)
    WHERE JSON_TYPE(u.doc->'$.captureInfo.deviceName')='STRING' AND NOT(BINARY(u.doc->>'$.captureInfo.deviceName') <=> BINARY m.cam);
  SELECT COALESCE(MAX(JSON_LENGTH(doc,'$.images')),0) INTO items FROM compact_camera_metadata;
  WHILE item<items DO
    SET attribute_path=CONCAT('$.images[',item,'].attributes."采集设备"');
    UPDATE compact_camera_metadata u LEFT JOIN compact_camera_names m ON m.name=BINARY JSON_UNQUOTE(JSON_EXTRACT(u.doc,attribute_path))
      SET u.doc=IF(m.cam IS NULL,JSON_REMOVE(u.doc,attribute_path),JSON_SET(u.doc,attribute_path,m.cam))
      WHERE JSON_TYPE(JSON_EXTRACT(u.doc,attribute_path))='STRING'
        AND NOT(BINARY JSON_UNQUOTE(JSON_EXTRACT(u.doc,attribute_path)) <=> BINARY m.cam);
    SET item=item+1;
  END WHILE;
  UPDATE runtime_state r JOIN compact_camera_metadata u ON BINARY r.scope_key=BINARY u.task_key
    SET r.payload_json=u.doc,r.revision=r.revision+1,r.updated_at=r.updated_at
    WHERE r.namespace='DETECTION_UPLOAD_METADATA' AND r.owner_id=0 AND NOT(CAST(r.payload_json AS JSON) <=> u.doc);

  UPDATE runtime_state SET payload_json=JSON_REMOVE(payload_json,'$.legacyDeviceCode'),updated_at=updated_at
    WHERE namespace='CAPTURE_DEVICE_NUMBER' AND JSON_CONTAINS_PATH(payload_json,'one','$.legacyDeviceCode');
  DROP TEMPORARY TABLE compact_camera_metadata, compact_camera_names;
  COMMIT;
  DO RELEASE_LOCK(CONCAT(DATABASE(),'.cam026'));
END$$
CALL compact_026_retire_aliases()$$
DROP PROCEDURE compact_026_retire_aliases$$

CREATE TRIGGER IF NOT EXISTS compact_025_keep_register BEFORE UPDATE ON runtime_state FOR EACH ROW
BEGIN
  IF OLD.namespace='CAPTURE_DEVICE_NUMBER' OR (OLD.namespace='CAPTURE_DEVICE_SEQUENCE' AND
     (NEW.namespace<>OLD.namespace OR NEW.owner_id<>OLD.owner_id OR NEW.scope_key<>OLD.scope_key
      OR NEW.counter_value IS NULL OR NEW.counter_value NOT BETWEEN OLD.counter_value AND 999)) THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Capture device numbers must be retained';
  END IF;
END$$
DROP TRIGGER compact_026_guard_register$$

DROP PROCEDURE IF EXISTS compact_026_constraints$$
CREATE PROCEDURE compact_026_constraints()
BEGIN
  IF NOT EXISTS(SELECT 1 FROM information_schema.table_constraints WHERE constraint_schema=DATABASE() AND constraint_name='ck_camera_register_no_alias') THEN
    ALTER TABLE runtime_state ADD CONSTRAINT ck_camera_register_no_alias CHECK (
      namespace<>'CAPTURE_DEVICE_NUMBER' OR payload_json IS NULL OR NOT JSON_CONTAINS_PATH(payload_json,'one','$.legacyDeviceCode'));
  END IF;
  IF NOT EXISTS(SELECT 1 FROM information_schema.table_constraints WHERE constraint_schema=DATABASE() AND constraint_name='ck_usage_cam_number') THEN
    ALTER TABLE device_usage ADD CONSTRAINT ck_usage_cam_number CHECK (
      device_code IS NULL OR (REGEXP_LIKE(device_code,'^CAM-[0-9]{3}$','c') AND device_code<>'CAM-000'));
  END IF;
END$$
CALL compact_026_constraints()$$
DROP PROCEDURE compact_026_constraints$$
DELIMITER ;
