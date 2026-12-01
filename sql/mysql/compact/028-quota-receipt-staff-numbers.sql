-- 027 normalized the supervisor numbers in these three imported receipts.
-- The first digest is from seed_dual_supervisor_approvals.py. The second is
-- over the exact UTF-8 bytes produced by the personnel-number migration.
CREATE TEMPORARY TABLE quota_028_digest (
    workflow_id VARBINARY(64) PRIMARY KEY,
    original_sha VARBINARY(64) NOT NULL,
    normalized_sha VARBINARY(64) NOT NULL
);
INSERT INTO quota_028_digest VALUES
    ('wf-quota-sup1-ok',  '02bde67a4d4b8e7b60bf482b033a1f1b565dc4420839fcb882f5005f12c4fc21', '40845bb731055924c821c006ce28bccd62f78effcb1ff97414ad2d670a7edd79'),
    ('wf-quota-sup2-ok',  '0aca992e0ab64ab612a49da10367ada40df1e5fa6cd792ea001736ecc3f7878c', '14029ef1295d5f6c09662457f56057de6e12d2e2f43f60d129d217f74161219f'),
    ('wf-quota-sup2-rej', '0884caaa7dde90bda32bb326e1e5e6b61e39c6162301ddd2ae3ef1a00cc2d3bf', '02168f14aafb92f1b7d5ee55bbac5ff16b90117aaff943d1b5a59f54bc606fdb');
CREATE TEMPORARY TABLE quota_028_guard (ok TINYINT NOT NULL CHECK (ok = 1));
START TRANSACTION;
INSERT INTO quota_028_guard
SELECT NOT EXISTS (
    SELECT 1 FROM workflow_instance w JOIN quota_028_digest d ON w.workflow_id = d.workflow_id
    WHERE w.kind = 'LLM_QUOTA_APPLICATION' AND NOT COALESCE(
        w.result_version = 1 AND (BINARY w.result_sha256 = SHA2(w.result_json, 256) OR
            (w.result_sha256 = d.original_sha AND SHA2(w.result_json, 256) = d.normalized_sha)), 0)
);
UPDATE workflow_instance w JOIN quota_028_digest d ON w.workflow_id = d.workflow_id
SET w.result_sha256 = d.normalized_sha, w.updated_at = w.updated_at
WHERE w.kind = 'LLM_QUOTA_APPLICATION' AND w.result_version = 1
  AND w.result_sha256 = d.original_sha AND SHA2(w.result_json, 256) = d.normalized_sha;
COMMIT;
DROP TEMPORARY TABLE quota_028_guard, quota_028_digest;
