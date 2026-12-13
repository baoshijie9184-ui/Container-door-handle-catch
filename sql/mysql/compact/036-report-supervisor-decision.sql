-- Preserve historical independent decisions. Replace the guard atomically on existing databases.
SET @report_ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.table_constraints
    WHERE constraint_schema=DATABASE() AND table_name='quality_report'
      AND constraint_name='ck_quality_report_decision_reason' AND enforced='YES'
), 'SELECT 1', 'ALTER TABLE quality_report DROP CHECK ck_quality_report_decision, ADD CONSTRAINT ck_quality_report_decision_reason CHECK (
        status NOT IN (''APPROVED'',''REJECTED'') OR (
            decider_user_id IS NOT NULL AND decided_at IS NOT NULL
            AND (decider_user_id <> owner_user_id OR
                 (decision_reason IS NOT NULL AND REGEXP_LIKE(decision_reason, ''[^[:space:]]'')))
        )
    )');
PREPARE report_migration FROM @report_ddl;
EXECUTE report_migration;
DEALLOCATE PREPARE report_migration;
