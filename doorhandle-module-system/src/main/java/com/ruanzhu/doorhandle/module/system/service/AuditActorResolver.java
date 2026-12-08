package com.ruanzhu.doorhandle.module.system.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.ruanzhu.doorhandle.contracts.organization.EmployeeDirectoryApi;
import com.ruanzhu.doorhandle.module.system.entity.AccountEmployeeBinding;
import com.ruanzhu.doorhandle.module.system.entity.User;
import com.ruanzhu.doorhandle.module.system.mapper.AccountEmployeeBindingMapper;
import com.ruanzhu.doorhandle.module.system.mapper.UserMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 批量解析审计记录中的账号身份（登录账号、关联员工姓名与工号），避免前端展示裸数据库账号 ID。
 * 遵循模块边界：通过 {@link AccountEmployeeBindingMapper} 与 {@link EmployeeDirectoryApi} 解析员工资料，不穿透设备模块实体。
 */
@Component
public class AuditActorResolver {
    public record ActorSummary(Long userId, String username, String displayName, String employeeNumber) {}

    private final UserMapper userMapper;
    private final AccountEmployeeBindingMapper bindings;
    private final EmployeeDirectoryApi employees;

    public AuditActorResolver(
            @Autowired(required = false) UserMapper userMapper,
            @Autowired(required = false) AccountEmployeeBindingMapper bindings,
            @Autowired(required = false) EmployeeDirectoryApi employees) {
        this.userMapper = userMapper;
        this.bindings = bindings;
        this.employees = employees;
    }

    public Map<Long, ActorSummary> resolve(Collection<Long> rawUserIds) {
        if (rawUserIds == null || rawUserIds.isEmpty() || userMapper == null) {
            return Map.of();
        }
        Set<Long> userIds = rawUserIds.stream()
                .filter(Objects::nonNull)
                .filter(id -> id > 0)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (userIds.isEmpty()) {
            return Map.of();
        }
        List<User> users = userMapper.selectList(
                new QueryWrapper<User>().select("id", "username").in("id", userIds));
        if (users == null || users.isEmpty()) {
            return Map.of();
        }

        Map<Long, Long> userToEmployee = new HashMap<>();
        if (bindings != null) {
            List<AccountEmployeeBinding> bound = bindings.selectByUserIds(userIds);
            if (bound != null) {
                for (AccountEmployeeBinding binding : bound) {
                    if (binding.getUserId() != null && binding.getEmployeeId() != null) {
                        userToEmployee.put(binding.getUserId(), binding.getEmployeeId());
                    }
                }
            }
        }

        Map<Long, EmployeeDirectoryApi.EmployeeIdentity> employeeById = new HashMap<>();
        if (employees != null && !userToEmployee.isEmpty()) {
            Set<Long> employeeIds = new LinkedHashSet<>(userToEmployee.values());
            List<EmployeeDirectoryApi.EmployeeIdentity> found = employees.findAll(employeeIds);
            if (found != null) {
                for (var emp : found) {
                    if (emp.id() != null) {
                        employeeById.put(emp.id(), emp);
                    }
                }
            }
        }

        Map<Long, ActorSummary> resolved = new LinkedHashMap<>();
        for (User user : users) {
            if (user.getId() == null) {
                continue;
            }
            Long empId = userToEmployee.get(user.getId());
            var emp = empId == null ? null : employeeById.get(empId);
            String displayName = emp != null && emp.name() != null && !emp.name().isBlank() ? emp.name().trim() : null;
            String empNo = emp != null && emp.employeeNumber() != null && !emp.employeeNumber().isBlank() ? emp.employeeNumber().trim() : null;
            resolved.put(user.getId(), new ActorSummary(user.getId(), user.getUsername(), displayName, empNo));
        }
        return resolved;
    }

