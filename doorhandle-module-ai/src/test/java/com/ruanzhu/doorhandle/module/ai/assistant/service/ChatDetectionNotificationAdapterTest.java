package com.ruanzhu.doorhandle.module.ai.assistant.service;

import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.framework.security.TenantContext;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class ChatDetectionNotificationAdapterTest {
    private final ChatSessionService sessions = mock(ChatSessionService.class);
    private final ChatDetectionNotificationAdapter notifications = new ChatDetectionNotificationAdapter(sessions);

    @Test void deliversOnlyToTheCreatorsSession() {
        var owner = new TenantContext(28L, "DET-001");
        when(sessions.resolveTenantForSystemCallback("conversation")).thenReturn(owner);
        notifications.requireOwnedSession(28L, "conversation");
        notifications.notifyTaskCompleted(28L, "conversation", "已完成");
        verify(sessions).appendAssistantMessage(owner, "conversation", "已完成", "TEXT", "DETECTION_ACTION", null);
    }

    @Test void checksStableOwnershipAtRegistrationAndAgainAtDelivery() {
        var peer = new TenantContext(33L, "DET-004");
        when(sessions.resolveTenantForSystemCallback("conversation")).thenReturn(peer);
        assertEquals(404, assertThrows(BusinessException.class,
                () -> notifications.requireOwnedSession(28L, "conversation")).getCode());
        assertEquals(404, assertThrows(BusinessException.class,
                () -> notifications.notifyTaskCompleted(28L, "conversation", "已完成")).getCode());
        verify(sessions, never()).appendAssistantMessage(any(), any(), any(), any(), any(), any());
    }
}
