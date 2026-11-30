-- The public folder name follows its stage. Preserve the capture label separately for signed reports.
SET NAMES utf8mb4;
SET @add_capture_folder = NOT EXISTS(SELECT 1 FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='detection_task' AND column_name='registered_folder_name');
SET @folder_ddl = IF(@add_capture_folder,
  'ALTER TABLE detection_task ADD COLUMN registered_folder_name VARCHAR(128) COLLATE utf8mb4_unicode_ci NULL',
  'DO 0');
PREPARE folder_stmt FROM @folder_ddl;
EXECUTE folder_stmt;
DEALLOCATE PREPARE folder_stmt;

DELIMITER $$
CREATE TRIGGER IF NOT EXISTS compact_folder_name_insert BEFORE INSERT ON detection_task FOR EACH ROW
BEGIN
  SET NEW.registered_folder_name = COALESCE(NEW.registered_folder_name, NEW.image_folder_name);
  SET NEW.image_folder_name = COALESCE(NEW.detection_number, NEW.upload_number, NEW.verification_number, NEW.registered_folder_name);
END$$
CREATE TRIGGER IF NOT EXISTS compact_folder_name_update BEFORE UPDATE ON detection_task FOR EACH ROW
BEGIN
  IF NOT (BINARY NEW.image_folder_name <=> BINARY OLD.image_folder_name)
     AND (BINARY NEW.registered_folder_name <=> BINARY OLD.registered_folder_name) THEN
    SET NEW.registered_folder_name = NEW.image_folder_name;
  END IF;
  SET NEW.image_folder_name = COALESCE(NEW.detection_number, NEW.upload_number, NEW.verification_number, NEW.registered_folder_name);
END$$
DELIMITER ;

UPDATE detection_task SET registered_folder_name=image_folder_name, updated_at=updated_at
WHERE @add_capture_folder OR NOT (BINARY image_folder_name <=>
  BINARY COALESCE(detection_number,upload_number,verification_number,registered_folder_name));
