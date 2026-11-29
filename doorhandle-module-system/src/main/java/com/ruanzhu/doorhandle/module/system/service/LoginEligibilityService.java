package com.ruanzhu.doorhandle.module.system.service;

import com.ruanzhu.doorhandle.contracts.organization.EmployeeDirectoryApi;
import com.ruanzhu.doorhandle.module.system.entity.User;
import com.ruanzhu.doorhandle.module.system.mapper.AccountEmployeeBindingMapper;
import com.ruanzhu.doorhandle.module.system.mapper.UserMapper;
import com.ruanzhu.doorhandle.module.system.security.LoginSessionProperties;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.security.authentication.DisabledException;
import org.springframework.stereotype.Service;
import java.util.List;
import java.util.Objects;

/** Reads current account and personnel facts; unknown roles never acquire inspector access. */
@Service
public class LoginEligibilityService {
    public record Eligible(User user,String role,Long employeeId) {
        public Eligible(User user,String role) { this(user,role,null); }
    }
    private final UserMapper users;
    private final AccountEmployeeBindingMapper bindings;
    private final EmployeeDirectoryApi employees;
    private final LoginSessionProperties properties;
    public LoginEligibilityService(UserMapper users,AccountEmployeeBindingMapper bindings,EmployeeDirectoryApi employees,LoginSessionProperties properties){
        this.users=users;this.bindings=bindings;this.employees=employees;this.properties=properties;
    }
    public Eligible requireCurrent(long id,String username){
        return requireCurrent(id,username,false);
    }
    /** Account writes use this before locking their session row, matching account-access changes. */
    public Eligible lockCurrent(long id,String username){return requireCurrent(id,username,true);}
    public com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory.Creator lockCreator(long id,String username){
        var current=lockCurrent(id,username);
        var employee=current.employeeId()==null?null:boundEmployee(id,true);
        return new com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory.Creator(
                current.user().getId(),current.user().getUsername(),"SUPERVISOR".equals(current.role()),
                employee==null?null:employee.employeeNumber(),employee==null?null:employee.name());
    }
    private Eligible requireCurrent(long id,String username,boolean lock){
        var user=lock?users.selectOne(new LambdaQueryWrapper<User>().eq(User::getId,id).last("FOR UPDATE")):users.selectById(id);
        if(user==null||!Objects.equals(username,user.getUsername())||!Boolean.TRUE.equals(user.getEnabled()))denied();
        String role=role(user);
        var employee=requirePersonnel(id,role,lock);
        return new Eligible(user,role,employee==null?null:employee.id());
    }
    public void requirePersonnel(long id,String role){
        requirePersonnel(id,role,false);
    }
    private EmployeeDirectoryApi.EmployeeIdentity requirePersonnel(long id,String role,boolean lock){
        var employee=boundEmployee(id,lock);
        if(employee==null){
            if(!"SUPERVISOR".equals(role))denied();
        }else{
            if(!"ACTIVE".equals(employee.status()))denied();
            if("INSPECTOR".equals(role)&&!java.util.Set.of("DETECTION","COLLECTION","MAINTENANCE").contains(java.util.Objects.toString(employee.employeeType(),"")))denied();
            if("SUPERVISOR".equals(role)&&!java.util.Set.of("DETECTION","SUPERVISOR").contains(java.util.Objects.toString(employee.employeeType(),"")))denied();
        }
        return employee;
    }
    public String employeeNumber(long userId){
        var employee=boundEmployee(userId,false);
        if(employee==null || employee.employeeNumber()==null || employee.employeeNumber().isBlank())
            throw new com.ruanzhu.doorhandle.common.BusinessException(409,"请先为上传账号绑定人员工号");
        return employee.employeeNumber();
    }
    /** Login eligibility includes all staff positions; detection work remains detection-only. */
    public Eligible lockDetectionEmployee(long id,String username) {
        var current=lockCurrent(id,username);
        if(!"INSPECTOR".equals(current.role())||current.employeeId()==null)denied();
        var profile=boundEmployee(id,true);
        if(profile==null||!"DETECTION".equals(profile.employeeType()))denied();
        return current;
    }
    private EmployeeDirectoryApi.EmployeeIdentity boundEmployee(long id,boolean lock){
        var binding=lock?bindings.selectLockedById(id):bindings.selectById(id);
        if(binding==null || binding.getEmployeeId()==null)return null;
        if(lock){
            try{
                var employee=employees.lock(binding.getEmployeeId());
                if(employee==null)denied();
                return employee;
            }
            catch(com.ruanzhu.doorhandle.common.BusinessException unavailable){
                if(unavailable.getCode()!=404)throw unavailable;
                throw new DisabledException("绑定的人员不存在");
            }
        }
        return employees.findAll(List.of(binding.getEmployeeId())).stream()
            .filter(e->Objects.equals(e.id(),binding.getEmployeeId())).findFirst()
            .orElseThrow(()->new DisabledException("绑定的人员不存在"));
    }
    public String role(User user){
        String value=user.getRole();
        if("SUPERVISOR".equals(value)||"INSPECTOR".equals(value))return value;
        String mapped=properties.getLegacyRoleAccounts().get(user.getUsername());
        if("ADMIN".equals(value)&&"SUPERVISOR".equals(mapped))return mapped;
        if("OPERATOR".equals(value)&&"INSPECTOR".equals(mapped))return mapped;
        denied();return null;
    }
    private static void denied(){throw new DisabledException("账号未启用或不具备当前岗位登录资格");}
}
