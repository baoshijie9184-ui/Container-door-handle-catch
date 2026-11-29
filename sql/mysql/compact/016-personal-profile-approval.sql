-- Add the personnel profile application protocol to the existing compact workflow table.
-- Additive, repeatable MySQL 8 DDL. Existing workflow/audit data is preserved.
DELIMITER $$
DROP PROCEDURE IF EXISTS compact_016_personal_profile$$
CREATE PROCEDURE compact_016_personal_profile()
BEGIN
    DECLARE existing_kind LONGTEXT;
    DECLARE existing_quota LONGTEXT;
    SELECT CHECK_CLAUSE INTO existing_kind FROM information_schema.CHECK_CONSTRAINTS
      WHERE CONSTRAINT_SCHEMA=DATABASE() AND CONSTRAINT_NAME='ck_workflow_kind';
    IF existing_kind IS NULL THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='workflow kind contract is missing'; END IF;
    -- INFORMATION_SCHEMA can escape quotes in CHECK_CLAUSE even though PREPARE needs SQL literals.
    SET existing_kind=REPLACE(existing_kind,CONCAT(CHAR(92),CHAR(39)),CHAR(39));
    IF LOCATE('EMPLOYEE_PROFILE_CHANGE',existing_kind)=0 THEN
        SET @profile_kind_sql=CONCAT('ALTER TABLE workflow_instance DROP CHECK ck_workflow_kind, ADD CONSTRAINT ck_workflow_kind CHECK (',existing_kind,' OR kind=''EMPLOYEE_PROFILE_CHANGE'')');
        PREPARE profile_kind_statement FROM @profile_kind_sql;
        EXECUTE profile_kind_statement;
        DEALLOCATE PREPARE profile_kind_statement;
    END IF;
    -- The shared reviewer column was previously exclusive to quota applications.
    -- Preserve every old-kind rule while admitting reviewers for this new protocol.
    SELECT CHECK_CLAUSE INTO existing_quota FROM information_schema.CHECK_CONSTRAINTS
      WHERE CONSTRAINT_SCHEMA=DATABASE() AND CONSTRAINT_NAME='ck_workflow_quota_application';
    IF existing_quota IS NULL THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='workflow quota contract is missing'; END IF;
    SET existing_quota=REPLACE(existing_quota,CONCAT(CHAR(92),CHAR(39)),CHAR(39));
    IF LOCATE('EMPLOYEE_PROFILE_CHANGE',existing_quota)=0 THEN
        SET @profile_quota_sql=CONCAT('ALTER TABLE workflow_instance DROP CHECK ck_workflow_quota_application, ADD CONSTRAINT ck_workflow_quota_application CHECK (',existing_quota,' OR (kind=''EMPLOYEE_PROFILE_CHANGE'' AND requested_tokens IS NULL))');
        PREPARE profile_quota_statement FROM @profile_quota_sql;
        EXECUTE profile_quota_statement;
        DEALLOCATE PREPARE profile_quota_statement;
    END IF;
    IF NOT EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='workflow_instance' AND COLUMN_NAME='profile_pending_employee') THEN
        ALTER TABLE workflow_instance
            ADD COLUMN profile_pending_employee VARCHAR(180) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin
              GENERATED ALWAYS AS (CASE WHEN kind='EMPLOYEE_PROFILE_CHANGE' AND status='PENDING' THEN resource_id ELSE NULL END) VIRTUAL,
            ADD UNIQUE KEY uk_workflow_profile_pending(profile_pending_employee),
            ADD CONSTRAINT ck_workflow_personal_profile CHECK (
              kind<>'EMPLOYEE_PROFILE_CHANGE' OR (
                resource_type='EMPLOYEE' AND resource_id IS NOT NULL AND resource_id REGEXP '^[1-9][0-9]*$'
                AND resource_revision IS NOT NULL AND resource_revision>=0
                AND owner_user_id=actor_user_id AND idempotency_scope=CONCAT('OWNER:',owner_user_id)
                AND payload_version=1 AND revision IN (0,1)
                AND JSON_CONTAINS_PATH(payload_json,'all','$.employeeId','$.employeeNumber','$.employeeType','$.ownerUsername','$.employeeVersion','$.before','$.changes','$.reason')=1
                AND JSON_TYPE(JSON_EXTRACT(payload_json,'$.employeeId'))='INTEGER'
                AND CAST(JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.employeeId')) AS CHAR)=resource_id
                AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.employeeType')) IN ('DETECTION','COLLECTION','MAINTENANCE')
                AND JSON_TYPE(JSON_EXTRACT(payload_json,'$.before'))='OBJECT'
                AND JSON_TYPE(JSON_EXTRACT(payload_json,'$.changes'))='OBJECT'
                AND ((status='PENDING' AND revision=0 AND result_json IS NULL AND finished_at IS NULL AND decider_user_id IS NULL)
                  OR (status IN ('APPROVED','REJECTED','WITHDRAWN') AND revision=1 AND result_version=1 AND result_json IS NOT NULL AND finished_at IS NOT NULL AND decider_user_id IS NOT NULL))
              ));
    END IF;
END$$
CALL compact_016_personal_profile()$$
DROP PROCEDURE compact_016_personal_profile$$
DELIMITER ;
