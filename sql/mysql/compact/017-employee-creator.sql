-- Add creator attribution without changing the 29-table layout or historical business fields.
-- Only an unambiguous successful creation audit identifies an old creator. V1 audits
-- lack identity snapshots: retain those NULL instead of inventing historical names.
SET NAMES utf8mb4;
DELIMITER $$
DROP PROCEDURE IF EXISTS compact_017_employee_creator$$
CREATE PROCEDURE compact_017_employee_creator()
BEGIN
    IF NOT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='employee' AND column_name='created_by_user_id') THEN
        ALTER TABLE employee ADD COLUMN created_by_user_id BIGINT NULL COMMENT '创建者稳定账号ID；历史未知为NULL';
    END IF;
    IF NOT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='employee' AND column_name='created_by_username') THEN
        ALTER TABLE employee ADD COLUMN created_by_username VARCHAR(50) COLLATE utf8mb4_unicode_ci NULL COMMENT '创建时登录名快照';
    END IF;
    IF NOT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='employee' AND column_name='created_by_employee_number') THEN
        ALTER TABLE employee ADD COLUMN created_by_employee_number VARCHAR(50) COLLATE utf8mb4_unicode_ci NULL COMMENT '创建时工号快照';
    END IF;
    IF NOT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='employee' AND column_name='created_by_name') THEN
        ALTER TABLE employee ADD COLUMN created_by_name VARCHAR(50) COLLATE utf8mb4_unicode_ci NULL COMMENT '创建时姓名快照';
    END IF;
    IF NOT EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='employee' AND index_name='ix_employee_creator') THEN
        ALTER TABLE employee ADD INDEX ix_employee_creator(created_by_user_id);
    END IF;
    IF NOT EXISTS(SELECT 1 FROM information_schema.check_constraints WHERE constraint_schema=DATABASE() AND constraint_name='ck_employee_creator') THEN
        ALTER TABLE employee ADD CONSTRAINT ck_employee_creator CHECK ((created_by_user_id IS NULL AND created_by_username IS NULL AND created_by_employee_number IS NULL AND created_by_name IS NULL) OR (created_by_user_id IS NOT NULL AND created_by_user_id>0));
    END IF;
END$$
CALL compact_017_employee_creator()$$
DROP PROCEDURE compact_017_employee_creator$$
DROP TRIGGER IF EXISTS compact_employee_creator_immutable$$
DELIMITER ;
UPDATE employee e
JOIN (
    SELECT resource_id,MIN(id) audit_id FROM audit_event
    WHERE kind='OPERATIONS' AND operation_domain='EMPLOYEE' AND action='add'
      AND operation_result='APPLIED' AND actor_user_id>0
      AND JSON_EXTRACT(payload_json,'$.resourceVersion')=0
    GROUP BY resource_id HAVING COUNT(*)=1
) proof ON BINARY proof.resource_id=BINARY CAST(e.id AS CHAR)
JOIN audit_event a ON a.id=proof.audit_id
SET e.created_by_user_id=a.actor_user_id,
    e.created_by_username=CASE WHEN a.payload_version=2 THEN NULLIF(JSON_UNQUOTE(JSON_EXTRACT(a.payload_json,'$.actorUsername')),'null') END,
    e.created_by_name=CASE WHEN a.payload_version=2 THEN NULLIF(JSON_UNQUOTE(JSON_EXTRACT(a.payload_json,'$.actorDisplayName')),'null') END,
    e.updated_at=e.updated_at
WHERE e.created_by_user_id IS NULL;
DELIMITER $$
CREATE TRIGGER compact_employee_creator_immutable
BEFORE UPDATE ON employee FOR EACH ROW
BEGIN
    IF NOT (NEW.created_by_user_id<=>OLD.created_by_user_id)
       OR NOT (BINARY NEW.created_by_username<=>BINARY OLD.created_by_username)
       OR NOT (BINARY NEW.created_by_employee_number<=>BINARY OLD.created_by_employee_number)
       OR NOT (BINARY NEW.created_by_name<=>BINARY OLD.created_by_name) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Employee creator identity is immutable';
    END IF;
END$$
DELIMITER ;
