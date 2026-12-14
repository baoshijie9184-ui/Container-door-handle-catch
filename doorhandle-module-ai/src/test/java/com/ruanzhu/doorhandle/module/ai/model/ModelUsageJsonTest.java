package com.ruanzhu.doorhandle.module.ai.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ModelUsageJsonTest {
    private final ObjectMapper json = new ObjectMapper()
            .setSerializationInclusion(JsonInclude.Include.NON_NULL)
            .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES);

    @Test void analyticsRejectsForeignScopesAndUnboundedDateRangesBeforeReadingLedgers() {
        var jdbc = mock(JdbcTemplate.class);
        var users = mock(BusinessUserDirectory.class);
        var actor = new BusinessUserDirectory.Identity(9, "DET-001", false);
        when(users.authenticated()).thenReturn(actor);
        when(users.current(actor.userId(),actor.username())).thenReturn(actor);
        var service = new ModelUsageService(jdbc, users);
        for (String scope : List.of("team", "employee:10"))
            assertThrows(com.ruanzhu.doorhandle.common.BusinessException.class, () -> service.analytics(scope, 7));
        assertThrows(com.ruanzhu.doorhandle.common.BusinessException.class, () -> service.analytics("mine", 60));
        verifyNoInteractions(jdbc);
    }

    @Test void usageContainsOnlyTotalsAndPeriod() {
        var end = java.time.LocalDate.of(2026,12,8);
        var node = json.copy().findAndRegisterModules().valueToTree(new ModelUsageTotals("mine",end.minusDays(6),end,3,79));
        assertEquals(5, node.size());
        assertEquals(79, node.required("tokens").asLong());
        assertEquals(3, node.required("calls").asLong());
    }
}
