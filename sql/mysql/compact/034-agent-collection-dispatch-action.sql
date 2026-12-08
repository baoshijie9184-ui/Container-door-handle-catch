-- Extend workflow_instance AGENT_ACTION operation check constraint to allow DISPATCH_COLLECTION_TASK.
-- Additive, repeatable MySQL 8 DDL. Existing workflow/audit data is preserved.
DELIMITER $$
DROP PROCEDURE IF EXISTS compact_034_agent_collection_dispatch$$
CREATE PROCEDURE compact_034_agent_collection_dispatch()
BEGIN
    DECLARE existing_clause LONGTEXT;
    SELECT CHECK_CLAUSE INTO existing_clause FROM information_schema.CHECK_CONSTRAINTS
      WHERE CONSTRAINT_SCHEMA=DATABASE() AND CONSTRAINT_NAME='ck_workflow_agent_action';
    IF existing_clause IS NULL THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='workflow agent action check constraint is missing';
    END IF;
    -- INFORMATION_SCHEMA can escape quotes in CHECK_CLAUSE even though PREPARE needs SQL literals.
    SET existing_clause=REPLACE(existing_clause,CONCAT(CHAR(92),CHAR(39)),CHAR(39));
    IF LOCATE('DISPATCH_COLLECTION_TASK',existing_clause)=0 THEN
        SET @agent_action_sql=CONCAT(
            'ALTER TABLE workflow_instance DROP CHECK ck_workflow_agent_action, ADD CONSTRAINT ck_workflow_agent_action CHECK ((',
            existing_clause,
            ') OR (kind=''AGENT_ACTION'' AND idempotency_scope=''AGENT_ACTION'' AND CHAR_LENGTH(request_id) BETWEEN 1 AND 36 ',
            'AND workflow_id=CONCAT(''agent-action:'',request_id) AND session_id IS NOT NULL AND run_id IS NOT NULL ',
            'AND resource_type IS NOT NULL AND resource_type=''AGENT_ACTION'' AND resource_id IS NOT NULL ',
            'AND expires_at IS NOT NULL AND revision>=1 AND request_sha256 REGEXP ''^[a-fA-F0-9]{64}$'' ',
            'AND agent_action_operation=''DISPATCH_COLLECTION_TASK'' AND payload_version=1 ',
            'AND parent_workflow_id IS NULL AND claim_token IS NULL ',
            'AND status IN (''PENDING'',''EXECUTING'',''NEEDS_REVIEW'',''SUCCEEDED'',''REJECTED'',''CANCELLED'',''EXPIRED'',''INVALIDATED'') ',
            'AND ((status IN (''PENDING'',''EXECUTING'',''NEEDS_REVIEW'') AND finished_at IS NULL) ',
            'OR (status IN (''SUCCEEDED'',''REJECTED'',''CANCELLED'',''EXPIRED'',''INVALIDATED'') AND finished_at IS NOT NULL))))'
        );
        PREPARE agent_action_statement FROM @agent_action_sql;
        EXECUTE agent_action_statement;
        DEALLOCATE PREPARE agent_action_statement;
    END IF;
END$$
CALL compact_034_agent_collection_dispatch()$$
DROP PROCEDURE compact_034_agent_collection_dispatch$$
DELIMITER ;
