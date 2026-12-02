package com.ruanzhu.doorhandle.module.app.service;

import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.module.detection.service.DetectionNotificationPort;
import com.ruanzhu.doorhandle.module.system.security.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 将检测完成事件适配到现有聊天会话；后续可随 Agent 模块独立拆分。
 */
@Component
@RequiredArgsConstructor
public class ChatDetectionNotificationAdapter implements DetectionNotificationPort {

    private final ChatSessionService chatSessionService;

    @Override
    public void requireOwnedSession(long creatorId, String sessionId) {
        ownedSession(creatorId, sessionId);
    }

    private TenantContext ownedSession(long creatorId, String sessionId) {
        TenantContext tenant = chatSessionService.resolveTenantForSystemCallback(sessionId);
        if (tenant.userId() != creatorId) throw new BusinessException(404, "会话不存在或无权限");
        return tenant;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void notifyTaskCompleted(long creatorId, String sessionId, String content) {
        // A worker invokes this after the task transaction has committed.
        TenantContext tenant = ownedSession(creatorId, sessionId);
        chatSessionService.appendAssistantMessage(
                tenant, sessionId, content, "TEXT", "DETECTION_ACTION", null);
    }
}
