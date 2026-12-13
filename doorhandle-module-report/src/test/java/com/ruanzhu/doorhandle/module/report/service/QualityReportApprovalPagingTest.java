package com.ruanzhu.doorhandle.module.report.service;

import com.ruanzhu.doorhandle.contracts.detection.InspectionTerms;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.contracts.detection.ReportInspectionV1;
import com.ruanzhu.doorhandle.module.report.repository.QualityReportRepository;
import java.util.Set;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class QualityReportApprovalPagingTest {
    @Test void reportsAndReviewStationsUseTheCurrentNames() {
        assertEquals("抽检检测报告", InspectionTerms.reportTitle("抽检质检报告"));
        assertEquals("人工复检", InspectionTerms.reviewStation("人工校验"));
        assertEquals("门把手复检", InspectionTerms.reviewStation("门把手校验"));
        assertEquals("甲板一线", InspectionTerms.reviewStation("甲板一线"));
    }

    @Test void approvalQueueIncludesSelfBeforePagingAndUsesSameFilterForCount() {
        var actor = new BusinessUserDirectory.Identity(9, "supervisor", true);
        var repository = mock(QualityReportRepository.class);
        when(repository.jdbc()).thenReturn(mock(JdbcTemplate.class));
        var inspections = mock(ReportInspectionV1.class);
        var service = new QualityReportService(repository, inspections,
                (id, username) -> new BusinessUserDirectory.Identity(id, username, id == 9),
                new ObjectMapper());
        var where = "(r.owner_user_id=:owner OR r.status<>'DRAFT') AND r.status=:status";
        Map<String, Object> filters = Map.of("owner", 9L, "username", "supervisor", "status", "SUBMITTED");
        var refs = java.util.stream.IntStream.range(0,8).mapToObj(i ->
                new QualityReportRepository.Reference(10-i, new ReportInspectionV1.Candidate("r"+i,"t"+i))).toList();
        when(repository.candidates(where, filters, Long.MAX_VALUE)).thenReturn(refs);
        when(inspections.matchingReports(eq(actor),anyList(),isNull(),isNull()))
                .thenReturn(Set.of("r0","r2","r3","r4","r5","r6","r7"));
        assertEquals(7L, service.list(actor, 1, 5, null, null, true).get("total"));
        verify(repository).selected(where, filters, List.of("r0","r2","r3","r4","r5"));
        assertThrows(SecurityException.class, () -> service.list(
                new BusinessUserDirectory.Identity(7, "inspector", false), 1, 5, null, null, true));
    }
}