    /**
     * 按操作人关键词（姓名、工号、登录账号或精确数字编号）检索匹配的账号 ID 集合。
     */
    public Set<Long> searchUserIds(String rawKeyword) {
        if (rawKeyword == null || rawKeyword.isBlank()) {
            return Set.of();
        }
        String keyword = rawKeyword.trim();
        if (keyword.length() > 64) {
            throw new IllegalArgumentException("操作人关键词过长");
        }
        Set<Long> matches = new LinkedHashSet<>();
        if (keyword.matches("[1-9][0-9]{0,18}")) {
            matches.add(Long.parseLong(keyword));
        }
        if (userMapper == null) {
            return matches;
        }
        String needle = keyword.toLowerCase(Locale.ROOT);
        List<User> allUsers = userMapper.selectList(
                new QueryWrapper<User>().select("id", "username"));
        if (allUsers == null || allUsers.isEmpty()) {
            return matches;
        }
        Set<Long> allUserIds = new LinkedHashSet<>();
        for (User user : allUsers) {
            if (user.getId() == null) {
                continue;
            }
            allUserIds.add(user.getId());
            if (user.getUsername() != null && user.getUsername().toLowerCase(Locale.ROOT).contains(needle)) {
                matches.add(user.getId());
            }
        }
        if (bindings != null && employees != null && !allUserIds.isEmpty()) {
            List<AccountEmployeeBinding> bound = bindings.selectByUserIds(allUserIds);
            if (bound != null && !bound.isEmpty()) {
                Map<Long, List<Long>> employeeToUsers = new HashMap<>();
                for (AccountEmployeeBinding binding : bound) {
                    if (binding.getUserId() != null && binding.getEmployeeId() != null) {
                        employeeToUsers.computeIfAbsent(binding.getEmployeeId(), ignored -> new ArrayList<>())
                                .add(binding.getUserId());
                    }
                }
                if (!employeeToUsers.isEmpty()) {
                    List<EmployeeDirectoryApi.EmployeeIdentity> found = employees.findAll(employeeToUsers.keySet());
                    if (found != null) {
                        for (var emp : found) {
                            if (emp.id() == null) {
                                continue;
                            }
                            boolean nameHit = emp.name() != null && emp.name().toLowerCase(Locale.ROOT).contains(needle);
                            boolean noHit = emp.employeeNumber() != null && emp.employeeNumber().toLowerCase(Locale.ROOT).contains(needle);
                            if (nameHit || noHit) {
                                matches.addAll(employeeToUsers.getOrDefault(emp.id(), List.of()));
                            }
                        }
                    }
                }
            }
        }
        return matches;
    }

    public void enrichAuditRows(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        Set<Long> userIds = new LinkedHashSet<>();
        for (Map<String, Object> row : rows) {
            Long uid = asLong(row.get("actor_user_id"));
            if (uid != null && uid > 0) {
                userIds.add(uid);
            }
        }
        Map<Long, ActorSummary> summaries = resolve(userIds);
        for (Map<String, Object> row : rows) {
            Long uid = asLong(row.get("actor_user_id"));
            ActorSummary summary = uid == null ? null : summaries.get(uid);
            if (summary != null) {
                if (isBlank(row.get("actor_username")) && summary.username() != null) {
                    row.put("actor_username", summary.username());
                }
                if (isBlank(row.get("actor_display_name")) && summary.displayName() != null) {
                    row.put("actor_display_name", summary.displayName());
                }
                if (isBlank(row.get("actor_employee_number")) && summary.employeeNumber() != null) {
                    row.put("actor_employee_number", summary.employeeNumber());
                }
            }
        }
    }

    public static Long asLong(Object value) {
        if (value instanceof Number num) {
            return num.longValue();
        }
        if (value instanceof String str && str.matches("[1-9][0-9]{0,18}")) {
            return Long.parseLong(str);
        }
        return null;
    }

    private static boolean isBlank(Object value) {
        return value == null || String.valueOf(value).isBlank();
    }
}
