package com.ruanzhu.doorhandle.module.detection.service;

import java.util.Map;
import java.util.Set;

/**
 * Shared SQL and stage-key helpers for the 5 detection lifecycle stages:
 * READY (待初次检测) / DETECTING (初次检测中) / MODEL_DONE (初次检测完成) / VERIFYING (复检中) / DONE (复检完成).
 */
public final class DetectionTaskLifecyclePhases {
    public static final Set<String> RECORD_STAGES = Set.of("READY", "DETECTING", "MODEL_DONE", "VERIFYING", "DONE");
    private static final Map<String, String> LEGACY_STAGE_ALIASES = Map.of(
            "INITIAL_DONE", "MODEL_DONE",
            "REVIEWING", "VERIFYING",
            "REVIEWED", "DONE"
    );

    private DetectionTaskLifecyclePhases() {}

    public static String normalizeRecordStage(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String key = raw.trim().toUpperCase();
        String mapped = LEGACY_STAGE_ALIASES.getOrDefault(key, key);
        return RECORD_STAGES.contains(mapped) ? mapped : null;
    }

    public static String listPhaseSql(String alias) {
        validateAlias(alias);
        return """
            CASE WHEN %1$sstatus='FAILED' AND %1$sflow_status='RECHECK_REQUIRED' THEN 'FOLLOW_UP'
                 WHEN %1$sstatus IN ('COMPLETED','PARTIAL_FAILED') THEN CASE
                      WHEN %1$sflow_status IN ('RECHECK_REQUIRED','REWORK_REQUIRED','HOLD')
                           OR (%1$sflow_status='CONFIRMED' AND %1$sreview_conclusion='NEEDS_RECHECK') THEN 'FOLLOW_UP'
                      WHEN %1$sreview_status='PENDING' AND %1$sflow_status='REVIEWING' THEN 'VERIFYING'
                      WHEN %1$sreview_status='PENDING' AND %1$sflow_status='PENDING_REVIEW' THEN 'WAITING_CHECK'
                      WHEN %1$sreview_status='REVIEWED' OR %1$sreviewed_at IS NOT NULL THEN 'CHECKED'
                      WHEN %1$sflow_status='REVIEWING' THEN 'VERIFYING'
                      WHEN %1$sreview_status='PENDING' OR %1$sflow_status='PENDING_REVIEW' THEN 'WAITING_CHECK'
                      ELSE 'MODEL_DONE' END
                 WHEN %1$sstatus IN ('FAILED','CANCELLED','UPLOADING') THEN %1$sstatus
                 WHEN %1$sstatus IN ('READY','UPLOADED','PENDING') THEN 'READY'
                 ELSE 'DETECTING' END
            """.formatted(alias);
    }

    public static String boardListPhaseSql(String alias, boolean treatDispatchedReadyAsDetecting) {
        validateAlias(alias);
        if (!treatDispatchedReadyAsDetecting) {
            return listPhaseSql(alias);
        }
        return "CASE WHEN " + alias + "task_type='OSS_FOLDER' AND " + alias
                + "status IN ('READY','PENDING','UPLOADING') THEN 'DETECTING' ELSE (" + listPhaseSql(alias) + ") END";
    }

    public static String phaseFromListPhaseSql(String listPhaseExpr, boolean dispatchedChild) {
        String readyTarget = dispatchedChild ? "'DETECTING'" : "'READY'";
        return "CASE (" + listPhaseExpr + ") "
                + "WHEN 'WAITING_CHECK' THEN 'MODEL_DONE' WHEN 'FOLLOW_UP' THEN 'MODEL_DONE' "
                + "WHEN 'CHECKED' THEN 'DONE' WHEN 'UPLOADING' THEN " + readyTarget + " WHEN 'CANCELLED' THEN 'FAILED' "
                + "WHEN 'MODEL_DONE' THEN 'MODEL_DONE' WHEN 'VERIFYING' THEN 'VERIFYING' "
                + "WHEN 'READY' THEN " + readyTarget + " WHEN 'FAILED' THEN 'FAILED' ELSE 'DETECTING' END";
    }

    public static String boardPhaseSql(String alias, boolean treatDispatchedReadyAsDetecting) {
        return phaseFromListPhaseSql(boardListPhaseSql(alias, treatDispatchedReadyAsDetecting), false);
    }

    private static void validateAlias(String alias) {
        if (alias == null || !alias.matches("(?:[A-Za-z][A-Za-z0-9_]*\\.)?")) {
            throw new IllegalArgumentException("非法任务表别名");
        }
    }
}
