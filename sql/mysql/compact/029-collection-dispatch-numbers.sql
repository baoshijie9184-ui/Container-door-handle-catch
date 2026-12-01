-- Apply with the upload and dispatch writers stopped. The BATCH sequence is shared by CJ and SC.
SET NAMES utf8mb4;
CREATE TEMPORARY TABLE collection_029_legacy (
    owner_id BIGINT NOT NULL, old_key VARCHAR(180) BINARY NOT NULL,
    seq BIGINT NOT NULL UNIQUE, PRIMARY KEY(owner_id,old_key)
);
CREATE TEMPORARY TABLE collection_029_guard (ok TINYINT NOT NULL CHECK(ok=1));
START TRANSACTION;
INSERT INTO runtime_state(namespace,owner_id,scope_key,counter_value)
VALUES('TASK_NUMBER_SEQUENCE',0,'BATCH',0) ON DUPLICATE KEY UPDATE owner_id=owner_id;
SELECT counter_value INTO @cj_base FROM runtime_state
WHERE namespace='TASK_NUMBER_SEQUENCE' AND owner_id=0 AND scope_key='BATCH' FOR UPDATE;
SELECT GREATEST(@cj_base,COALESCE(MAX(CAST(SUBSTRING_INDEX(scope_key,'-',-1) AS UNSIGNED)),0)) INTO @cj_base
FROM runtime_state WHERE namespace='BATCH_STAGE' OR (namespace='FIELD_DISPATCH_TASK' AND scope_key REGEXP '^CJ-[0-9]+$');
INSERT INTO collection_029_legacy
SELECT owner_id,scope_key,@cj_base+ROW_NUMBER() OVER(ORDER BY created_at,scope_key,owner_id)
FROM runtime_state WHERE namespace='FIELD_DISPATCH_TASK' AND payload_json->>'$.taskType'='COLLECTION'
  AND scope_key NOT REGEXP '^CJ-[0-9]+$';
UPDATE runtime_state r JOIN collection_029_legacy l ON l.owner_id=r.owner_id AND BINARY r.scope_key=BINARY l.old_key
SET r.scope_key=CONCAT('CJ-',LPAD(l.seq,GREATEST(3,CHAR_LENGTH(l.seq)),'0')),
    r.payload_json=JSON_SET(r.payload_json,'$.dispatchId',CONCAT('CJ-',LPAD(l.seq,GREATEST(3,CHAR_LENGTH(l.seq)),'0')),'$.previousDispatchId',l.old_key),
    r.revision=r.revision+1
WHERE r.namespace='FIELD_DISPATCH_TASK';
UPDATE runtime_state SET counter_value=GREATEST(counter_value,@cj_base+(SELECT COUNT(*) FROM collection_029_legacy))
WHERE namespace='TASK_NUMBER_SEQUENCE' AND owner_id=0 AND scope_key='BATCH';

-- Only the owning upload is counted. A detection or verification that reuses it has no CJ of its own.
UPDATE runtime_state s JOIN detection_task t ON t.id=s.owner_id AND BINARY t.upload_number=BINARY s.scope_key
SET s.payload_json=JSON_SET(s.payload_json,'$.collectionNumber',CONCAT('CJ',SUBSTRING(s.scope_key,3)),
        '$.collectionUploaded',CAST(IF(t.status IN ('UPLOADING','CANCELLED') OR
          (t.status='FAILED' AND t.detection_number IS NULL AND COALESCE(t.processed_images,0)=0),'false','true') AS JSON)),
    s.revision=s.revision+1
WHERE s.namespace='BATCH_STAGE' AND s.state_code='ACTIVE' AND s.scope_key LIKE 'SC-%'
  AND t.task_type IN ('BATCH','BATCH_DIRECT') AND s.payload_json->>'$.collectionNumber' IS NULL;
INSERT INTO collection_029_guard SELECT NOT EXISTS (
    SELECT 1 FROM runtime_state r WHERE r.namespace='FIELD_DISPATCH_TASK' AND r.payload_json->>'$.taskType'='COLLECTION'
       AND (r.scope_key NOT REGEXP '^CJ-[0-9]{3,}$' OR NOT(BINARY r.scope_key <=> BINARY (r.payload_json->>'$.dispatchId')))
);
INSERT INTO collection_029_guard SELECT NOT EXISTS (
    SELECT 1 FROM runtime_state s LEFT JOIN detection_task t ON t.id=s.owner_id AND BINARY t.upload_number=BINARY s.scope_key
    WHERE s.namespace='BATCH_STAGE' AND s.state_code='ACTIVE' AND s.scope_key LIKE 'SC-%'
      AND (t.id IS NULL OR NOT(BINARY (s.payload_json->>'$.collectionNumber') <=> BINARY CONCAT('CJ',SUBSTRING(s.scope_key,3))))
);
COMMIT;
DROP TEMPORARY TABLE collection_029_legacy, collection_029_guard;
