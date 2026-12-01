package com.ruanzhu.doorhandle.module.detection.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.module.detection.entity.DetectionTask;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReportDirectoryNumberTest {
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

        var original = QualityReportService.beforeRenumbering(QualityReportService.beforeRenumbering(current, staff), device);
        assertEquals(4L, original.getVersion());
        assertEquals("DEV-0001", original.getDeviceName());
        assertEquals("DET-0001 已校验", original.getReviewRemark());
        assertEquals(2, original.getDefectCount());
        assertEquals(6L, current.getVersion());
        current.setReviewRemark("重新校验");
        assertNull(QualityReportService.beforeRenumbering(current, staff));
    }
}
