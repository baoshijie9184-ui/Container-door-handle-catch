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

    @Test void providerReviewRejectsCoercedTokenCounts() {
        for (String input : List.of("1.5", "\"2\"", "true"))
            assertThrows(com.fasterxml.jackson.core.JsonProcessingException.class,
                    () -> new ObjectMapper().readValue("{\"input\":" + input + "}", ProviderBudgetService.Review.class));
    }

    @Test void modelPricingCatalogEstimatesFreshCachedAndOutputWithoutDoubleBilling() {
        // gemini-4-neon: input $1.25/M, output $10.00/M, cache read $0.125/M
        // totalInput=1_000_000, cached=800_000 -> fresh=200_000 ($0.25) + cache ($0.10) + output 100_000 ($1.00) = $1.350000
        var cost = ModelPricingCatalog.estimateUsd("gemini:gemini-4-neon", 1_000_000L, 100_000L, 800_000L).orElseThrow();
        assertEquals(0, cost.compareTo(new java.math.BigDecimal("1.35")));
        assertEquals("$1.3500", ModelPricingCatalog.formatUsd(cost));

        assertTrue(ModelPricingCatalog.estimateUsd("dashscope:qwen-plus", 10_000L, 1_000L, 2_000L).isPresent());
        assertTrue(ModelPricingCatalog.estimateUsd("kimi:kimi-k2", 10_000L, 1_000L, 0L).isPresent());
        assertTrue(ModelPricingCatalog.estimateUsd("custom:unpriced-local-model", 10_000L, 1_000L, 0L).isEmpty());
    }

    @Test void usageContainsOnlyTotalsAndPeriod() {
        var end = java.time.LocalDate.of(2026,12,8);
        var node = json.copy().findAndRegisterModules().valueToTree(new ModelUsageTotals("mine",end.minusDays(6),end,3,79));
        assertEquals(5, node.size());
        assertEquals(79, node.required("tokens").asLong());
        assertEquals(3, node.required("calls").asLong());
    }
}
