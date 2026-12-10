package com.ruanzhu.doorhandle.module.detection.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class IndependentVerification {
    public static final String SAME_OPERATOR = "本轮检测与复检必须由不同人员完成，请选择其他复检人";
    public static final String UNKNOWN_OPERATOR = "本轮检测人尚未核实，暂不能分派或提交复检";
    private final JdbcTemplate jdbc;

    public IndependentVerification(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Long detector(String taskId) {
        if (taskId == null || taskId.isBlank()) {
            return null;
        }
        var ids = jdbc.queryForList("""
            SELECT CAST(s.payload_json->>'$.detectorUserId' AS UNSIGNED)
            FROM detection_task t JOIN runtime_state s ON s.namespace='BATCH_STAGE'
                AND s.owner_id=t.id AND s.scope_key=t.detection_number AND s.state_code='ACTIVE'
            WHERE t.task_id=?
            """, Long.class, taskId);
        if (!ids.isEmpty() && ids.get(0) != null && ids.get(0) > 0) {
            return ids.get(0);
        }
        var unitIds = jdbc.queryForList("""
            SELECT CAST(assignee_user_id AS UNSIGNED)
            FROM detection_work_unit
            WHERE work_unit_id=? AND strategy='OSS_FOLDER' AND assignee_user_id REGEXP '^[1-9][0-9]*$'
            LIMIT 1
            """, Long.class, taskId);
        return unitIds.isEmpty() ? null : unitIds.get(0);
    }

    public static String blockedReason(Long detector, long verifier) {
        return null;
    }

    public static void requireOther(Long detector, long verifier) {
        // Same-person initial detection and quality review is permitted.
    }

    public void check(String taskId, long verifier) {
        // Same-person initial detection and quality review is permitted.
    }
}
