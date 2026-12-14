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

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

class DetectionTaskCompletedResultsTest {
    @Test
    void inspectorCompletedResultsBindAccountToBothRowsAndFolderDeduplication() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), DetectionTask.class);
        var fixture = new DetectionTaskServiceFixture();
        fixture.setUp();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("inspector-owned", "N/A",
                        List.of(new SimpleGrantedAuthority("ROLE_INSPECTOR"))));
        try {
            when(fixture.detectionTaskMapper.selectPage(any(), any())).thenAnswer(call -> {
                IPage<DetectionTask> page = call.getArgument(0);
                LambdaQueryWrapper<DetectionTask> wrapper = call.getArgument(1);
                assertThat(page.getCurrent()).isEqualTo(2);
                assertThat(page.getSize()).isEqualTo(5);
                assertThat(page.optimizeCountSql()).isFalse();
                assertThat(wrapper.getSqlSegment())
                        .contains("detection_task.task_type <> 'SINGLE'", "f.status IN ('COMPLETED','PARTIAL_FAILED')",
                                "a.source_batch_id=detection_task.task_id", "detection_task.created_by =", "f.created_by =",
                                "collector LIKE", "region IN", "original.owner_id=o.id",
                                "a.source_batch_id=o.task_id", "other_upload.id<>o.id", "COUNT(DISTINCT o.id)=1")
                        .doesNotContain(":scopeUsername", "inspector-owned");
                assertThat(wrapper.getParamNameValuePairs().values())
                        .contains("inspector-owned", "COMPLETED", "PARTIAL_FAILED", "%batch%", "batch", "%collector%", "青岛市", "青岛");
                page.setTotal(7);
                return page;
            });
            assertThatThrownBy(() -> fixture.service.listTasks(2, 5, "batch", null, "collector", null, "无效城市", false, true))
                    .isInstanceOf(BusinessException.class).hasMessage(com.ruanzhu.doorhandle.contracts.detection.CollectionCities.INVALID);
            var result = fixture.service.listTasks(2, 5, "batch", null, "collector", null, "青岛", false, true);
            assertThat(result).containsEntry("total", 7L);
        } finally {
            fixture.tearDown();
        }
    }
}
