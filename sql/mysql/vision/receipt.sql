CREATE TABLE detection_receipt (
 id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,
 workflow_id VARCHAR(64) NOT NULL UNIQUE,
 resource_id VARCHAR(180) NOT NULL,
 run_id VARCHAR(128) NOT NULL,
 request_id VARCHAR(128) NOT NULL UNIQUE,
 request_sha256 CHAR(64) NOT NULL,
 claim_token VARCHAR(64) NOT NULL,
 fence BIGINT NOT NULL,
 revision BIGINT NOT NULL DEFAULT 0,
 status VARCHAR(40) NOT NULL,
 payload_version SMALLINT NOT NULL,
 payload_json LONGTEXT NOT NULL,
 result_version SMALLINT NULL,
 result_json LONGTEXT NULL,
 result_sha256 CHAR(64) NULL,
 created_at DATETIME(6) NOT NULL,
 updated_at DATETIME(6) NOT NULL,
 finished_at DATETIME(6) NULL,
 UNIQUE KEY dispatch_identity(resource_id,run_id),
 CONSTRAINT vision_state CHECK(status IN ('RUNNING','RELEASED','NEEDS_REVIEW','COMPLETED')),
 CONSTRAINT vision_protocol CHECK(fence>=1 AND payload_version=1 AND JSON_VALID(payload_json)
   AND JSON_LENGTH(payload_json)=1 AND JSON_CONTAINS_PATH(payload_json,'all','$.schemaVersion')=1
   AND JSON_TYPE(JSON_EXTRACT(payload_json,'$.schemaVersion'))='INTEGER' AND JSON_EXTRACT(payload_json,'$.schemaVersion')=1),
 CONSTRAINT vision_result CHECK(
   (status='COMPLETED' AND result_version IS NOT NULL AND result_version=1 AND result_json IS NOT NULL
    AND result_sha256 IS NOT NULL AND result_sha256=SHA2(result_json,256))
   OR (status<>'COMPLETED' AND result_version IS NULL AND result_json IS NULL AND result_sha256 IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
