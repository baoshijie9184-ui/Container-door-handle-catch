-- Run after 029. Materialize historical collection orders from their owning, completed uploads.
-- The six legacy IDs and original update times come from seed_field_dispatch_tasks.py.
SET NAMES utf8mb4;
CREATE TEMPORARY TABLE collection_030_seed (
    legacy_id VARCHAR(64) COLLATE utf8mb4_bin PRIMARY KEY,
    initial_status VARCHAR(32) NOT NULL,
    payload_revision INT NOT NULL,
    last_update DATETIME NOT NULL
);
CREATE TEMPORARY TABLE collection_030_guard (ok TINYINT NOT NULL CHECK (ok = 1));
INSERT INTO collection_030_seed VALUES
    ('COL-20261126-SEED01', 'ASSIGNED',    1, '2026-11-26 01:00:00'),
    ('COL-20261126-SEED02', 'IN_PROGRESS', 2, '2026-11-26 02:00:00'),
    ('COL-20261126-SEED03', 'COMPLETED',   3, '2026-11-26 02:30:00'),
    ('COL-20261126-SEED04', 'ASSIGNED',    1, '2026-11-26 02:30:00'),
    ('COL-20261126-SEED05', 'IN_PROGRESS', 2, '2026-11-26 03:35:00'),
    ('COL-20261126-SEED06', 'COMPLETED',   3, '2026-11-26 04:05:00');

SET TRANSACTION ISOLATION LEVEL READ COMMITTED;
START TRANSACTION;
SELECT counter_value FROM runtime_state
WHERE namespace = 'TASK_NUMBER_SEQUENCE' AND owner_id = 0 AND scope_key = 'BATCH' FOR UPDATE;
-- A concurrent physical handoff locks its dispatch before registering the upload.
SELECT f.scope_key FROM runtime_state f
JOIN collection_030_seed seed ON seed.legacy_id = f.payload_json->>'$.previousDispatchId'
WHERE f.namespace = 'FIELD_DISPATCH_TASK'
FOR UPDATE OF f;

UPDATE runtime_state f
JOIN collection_030_seed seed ON seed.legacy_id = f.payload_json->>'$.previousDispatchId'
LEFT JOIN runtime_state stage ON stage.batch_stage_number = CONCAT('SC', SUBSTRING(f.scope_key, 3))
LEFT JOIN runtime_state reservation ON reservation.namespace = 'OSS_UPLOAD_RESERVATION'
    AND reservation.current_ref = CONCAT('SC', SUBSTRING(f.scope_key, 3))
LEFT JOIN detection_task t ON t.upload_number = CONCAT('SC', SUBSTRING(f.scope_key, 3))
SET f.namespace = 'FIELD_DISPATCH_ARCHIVE'
WHERE f.namespace = 'FIELD_DISPATCH_TASK' AND f.payload_json->>'$.taskType' = 'COLLECTION'
    AND f.scope_key REGEXP '^CJ-[0-9]{3,}$' AND BINARY f.scope_key = BINARY (f.payload_json->>'$.dispatchId')
    AND f.state_code = seed.initial_status AND f.payload_json->>'$.status' = seed.initial_status
    AND f.payload_json->>'$.revision' = seed.payload_revision AND f.updated_at = seed.last_update
    AND f.payload_json->>'$.updatedAt' = DATE_FORMAT(seed.last_update, '%Y-%m-%dT%H:%i:%sZ')
    AND stage.scope_key IS NULL AND reservation.scope_key IS NULL AND t.id IS NULL
    AND NOT EXISTS (SELECT 1 FROM audit_event a WHERE a.resource_id IN (f.scope_key, seed.legacy_id));

-- An upload gives a registration time and an actual image count. It does not identify who
-- originally dispatched the order, its dispatch time or its planned target. Leave those unset.
-- owner_id=0 retains an unassigned historical record when its collector cannot be identified.
-- IMAGE_CAPTURE is the required equipment class for these orders. Individual device IDs stay nullable.
INSERT INTO runtime_state (namespace, owner_id, scope_key, state_code, revision, current_ref,
                           payload_json, created_at, updated_at)
