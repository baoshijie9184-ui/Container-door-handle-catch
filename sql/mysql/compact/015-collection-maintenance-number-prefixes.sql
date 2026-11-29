-- Normalize the existing, unbound collection/maintenance directory on local 8080.
-- Keep the three-digit suffix and stable employee IDs. Fail closed on collisions,
-- account bindings or ambiguous usage ownership; those need account reconciliation.
-- MySQL 8, strict mode, without --force. Errors roll back when the connection closes.
START TRANSACTION;
SELECT id FROM employee WHERE employee_type IN ('COLLECTION','MAINTENANCE') FOR UPDATE;
DROP TEMPORARY TABLE IF EXISTS category_number_plan;
CREATE TEMPORARY TABLE category_number_plan (
 id BIGINT PRIMARY KEY,
 old_number VARCHAR(50) NOT NULL UNIQUE,
 new_number VARCHAR(50) NOT NULL UNIQUE,
 CHECK (new_number REGEXP '^(COL|MNT)-(?!000)[0-9]{3}$')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
DROP TEMPORARY TABLE IF EXISTS category_number_guard;
CREATE TEMPORARY TABLE category_number_guard (violations INT NOT NULL CHECK (violations=0));
INSERT INTO category_number_guard
SELECT COUNT(*) FROM employee WHERE employee_type IN ('COLLECTION','MAINTENANCE')
AND NOT (employee_number REGEXP '^EMP-(?!000)[0-9]{3}$'
 OR (employee_type='COLLECTION' AND employee_number REGEXP '^COL-(?!000)[0-9]{3}$')
 OR (employee_type='MAINTENANCE' AND employee_number REGEXP '^MNT-(?!000)[0-9]{3}$'));
INSERT INTO category_number_plan
SELECT id,employee_number,CONCAT(IF(employee_type='COLLECTION','COL-','MNT-'),RIGHT(employee_number,3))
FROM employee WHERE employee_type IN ('COLLECTION','MAINTENANCE') AND employee_number REGEXP '^EMP-[0-9]{3}$';
INSERT INTO category_number_guard
SELECT COUNT(*) FROM employee e JOIN category_number_plan p ON e.employee_number=p.new_number AND e.id<>p.id;
INSERT INTO category_number_guard
SELECT COUNT(*) FROM users u JOIN category_number_plan p
ON u.employee_id=p.id OR u.username=p.old_number OR u.username=p.new_number;
INSERT INTO category_number_guard
SELECT COUNT(*) FROM device_usage d JOIN category_number_plan p ON BINARY d.employee_number=BINARY p.old_number
WHERE d.employee_id IS NULL OR d.employee_id<>p.id;
INSERT INTO category_number_guard
SELECT COUNT(*) FROM device_usage d JOIN category_number_plan p ON d.employee_id=p.id
WHERE d.employee_number IS NULL OR NOT (BINARY d.employee_number=BINARY p.old_number OR BINARY d.employee_number=BINARY p.new_number);

UPDATE device_usage d JOIN category_number_plan p ON d.employee_id=p.id AND BINARY d.employee_number=BINARY p.old_number
SET d.employee_number=p.new_number,d.version=d.version+1,d.updated_at=d.updated_at;
UPDATE employee e JOIN category_number_plan p ON e.id=p.id AND BINARY e.employee_number=BINARY p.old_number
SET e.employee_number=p.new_number,e.version=e.version+1,e.updated_at=e.updated_at;
INSERT INTO category_number_guard
SELECT COUNT(*) FROM employee WHERE (employee_type='COLLECTION' AND employee_number NOT REGEXP '^COL-(?!000)[0-9]{3}$')
OR (employee_type='MAINTENANCE' AND employee_number NOT REGEXP '^MNT-(?!000)[0-9]{3}$');
COMMIT;
DROP TEMPORARY TABLE category_number_guard;
DROP TEMPORARY TABLE category_number_plan;
