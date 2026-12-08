package com.ruanzhu.doorhandle.module.detection.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.module.detection.entity.DetectionTask;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

class DetectionTaskReviewStageFilterTest {
    @Test
    void listTasksAppliesReviewStagePredicatesAndRejectsUnknownStage() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), DetectionTask.class);
        var fixture = new DetectionTaskServiceFixture();
        fixture.setUp();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("boss", "N/A",
                        List.of(new SimpleGrantedAuthority("ROLE_SUPERVISOR"))));
        List<String> capturedSql = new ArrayList<>();
        List<Object> capturedStageParams = new ArrayList<>();
        try {
            when(fixture.detectionTaskMapper.selectPage(any(), any())).thenAnswer(call -> {
                IPage<DetectionTask> page = call.getArgument(0);
                LambdaQueryWrapper<DetectionTask> wrapper = call.getArgument(1);
                assertThat(page.optimizeCountSql()).isFalse();
                capturedSql.add(wrapper.getSqlSegment());
                capturedStageParams.add(wrapper.getParamNameValuePairs().values().stream().findFirst().orElse(null));
                page.setTotal(0);
                return page;
            });

            fixture.service.listTasks(1, 5, null, null, null, null, null, false, false, "READY");
            fixture.service.listTasks(1, 5, null, null, null, null, null, false, false, "DETECTING");
            fixture.service.listTasks(1, 5, null, null, null, null, null, false, false, "MODEL_DONE");
            fixture.service.listTasks(1, 5, null, null, null, null, null, false, false, "VERIFYING");
            fixture.service.listTasks(1, 5, null, null, null, null, null, false, false, "DONE");
            fixture.service.listTasks(1, 5, null, null, null, null, null, false, false, "INITIAL_DONE");
            fixture.service.listTasks(1, 5, null, null, null, null, null, false, false, "REVIEWING");
            fixture.service.listTasks(1, 5, null, null, null, null, null, false, false, "REVIEWED");

            assertThat(capturedSql).hasSize(8);
            for (String sql : capturedSql) {
                assertThat(sql).contains(
                        "detection_task.task_type='OSS_FOLDER'",
                        "detection_task.status IN ('COMPLETED','PARTIAL_FAILED')",
                        "detection_task.review_status='REVIEWED'",
                        "WHEN 'WAITING_CHECK' THEN 'MODEL_DONE'",
                        "WHEN 'CHECKED' THEN 'DONE'");
            }
            assertThat(capturedStageParams).containsExactly(
                    "READY", "DETECTING", "MODEL_DONE", "VERIFYING", "DONE",
                    "MODEL_DONE", "VERIFYING", "DONE");

            assertThatThrownBy(() -> fixture.service.listTasks(1, 5, null, null, null, null, null, false, false, "UNKNOWN_STAGE"))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("不支持的记录阶段筛选");
        } finally {
            fixture.tearDown();
        }
    }
}
