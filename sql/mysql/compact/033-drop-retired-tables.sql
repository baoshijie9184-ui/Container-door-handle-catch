-- Retire unused disabled tables (content_chunk, scheduled_plan) after verifying zero rows.
SET NAMES utf8mb4;
DELIMITER $$
DROP PROCEDURE IF EXISTS compact_033_verify_retired_tables_empty$$
CREATE PROCEDURE compact_033_verify_retired_tables_empty()
BEGIN
  IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'content_chunk') THEN
    SET @compact_033_chunk_rows = 0;
    PREPARE compact_033_stmt FROM 'SELECT COUNT(*) INTO @compact_033_chunk_rows FROM content_chunk';
    EXECUTE compact_033_stmt;
    DEALLOCATE PREPARE compact_033_stmt;
    IF @compact_033_chunk_rows <> 0 THEN
      SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Refusing to drop non-empty retired table content_chunk';
    END IF;
  END IF;

  IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'scheduled_plan') THEN
    SET @compact_033_plan_rows = 0;
    PREPARE compact_033_stmt FROM 'SELECT COUNT(*) INTO @compact_033_plan_rows FROM scheduled_plan';
    EXECUTE compact_033_stmt;
    DEALLOCATE PREPARE compact_033_stmt;
    IF @compact_033_plan_rows <> 0 THEN
      SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Refusing to drop non-empty retired table scheduled_plan';
    END IF;
  END IF;
END$$
CALL compact_033_verify_retired_tables_empty()$$
DROP PROCEDURE compact_033_verify_retired_tables_empty$$
DELIMITER ;

DROP TABLE IF EXISTS content_chunk;
DROP TABLE IF EXISTS scheduled_plan;
