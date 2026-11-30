-- Bind the actual model operator to each existing JC. Preserve all concluded reviews.
-- Work-unit and legacy submission evidence may only identify the single migrated round.
START TRANSACTION;
DROP TEMPORARY TABLE IF EXISTS compact_detector_evidence;
CREATE TEMPORARY TABLE compact_detector_evidence AS
SELECT t.id, t.detection_number,
       CASE WHEN d.actors=1 THEN d.actor
            WHEN d.actors>1 THEN NULL
            WHEN t.task_type IN ('SINGLE','BATCH_DIRECT') THEN COALESCE(t.created_user_id,creator.id)
            WHEN f.operator_id IS NOT NULL THEN f.operator_id
            WHEN w.actors=1 AND w.records=w.resolved AND (a.actors IS NULL OR (a.actors=1 AND a.actor=w.actor)) THEN w.actor
            WHEN w.actors>0 AND a.actors>0 AND w.actor<>a.actor THEN NULL
            WHEN COALESCE(w.actors,0)=0 AND a.actors=1 THEN a.actor
       END AS detector
FROM detection_task t
JOIN runtime_state s ON s.namespace='TASK_STAGE' AND s.owner_id=t.id AND s.scope_key=t.detection_number
LEFT JOIN users creator ON creator.username=t.created_by
LEFT JOIN (SELECT resource_id,run_id, COUNT(DISTINCT actor_user_id) actors, MIN(actor_user_id) actor
           FROM workflow_instance WHERE kind='DETECTION_DISPATCH' GROUP BY resource_id,run_id) d
       ON d.resource_id=t.task_id AND d.run_id=t.dispatch_id
LEFT JOIN (SELECT unit.work_unit_id,u.id AS operator_id FROM detection_work_unit unit
           JOIN users u ON unit.assignee_user_id=CAST(u.id AS CHAR)
           WHERE unit.strategy='OSS_FOLDER' AND unit.submitted_at IS NOT NULL) f
       ON t.task_type='OSS_FOLDER' AND f.work_unit_id=t.task_id COLLATE utf8mb4_0900_ai_ci
LEFT JOIN (SELECT unit.batch_id, COUNT(*) records, COUNT(u.id) resolved, COUNT(DISTINCT u.id) actors, MIN(u.id) actor
           FROM detection_work_unit unit LEFT JOIN users u ON BINARY u.username=BINARY unit.assignee_user_id
           WHERE unit.strategy='UNDETECTED_ONLY' AND unit.submitted_at IS NOT NULL GROUP BY unit.batch_id) w
       ON w.batch_id=t.task_id COLLATE utf8mb4_0900_ai_ci
LEFT JOIN (SELECT resource_id, COUNT(DISTINCT actor_user_id) actors, MIN(actor_user_id) actor
           FROM audit_event WHERE kind='OPERATIONS' AND action='DETECTION_RESULT_SUBMITTED' GROUP BY resource_id) a
       ON a.resource_id=t.task_id
WHERE s.state_code='ACTIVE' AND s.payload_json->>'$.origin'='HISTORICAL_EVIDENCE'
      AND s.payload_json->>'$.detectorUserId' IS NULL;
UPDATE runtime_state s JOIN compact_detector_evidence e ON s.owner_id=e.id AND s.scope_key=e.detection_number
JOIN users u ON u.id=e.detector
SET s.payload_json=JSON_SET(s.payload_json,'$.detectorUserId',u.id),s.revision=s.revision+1
WHERE s.namespace='TASK_STAGE' AND s.state_code='ACTIVE';

-- Return pending self-assignments to the supervisor. Use JC for legacy assignments without a JY.
DROP TEMPORARY TABLE IF EXISTS compact_review_returns;
CREATE TEMPORARY TABLE compact_review_returns AS
SELECT t.id,t.detection_number,t.verification_number,
       JSON_OBJECT('assignee',t.assignee,'userId',u.id,'assignedAt',t.assigned_at,
                   'assignedByUserId',t.assigned_by_user_id,'assignmentRevision',t.assignment_identity_revision,
                   'flowStatus',t.flow_status,'reason','INDEPENDENT_REVIEW_REQUIRED') AS previous_assignment
FROM detection_task t JOIN runtime_state s ON s.namespace='TASK_STAGE' AND s.owner_id=t.id AND s.scope_key=t.detection_number
JOIN users u ON u.id=CAST(s.payload_json->>'$.detectorUserId' AS UNSIGNED)
LEFT JOIN runtime_state j ON j.namespace='TASK_STAGE' AND j.owner_id=t.id AND j.scope_key=t.verification_number AND j.state_code='ACTIVE'
WHERE t.status IN ('COMPLETED','PARTIAL_FAILED') AND t.flow_status IN ('REVIEWING','PENDING_REVIEW')
  AND t.review_status='PENDING' AND t.reviewed_at IS NULL AND t.review_conclusion IS NULL
  AND (t.verification_number IS NULL OR j.scope_key IS NOT NULL)
  AND (t.assignee_user_id=u.id OR (t.assignee_user_id IS NULL AND BINARY t.assignee=BINARY u.username));
UPDATE detection_task t JOIN compact_review_returns r ON r.id=t.id SET
 t.assignee=NULL,t.assignee_user_id=NULL,t.assignee_identity_name=NULL,t.assigned_at=NULL,
 t.assigned_by_user_id=NULL,t.assigned_by_identity_name=NULL,t.assigned_to_revision=NULL,
 t.assignment_identity_revision=t.assignment_identity_revision+1,t.claim_candidate_ids=NULL,
 t.flow_status='PENDING_REVIEW',t.version=t.version+1,t.updated_at=CURRENT_TIMESTAMP;
UPDATE runtime_state s JOIN compact_review_returns r ON r.id=s.owner_id JOIN detection_task t ON t.id=r.id
SET s.payload_json=JSON_SET(JSON_REMOVE(s.payload_json,'$.snapshot.assignee','$.snapshot.assignedAt'),
                            '$.snapshot.flowStatus',t.flow_status,'$.snapshot.version',t.version),
    s.revision=s.revision+1
WHERE s.namespace='TASK_STAGE' AND s.state_code='ACTIVE' AND s.scope_key IN (r.detection_number,r.verification_number,t.upload_number);
UPDATE runtime_state s JOIN compact_review_returns r ON s.owner_id=r.id AND s.scope_key=COALESCE(r.verification_number,r.detection_number)
SET s.payload_json=JSON_SET(s.payload_json,'$.returnedAssignment',CAST(r.previous_assignment AS JSON))
WHERE s.namespace='TASK_STAGE' AND s.state_code='ACTIVE';
DROP TEMPORARY TABLE compact_detector_evidence,compact_review_returns;
COMMIT;
