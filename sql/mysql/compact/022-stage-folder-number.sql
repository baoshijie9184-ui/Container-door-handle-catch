-- Public folder labels follow the actual business stage. The original capture label is evidence for signed reports.
SET NAMES utf8mb4;
SET @folder_ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='detection_task' AND column_name='folder_number'),
  'DO 0',
  'ALTER TABLE detection_task ADD COLUMN folder_number VARCHAR(32) GENERATED ALWAYS AS (COALESCE(detection_number,upload_number,verification_number)) STORED');
PREPARE folder_stmt FROM @folder_ddl;
EXECUTE folder_stmt;
DEALLOCATE PREPARE folder_stmt;
