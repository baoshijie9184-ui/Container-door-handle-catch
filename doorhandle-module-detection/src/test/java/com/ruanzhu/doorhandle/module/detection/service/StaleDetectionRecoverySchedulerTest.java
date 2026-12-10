package com.ruanzhu.doorhandle.module.detection.service;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StaleDetectionRecoverySchedulerTest {

    @Test
    void recoversStaleTasksAndReconcilesWorkUnitsAndEvictsCaches() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        CacheManager cacheManager = mock(CacheManager.class);
        Cache taskCache = mock(Cache.class);
        Cache dashboardCache = mock(Cache.class);
        when(cacheManager.getCache("detection-task")).thenReturn(taskCache);
        when(cacheManager.getCache("dashboard")).thenReturn(dashboardCache);

        ZoneId zone = ZoneId.of("Asia/Shanghai");
        Instant fixedNow = Instant.parse("2026-12-10T09:00:00Z");
        Clock clock = Clock.fixed(fixedNow, zone);

        when(jdbc.update(contains("UPDATE detection_task"), any(Object[].class))).thenReturn(6);
        when(jdbc.update(contains("UPDATE detection_work_unit"), any(Object[].class))).thenReturn(8);

        var scheduler = new StaleDetectionRecoveryScheduler(jdbc, cacheManager, Duration.ofMinutes(30), clock);
        var result = scheduler.recoverStaleDetectingTasks();

        assertEquals(6, result.recoveredTasks());
        assertEquals(8, result.reconciledWorkUnits());

        ArgumentCaptor<Object> argCaptor = ArgumentCaptor.forClass(Object.class);
        verify(jdbc, times(1)).update(contains("UPDATE detection_task"), argCaptor.capture(), argCaptor.capture(), argCaptor.capture(), argCaptor.capture());

        LocalDateTime expectedNow = LocalDateTime.ofInstant(fixedNow, zone);
        var captured = argCaptor.getAllValues();
        assertEquals(StaleDetectionRecoveryScheduler.STALE_TIMEOUT_ERROR, captured.get(0));
        assertEquals(Timestamp.valueOf(expectedNow), captured.get(1));
        assertEquals(Timestamp.valueOf(expectedNow), captured.get(2));
        assertEquals(Timestamp.valueOf(expectedNow.minusMinutes(30)), captured.get(3));

        verify(taskCache).clear();
        verify(dashboardCache).clear();
    }

    @Test
    void skipsCacheEvictionWhenNothingRecovered() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        CacheManager cacheManager = mock(CacheManager.class);
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);

        var scheduler = new StaleDetectionRecoveryScheduler(jdbc, cacheManager, Duration.ofMinutes(30), Clock.systemUTC());
        var result = scheduler.recoverStaleDetectingTasks();

        assertEquals(0, result.recoveredTasks());
        assertEquals(0, result.reconciledWorkUnits());
        verify(cacheManager, never()).getCache(anyString());
    }
}
