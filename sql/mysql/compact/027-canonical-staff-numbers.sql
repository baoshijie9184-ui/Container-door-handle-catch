-- Apply after the historical data clean-up in script/local/normalize-personnel-records.py.
DELIMITER $$
DROP PROCEDURE IF EXISTS compact_027_staff_constraints$$
CREATE PROCEDURE compact_027_staff_constraints()
BEGIN
  IF NOT EXISTS(SELECT 1 FROM information_schema.table_constraints WHERE constraint_schema=DATABASE() AND constraint_name='ck_employee_role_number') THEN
    ALTER TABLE employee ADD CONSTRAINT ck_employee_role_number CHECK (
      REGEXP_LIKE(employee_number,'^(SUP|DET|COL|MNT)-(?!000)[0-9]{3}$','c') AND
      LEFT(employee_number,3)=CASE employee_type WHEN 'SUPERVISOR' THEN 'SUP' WHEN 'DETECTION' THEN 'DET'
                                                WHEN 'COLLECTION' THEN 'COL' WHEN 'MAINTENANCE' THEN 'MNT' ELSE '' END);
  END IF;
  IF NOT EXISTS(SELECT 1 FROM information_schema.table_constraints WHERE constraint_schema=DATABASE() AND constraint_name='ck_usage_employee_number') THEN
    ALTER TABLE device_usage ADD CONSTRAINT ck_usage_employee_number CHECK (
      employee_number IS NULL OR REGEXP_LIKE(employee_number,'^(SUP|DET|COL|MNT)-(?!000)[0-9]{3}$','c'));
  END IF;
END$$
CALL compact_027_staff_constraints()$$
DROP PROCEDURE compact_027_staff_constraints$$
DELIMITER ;
