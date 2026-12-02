-- Keep department IDs and staff assignments stable when renaming the existing teams.
START TRANSACTION;

UPDATE employee e
JOIN organization_department d ON d.id = e.department_id
SET e.department = CONCAT(LEFT(e.department, CHAR_LENGTH(e.department) - 3), '检测班'),
    e.version = e.version + 1
WHERE RIGHT(e.department, 3) = '质检班'
  AND d.name IN (e.department, CONCAT(LEFT(e.department, CHAR_LENGTH(e.department) - 3), '检测班'));

UPDATE organization_department
SET name = CONCAT(LEFT(name, CHAR_LENGTH(name) - 3), '检测班'), version = version + 1
WHERE RIGHT(name, 3) = '质检班';

COMMIT;
