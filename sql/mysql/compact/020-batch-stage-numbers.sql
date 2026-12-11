-- The original immutable ledger remains available by its original keys. The batch ledger has
-- its own unique index and immutable parent links, including per-run references of one batch.
SET NAMES utf8mb4;
DELIMITER $$
DROP PROCEDURE IF EXISTS compact_install_batch_stage_index$$
CREATE PROCEDURE compact_install_batch_stage_index()
BEGIN
 IF NOT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
       AND table_name='runtime_state' AND column_name='batch_stage_number') THEN
  ALTER TABLE runtime_state ADD COLUMN batch_stage_number VARCHAR(32) COLLATE utf8mb4_bin
      GENERATED ALWAYS AS (CASE WHEN namespace='BATCH_STAGE' THEN scope_key END) STORED,
      ADD UNIQUE KEY uk_batch_stage_number(batch_stage_number),
      ADD CONSTRAINT ck_batch_stage_parent CHECK (namespace<>'BATCH_STAGE' OR (
        (LEFT(scope_key,3)='SC-' AND current_ref IS NULL) OR
        (LEFT(scope_key,3)='JC-' AND (current_ref IS NULL OR
          (LEFT(current_ref,3)='SC-' AND SUBSTRING_INDEX(scope_key,'-',-1)=SUBSTRING_INDEX(current_ref,'-',-1)))) OR
        (LEFT(scope_key,3) IN ('JY-','FJ-') AND current_ref IS NOT NULL AND current_ref=CONCAT('JC',SUBSTRING(scope_key,3)))
      ));
 END IF;
END$$
CALL compact_install_batch_stage_index()$$
DROP PROCEDURE compact_install_batch_stage_index$$
CREATE TRIGGER IF NOT EXISTS compact_batch_stage_immutable BEFORE UPDATE ON runtime_state FOR EACH ROW
BEGIN
 IF OLD.namespace='BATCH_STAGE' AND (NEW.namespace<>OLD.namespace OR NEW.owner_id<>OLD.owner_id
 OR BINARY NEW.scope_key<>BINARY OLD.scope_key OR NOT(NEW.current_ref<=>OLD.current_ref)
 OR (OLD.state_code='SEALED' AND (NOT(NEW.payload_json<=>OLD.payload_json) OR NEW.state_code<>'SEALED'))) THEN
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Batch stage identity and sealed evidence are immutable';
 END IF;
END$$
CREATE TRIGGER IF NOT EXISTS compact_batch_stage_retention BEFORE DELETE ON runtime_state FOR EACH ROW
BEGIN
 IF OLD.namespace='BATCH_STAGE' THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Batch stage history must be retained'; END IF;
END$$
DELIMITER ;
