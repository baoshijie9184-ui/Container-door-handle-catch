package com.ruanzhu.doorhandle.module.detection.service.detection;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruanzhu.doorhandle.module.detection.dto.detection.DetectionUploadDefectiveFile;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 五阶段上传状态机持久化（复用 runtime_state 表，namespace = DETECTION_UPLOAD_PIPELINE）：
 * 1. DRAFT_CREATED    草稿与预期字节清单落库（与 OSS 网络 IO 解耦）
 * 2. PRESIGNED        预签名（单次 PostObject Policy / PUT URL）已签发
 * 3. (客户端直传)      支持失败文件局部重签续传
 * 4. CONTENT_VERIFIED / INTEGRITY_FAILED  OSS 对象存在性与精确字节数校验回执
 * 5. COMPLETED        元数据后置落盘（metadata.json）并封存批次为 UPLOADED
 */
@Repository
@RequiredArgsConstructor
@Slf4j
public class DetectionUploadPipelineStore {
    public static final String NAMESPACE = "DETECTION_UPLOAD_PIPELINE";
    public static final String STAGE_DRAFT_CREATED = "DRAFT_CREATED";
    public static final String STAGE_PRESIGNED = "PRESIGNED";
    public static final String STAGE_INTEGRITY_FAILED = "INTEGRITY_FAILED";
    public static final String STAGE_CONTENT_VERIFIED = "CONTENT_VERIFIED";
    public static final String STAGE_METADATA_FAILED = "METADATA_FAILED";
    public static final String STAGE_COMPLETED = "COMPLETED";

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public record FileSpec(
            String objectKey,
            String fileName,
            String relativePath,
            String contentType,
            Long expectedBytes
    ) {}

    public record PipelineSnapshot(
            String stage,
            String manifestSha256,
            List<FileSpec> files,
            long verifiedBytes,
            String verifiedAt,
            Long expireEpochSeconds,
            String lastError,
            List<DetectionUploadDefectiveFile> defectiveFiles
    ) {
        public Map<String, FileSpec> filesByKey() {
            if (files == null || files.isEmpty()) return Map.of();
            var map = new LinkedHashMap<String, FileSpec>(files.size());
            for (FileSpec spec : files) {
                if (spec != null && spec.objectKey() != null) {
                    map.put(spec.objectKey(), spec);
                }
            }
            return map;
        }
    }

    public static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public void recordDraft(String taskId, String manifestJson, List<FileSpec> files, Long expireEpochSeconds, boolean presigned) {
        String stage = presigned ? STAGE_PRESIGNED : STAGE_DRAFT_CREATED;
        ObjectNode root = json.createObjectNode()
                .put("schemaVersion", 1)
                .put("manifestSha256", sha256(manifestJson))
                .put("verifiedBytes", 0L);
        if (expireEpochSeconds != null) {
            root.put("expireEpochSeconds", expireEpochSeconds);
        }
        root.set("files", json.valueToTree(files == null ? List.of() : files));
        root.set("defectiveFiles", json.createArrayNode());
        upsert(taskId, stage, root);
    }

    public void recordPresigned(String taskId, String manifestJson, Long expireEpochSeconds) {
        PipelineSnapshot existing = read(taskId, true);
        ObjectNode root = baseNode(existing, manifestJson);
        if (expireEpochSeconds != null) {
            root.put("expireEpochSeconds", expireEpochSeconds);
        }
        root.remove("lastError");
        // Keep CONTENT_VERIFIED only if already verified; otherwise move to PRESIGNED.
        String nextStage = existing != null && STAGE_COMPLETED.equals(existing.stage())
                ? STAGE_COMPLETED
                : STAGE_PRESIGNED;
        upsert(taskId, nextStage, root);
    }

    public void recordVerification(String taskId, String manifestJson, boolean verified,
                                   long totalVerifiedBytes, List<DetectionUploadDefectiveFile> defectiveFiles,
                                   String summaryMessage) {
        PipelineSnapshot existing = read(taskId, true);
        ObjectNode root = baseNode(existing, manifestJson);
        root.put("verifiedBytes", totalVerifiedBytes);
        root.set("defectiveFiles", json.valueToTree(defectiveFiles == null ? List.of() : defectiveFiles));
        if (verified) {
            root.put("verifiedAt", Instant.now().toString());
            root.remove("lastError");
            upsert(taskId, STAGE_CONTENT_VERIFIED, root);
        } else {
            root.remove("verifiedAt");
            if (summaryMessage != null && !summaryMessage.isBlank()) {
                root.put("lastError", summaryMessage);
            }
            upsert(taskId, STAGE_INTEGRITY_FAILED, root);
        }
    }

