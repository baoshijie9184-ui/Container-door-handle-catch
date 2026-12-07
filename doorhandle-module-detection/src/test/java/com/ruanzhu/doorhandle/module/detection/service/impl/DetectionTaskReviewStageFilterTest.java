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
        try {
            when(fixture.detectionTaskMapper.selectPage(any(), any())).thenAnswer(call -> {
                IPage<DetectionTask> page = call.getArgument(0);
                LambdaQueryWrapper<DetectionTask> wrapper = call.getArgument(1);
                capturedSql.add(wrapper.getSqlSegment());
                page.setTotal(0);
                return page;
            });

            fixture.service.listTasks(1, 10, null, null, null, null, null, false, false, "INITIAL_DONE");
            fixture.service.listTasks(1, 10, null, null, null, null, null, false, false, "REVIEWING");
            fixture.service.listTasks(1, 10, null, null, null, null, null, false, false, "REVIEWED");

            assertThat(capturedSql).hasSize(3);
            assertThat(capturedSql.get(0)).contains("status IN", "review_status", "flow_status");
            assertThat(capturedSql.get(1)).contains("flow_status =", "review_status");
            assertThat(capturedSql.get(2)).contains("review_status =");

            assertThatThrownBy(() -> fixture.service.listTasks(1, 10, null, null, null, null, null, false, false, "UNKNOWN_STAGE"))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("不支持的记录阶段筛选");
        } finally {
            fixture.tearDown();
        }
    }
}
