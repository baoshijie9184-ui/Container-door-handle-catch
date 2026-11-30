package com.ruanzhu.doorhandle.module.detection.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.module.detection.entity.DetectionTask;
import com.ruanzhu.doorhandle.module.detection.mapper.DetectionTaskMapper;
import com.ruanzhu.doorhandle.module.detection.security.DetectionTaskAccessPolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import com.ruanzhu.doorhandle.module.detection.service.detection.UploadFolders;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.List;

@Service
@RequiredArgsConstructor
public class OssPreviewAuthorizationService {

    private static final String ALLOWED_PREFIX = "detection/";

    private final DetectionTaskMapper detectionTaskMapper;
    private final ObjectMapper objectMapper;
    private final DetectionTaskAccessPolicy accessPolicy;

    private final JdbcTemplate jdbc;

    /** Saved links may still carry the former physical key. Always authorize the resolved object. */
    public String resolveKey(String key) {
        if (key==null || !key.matches("CDHC/(主管|员工)/(上传图片|检测图片|质检图片)/.+")) return key;
        var matches=jdbc.queryForList("""
                SELECT payload_json->>'$.target' FROM runtime_state WHERE namespace='OSS_KEY_ALIAS'
                  AND owner_id=0 AND scope_key=SHA2(?,256) AND BINARY (payload_json->>'$.source')=BINARY ?
                """,String.class,key,key);
        return matches.isEmpty()?key:matches.get(0);
    }

    public void authorize(String key, Authentication authentication) {
        if (!StringUtils.hasText(key) || !(key.startsWith(ALLOWED_PREFIX) || key.startsWith("CDHC/"))) {
            throw denied();
        }
        accessPolicy.assertAuthenticated(authentication);
        LambdaQueryWrapper<DetectionTask> query = new LambdaQueryWrapper<>();
        accessPolicy.applyScope(query, authentication);
        String uploadPrefix = null;
        if (key.endsWith("/metadata.json")) {
            String prefix = key.substring(0,key.length()-"metadata.json".length())+"images/";
            if (UploadFolders.isImagePrefix(prefix)) uploadPrefix = prefix;
        }
        final String source = uploadPrefix;
        query.and(candidate -> candidate
                .eq(source != null, DetectionTask::getSourceOssPrefix, source)
                .or().eq(DetectionTask::getResultJsonOssKey, key)
                .or()
                .like(DetectionTask::getOriginalImageKeysJson, key)
                .or()
                .like(DetectionTask::getPreviewImageKeysJson, key)
                .or().like(DetectionTask::getReviewAnnotationsJson, key));

        DetectionTask referencedTask = detectionTaskMapper.selectList(query).stream()
                .filter(task -> accessPolicy.canAccess(task, authentication))
                .filter(task -> references(task, key))
                .findFirst()
                .orElseThrow(this::denied);
        accessPolicy.assertCanAccess(referencedTask, authentication);
    }

    private boolean references(DetectionTask task, String key) {
        return (UploadFolders.isImagePrefix(task.getSourceOssPrefix()) && key.equals(UploadFolders.metadataKey(task.getSourceOssPrefix())))
                || key.equals(task.getResultJsonOssKey())
                || readKeys(task.getOriginalImageKeysJson()).contains(key)
                || readKeys(task.getPreviewImageKeysJson()).contains(key) || archiveReferences(task.getReviewAnnotationsJson(), key);
    }

    private boolean archiveReferences(String value, String key) {
        if (value == null) return false;
        try {
            var archive = objectMapper.readTree(value).path("archive");
            if (key.equals(archive.path("metadataKey").asText())) return true;
            for (var image : archive.path("imageKeys")) if (key.equals(image.asText())) return true;
        } catch (Exception ignored) { }
        return false;
    }

    private List<String> readKeys(String json) {
        if (!StringUtils.hasText(json)) {
            return Collections.emptyList();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() { });
        } catch (Exception ignored) {
            return Collections.emptyList();
        }
    }

    private BusinessException denied() {
        return new BusinessException(403, "无权访问该资源");
    }
}