    public void recordCompleted(String taskId, String manifestJson) {
        PipelineSnapshot existing = read(taskId, true);
        ObjectNode root = baseNode(existing, manifestJson);
        root.put("completedAt", Instant.now().toString());
        root.remove("lastError");
        root.set("defectiveFiles", json.createArrayNode());
        upsert(taskId, STAGE_COMPLETED, root);
    }

    public PipelineSnapshot read(String taskId, boolean lock) {
        var rows = jdbc.query("""
                SELECT state_code, payload_json FROM runtime_state
                WHERE namespace='DETECTION_UPLOAD_PIPELINE' AND owner_id=0 AND scope_key=?
                """ + (lock ? " FOR UPDATE" : ""),
                (rs, idx) -> Map.entry(
                        rs.getString("state_code") == null ? STAGE_DRAFT_CREATED : rs.getString("state_code"),
                        rs.getString("payload_json")),
                taskId);
        if (rows.isEmpty()) return null;
        var entry = rows.get(0);
        try {
            JsonNode node = json.readTree(entry.getValue());
            List<FileSpec> files = node.has("files") && node.get("files").isArray()
                    ? json.convertValue(node.get("files"), new TypeReference<List<FileSpec>>() {})
                    : Collections.emptyList();
            List<DetectionUploadDefectiveFile> defective = node.has("defectiveFiles") && node.get("defectiveFiles").isArray()
                    ? json.convertValue(node.get("defectiveFiles"), new TypeReference<List<DetectionUploadDefectiveFile>>() {})
                    : Collections.emptyList();
            Long expire = node.hasNonNull("expireEpochSeconds") ? node.get("expireEpochSeconds").asLong() : null;
            return new PipelineSnapshot(
                    entry.getKey(),
                    node.path("manifestSha256").asText(""),
                    files,
                    node.path("verifiedBytes").asLong(0L),
                    node.path("verifiedAt").asText(null),
                    expire,
                    node.path("lastError").asText(null),
                    defective
            );
        } catch (Exception ex) {
            log.warn("Failed to parse upload pipeline state for task {}: {}", taskId, ex.getMessage());
            return null;
        }
    }

    private ObjectNode baseNode(PipelineSnapshot existing, String manifestJson) {
        ObjectNode root = json.createObjectNode()
                .put("schemaVersion", 1)
                .put("manifestSha256", sha256(manifestJson))
                .put("verifiedBytes", existing == null ? 0L : existing.verifiedBytes());
        if (existing != null) {
            if (existing.expireEpochSeconds() != null) root.put("expireEpochSeconds", existing.expireEpochSeconds());
            if (existing.verifiedAt() != null) root.put("verifiedAt", existing.verifiedAt());
            if (existing.lastError() != null) root.put("lastError", existing.lastError());
            root.set("files", json.valueToTree(existing.files() == null ? List.of() : existing.files()));
            root.set("defectiveFiles", json.valueToTree(existing.defectiveFiles() == null ? List.of() : existing.defectiveFiles()));
        } else {
            root.set("files", json.createArrayNode());
            root.set("defectiveFiles", json.createArrayNode());
        }
        return root;
    }

    private void upsert(String taskId, String stageCode, ObjectNode payload) {
        jdbc.update("""
                INSERT INTO runtime_state(namespace, owner_id, scope_key, state_code, payload_version, payload_json, created_at, updated_at)
                VALUES('DETECTION_UPLOAD_PIPELINE', 0, ?, ?, 1, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                ON DUPLICATE KEY UPDATE
                    state_code = IF(state_code = 'COMPLETED' AND VALUES(state_code) <> 'COMPLETED', state_code, VALUES(state_code)),
                    payload_json = IF(state_code = 'COMPLETED' AND VALUES(state_code) <> 'COMPLETED', payload_json, VALUES(payload_json)),
                    revision = revision + 1,
                    updated_at = UTC_TIMESTAMP(6)
                """, taskId, stageCode, payload.toString());
    }
}
