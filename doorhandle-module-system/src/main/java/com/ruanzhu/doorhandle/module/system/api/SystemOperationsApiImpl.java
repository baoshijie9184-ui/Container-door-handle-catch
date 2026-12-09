package com.ruanzhu.doorhandle.module.system.api;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.contracts.agent.SystemOperationsApi;
import com.ruanzhu.doorhandle.contracts.organization.EmployeeDirectoryApi;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.framework.security.AgentBusinessInvocation;
import com.ruanzhu.doorhandle.framework.security.TenantPrincipal;
import com.ruanzhu.doorhandle.module.system.dto.AccountIdentity;
import com.ruanzhu.doorhandle.module.system.entity.AccountEmployeeBinding;
import com.ruanzhu.doorhandle.module.system.entity.User;
import com.ruanzhu.doorhandle.module.system.mapper.AccountEmployeeBindingMapper;
import com.ruanzhu.doorhandle.module.system.mapper.UserMapper;
import com.ruanzhu.doorhandle.module.system.service.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * 智能体组织、账号、个人资料审批与系统审计日志门面。
 * 严格遵循零凭据暴露：绝不返回密码、密码哈希、令牌或密钥。
 */
@Service
public class SystemOperationsApiImpl implements SystemOperationsApi {
    private final OrganizationDepartmentService departmentService;
    private final AccountIdentityService accountIdentityService;
    private final AccountAccessService accountAccessService;
    private final ObjectProvider<PersonalProfileService> personalProfileService;
    private final ObjectProvider<OperationsAuditService> auditService;
    private final UserMapper userMapper;
    private final AccountEmployeeBindingMapper bindingMapper;
    private final JdbcTemplate jdbc;
    private final BusinessUserDirectory accounts;

    public SystemOperationsApiImpl(
            OrganizationDepartmentService departmentService,
            AccountIdentityService accountIdentityService,
            AccountAccessService accountAccessService,
            ObjectProvider<PersonalProfileService> personalProfileService,
            ObjectProvider<OperationsAuditService> auditService,
            UserMapper userMapper,
            AccountEmployeeBindingMapper bindingMapper,
            JdbcTemplate jdbc,
            BusinessUserDirectory accounts) {
        this.departmentService = departmentService;
        this.accountIdentityService = accountIdentityService;
        this.accountAccessService = accountAccessService;
        this.personalProfileService = personalProfileService;
        this.auditService = auditService;
        this.userMapper = userMapper;
        this.bindingMapper = bindingMapper;
        this.jdbc = jdbc;
        this.accounts = accounts;
    }

