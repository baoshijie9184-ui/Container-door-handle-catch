-- Expand the existing provider allowlist atomically; the two branches keep their original field guards.
ALTER TABLE runtime_state
 DROP CHECK ck_runtime_key_revocation,
 ADD CONSTRAINT ck_runtime_key_revocation CHECK (
   (namespace='MODEL_KEY_REVOCATION' AND owner_id=0 AND state_code IS NOT NULL AND state_code='REVOKED'
    AND provider IS NOT NULL AND provider IN ('dashscope','deepseek','openai','gemini')
    AND credential_sha256 IS NOT NULL AND credential_sha256 REGEXP '^[a-f0-9]{64}$'
    AND scope_key=CONCAT(provider,':',credential_sha256) AND actor_user_id IS NOT NULL AND actor_user_id>0
    AND request_id IS NOT NULL AND CHAR_LENGTH(request_id)>0 AND counter_value IS NOT NULL AND counter_value IN (0,1)
    AND (created_at IS NOT NULL OR legacy_clock_json IS NOT NULL) AND current_ref IS NULL AND payload_json IS NULL
    AND window_started_at IS NULL AND window_ends_at IS NULL)
   OR (namespace<>'MODEL_KEY_REVOCATION' AND provider IS NULL AND credential_sha256 IS NULL
       AND actor_user_id IS NULL AND request_id IS NULL)
 );