SELECT 'FIELD_DISPATCH_TASK', COALESCE(e.id, 0), s.payload_json->>'$.collectionNumber', 'COMPLETED', 1,
       CONCAT('COLLECTION:', d.device_code),
       JSON_OBJECT('dispatchId', s.payload_json->>'$.collectionNumber', 'uploadNumber', s.scope_key,
           'source', 'UPLOAD_REGISTER', 'sourceTaskId', t.task_id, 'taskType', 'COLLECTION',
           'title', '图片采集', 'status', 'COMPLETED', 'revision', 1, 'imageCount', t.total_images,
           'portLocation', t.region, 'captureDate', NULLIF(NULLIF(t.capture_date, ''), 'unknown-date'),
           'employeeId', e.id, 'employeeNumber', e.employee_number, 'employeeType', e.employee_type,
           'employeeName', COALESCE(e.name, NULLIF(NULLIF(NULLIF(TRIM(t.collector), ''), 'unknown-collector'), '原采集人未提供')),
           'department', e.department, 'deviceId', d.id, 'deviceCode', d.device_code,
           'deviceType', 'IMAGE_CAPTURE', 'modelName', d.model_name, 'stationCode', d.station_code,
           'createdAt', DATE_FORMAT(DATE_SUB(t.created_at, INTERVAL 8 HOUR), '%Y-%m-%dT%H:%i:%sZ')),
       DATE_SUB(t.created_at, INTERVAL 8 HOUR), UTC_TIMESTAMP(6)
FROM runtime_state s
JOIN detection_task t ON t.id = s.owner_id AND BINARY t.upload_number = BINARY s.scope_key
LEFT JOIN runtime_state existing ON existing.namespace = 'FIELD_DISPATCH_TASK'
    AND existing.scope_key = s.payload_json->>'$.collectionNumber'
LEFT JOIN employee numbered ON BINARY numbered.employee_number = BINARY t.collector
LEFT JOIN (SELECT name, MIN(id) AS id FROM employee GROUP BY name HAVING COUNT(*) = 1) named
    ON BINARY named.name = BINARY t.collector
LEFT JOIN employee e ON e.id = COALESCE(numbered.id, named.id) AND e.employee_type = 'COLLECTION'
LEFT JOIN device_management d ON d.device_code = t.device_name AND d.device_type = 'IMAGE_CAPTURE'
WHERE s.namespace = 'BATCH_STAGE' AND s.state_code = 'ACTIVE' AND s.scope_key REGEXP '^SC-[0-9]{3,}$'
    AND t.task_type IN ('BATCH', 'BATCH_DIRECT') AND s.payload_json->>'$.collectionUploaded' = 'true'
    AND BINARY (s.payload_json->>'$.collectionNumber') = BINARY CONCAT('CJ', SUBSTRING(s.scope_key, 3))
    AND existing.scope_key IS NULL;

INSERT INTO collection_030_guard SELECT NOT EXISTS (
    SELECT 1 FROM runtime_state s
    JOIN detection_task t ON t.id = s.owner_id AND BINARY t.upload_number = BINARY s.scope_key
    LEFT JOIN runtime_state f ON f.namespace = 'FIELD_DISPATCH_TASK'
        AND f.scope_key = CONCAT('CJ', SUBSTRING(s.scope_key, 3))
        AND BINARY f.scope_key = BINARY (s.payload_json->>'$.collectionNumber')
        AND BINARY f.scope_key = BINARY (f.payload_json->>'$.dispatchId')
        AND f.payload_json->>'$.taskType' = 'COLLECTION'
    WHERE s.namespace = 'BATCH_STAGE' AND s.state_code = 'ACTIVE' AND s.scope_key LIKE 'SC-%'
        AND t.task_type IN ('BATCH', 'BATCH_DIRECT') AND s.payload_json->>'$.collectionUploaded' = 'true'
    GROUP BY s.owner_id, s.scope_key HAVING COUNT(f.scope_key) <> 1
);
COMMIT;
DROP TEMPORARY TABLE collection_030_seed, collection_030_guard;
