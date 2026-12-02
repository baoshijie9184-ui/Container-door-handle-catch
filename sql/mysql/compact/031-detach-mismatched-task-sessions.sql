-- Retired notification routes can outlive reassignment of legacy tasks.
-- Historical messages and business timestamps are retained.
UPDATE detection_task t
JOIN chat_session s ON s.session_id = t.session_id
SET t.session_id = NULL, t.updated_at = t.updated_at
WHERE t.created_user_id IS NOT NULL AND s.user_id IS NOT NULL
  AND t.created_user_id <> s.user_id;
