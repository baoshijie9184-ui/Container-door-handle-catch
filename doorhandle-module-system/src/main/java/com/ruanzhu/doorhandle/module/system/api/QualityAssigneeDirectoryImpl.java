package com.ruanzhu.doorhandle.module.system.api;

import com.ruanzhu.doorhandle.contracts.organization.EmployeeDirectoryApi;
import com.ruanzhu.doorhandle.contracts.security.QualityAssigneeDirectory;
import com.ruanzhu.doorhandle.module.system.entity.AccountEmployeeBinding;
import com.ruanzhu.doorhandle.module.system.mapper.AccountEmployeeBindingMapper;
import com.ruanzhu.doorhandle.module.system.mapper.UserMapper;
import org.springframework.stereotype.Service;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class QualityAssigneeDirectoryImpl implements QualityAssigneeDirectory {
    private final UserMapper users;
    private com.ruanzhu.doorhandle.contracts.agent.AgentUserDirectory accounts;
    private com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory actors;
    private AccountEmployeeBindingMapper bindings;
    private EmployeeDirectoryApi employees;

    @org.springframework.beans.factory.annotation.Autowired
    public void setAccounts(com.ruanzhu.doorhandle.contracts.agent.AgentUserDirectory accounts,
                            com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory actors) {
        this.accounts = accounts;
        this.actors = actors;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setPersonnel(AccountEmployeeBindingMapper bindings, EmployeeDirectoryApi employees) {
        this.bindings = bindings;
        this.employees = employees;
    }

    public QualityAssigneeDirectoryImpl(UserMapper users) { this.users = users; }

    public List<Option> search(String keyword) {
        if (!actors.authenticated().supervisor()) throw new org.springframework.security.access.AccessDeniedException("无权查询责任人账号");
        String value = keyword == null ? "" : keyword.trim();
        if (value.length() > 50) throw new IllegalArgumentException("账号搜索内容过长");
        var names = users.findQualityAssignees(value);
        if (names.isEmpty()) return List.of();
        var records = users.selectList(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<com.ruanzhu.doorhandle.module.system.entity.User>()
                .select("id", "username", "role", "created_at", "updated_at").in("username", names));
        var grouped = records.stream().collect(Collectors.groupingBy(com.ruanzhu.doorhandle.module.system.entity.User::getUsername));

        Map<Long, EmployeeDirectoryApi.EmployeeIdentity> employeeByUserId = Map.of();
        if (bindings != null && employees != null && !records.isEmpty()) {
            var userIds = records.stream().map(com.ruanzhu.doorhandle.module.system.entity.User::getId).filter(Objects::nonNull).toList();
            var bindingRows = bindings.selectByUserIds(userIds);
            var empIds = bindingRows.stream().map(AccountEmployeeBinding::getEmployeeId).filter(Objects::nonNull).distinct().toList();
            var empById = empIds.isEmpty() ? Map.<Long, EmployeeDirectoryApi.EmployeeIdentity>of()
                    : employees.findAll(empIds).stream().collect(Collectors.toMap(EmployeeDirectoryApi.EmployeeIdentity::id, Function.identity(), (a, b) -> a));
            employeeByUserId = bindingRows.stream()
                    .filter(b -> b.getUserId() != null && b.getEmployeeId() != null && empById.containsKey(b.getEmployeeId()))
                    .collect(Collectors.toMap(AccountEmployeeBinding::getUserId, b -> empById.get(b.getEmployeeId()), (a, b) -> a));
        }

        var result = new java.util.ArrayList<Option>();
        for (String name : names) {
            var matches = grouped.get(name);
            if (matches == null || matches.size() != 1) continue;
            try {
                var account = accounts.inspector(name);
                var profile = employeeByUserId.get(account.userId());
                if (bindings != null && employees != null) {
                    if (profile == null || !"ACTIVE".equals(profile.status()) || !"DETECTION".equals(profile.employeeType())) {
                        continue;
                    }
                }
                String empNo = profile != null && profile.employeeNumber() != null && !profile.employeeNumber().isBlank()
                        ? profile.employeeNumber() : account.username();
                String empName = profile != null ? profile.name() : null;
                String dept = profile != null ? profile.departmentName() : null;
                result.add(new Option(account.username(), account.userId(), account.revision(), empNo, empName, dept));
            } catch (IllegalArgumentException | SecurityException changed) {
                /* Current account/personnel qualification may have changed after the search. */
            }
        }
        return List.copyOf(result);
    }

    public boolean exists(String username) {
        if (username == null || username.isBlank()) return false;
        return accounts.inspectorExists(username);
    }
}
