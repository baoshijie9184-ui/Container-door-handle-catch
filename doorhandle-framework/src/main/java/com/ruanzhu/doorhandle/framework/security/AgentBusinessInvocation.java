package com.ruanzhu.doorhandle.framework.security;

import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 服务端受控的智能体业务调用上下文：
 * 在已经由 BusinessUserDirectory 核验当前登录身份的前提下，为后台线程临时绑定 TenantPrincipal
 * 以及业务修改所需的 requestId / expectedVersion，使现有 @BusinessMutation 业务服务可直接复用，
 * 完整保留乐观锁、幂等存储、变更对比与系统审计日志。
 */
public final class AgentBusinessInvocation {
    public record MutationHeaders(String requestId, Long expectedVersion) {}

    private static final ThreadLocal<MutationHeaders> MUTATION = new ThreadLocal<>();

    private AgentBusinessInvocation() {}

    public static MutationHeaders currentMutation() {
        return MUTATION.get();
    }

    public static <T> T runAs(AgentActor actor, Long expectedVersion, Supplier<T> action) {
        return runAs(actor, "agent-op-" + UUID.randomUUID(), expectedVersion, action);
    }

    public static <T> T runAs(AgentActor actor, String requestId, Long expectedVersion, Supplier<T> action) {
        SecurityContext previousContext = SecurityContextHolder.getContext();
        MutationHeaders previousMutation = MUTATION.get();
        try {
            String role = actor.supervisor() ? "ROLE_SUPERVISOR" : "ROLE_INSPECTOR";
            TenantPrincipal principal = new TenantPrincipal(
                    actor.userId(),
                    actor.username(),
                    "",
                    List.of(new SimpleGrantedAuthority(role)));
            UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                    principal, null, principal.getAuthorities());
            SecurityContext nextContext = SecurityContextHolder.createEmptyContext();
            nextContext.setAuthentication(auth);
            SecurityContextHolder.setContext(nextContext);
            MUTATION.set(new MutationHeaders(requestId, expectedVersion));
            return action.get();
        } finally {
            if (previousMutation == null) {
                MUTATION.remove();
            } else {
                MUTATION.set(previousMutation);
            }
            SecurityContextHolder.setContext(previousContext);
        }
    }
}
