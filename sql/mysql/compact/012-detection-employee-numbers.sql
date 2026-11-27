-- Normalize detection personnel only; preserve stable IDs, passwords, audit facts and object keys.
-- Apply with no active executions, in strict mode. A failed connection rolls back the transaction.
START TRANSACTION;
DROP TEMPORARY TABLE IF EXISTS detection_number_upgrade;
CREATE TEMPORARY TABLE detection_number_upgrade (
 id BIGINT PRIMARY KEY,
 old_number VARCHAR(50) NOT NULL,
 new_number VARCHAR(50) NOT NULL UNIQUE,
 CHECK (new_number LIKE 'DET-%' AND CHAR_LENGTH(new_number)>4)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
INSERT INTO detection_number_upgrade
SELECT id,employee_number,CONCAT('DET-',REGEXP_REPLACE(TRIM(employee_number),'^(EMP|SUP|DET|COL|MNT)-','',1,1,'i'))
FROM employee WHERE employee_type='DETECTION';

DROP TEMPORARY TABLE IF EXISTS detection_account_upgrade;
CREATE TEMPORARY TABLE detection_account_upgrade (
 id BIGINT PRIMARY KEY,
 old_name VARCHAR(100) NOT NULL,
 new_name VARCHAR(100) NOT NULL UNIQUE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
INSERT INTO detection_account_upgrade
SELECT u.id,u.username,n.new_number FROM users u JOIN detection_number_upgrade n ON n.id=u.employee_id
WHERE u.role IN ('INSPECTOR','OPERATOR') AND (BINARY u.username=BINARY n.old_number OR BINARY u.username=BINARY CONCAT('EMP-',SUBSTRING(n.new_number,5)))
AND BINARY u.username<>BINARY n.new_number;

DROP TEMPORARY TABLE IF EXISTS detection_number_guard;
CREATE TEMPORARY TABLE detection_number_guard (collisions INT NOT NULL CHECK (collisions=0));
INSERT INTO detection_number_guard
SELECT COUNT(*) FROM employee e JOIN detection_number_upgrade n ON e.employee_number=n.new_number AND e.id<>n.id;
INSERT INTO detection_number_guard
SELECT COUNT(*) FROM users u JOIN detection_account_upgrade n ON u.username=n.new_name AND u.id<>n.id;

UPDATE employee e JOIN detection_number_upgrade n ON n.id=e.id AND BINARY n.old_number=BINARY e.employee_number
SET e.employee_number=n.new_number,e.version=e.version+1,e.updated_at=e.updated_at
WHERE BINARY n.old_number<>BINARY n.new_number;
UPDATE device_usage d JOIN detection_number_upgrade n ON d.employee_id=n.id AND BINARY d.employee_number=BINARY n.old_number
SET d.employee_number=n.new_number,d.updated_at=d.updated_at WHERE BINARY n.old_number<>BINARY n.new_number;
-- Current chat ownership uses login names; immutable run/audit snapshots retain the original actor text.
UPDATE chat_project p JOIN detection_account_upgrade n ON BINARY p.username=BINARY n.old_name SET p.username=n.new_name,p.updated_at=p.updated_at;
UPDATE chat_session s JOIN detection_account_upgrade n ON BINARY s.username=BINARY n.old_name SET s.username=n.new_name,s.updated_at=s.updated_at;
UPDATE users u JOIN detection_account_upgrade n ON u.id=n.id AND BINARY u.username=BINARY n.old_name
SET u.username=n.new_name,u.updated_at=u.updated_at;
COMMIT;
DROP TEMPORARY TABLE detection_number_guard;
DROP TEMPORARY TABLE detection_account_upgrade;
DROP TEMPORARY TABLE detection_number_upgrade;
