package com.ruanzhu.doorhandle.contracts.detection;

import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory.Identity;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

/** Immutable V1 report evidence. The hash covers the full original source, not just display fields. */
public interface ReportInspectionV1 {
    record Snapshot(
            String taskId,
            String dispatchId,
            Integer modelId,
            String modelVersion,
            BigDecimal threshold,
            String status,
            Integer totalImages,
            Integer processedImages,
            Integer successfulImages,
            Integer failedImages,
            Integer defectCount,
            String reviewStatus,
            String reviewConclusion,
            String reviewer,
            LocalDateTime reviewedAt,
            Integer confirmedDefectCount,
            Integer falsePositiveCount,
            String flowStatus,
            String dispositionStatus,
            String dispositionAction,
            Boolean recheckRequired,
            LocalDateTime finishedAt,
            String sourceSha256, List<String> previousDigests) {
        public Snapshot { previousDigests = List.copyOf(previousDigests); }
    }

    record Candidate(String reportId, String taskId) {}
    Snapshot snapshot(Identity actor, String taskId, boolean forUpdate, String ownedReportId);
    boolean canRead(AgentActor actor, String taskId);
    Set<String> matchingReports(Identity actor, List<Candidate> candidates, String number, String relatedTaskId);
    String stageNumber(String taskId, String dispatch, String finished);
    String metadataKey(String taskId, boolean initial);
}
