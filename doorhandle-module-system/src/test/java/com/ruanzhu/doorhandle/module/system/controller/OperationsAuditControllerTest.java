package com.ruanzhu.doorhandle.module.system.controller;

import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.framework.security.TenantPrincipal;
import com.ruanzhu.doorhandle.module.system.service.FileDeliveryAuditService;
import com.ruanzhu.doorhandle.module.system.service.OperationsAuditService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OperationsAuditControllerTest {

    private final TenantPrincipal principal = new TenantPrincipal(7L, "sup-001", "", List.of());

    @Test
    void listDelegatesToServerPaginationWhenPageParamIsProvided() {
        OperationsAuditService service = mock(OperationsAuditService.class);
        OperationsAuditController controller = new OperationsAuditController(service);
        Map<String, Object> expected = Map.of(
                "records", List.of(Map.of("id", 10L, "domain", "DETECTION")),
                "total", 12L,
                "page", 2,
                "size", 5
        );
        when(service.listPage(any(AgentActor.class), eq(2), eq(5), eq("DETECTION"))).thenReturn(expected);

        var response = controller.list(principal, 2, Long.MAX_VALUE, 5, "DETECTION");

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isEqualTo(expected);
        verify(service).listPage(any(AgentActor.class), eq(2), eq(5), eq("DETECTION"));
    }

    @Test
    void listPreservesLegacyCursorArrayWhenPageParamIsOmitted() {
        OperationsAuditService service = mock(OperationsAuditService.class);
        OperationsAuditController controller = new OperationsAuditController(service);
        List<Map<String, Object>> legacy = List.of(Map.of("id", 99L));
        when(service.list(any(AgentActor.class), eq(100L), eq(50), eq(null))).thenReturn(legacy);

        var response = controller.list(principal, null, 100L, 50, null);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isEqualTo(legacy);
        verify(service).list(any(AgentActor.class), eq(100L), eq(50), eq(null));
    }

    @Test
    @SuppressWarnings("unchecked")
    void deliveriesDelegatesToServerPaginationAndHandlesUnavailableService() {
        OperationsAuditService service = mock(OperationsAuditService.class);
        FileDeliveryAuditService deliveryService = mock(FileDeliveryAuditService.class);
        ObjectProvider<FileDeliveryAuditService> provider = mock(ObjectProvider.class);
        OperationsAuditController controller = new OperationsAuditController(service);
        ReflectionTestUtils.setField(controller, "deliveries", provider);

        Map<String, Object> expected = Map.of("records", List.of(), "total", 0L, "page", 1, "size", 5);
        when(provider.getIfAvailable()).thenReturn(deliveryService);
        when(deliveryService.listPage(any(AgentActor.class), eq(1), eq(5))).thenReturn(expected);

        var response = controller.deliveries(principal, 1, Long.MAX_VALUE, 5);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isEqualTo(expected);

        when(provider.getIfAvailable()).thenReturn(null);
        var unavailableResponse = controller.deliveries(principal, 1, Long.MAX_VALUE, 10);
        assertThat(unavailableResponse.getStatusCode().value()).isEqualTo(200);
        assertThat(unavailableResponse.getBody()).isEqualTo(Map.of("records", List.of(), "total", 0L, "page", 1, "size", 10));

        assertThatThrownBy(() -> controller.deliveries(principal, 0, Long.MAX_VALUE, 5))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void changesForwardsHumanReadableActorKeywordFilter() {
        OperationsAuditService service = mock(OperationsAuditService.class);
        OperationsAuditController controller = new OperationsAuditController(service);
        var expected = new com.ruanzhu.doorhandle.contracts.collaboration.ChangeHistory.Page(List.of(), null);
        when(service.changes(any(AgentActor.class), eq(Long.MAX_VALUE), eq(50), any(OperationsAuditService.Filter.class)))
                .thenReturn(expected);

        var response = controller.changes(principal, Long.MAX_VALUE, 50, "DEVICE", null, null, null, "张主管", null, null, null, null);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        verify(service).changes(any(AgentActor.class), eq(Long.MAX_VALUE), eq(50),
                eq(new OperationsAuditService.Filter("DEVICE", null, null, null, "张主管", null, null, null, null)));
    }
}
