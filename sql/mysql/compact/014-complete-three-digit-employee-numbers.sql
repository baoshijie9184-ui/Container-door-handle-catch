-- Finish local personnel numbering with an explicit, collision-checked 19-person mapping.
-- Preserve stable IDs, passwords, immutable audit/report snapshots and historical object keys.
-- Apply with no active executions, in strict mode. A failed connection rolls back the transaction.
START TRANSACTION;
DROP TEMPORARY TABLE IF EXISTS final_number_plan;
CREATE TEMPORARY TABLE final_number_plan (
 id BIGINT PRIMARY KEY, employee_type VARCHAR(50) NOT NULL,
 old_number VARCHAR(50) NOT NULL UNIQUE, new_number VARCHAR(50) NOT NULL UNIQUE
) ENGINE=InnoDB;
INSERT INTO final_number_plan VALUES
 (70,'DETECTION','DET-LAB-INSPECTOR-01','DET-070'),
 (73,'COLLECTION','EMP-202601','EMP-073'),
 (74,'DETECTION','DET-202602','DET-074'),
 (75,'MAINTENANCE','EMP-202603','EMP-075'),
 (76,'COLLECTION','EMP-202604','EMP-076'),
 (77,'DETECTION','DET-202605','DET-077'),
 (78,'DETECTION','DET-202606','DET-078'),
 (79,'COLLECTION','EMP-202611','EMP-079'),
 (80,'DETECTION','DET-202612','DET-080'),
 (81,'MAINTENANCE','EMP-202613','EMP-081'),
 (82,'COLLECTION','EMP-202614','EMP-082'),
 (83,'DETECTION','DET-202615','DET-083'),
 (84,'MAINTENANCE','EMP-202616','EMP-084'),
 (85,'COLLECTION','EMP-202617','EMP-085'),
 (86,'DETECTION','DET-202618','DET-086'),
 (87,'MAINTENANCE','EMP-202619','EMP-087'),
 (88,'COLLECTION','EMP-202620','EMP-088'),
 (89,'DETECTION','DET-202621','DET-089'),
 (90,'MAINTENANCE','EMP-202622','EMP-090');
