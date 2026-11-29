-- Creation attribution survives later edits, renames and account lifecycle changes.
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
