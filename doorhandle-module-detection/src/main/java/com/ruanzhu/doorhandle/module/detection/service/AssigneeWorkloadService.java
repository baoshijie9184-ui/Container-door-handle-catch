package com.ruanzhu.doorhandle.module.detection.service;

import com.ruanzhu.doorhandle.contracts.security.QualityAssigneeDirectory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class AssigneeWorkloadService {

    private final JdbcTemplate jdbc;

    public AssigneeWorkloadService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<Long, Integer> activeTaskCounts(List<QualityAssigneeDirectory.Option> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            return Map.of();
        }
        Map<Long, Integer> counts = new HashMap<>();
        Map<String, Long> userIdByUsername = new HashMap<>();
        Map<String, Long> userIdByStringId = new HashMap<>();
        for (QualityAssigneeDirectory.Option option : candidates) {
            if (option == null || option.userId() == null) {
                continue;
            }
            counts.put(option.userId(), 0);
            userIdByStringId.put(option.userId().toString(), option.userId());
            if (option.username() != null && !option.username().isBlank()) {
                userIdByUsername.put(option.username(), option.userId());
            }
        }
        if (counts.isEmpty()) {
            return Map.of();
        }

        List<Map<String, Object>> reviewRows = jdbc.queryForList("""
                SELECT assignee_user_id, assignee, COUNT(*) AS cnt
                FROM detection_task
                WHERE status IN ('COMPLETED', 'PARTIAL_FAILED')
                  AND COALESCE(review_status, 'PENDING') IN ('PENDING', 'REVIEWING')
                  AND (assignee_user_id IS NOT NULL OR (assignee IS NOT NULL AND assignee <> ''))
                GROUP BY assignee_user_id, assignee
                """);
        for (Map<String, Object> row : reviewRows) {
            Long uid = resolveTaskUserId(row.get("assignee_user_id"), row.get("assignee"), counts, userIdByUsername);
            if (uid != null) {
                counts.merge(uid, toInt(row.get("cnt")), Integer::sum);
            }
        }

        List<Map<String, Object>> unitRows = jdbc.queryForList("""
                SELECT u.strategy, u.assignee_user_id, COUNT(*) AS cnt
                FROM detection_work_unit u
                WHERE u.status IN ('ASSIGNED', 'PROCESSING')
                  AND u.assignee_user_id IS NOT NULL AND u.assignee_user_id <> ''
                  AND (u.strategy = 'OSS_FOLDER' OR NOT EXISTS (
                      SELECT 1 FROM detection_work_unit f
                      WHERE BINARY f.work_unit_id = BINARY u.batch_id AND f.strategy = 'OSS_FOLDER'
                  ))
                GROUP BY u.strategy, u.assignee_user_id
                """);
        for (Map<String, Object> row : unitRows) {
            String strategy = row.get("strategy") == null ? "" : row.get("strategy").toString();
            String assigneeRaw = row.get("assignee_user_id") == null ? "" : row.get("assignee_user_id").toString().trim();
            if (assigneeRaw.isEmpty()) {
                continue;
            }
            Long uid = "OSS_FOLDER".equals(strategy)
                    ? userIdByStringId.get(assigneeRaw)
                    : userIdByUsername.get(assigneeRaw);
            if (uid != null) {
                counts.merge(uid, toInt(row.get("cnt")), Integer::sum);
            }
        }

        return counts;
    }

    private static Long resolveTaskUserId(Object userIdObj, Object usernameObj,
                                          Map<Long, Integer> knownIds, Map<String, Long> userIdByUsername) {
        if (userIdObj instanceof Number number) {
            long uid = number.longValue();
            if (knownIds.containsKey(uid)) {
                return uid;
            }
        } else if (userIdObj != null) {
            try {
                long uid = Long.parseLong(userIdObj.toString().trim());
                if (knownIds.containsKey(uid)) {
                    return uid;
                }
            } catch (NumberFormatException ignored) {
                // fallback to username
            }
        }
        if (usernameObj != null) {
            return userIdByUsername.get(usernameObj.toString().trim());
        }
        return null;
    }

    private static int toInt(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value == null) {
            return 0;
        }
        try {
            return Integer.parseInt(value.toString().trim());
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }
}