    @Override
    public List<Map<String, Object>> listDepartments(AgentActor actor) {
        requireCurrent(actor);
        return departmentService.list().stream().map(d -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", d.id());
            row.put("name", d.name());
            row.put("version", d.version());
            return row;
        }).toList();
    }

    @Override
    public Map<String, Object> createDepartment(AgentActor actor, String name) {
        AgentActor verified = requireSupervisor(actor);
        var saved = AgentBusinessInvocation.runAs(verified, null, () -> departmentService.create(name));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", saved.id());
        result.put("name", saved.name());
        result.put("version", saved.version());
        return result;
    }

    @Override
    public Map<String, Object> listAccounts(AgentActor actor, int page, int size, String keyword) {
        AgentActor verified = requireSupervisor(actor);
        TenantPrincipal principal = principalOf(verified);
        var result = accountIdentityService.list(principal, Math.max(1, page), Math.max(1, Math.min(size, 100)), keyword);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (AccountIdentity item : result.getRecords()) {
            User user = userMapper.selectOne(new QueryWrapper<User>().select("id", "enabled", "account_version").eq("id", item.userId()));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("username", item.username());
            m.put("role", item.role());
            m.put("enabled", user == null ? Boolean.TRUE : user.getEnabled());
            m.put("employeeNumber", item.employeeNumber());
            m.put("employeeName", item.employeeName());
            m.put("employeeType", item.employeeType());
            m.put("employeeStatus", item.employeeStatus());
            m.put("departmentName", item.departmentName());
            rows.add(m);
        }
        return Map.of("records", rows, "total", result.getTotal(), "page", result.getCurrent(), "size", result.getSize());
    }

    @Override
    public Map<String, Object> bindAccountEmployee(AgentActor actor, String username, String employeeNumber) {
        AgentActor verified = requireSupervisor(actor);
        User target = findUserByUsername(username);
        AccountEmployeeBinding binding = bindingMapper.selectById(target.getId());
        int expectedVersion = binding == null || binding.getVersion() == null ? 0 : binding.getVersion();
        Long employeeId = null;
        if (employeeNumber != null && !employeeNumber.isBlank()) {
            List<Long> ids = jdbc.queryForList("SELECT id FROM employee WHERE employee_number = ? LIMIT 2", Long.class, employeeNumber.trim());
            if (ids.isEmpty()) throw new BusinessException(404, "未找到工号为 " + employeeNumber.trim() + " 的员工");
            employeeId = ids.get(0);
        }
        final Long finalEmpId = employeeId;
        TenantPrincipal principal = principalOf(verified);
        AccountIdentity updated = AgentBusinessInvocation.runAs(verified, (long) expectedVersion,
                () -> accountIdentityService.bind(principal, target.getId(), finalEmpId, expectedVersion));
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("username", updated.username());
        res.put("employeeNumber", updated.employeeNumber());
        res.put("employeeName", updated.employeeName());
        res.put("departmentName", updated.departmentName());
        res.put("action", finalEmpId == null ? "UNBIND" : "BIND");
        return res;
    }

    @Override
    public Map<String, Object> updateAccountAccess(AgentActor actor, String username, String role, Boolean enabled) {
        AgentActor verified = requireSupervisor(actor);
        User target = findUserByUsername(username);
        String nextRole = role != null && !role.isBlank() ? role.trim().toUpperCase(Locale.ROOT)
                : ("ADMIN".equalsIgnoreCase(target.getRole()) ? "SUPERVISOR" : target.getRole().toUpperCase(Locale.ROOT));
        boolean nextEnabled = enabled != null ? enabled : Boolean.TRUE.equals(target.getEnabled());
        long version = target.getAccountVersion() == null ? 0L : target.getAccountVersion();
        String requestId = "agent-acc-" + UUID.randomUUID();
        TenantPrincipal principal = principalOf(verified);
        var view = AgentBusinessInvocation.runAs(verified, requestId, version,
                () -> accountAccessService.change(principal, target.getId(), new AccountAccessService.Change(nextEnabled, nextRole, version, requestId)));
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("username", view.username());
        res.put("role", view.role());
        res.put("enabled", view.enabled());
        res.put("accountVersion", view.accountVersion());
        return res;
    }

    @Override
    public Map<String, Object> getPersonalProfile(AgentActor actor) {
        AgentActor verified = requireCurrent(actor);
        PersonalProfileService service = requireProfileService();
        EmployeeDirectoryApi.PersonalProfile profile = AgentBusinessInvocation.runAs(verified, null, service::mine);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("employeeNumber", profile.employeeNumber());
        res.put("name", profile.name());
        res.put("contact", profile.contact());
        res.put("gender", profile.gender());
        res.put("employeeType", profile.employeeType());
        res.put("department", profile.department());
        res.put("hireDate", profile.hireDate());
        res.put("status", profile.status());
        res.put("version", profile.version());
        return res;
    }

    @Override
    public Map<String, Object> submitProfileChangeRequest(AgentActor actor, String name, String contact, String gender, String reason) {
        AgentActor verified = requireCurrent(actor);
        PersonalProfileService service = requireProfileService();
        return AgentBusinessInvocation.runAs(verified, null, () -> {
            var current = service.mine();
            var changes = new PersonalProfileService.Changes(
                    name != null && !name.isBlank() ? name.trim() : current.name(),
                    contact != null && !contact.isBlank() ? contact.trim() : current.contact(),
                    gender != null && !gender.isBlank() ? gender.trim() : current.gender());
            var applied = service.apply(new PersonalProfileService.Apply(
                    "agent-prof-" + UUID.randomUUID(), current.version(), changes, reason == null || reason.isBlank() ? "员工本人通过智能体提交资料修改申请" : reason.trim()));
            return profileApplicationMap(applied);
        });
    }

    @Override
    public Map<String, Object> withdrawProfileChangeRequest(AgentActor actor, String requestId) {
        AgentActor verified = requireCurrent(actor);
        PersonalProfileService service = requireProfileService();
        return AgentBusinessInvocation.runAs(verified, null, () -> {
            var existing = service.get(requestId.trim());
            var withdrawn = service.withdraw(existing.id(), new PersonalProfileService.Withdraw("agent-prof-w-" + UUID.randomUUID(), existing.version()));
            return profileApplicationMap(withdrawn);
        });
    }

    @Override
    public Map<String, Object> listProfileChangeRequests(AgentActor actor, String scope, String status, int page, int size) {
        AgentActor verified = requireCurrent(actor);
        PersonalProfileService service = requireProfileService();
        String resolvedScope = scope != null && !scope.isBlank() ? scope.trim().toLowerCase(Locale.ROOT)
                : (verified.supervisor() ? "team" : "mine");
        String resolvedStatus = status == null || status.isBlank() || "ALL".equalsIgnoreCase(status.trim()) ? null : status.trim().toUpperCase(Locale.ROOT);
        var result = AgentBusinessInvocation.runAs(verified, null,
                () -> service.list(resolvedScope, resolvedStatus, Math.max(1, page), Math.max(1, Math.min(size, 100))));
        return Map.of(
                "records", result.records().stream().map(SystemOperationsApiImpl::profileApplicationMap).toList(),
                "total", result.total(),
                "page", result.page(),
                "size", result.size());
    }

    @Override
    public Map<String, Object> decideProfileChangeRequest(AgentActor actor, String requestId, String decision, String reason) {
        AgentActor verified = requireSupervisor(actor);
        PersonalProfileService service = requireProfileService();
        String op = decision == null ? "" : decision.trim().toUpperCase(Locale.ROOT);
        return AgentBusinessInvocation.runAs(verified, null, () -> {
            var existing = service.get(requestId.trim());
            var decided = service.decide(existing.id(), new PersonalProfileService.Decide(
                    "agent-prof-d-" + UUID.randomUUID(), existing.version(), op, reason == null ? "" : reason.trim()));
            return profileApplicationMap(decided);
        });
    }

    @Override
    public Map<String, Object> listOperationsAudit(AgentActor actor, String domain, int page, int size) {
        AgentActor verified = requireCurrent(actor);
        OperationsAuditService service = auditService == null ? null : auditService.getIfAvailable();
        if (service == null) throw new BusinessException(503, "系统业务审计服务尚未启用");
        String normalizedDomain = domain == null || domain.isBlank() || "ALL".equalsIgnoreCase(domain.trim()) ? null : domain.trim().toUpperCase(Locale.ROOT);
        return service.listPage(verified, Math.max(1, page), Math.max(1, Math.min(size, 50)), normalizedDomain);
    }

    private User findUserByUsername(String rawUsername) {
        if (rawUsername == null || rawUsername.isBlank()) throw new IllegalArgumentException("请提供目标登录账号用户名");
        User user = userMapper.selectOne(new QueryWrapper<User>()
                .select("id", "username", "role", "enabled", "account_version")
                .eq("username", rawUsername.trim()));
        if (user == null) throw new BusinessException(404, "未找到登录账号：" + rawUsername.trim());
        return user;
    }

    private PersonalProfileService requireProfileService() {
        PersonalProfileService service = personalProfileService == null ? null : personalProfileService.getIfAvailable();
        if (service == null) throw new BusinessException(503, "个人资料审批服务尚未启用");
        return service;
    }

    private AgentActor requireCurrent(AgentActor actor) {
        Objects.requireNonNull(actor, "需要已认证账号");
        BusinessUserDirectory.Identity current = accounts.current(actor.userId(), actor.username());
        if (current == null || current.userId() != actor.userId() || !actor.username().equals(current.username())) {
            throw new SecurityException("当前账号身份已失效");
        }
        return new AgentActor(current.userId(), current.username(),
                current.supervisor() ? AgentActor.Role.SUPERVISOR : AgentActor.Role.INSPECTOR);
    }

    private AgentActor requireSupervisor(AgentActor actor) {
        Objects.requireNonNull(actor, "需要已认证账号").requireSupervisor();
        AgentActor verified = requireCurrent(actor);
        if (!verified.supervisor()) throw new SecurityException("此操作仅对主管账号开放");
        return verified;
    }

    private static TenantPrincipal principalOf(AgentActor actor) {
        String role = actor.supervisor() ? "ROLE_SUPERVISOR" : "ROLE_INSPECTOR";
        return new TenantPrincipal(actor.userId(), actor.username(), "", List.of(new SimpleGrantedAuthority(role)));
    }

    private static Map<String, Object> profileApplicationMap(PersonalProfileService.Application app) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", app.id());
        m.put("employeeNumber", app.employeeNumber());
        m.put("applicantName", app.applicantName());
        m.put("status", app.status());
        m.put("before", app.before());
        m.put("changes", app.changes());
        m.put("reason", app.reason());
        m.put("reviewer", app.reviewer());
        m.put("decisionReason", app.decisionReason());
        m.put("createdAt", app.createdAt() == null ? null : app.createdAt().toString());
        return m;
    }
}
