package com.ruanzhu.doorhandle.module.device.service;

import com.ruanzhu.doorhandle.contracts.detection.CollectionCities;
import com.ruanzhu.doorhandle.contracts.detection.CollectionUploadRegister;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.agent.TaskNumbers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The owning SC stage represents one folder, including when several later tasks use it. */
@Repository
public class CollectionDispatchUploads implements CollectionUploadRegister {
    private final JdbcTemplate db;

    public CollectionDispatchUploads(JdbcTemplate db) {
        this.db = db;
    }

    public Map<String, Map<String, Object>> records() {
        var records = db.queryForList("""
                SELECT s.payload_json->>'$.collectionNumber' AS dispatchId,
                       s.scope_key AS reservedUploadNumber,
                       CASE WHEN s.payload_json->>'$.collectionUploaded'='true' THEN s.scope_key END AS uploadNumber,
                       t.total_images AS imageCount, t.region AS city,
                       e.employee_number AS employeeNumber, COALESCE(org.name, e.department) AS department,
                       COALESCE(e.name, NULLIF(NULLIF(t.collector,'unknown-collector'),'原采集人未提供')) AS employeeName,
                       t.device_name AS deviceCode, d.model_name AS modelName, d.station_code AS stationCode,
                       DATE_FORMAT(DATE_SUB(t.created_at, INTERVAL 8 HOUR),'%Y-%m-%dT%H:%i:%sZ') AS createdAt
                  FROM runtime_state s
                  JOIN detection_task t ON t.id=s.owner_id AND BINARY t.upload_number=BINARY s.scope_key
                  LEFT JOIN employee e ON e.employee_number=t.collector
                  LEFT JOIN organization_department org ON org.id=e.department_id
                  LEFT JOIN device_management d ON d.device_code=t.device_name
                 WHERE s.namespace='BATCH_STAGE' AND s.state_code='ACTIVE' AND s.scope_key LIKE 'SC-%'
                   AND t.task_type IN ('BATCH','BATCH_DIRECT')
                """);
        Map<String, Map<String, Object>> byNumber = new LinkedHashMap<>();
        for (var record : records) {
            String number = TaskNumbers.collectionForUpload((String) record.remove("reservedUploadNumber"));
            if (!number.equals(record.get("dispatchId")) || byNumber.put(number, record) != null)
                throw new IllegalStateException("采集编号与上传台账不一致");
            record.put("city", CollectionCities.canonical((String) record.get("city")));
            record.put("source", "UPLOAD_REGISTER");
            record.put("taskType", "COLLECTION");
            record.put("title", "图片采集");
            record.put("status", record.get("uploadNumber") == null ? "IN_PROGRESS" : "COMPLETED");
            if (record.get("uploadNumber") != null) {
                record.put("completedAt", record.get("createdAt"));
            }
        }
        return byNumber;
    }

    public List<Map<String, Object>> awaitingUpload() {
        return db.queryForList("""
                SELECT f.scope_key AS collectionNumber, f.payload_json->>'$.employeeNumber' AS collector,
                       f.payload_json->>'$.employeeName' AS collectorName, f.payload_json->>'$.deviceCode' AS deviceCode,
                       f.payload_json->>'$.title' AS title, f.payload_json->>'$.portLocation' AS captureLocation,
                       f.payload_json->>'$.city' AS city,
                       NULLIF(NULLIF(f.payload_json->>'$.createdAt', ''), 'null') AS createdAt,
                       COALESCE(
                           NULLIF(NULLIF(f.payload_json->>'$.completedAt', ''), 'null'),
                           NULLIF(NULLIF(f.payload_json->>'$.updatedAt', ''), 'null'),
                           NULLIF(NULLIF(f.payload_json->>'$.createdAt', ''), 'null'),
                           DATE_FORMAT(f.updated_at, '%Y-%m-%dT%H:%i:%sZ')
                       ) AS completedAt
                FROM runtime_state f
                WHERE f.namespace='FIELD_DISPATCH_TASK' AND f.state_code='COMPLETED'
                  AND f.payload_json->>'$.taskType'='COLLECTION'
                  AND NOT EXISTS (SELECT 1 FROM runtime_state s
                                  WHERE s.batch_stage_number=CONCAT('SC',SUBSTRING(f.scope_key,3)))
                ORDER BY f.updated_at DESC,f.scope_key DESC
                """);
    }

