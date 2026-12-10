package com.ruanzhu.doorhandle.module.detection.controller;

import com.ruanzhu.doorhandle.contracts.security.QualityAssigneeDirectory;
import com.ruanzhu.doorhandle.module.detection.service.AssigneeWorkloadService;
import com.ruanzhu.doorhandle.module.detection.service.IndependentVerification;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AssigneeWorkloadRecommendationTest {

    @Test
    void excludesInitialDetectorAndSortsByWorkloadAscendingWithRecommendedFlag() {
        QualityAssigneeDirectory directory = mock(QualityAssigneeDirectory.class);
        IndependentVerification verification = mock(IndependentVerification.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        String rev = "a".repeat(64);

        var detector = new QualityAssigneeDirectory.Option("DET-001", 28L, rev, "DET-001", "王一", "检测部一组");
        var busy = new QualityAssigneeDirectory.Option("DET-002", 29L, rev, "DET-002", "李二", "检测部一组");
        var idle = new QualityAssigneeDirectory.Option("DET-003", 30L, rev, "DET-003", "张三", "检测部二组");
        var medium = new QualityAssigneeDirectory.Option("DET-004", 31L, rev, "DET-004", "赵四", "检测部二组");

        when(verification.detector("det_task_1")).thenReturn(28L);
        when(directory.search("")).thenReturn(List.of(detector, busy, idle, medium));
        when(jdbc.queryForList(anyString())).thenReturn(
                List.of(
                        Map.of("assignee_user_id", 29L, "assignee", "DET-002", "cnt", 4),
                        Map.of("assignee_user_id", 31L, "assignee", "DET-004", "cnt", 1)
                ),
                List.of(
                        Map.of("strategy", "OSS_FOLDER", "assignee_user_id", "29", "cnt", 2),
                        Map.of("strategy", "UNDETECTED_ONLY", "assignee_user_id", "DET-004", "cnt", 1)
                )
        );

        var controller = new DetectionRuntimeController(null, directory, verification, new AssigneeWorkloadService(jdbc));
        var response = controller.assignees("", "det_task_1", false);
        var options = response.getBody().getData();

        assertEquals(3, options.size());
        assertTrue(options.stream().noneMatch(o -> "DET-001".equals(o.username())));

        assertEquals("DET-003", options.get(0).username());
        assertEquals(0, options.get(0).activeTaskCount());
        assertTrue(options.get(0).recommended());

        assertEquals("DET-004", options.get(1).username());
        assertEquals(2, options.get(1).activeTaskCount());
        assertFalse(options.get(1).recommended());

        assertEquals("DET-002", options.get(2).username());
        assertEquals(6, options.get(2).activeTaskCount());
        assertFalse(options.get(2).recommended());
    }
}
