package com.ruanzhu.doorhandle.module.system.api;

import com.ruanzhu.doorhandle.contracts.agent.*;
import com.ruanzhu.doorhandle.contracts.organization.EmployeeDirectoryApi;
import com.ruanzhu.doorhandle.module.system.mapper.AccountEmployeeBindingMapper;
import com.ruanzhu.doorhandle.module.system.mapper.UserMapper;
import org.springframework.stereotype.Service;
import java.util.List;
import java.util.Objects;

@Service
public class AgentUserDirectoryImpl implements AgentUserDirectory {
    private final UserMapper users;
    private com.ruanzhu.doorhandle.module.system.service.LoginEligibilityService eligibility;
    private com.ruanzhu.doorhandle.module.system.security.LoginSessionProperties sessions;
    private AccountEmployeeBindingMapper bindings;
    private EmployeeDirectoryApi employees;
    public AgentUserDirectoryImpl(UserMapper users) { this.users = users; }
    @org.springframework.beans.factory.annotation.Autowired
    public void eligibility(com.ruanzhu.doorhandle.module.system.service.LoginEligibilityService value,
            com.ruanzhu.doorhandle.module.system.security.LoginSessionProperties properties){eligibility=value;sessions=properties;}
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void personnel(AccountEmployeeBindingMapper bindings, EmployeeDirectoryApi employees) {
        this.bindings = bindings;
        this.employees = employees;
    }
    private String currentRole(com.ruanzhu.doorhandle.module.system.entity.User user,boolean lock){
        try{return (lock?eligibility.lockCurrent(user.getId(),user.getUsername()):eligibility.requireCurrent(user.getId(),user.getUsername())).role();}
        catch(org.springframework.security.core.AuthenticationException denied){throw new SecurityException("账号不具备当前岗位资格",denied);}
    }
    public void assertSupervisor(AgentActor actor) {
        actor.requireSupervisor();
        var query=new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<com.ruanzhu.doorhandle.module.system.entity.User>().eq("id",actor.userId());
        if(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())query.last(sessions!=null&&sessions.isEnabled()?"FOR UPDATE":"FOR SHARE");
        var current = users.selectOne(query);
        if(sessions!=null&&sessions.isEnabled()){
            if(current==null||!actor.username().equals(current.getUsername())||!"SUPERVISOR".equals(currentRole(current,org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())))
                throw new SecurityException("当前账号没有主管分配权限");
            return;
        }
        if (current == null || !actor.username().equals(current.getUsername())
                || !("SUPERVISOR".equalsIgnoreCase(current.getRole()) || "ADMIN".equalsIgnoreCase(current.getRole())))
            throw new SecurityException("当前账号没有主管分配权限");
    }
    public boolean inspectorExists(String username) {
        try{inspector(username);return true;}catch(IllegalArgumentException|SecurityException unavailable){return false;}
    }
    @Override public Inspector inspector(String username){
        return resolveAccount(username, false);
    }
    @Override public Inspector detectionOperator(String username){
        return resolveAccount(username, true);
    }
    @Override
    @org.springframework.transaction.annotation.Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY,noRollbackFor={IllegalArgumentException.class,SecurityException.class})
    public Inspector lockInspector(Inspector expected){
        return lockAccount(expected, false);
    }
    @Override
    @org.springframework.transaction.annotation.Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY,noRollbackFor={IllegalArgumentException.class,SecurityException.class})
    public Inspector lockDetectionOperator(Inspector expected){
        return lockAccount(expected, true);
    }
    private Inspector resolveAccount(String username, boolean allowSupervisor) {
        if(username==null||username.isBlank()||username.length()>64)throw new IllegalArgumentException("检测员账号无效");
        var matches=users.selectList(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<com.ruanzhu.doorhandle.module.system.entity.User>().eq("username",username))
                .stream().filter(user->username.equals(user.getUsername())).toList();
        if(matches.size()!=1)throw new IllegalArgumentException(allowSupervisor ? "检测人员必须是精确唯一的现有账号" : "检测员必须是精确唯一的现有员工账号");
        return describe(matches.get(0), allowSupervisor);
    }
    private Inspector lockAccount(Inspector expected, boolean allowSupervisor) {
        if(expected==null||expected.userId()<1||expected.revision()==null)throw new IllegalArgumentException("缺少已确认的检测员身份");
        var user=users.selectOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<com.ruanzhu.doorhandle.module.system.entity.User>().eq("id",expected.userId()).last(sessions!=null&&sessions.isEnabled()?"FOR UPDATE":"FOR SHARE"));
        if(user==null||!expected.equals(describe(user, allowSupervisor)))throw new IllegalArgumentException("检测员账号状态已变化，请重新确认");
        return expected;
    }
    private Inspector describe(com.ruanzhu.doorhandle.module.system.entity.User user, boolean allowSupervisor){
        boolean lock = org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive();
        if(sessions!=null&&sessions.isEnabled()){
            String role = currentRole(user,lock);
            boolean permitted = "INSPECTOR".equals(role) || (allowSupervisor && "SUPERVISOR".equals(role));
            if(!permitted)throw new IllegalArgumentException(allowSupervisor ? "所选账号不具备检测执行资格" : "所选员工不具备检测岗位资格");
            // A legacy account may be an inspector only through its explicit eligibility mapping.
            var account=BusinessAccountSnapshot.describe(user);
            return new Inspector(account.userId(),account.username(),account.revision());
        }
        boolean supervisorRole = "SUPERVISOR".equalsIgnoreCase(user.getRole()) || "ADMIN".equalsIgnoreCase(user.getRole());
        Inspector snapshot;
        if (allowSupervisor && supervisorRole) {
            var account = BusinessAccountSnapshot.describe(user);
            snapshot = new Inspector(account.userId(), account.username(), account.revision());
        } else {
            snapshot = InspectorAccountSnapshot.describe(user);
        }
        if (bindings != null && employees != null) {
            if (!Boolean.TRUE.equals(user.getEnabled())) {
                throw new IllegalArgumentException("检测员账号未启用或已停用");
            }
            var binding = lock ? bindings.selectLockedById(user.getId()) : bindings.selectById(user.getId());
            if (binding == null || binding.getEmployeeId() == null) {
                if (allowSupervisor && supervisorRole) {
                    return snapshot;
                }
                throw new IllegalArgumentException("检测员账号未绑定在岗检测员工");
            }
            EmployeeDirectoryApi.EmployeeIdentity employee;
            if (lock) {
                try {
                    employee = employees.lock(binding.getEmployeeId());
                } catch (com.ruanzhu.doorhandle.common.BusinessException unavailable) {
                    if (unavailable.getCode() != 404) throw unavailable;
                    employee = null;
                }
            } else {
                employee = employees.findAll(List.of(binding.getEmployeeId())).stream()
                        .filter(e -> Objects.equals(e.id(), binding.getEmployeeId()))
                        .findFirst().orElse(null);
            }
            if (allowSupervisor && supervisorRole) {
                if (employee == null || !"ACTIVE".equals(employee.status())
                        || !java.util.Set.of("SUPERVISOR", "DETECTION").contains(employee.employeeType())) {
                    throw new IllegalArgumentException("主管账号绑定人员须为在岗主管或检测员工");
                }
            } else if (employee == null || !"ACTIVE".equals(employee.status()) || !"DETECTION".equals(employee.employeeType())) {
                throw new IllegalArgumentException("所选员工必须是在岗检测员工（DETECTION/ACTIVE）");
            }
        }
        return snapshot;
    }
}
