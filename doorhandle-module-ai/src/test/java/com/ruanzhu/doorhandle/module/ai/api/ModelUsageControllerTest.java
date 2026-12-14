package com.ruanzhu.doorhandle.module.ai.api;

import com.ruanzhu.doorhandle.module.ai.model.ModelUsageTotals;
import com.ruanzhu.doorhandle.module.ai.model.ModelUsageService;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ModelUsageControllerTest {
    @Test
    void onlyAggregateUsageIsExposed() throws Exception {
        var service = mock(ModelUsageService.class);
        when(service.analytics("team", 30)).thenReturn(new ModelUsageTotals(
                "team", LocalDate.of(2026, 11, 9), LocalDate.of(2026, 12, 8), 2, 35));
        var controller = new ModelUsageController(service);
        var http = MockMvcBuilders.standaloneSetup(controller)
                .build();

        http.perform(get("/api/agent/model-usage/analytics").param("scope", "team").param("days", "30"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(header().string("Cache-Control", "private, no-store"))
                .andExpect(jsonPath("$.data.scope").value("team"))
                .andExpect(jsonPath("$.data.calls").value(2))
                .andExpect(jsonPath("$.data.tokens").value(35))
                .andExpect(jsonPath("$.data.usage").doesNotExist())
                .andExpect(jsonPath("$.data.requests").doesNotExist())
                .andExpect(jsonPath("$.data.allocations").doesNotExist());
        http.perform(get("/api/agent/model-quotas/analytics")).andExpect(status().isNotFound());
        for (String path : new String[]{"mine", "logs", "applications"})
            http.perform(get("/api/agent/model-usage/" + path)).andExpect(status().isNotFound());
        for (String path : new String[]{"applications", "applications/id/decision", "applications/id/cancel"})
            http.perform(post("/api/agent/model-usage/" + path)).andExpect(status().isNotFound());
        for (String path : new String[]{"provider-budgets", "model-budgets"}) {
            http.perform(get("/api/agent/" + path)).andExpect(status().isNotFound());
            http.perform(put("/api/agent/" + path)).andExpect(status().isNotFound());
            http.perform(post("/api/agent/" + path + "/observations")).andExpect(status().isNotFound());
        }
        verify(service).analytics("team", 30);
        verifyNoMoreInteractions(service);
    }
}
