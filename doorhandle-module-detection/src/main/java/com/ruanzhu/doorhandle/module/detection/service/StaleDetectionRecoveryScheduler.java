package com.ruanzhu.doorhandle.module.detection.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;

@Component
@ConditionalOnProperty(prefix = "detection.recovery", name = "enabled", havingValue = "true", matchIfMissing = true)
public class StaleDetectionRecoveryScheduler {

    public static final String STALE_TIMEOUT_ERROR = "检测任务执行超时未收到工作节点心跳，系统已自动回收，可重新发起检测";

    private static final Logger log = LoggerFactory.getLogger(StaleDetectionRecoveryScheduler.class);

    public record RecoveryResult(int recoveredTasks, int reconciledWorkUnits) {}

    private final JdbcTemplate jdbc;
    private final CacheManager cacheManager;
    private final Duration staleTimeout;
    private final Clock clock;

    @Autowired
    public StaleDetectionRecoveryScheduler(
            JdbcTemplate jdbc,
            @Autowired(required = false) CacheManager cacheManager,
            @Value("${detection.recovery.stale-detecting-timeout:30m}") Duration staleTimeout) {
        this(jdbc, cacheManager, staleTimeout, Clock.systemDefaultZone());
    }

    StaleDetectionRecoveryScheduler(JdbcTemplate jdbc, CacheManager cacheManager, Duration staleTimeout, Clock clock) {
        this.jdbc = jdbc;
        this.cacheManager = cacheManager;
        this.staleTimeout = (staleTimeout == null || staleTimeout.isNegative() || staleTimeout.isZero())
                ? Duration.ofMinutes(30)
                : staleTimeout;
        this.clock = clock == null ? Clock.systemDefaultZone() : clock;
    }

    @Scheduled(
            initialDelayString = "${detection.recovery.initial-delay-ms:15000}",
            fixedDelayString = "${detection.recovery.poll-interval-ms:60000}")
    public void scheduledRecover() {
        try {
            recoverStaleDetectingTasks();
        } catch (Exception ex) {
            log.warn("自动回收超时检测任务执行失败: {}", ex.getMessage(), ex);
        }
    }

    public RecoveryResult recoverStaleDetectingTasks() {
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime cutoff = now.minus(staleTimeout);
        Timestamp nowTs = Timestamp.valueOf(now);
        Timestamp cutoffTs = Timestamp.valueOf(cutoff);

        int recoveredTasks = jdbc.update("""
                UPDATE detection_task
                SET status = 'FAILED',
                    stage = 'FAILED',
                    flow_status = CASE WHEN recheck_required = 1 THEN 'RECHECK_REQUIRED' ELSE 'FAILED' END,
                    error_message = COALESCE(NULLIF(TRIM(error_message), ''), ?),
                    finished_at = COALESCE(finished_at, ?),
                    updated_at = ?
                WHERE status = 'DETECTING'
                  AND updated_at < ?
                """, STALE_TIMEOUT_ERROR, nowTs, nowTs, cutoffTs);

        int reconciledWorkUnits = jdbc.update("""
                UPDATE detection_work_unit u
                JOIN detection_task t
                  ON (BINARY t.task_id = BINARY u.work_unit_id OR BINARY t.task_id = BINARY u.batch_id)
                SET u.status = CASE WHEN t.status IN ('COMPLETED', 'PARTIAL_FAILED') THEN 'COMPLETED' ELSE 'FAILED' END,
                    u.completed_at = COALESCE(u.completed_at, t.finished_at, ?),
                    u.updated_at = ?,
                    u.version = u.version + 1
                WHERE u.status = 'PROCESSING'
                  AND t.status IN ('COMPLETED', 'PARTIAL_FAILED', 'FAILED', 'CANCELLED')
                """, nowTs, nowTs);

        if (recoveredTasks > 0 || reconciledWorkUnits > 0) {
            evictCaches();
            log.warn("自动回收超时检测任务完成: recoveredTasks={}, reconciledWorkUnits={}, cutoff={}",
                    recoveredTasks, reconciledWorkUnits, cutoff);
        }
        return new RecoveryResult(recoveredTasks, reconciledWorkUnits);
    }

    private void evictCaches() {
        if (cacheManager == null) {
            return;
        }
        for (String name : new String[]{"detection-task", "dashboard"}) {
            Cache cache = cacheManager.getCache(name);
            if (cache != null) {
                cache.clear();
            }
        }
    }
}
