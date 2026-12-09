package com.ruanzhu.doorhandle.contracts.agent;

import java.util.List;
import java.util.Map;

/**
 * 智能体组织、账号、个人资料审批与系统审计日志业务门面。
 * 所有接口均严格不返回密码、密码哈希、密钥或访问令牌。
 */
public interface SystemOperationsApi {

    List<Map<String, Object>> listDepartments(AgentActor actor);

    Map<String, Object> createDepartment(AgentActor actor, String name);

    Map<String, Object> listAccounts(AgentActor actor, int page, int size, String keyword);

    Map<String, Object> bindAccountEmployee(AgentActor actor, String username, String employeeNumber);

    Map<String, Object> updateAccountAccess(AgentActor actor, String username, String role, Boolean enabled);

    Map<String, Object> getPersonalProfile(AgentActor actor);

    Map<String, Object> submitProfileChangeRequest(AgentActor actor, String name, String contact, String gender, String reason);

    Map<String, Object> withdrawProfileChangeRequest(AgentActor actor, String requestId);

    Map<String, Object> listProfileChangeRequests(AgentActor actor, String scope, String status, int page, int size);

    Map<String, Object> decideProfileChangeRequest(AgentActor actor, String requestId, String decision, String reason);

    Map<String, Object> listOperationsAudit(AgentActor actor, String domain, int page, int size);
}
