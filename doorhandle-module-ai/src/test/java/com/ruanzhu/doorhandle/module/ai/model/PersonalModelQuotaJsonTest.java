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

class PersonalModelQuotaJsonTest {
    private final ObjectMapper json = new ObjectMapper()
            .setSerializationInclusion(JsonInclude.Include.NON_NULL)
            .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES);

    @Test void lastPageAndUnlimitedModelHaveExplicitNulls() throws Exception {
        var page = json.readTree(json.writeValueAsBytes(new PersonalModelQuotaService.Page(List.of(), null)));
        assertTrue(page.required("nextCursor").isNull());
        assertFalse(page.has("total"));
        var model = new PersonalModelQuotaService.MineModel("id", "provider", "model", true, true,
                null, 0, 0, null, null, 1L, null);
        var row = json.readTree(json.writeValueAsBytes(model));
        for (String key : List.of("totalTokens", "availableTokens", "expiresAt", "enterpriseBlockedReason"))
            assertTrue(row.required(key).isNull(), key);
    }

    @Test void requestedTotalCountsPendingApplicationsAcrossAllCursorPages() {
        var jdbc = mock(JdbcTemplate.class);
        var users = mock(BusinessUserDirectory.class);
        var actor = new BusinessUserDirectory.Identity(9, "supervisor", true);
        when(users.authenticated()).thenReturn(actor);
        when(users.current(actor.userId(),actor.username())).thenReturn(actor);
        var service = new PersonalModelQuotaService(jdbc, users, null, json);
        var filter = " WHERE kind='LLM_QUOTA_APPLICATION' AND status=?";
        when(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_instance" + filter, Long.class, "PENDING")).thenReturn(7L);
        var page = service.applications("team", "PENDING", 2, 5, true);
        assertEquals(7L, page.total());
        verify(jdbc).queryForObject("SELECT COUNT(*) FROM workflow_instance" + filter, Long.class, "PENDING");
    }

    @Test void analyticsRejectsForeignScopesAndUnboundedDateRangesBeforeReadingLedgers() {
        var jdbc = mock(JdbcTemplate.class);
        var users = mock(BusinessUserDirectory.class);
        var actor = new BusinessUserDirectory.Identity(9, "DET-001", false);
        when(users.authenticated()).thenReturn(actor);
        when(users.current(actor.userId(),actor.username())).thenReturn(actor);
        var service = new PersonalModelQuotaService(jdbc, users, null, json);
        for (String scope : List.of("team", "employee:10"))
            assertThrows(com.ruanzhu.doorhandle.common.BusinessException.class, () -> service.analytics(scope, 7));
        assertThrows(com.ruanzhu.doorhandle.common.BusinessException.class, () -> service.analytics("mine", 60));
        verifyNoInteractions(jdbc);
    }

    @Test void terminalReceiptsRoundTripWithNullableBalancesAndReasons() throws Exception {
        for (String action : List.of("APPROVE", "REJECT", "CANCEL")) {
            String reason = action.equals("CANCEL") ? null : "review";
            Long after = action.equals("APPROVE") ? 1L : null;
            var decision = new PersonalModelQuotaWorkflow.DecisionV1(action, 1, "request", "digest", reason, 0, null, after);
            assertEquals(decision, json.readValue(json.writeValueAsBytes(decision), decision.getClass()));
            var audit = new PersonalModelQuotaWorkflow.AuditV1("model", 1, reason);
            assertEquals(audit, json.readValue(json.writeValueAsBytes(audit), audit.getClass()));
        }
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

    @Test void logsValidationAndEntrySerializationEnforceGuardsAndNulls() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        var users = mock(BusinessUserDirectory.class);
        var actor = new BusinessUserDirectory.Identity(9, "DET-001", false);
        when(users.authenticated()).thenReturn(actor);
        when(users.current(actor.userId(), actor.username())).thenReturn(actor);
        var service = new PersonalModelQuotaService(jdbc, users, null, json);

        assertThrows(com.ruanzhu.doorhandle.common.BusinessException.class,
                () -> service.logs("team", 30, "all", null, "ALL", 1, 20));
        assertThrows(com.ruanzhu.doorhandle.common.BusinessException.class,
                () -> service.logs("mine", 14, "all", null, "ALL", 1, 20));
        assertThrows(com.ruanzhu.doorhandle.common.BusinessException.class,
                () -> service.logs("mine", 30, "all", null, "BAD_STATUS", 1, 20));
        assertThrows(com.ruanzhu.doorhandle.common.BusinessException.class,
                () -> service.logs("mine", 30, "%bad%", null, "ALL", 1, 20));
        assertThrows(com.ruanzhu.doorhandle.common.BusinessException.class,
                () -> service.logs("mine", 30, "all", null, "ALL", 0, 20));
        verifyNoInteractions(jdbc);

        assertEquals("对话助手", ModelQuotaAnalytics.resolveAppLabel("CHAT", "supervisor-main", null));
        assertEquals("侧边助手", ModelQuotaAnalytics.resolveAppLabel("AGUI", "employee-main", null));
        assertEquals("质检分析", ModelQuotaAnalytics.resolveAppLabel("CHILD", "detection-quality", null));
        assertEquals("上下文整理", ModelQuotaAnalytics.resolveAppLabel("CHAT", "supervisor-main", "compaction"));
        assertEquals("openai", ModelQuotaAnalytics.resolveProviderKey("openai-official:gpt-6.2-sol"));
        assertEquals("kimi", ModelQuotaAnalytics.resolveProviderKey("kimi:kimi-k2"));

        var entry = new ModelQuotaAnalytics.LogEntry(1L, "2026-12-08T12:00:00Z", "SUP-001", "对话助手",
                "gemini", "gemini:gemini-4-neon", "NEEDS_REVIEW", null, null, null, 15000L, null, null, null, null);
        var node = json.readTree(json.writeValueAsBytes(entry));
        for (String key : List.of("inputTokens", "outputTokens", "cachedTokens", "firstContentMs", "costUsd", "cost", "currency")) {
            assertTrue(node.required(key).isNull(), key);
        }
    }
}
