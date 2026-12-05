package com.ruanzhu.doorhandle.module.detection.service.detection;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.contracts.agent.*;
import com.ruanzhu.doorhandle.contracts.detection.CollectionCities;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.module.detection.mapper.DetectionTaskMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class DetectionCreationCityTest {
    @Test void bothRolesUseTheSameCityInPreviewsAndRecheckOldApprovals() {
        var tasks = mock(DetectionTaskMapper.class);
        var users = mock(BusinessUserDirectory.class);
        var models = mock(DetectionModelSelectionApi.class);
        var source = mock(WorkspaceDetectionImagesApi.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<WorkspaceDetectionImagesApi> files = mock(ObjectProvider.class);
        when(files.getIfAvailable()).thenReturn(source);
        var service = new DetectionCreationService(mock(JdbcTemplate.class), mock(PlatformTransactionManager.class),
                new ObjectMapper(), files, models, users, null, null, tasks, null, null, null);
        var model = new DetectionModelSelectionApi.Model(1, "门把手", "1", "1");
        when(models.select(1)).thenReturn(model);
        var file = new WorkspaceDetectionImagesApi.Image("id", "原图.jpg", "image/jpeg", 1L, "hash", "/preview");
        for (var role : AgentActor.Role.values()) {
            var actor = new AgentActor(role.ordinal()+1, role.name(), role);
            when(users.current(actor.userId(), actor.username())).thenReturn(
                    new BusinessUserDirectory.Identity(actor.userId(), actor.username(), actor.supervisor()));
            when(source.describe(actor, "session", List.of("id"))).thenReturn(List.of(file));
            var invalid = input("无效城市");
            assertThatThrownBy(() -> service.preview(actor, "session", invalid))
                    .isInstanceOf(IllegalArgumentException.class).hasMessage(CollectionCities.INVALID);
            var preview = service.preview(actor, "session", input("厦门"));
            assertThat(preview.capture().region()).isEqualTo("厦门市");
            assertThat(service.preview(actor, "session", input("厦门市"))).isEqualTo(preview);
            service.revalidate(actor, preview);
            var legacy = new DetectionCreationApi.Preview(preview.sessionId(), preview.images(), model,
                    preview.threshold(), invalid.capture(), preview.resourceVersion());
            assertThatThrownBy(() -> service.revalidate(actor, legacy))
                    .isInstanceOf(DetectionExecutionApi.ResourceChanged.class);
        }
    }

    private DetectionCreationApi.Request input(String city) {
        var capture = new DetectionCreationApi.Capture("2026-12-01", city, "COL-002", "CAM-001", "采集图片");
        return new DetectionCreationApi.Request(List.of("id"), 1, null, capture);
    }
}