    /** Called within batch creation. Keep the manual order locked until its SC is registered. */
    private List<Map<String, Object>> lockCollection(String number) {
        // A namespace range lock also blocks the winning transaction's stage insert.
        // Resolve the owner first, then re-read the current order under its full primary key.
        var owners = db.queryForList("""
                SELECT owner_id FROM runtime_state WHERE namespace='FIELD_DISPATCH_TASK'
                  AND scope_key=? AND payload_json->>'$.taskType'='COLLECTION'
                """, Long.class, number);
        if (owners.size() != 1) return List.of();
        return db.queryForList("""
                SELECT owner_id, state_code, payload_json->>'$.city' AS city, payload_json->>'$.employeeNumber' AS employeeNumber,
                       payload_json->>'$.employeeName' AS employeeName, payload_json->>'$.deviceCode' AS deviceCode
                FROM runtime_state WHERE namespace='FIELD_DISPATCH_TASK' AND owner_id=? AND scope_key=?
                  AND payload_json->>'$.taskType'='COLLECTION' FOR UPDATE
                """, owners.get(0), number);
    }

    @Override
    public String claim(String collection, String collector, String device, String city) {
        String upload = TaskNumbers.uploadForCollection(collection);
        if (upload == null) throw new BusinessException(400, "请输入有效的采集派单编号，例如 CJ-001");
        var rows = lockCollection(TaskNumbers.collectionForUpload(upload));
        if (rows.size() != 1) throw new BusinessException(404, "采集派单不存在或已随批次登记");
        var order = rows.get(0);
        if ("CANCELLED".equals(order.get("state_code"))) throw new BusinessException(409, "采集派单已取消");
        if (!"COMPLETED".equals(order.get("state_code"))) throw new BusinessException(409, "请先完成采集，再交接硬盘图片");
        if (!device.equals(order.get("deviceCode")) ||
                !(collector.equals(order.get("employeeNumber")) || collector.equals(order.get("employeeName"))))
            throw new BusinessException(409, "采集员或设备与派单不符，请核对采集资料");
        if (registered(upload)) throw new BusinessException(409, "派单已关联上传批次，请在原批次中续传或查看记录");
        String canonicalCity = CollectionCities.canonical(city);
        if (canonicalCity == null) throw new BusinessException(400, CollectionCities.INVALID);
        if (order.get("city") == null) {
            db.update("""
                    UPDATE runtime_state SET payload_json=JSON_SET(payload_json, '$.city', ?), revision=revision+1
                    WHERE namespace='FIELD_DISPATCH_TASK' AND owner_id=? AND scope_key=?
                    """, canonicalCity, order.get("owner_id"), TaskNumbers.collectionForUpload(upload));
        } else if (!canonicalCity.equals(CollectionCities.canonical(order.get("city").toString()))) {
            throw new BusinessException(409, "采集城市与派单不符，请核对采集资料");
        }
        return upload;
    }

    @Override
    public void verifyClaimedDraft(String collection, String upload, String collector, String device, String city) {
        String expectedUpload = TaskNumbers.uploadForCollection(collection);
        if (expectedUpload == null || !expectedUpload.equals(upload)) {
            throw new BusinessException(400, "采集派单编号与当前上传草稿不匹配");
        }
        var rows = lockCollection(TaskNumbers.collectionForUpload(expectedUpload));
        if (rows.size() != 1) throw new BusinessException(404, "采集派单不存在");
        var order = rows.get(0);
        if ("CANCELLED".equals(order.get("state_code"))) throw new BusinessException(409, "采集派单已取消");
        if (!"COMPLETED".equals(order.get("state_code"))) throw new BusinessException(409, "请先完成采集，再交接硬盘图片");
        if (!device.equals(order.get("deviceCode")) ||
                !(collector.equals(order.get("employeeNumber")) || collector.equals(order.get("employeeName")))) {
            throw new BusinessException(409, "采集员或设备与派单不符，请核对采集资料");
        }
        String canonicalCity = CollectionCities.canonical(city);
        if (canonicalCity == null) throw new BusinessException(400, CollectionCities.INVALID);
        if (order.get("city") != null && !canonicalCity.equals(CollectionCities.canonical(order.get("city").toString()))) {
            throw new BusinessException(409, "采集城市与派单不符，请核对采集资料");
        }
    }

    public boolean registered(String upload) {
        return !db.queryForList("""
                SELECT owner_id FROM runtime_state WHERE namespace='BATCH_STAGE' AND batch_stage_number=?
                FOR UPDATE
                """, Long.class, upload).isEmpty();
    }

    /** Call only after the entire manifest has been verified or the trusted transfer has finished. */
    @Override
    public void complete(long taskId, String upload) {
        db.update("""
                UPDATE runtime_state SET payload_json=JSON_SET(payload_json,'$.collectionUploaded',CAST('true' AS JSON)),
                       revision=revision+1,updated_at=UTC_TIMESTAMP(6)
                 WHERE namespace='BATCH_STAGE' AND owner_id=? AND scope_key=?
                   AND NOT (payload_json->>'$.collectionUploaded' <=> 'true')
                """, taskId, upload);
    }
}
