package com.ruanzhu.doorhandle.module.detection.service;

import com.ruanzhu.doorhandle.common.BusinessException;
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
        var ids = jdbc.queryForList("""
            SELECT CAST(s.payload_json->>'$.detectorUserId' AS UNSIGNED)
            FROM detection_task t JOIN runtime_state s ON s.namespace='BATCH_STAGE'
                AND s.owner_id=t.id AND s.scope_key=t.detection_number AND s.state_code='ACTIVE'
            WHERE t.task_id=?
            """, Long.class, taskId);
        return ids.isEmpty() ? null : ids.get(0);
    }

    public static String blockedReason(Long detector, long verifier) {
        if (detector == null || detector <= 0) return UNKNOWN_OPERATOR;
        return detector == verifier ? SAME_OPERATOR : null;
    }

    public static void requireOther(Long detector, long verifier) {
        String reason = blockedReason(detector, verifier);
        if (reason != null) throw new BusinessException(detector == null || detector <= 0 ? 409 : 403, reason);
    }

    public void check(String taskId, long verifier) {
        requireOther(detector(taskId), verifier);
    }
}
