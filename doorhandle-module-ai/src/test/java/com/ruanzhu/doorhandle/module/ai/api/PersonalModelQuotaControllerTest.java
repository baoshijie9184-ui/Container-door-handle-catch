package com.ruanzhu.doorhandle.module.ai.api;

import com.ruanzhu.doorhandle.common.GlobalExceptionHandler;
import com.ruanzhu.doorhandle.module.ai.model.ModelQuotaAnalytics;
import com.ruanzhu.doorhandle.module.ai.model.PersonalModelQuotaService;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PersonalModelQuotaControllerTest {
    @Test
    void usageOnlyModeKeepsAnalyticsAndLogsWhileDisablingQuotaApplicationEndpoints() throws Exception {
        var service = mock(PersonalModelQuotaService.class);
        when(service.analytics("team", 30)).thenReturn(new ModelQuotaAnalytics(
                "team", LocalDate.of(2026, 11, 9), LocalDate.of(2026, 12, 8), List.of(), List.of(), List.of()));
        when(service.logs("team", 30, "all", null, "ALL", 1, 20))
                .thenReturn(new ModelQuotaAnalytics.LogPage(List.of(), 0L, 1, 20));

        var controller = new PersonalModelQuotaController(service);
        controller.setQuotaManagementEnabled(false);
        var http = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        http.perform(get("/api/agent/model-quotas/analytics").param("scope", "team").param("days", "30"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.scope").value("team"));

        http.perform(get("/api/agent/model-quotas/logs").param("scope", "team").param("days", "30"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(0));

        http.perform(get("/api/agent/model-quotas/mine"))
                .andExpect(jsonPath("$.code").value(404));
        http.perform(get("/api/agent/model-quotas/applications"))
                .andExpect(jsonPath("$.code").value(404));
        http.perform(post("/api/agent/model-quotas/applications")
                        .header("X-Budget-Action", "update")
                        .contentType("application/json")
                        .content("{\"modelId\":\"gemini:gemini-3.5-flash\",\"requestedTokens\":100,\"reason\":\"need\",\"requestId\":\"req-12345678\"}"))
                .andExpect(jsonPath("$.code").value(404));

        verify(service, never()).mine();
        verify(service, never()).applications(anyString(), any(), anyLong(), anyInt(), anyBoolean());
        verify(service, never()).apply(any());
    }
}