DROP TEMPORARY TABLE IF EXISTS final_number_guard;
CREATE TEMPORARY TABLE final_number_guard (valid INT NOT NULL CHECK(valid=1));
INSERT INTO final_number_guard
SELECT IF(COUNT(*)=19,1,0) FROM final_number_plan p JOIN employee e ON e.id=p.id
WHERE BINARY e.employee_type=BINARY p.employee_type
AND (BINARY e.employee_number=BINARY p.old_number OR BINARY e.employee_number=BINARY p.new_number);
INSERT INTO final_number_guard
SELECT IF(COUNT(*)=0,1,0) FROM final_number_plan p JOIN users u ON u.employee_id=p.id
WHERE NOT (BINARY u.username=BINARY p.old_number OR BINARY u.username=BINARY p.new_number);
DROP TEMPORARY TABLE IF EXISTS short_number_upgrade;
CREATE TEMPORARY TABLE short_number_upgrade (
 id BIGINT PRIMARY KEY,
 old_number VARCHAR(50) NOT NULL,
 new_number VARCHAR(50) NOT NULL UNIQUE,
 CHECK (new_number REGEXP '^(SUP|DET|EMP|COL|MNT)-[0-9]{3}$')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
INSERT INTO short_number_upgrade
SELECT e.id,e.employee_number,p.new_number FROM employee e JOIN final_number_plan p ON p.id=e.id
WHERE BINARY e.employee_number=BINARY p.old_number;

DROP TEMPORARY TABLE IF EXISTS short_account_upgrade;
CREATE TEMPORARY TABLE short_account_upgrade (
 id BIGINT PRIMARY KEY,
 old_name VARCHAR(100) NOT NULL,
 new_name VARCHAR(100) NOT NULL UNIQUE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
INSERT INTO short_account_upgrade
SELECT u.id,u.username,n.new_number FROM users u JOIN short_number_upgrade n ON n.id=u.employee_id
WHERE BINARY u.username=BINARY n.old_number
AND BINARY u.username<>BINARY n.new_number;

-- Four accounts used EMP- aliases before migration 012. Their stable IDs establish
-- the task association; names alone do not rebind tasks to a different person.
DROP TEMPORARY TABLE IF EXISTS short_account_alias;
CREATE TEMPORARY TABLE short_account_alias (
 id BIGINT NOT NULL, old_name VARCHAR(100) PRIMARY KEY, new_name VARCHAR(100) NOT NULL,
 legacy_alias BOOLEAN NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
INSERT INTO short_account_alias SELECT id,old_name,new_name,FALSE FROM short_account_upgrade;
INSERT INTO short_account_alias
SELECT id,CONCAT('EMP-',SUBSTRING(old_name,5)),new_name,TRUE FROM short_account_upgrade
WHERE old_name IN ('DET-202602','DET-202605','DET-202612','DET-202618');
-- Migration 013 already renamed these three logins. Some old work-unit rows
-- still use their four-digit names; reconcile only the exact bound accounts.
INSERT INTO short_account_alias
SELECT u.id,CONCAT(SUBSTRING_INDEX(u.username,'-',1),'-0',RIGHT(u.username,3)),u.username,TRUE
FROM users u JOIN employee e ON e.id=u.employee_id AND BINARY e.employee_number=BINARY u.username
WHERE (u.id=19 AND u.username='SUP-001') OR (u.id=21 AND u.username='SUP-002') OR (u.id=28 AND u.username='DET-001');
INSERT INTO final_number_guard
SELECT IF(COUNT(*)=0,1,0) FROM users u JOIN short_account_alias n ON u.username=n.old_name AND u.id<>n.id;

DROP TEMPORARY TABLE IF EXISTS short_number_guard;
CREATE TEMPORARY TABLE short_number_guard (collisions INT NOT NULL CHECK (collisions=0));
INSERT INTO short_number_guard
SELECT COUNT(*) FROM employee e JOIN short_number_upgrade n ON e.employee_number=n.new_number AND e.id<>n.id;
INSERT INTO short_number_guard
SELECT COUNT(*) FROM users u JOIN short_account_upgrade n ON u.username=n.new_name AND u.id<>n.id;
INSERT INTO short_number_guard
SELECT COUNT(*) FROM chat_project p JOIN short_account_upgrade n ON BINARY p.username=BINARY n.new_name;
INSERT INTO short_number_guard
SELECT COUNT(*) FROM chat_session s JOIN short_account_upgrade n ON BINARY s.username=BINARY n.new_name;

-- Existing evidence certificates require their dedicated reconciliation flow; do not rewrite them.
INSERT INTO short_number_guard
SELECT COUNT(*) FROM detection_task t JOIN short_account_alias n ON BINARY t.created_by=BINARY n.old_name
WHERE (t.created_user_id IS NOT NULL AND t.created_user_id<>n.id)
   OR (n.legacy_alias=TRUE AND t.created_user_id IS NULL);
INSERT INTO short_number_guard
SELECT COUNT(*) FROM runtime_state p JOIN detection_task t ON t.task_id=p.identity_task_id
JOIN short_account_alias n ON BINARY t.created_by=BINARY n.old_name
WHERE p.namespace='DETECTION_IDENTITY_BINDING' AND p.identity_role='created';
INSERT INTO short_number_guard
SELECT COUNT(*) FROM detection_task t JOIN short_account_alias n ON BINARY t.assignee=BINARY n.old_name
WHERE (t.assignee_user_id IS NOT NULL AND t.assignee_user_id<>n.id)
   OR (n.legacy_alias=TRUE AND t.assignee_user_id IS NULL);
INSERT INTO short_number_guard
SELECT COUNT(*) FROM runtime_state p JOIN detection_task t ON t.task_id=p.identity_task_id
JOIN short_account_alias n ON BINARY t.assignee=BINARY n.old_name
WHERE p.namespace='DETECTION_IDENTITY_BINDING' AND p.identity_role='assignee';
INSERT INTO short_number_guard
SELECT COUNT(*) FROM detection_task t JOIN short_account_alias n ON BINARY t.reviewer=BINARY n.old_name
WHERE (t.reviewer_user_id IS NOT NULL AND t.reviewer_user_id<>n.id)
   OR (n.legacy_alias=TRUE AND t.reviewer_user_id IS NULL);
INSERT INTO short_number_guard
SELECT COUNT(*) FROM runtime_state p JOIN detection_task t ON t.task_id=p.identity_task_id
JOIN short_account_alias n ON BINARY t.reviewer=BINARY n.old_name
WHERE p.namespace='DETECTION_IDENTITY_BINDING' AND p.identity_role='reviewer';
INSERT INTO short_number_guard
SELECT COUNT(*) FROM detection_task t JOIN short_account_alias n ON BINARY t.disposition_operator=BINARY n.old_name
WHERE (t.disposition_user_id IS NOT NULL AND t.disposition_user_id<>n.id)
   OR (n.legacy_alias=TRUE AND t.disposition_user_id IS NULL);
INSERT INTO short_number_guard
SELECT COUNT(*) FROM runtime_state p JOIN detection_task t ON t.task_id=p.identity_task_id
JOIN short_account_alias n ON BINARY t.disposition_operator=BINARY n.old_name
WHERE p.namespace='DETECTION_IDENTITY_BINDING' AND p.identity_role='disposition';
INSERT INTO short_number_guard
SELECT COUNT(*) FROM detection_task t JOIN short_account_alias n ON BINARY t.rework_operator=BINARY n.old_name
WHERE (t.rework_user_id IS NOT NULL AND t.rework_user_id<>n.id)
   OR (n.legacy_alias=TRUE AND t.rework_user_id IS NULL);
INSERT INTO short_number_guard
SELECT COUNT(*) FROM runtime_state p JOIN detection_task t ON t.task_id=p.identity_task_id
JOIN short_account_alias n ON BINARY t.rework_operator=BINARY n.old_name
WHERE p.namespace='DETECTION_IDENTITY_BINDING' AND p.identity_role='rework';

UPDATE employee e JOIN short_number_upgrade n ON n.id=e.id AND BINARY n.old_number=BINARY e.employee_number
SET e.employee_number=n.new_number,e.version=e.version+1,e.updated_at=e.updated_at
WHERE BINARY n.old_number<>BINARY n.new_number;
UPDATE device_usage d JOIN short_number_upgrade n ON d.employee_id=n.id AND BINARY d.employee_number=BINARY n.old_number
SET d.employee_number=n.new_number,d.updated_at=d.updated_at WHERE BINARY n.old_number<>BINARY n.new_number;
-- Update current ownership names used by legacy authorization, without changing actor IDs or business facts.
UPDATE detection_task t JOIN short_account_alias n ON BINARY t.created_by=BINARY n.old_name
SET t.created_identity_name=IF(BINARY t.created_identity_name=BINARY n.old_name,n.new_name,t.created_identity_name),
    t.created_by=n.new_name,t.updated_at=t.updated_at;
UPDATE detection_task t JOIN short_account_alias n ON BINARY t.assignee=BINARY n.old_name
SET t.assignee_identity_name=IF(BINARY t.assignee_identity_name=BINARY n.old_name,n.new_name,t.assignee_identity_name),
    t.assignee=n.new_name,t.updated_at=t.updated_at;
UPDATE detection_task t JOIN short_account_alias n ON BINARY t.reviewer=BINARY n.old_name
SET t.reviewer_identity_name=IF(BINARY t.reviewer_identity_name=BINARY n.old_name,n.new_name,t.reviewer_identity_name),
    t.reviewer=n.new_name,t.updated_at=t.updated_at;
UPDATE detection_task t JOIN short_account_alias n ON BINARY t.disposition_operator=BINARY n.old_name
SET t.disposition_identity_name=IF(BINARY t.disposition_identity_name=BINARY n.old_name,n.new_name,t.disposition_identity_name),
    t.disposition_operator=n.new_name,t.updated_at=t.updated_at;
UPDATE detection_task t JOIN short_account_alias n ON BINARY t.rework_operator=BINARY n.old_name
SET t.rework_identity_name=IF(BINARY t.rework_identity_name=BINARY n.old_name,n.new_name,t.rework_identity_name),
    t.rework_operator=n.new_name,t.updated_at=t.updated_at;
UPDATE detection_task t JOIN short_account_alias n ON t.assigned_by_user_id=n.id AND BINARY t.assigned_by_identity_name=BINARY n.old_name
SET t.assigned_by_identity_name=n.new_name,t.updated_at=t.updated_at;
UPDATE detection_work_unit w JOIN short_account_alias n
 ON (w.assignee_user_id=CAST(n.id AS CHAR) OR (w.strategy<>'OSS_FOLDER' AND BINARY w.assignee_user_id=BINARY n.old_name))
 AND BINARY w.assigned_user_name=BINARY n.old_name
SET w.assigned_user_name=n.new_name,w.updated_at=w.updated_at;
-- Some historical folder applicants also contain names. Match exact aliases;
-- numeric user IDs in current folder records remain unchanged.
UPDATE detection_work_unit w JOIN short_account_alias n ON BINARY w.applicant_user_id=BINARY n.old_name
SET w.applicant_user_id=n.new_name,w.updated_at=w.updated_at;
UPDATE detection_work_unit w JOIN short_account_alias n ON BINARY w.assignee_user_id=BINARY n.old_name
SET w.assignee_user_id=n.new_name,w.updated_at=w.updated_at WHERE w.strategy<>'OSS_FOLDER';
-- Current chat ownership uses login names; immutable run/audit snapshots retain the original actor text.
UPDATE chat_project p JOIN short_account_alias n ON BINARY p.username=BINARY n.old_name SET p.username=n.new_name,p.updated_at=p.updated_at;
UPDATE chat_session s JOIN short_account_alias n ON BINARY s.username=BINARY n.old_name SET s.username=n.new_name,s.updated_at=s.updated_at;
UPDATE users u JOIN short_account_upgrade n ON u.id=n.id AND BINARY u.username=BINARY n.old_name
SET u.username=n.new_name,u.updated_at=u.updated_at;
COMMIT;
DROP TEMPORARY TABLE short_number_guard;
DROP TEMPORARY TABLE short_account_alias;
DROP TEMPORARY TABLE short_account_upgrade;
DROP TEMPORARY TABLE short_number_upgrade;
DROP TEMPORARY TABLE final_number_plan;
DROP TEMPORARY TABLE final_number_guard;
