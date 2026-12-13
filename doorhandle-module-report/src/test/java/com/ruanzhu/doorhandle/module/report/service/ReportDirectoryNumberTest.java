package com.ruanzhu.doorhandle.module.report.service;

import com.ruanzhu.doorhandle.module.detection.api.ReportInspectionAdapter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.module.detection.entity.DetectionTask;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReportDirectoryNumberTest {
    @Test void importedReportNumbersAreRecognizedForHistoricalDetail() {
        for (String id : java.util.List.of("qr-seed2611-015", "qr-mi-2-1", "RPT-DET_SUP_20261126_05", "RPT-DET_FOLDER_S1_ST5_CHECKED"))
            assertTrue(QualityReportService.readableReportId(id));
        for (String id : java.util.List.of("RPT-DET_FOLDER", "qr-mi-2-1/next", "EMP-0001", "not-a-report"))
            assertFalse(QualityReportService.readableReportId(id));
    }

    @Test void directoryMigrationCanVerifyTheOriginalReportOnlyForTheUnchangedTask() throws Exception {
        var json = new ObjectMapper();
        var device = json.readTree("""
            {"before":{"version":4,"deviceName":"DEV-0001"},"after":{"version":5,"deviceName":"CAM-001"}}
            """);
        var staff = json.readTree("""
            {"before":{"version":5,"reviewRemark":"DET-0001 已校验"},"after":{"version":6,"reviewRemark":"DET-001 已校验"}}
            """);
        var current = new DetectionTask();
        current.setVersion(6L);
        current.setDeviceName("CAM-001");
        current.setReviewRemark("DET-001 已校验");
        current.setDefectCount(2);

        var original = ReportInspectionAdapter.beforeRenumbering(ReportInspectionAdapter.beforeRenumbering(current, staff), device);
        assertEquals(4L, original.getVersion());
        assertEquals("DEV-0001", original.getDeviceName());
        assertEquals("DET-0001 已校验", original.getReviewRemark());
        assertEquals(2, original.getDefectCount());
        assertEquals(6L, current.getVersion());
        current.setReviewRemark("重新校验");
        assertNull(ReportInspectionAdapter.beforeRenumbering(current, staff));
    }
}
