package com.ruanzhu.doorhandle.module.device.api;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.organization.EmployeeDirectoryApi;
import com.ruanzhu.doorhandle.contracts.organization.EmployeeNumberDirectory;
import com.ruanzhu.doorhandle.module.device.entity.Employee;
import com.ruanzhu.doorhandle.module.device.mapper.EmployeeMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.Collection;
import java.util.List;

@Service
public class EmployeeDirectoryApiImpl implements EmployeeDirectoryApi, EmployeeNumberDirectory {
    private final EmployeeMapper employees;
    public EmployeeDirectoryApiImpl(EmployeeMapper employees) { this.employees = employees; }
    @Override
    public List<EmployeeLabel> findByNumbers(Collection<String> numbers) {
        if (numbers.isEmpty()) return List.of();
        if (numbers.size()>100) throw new IllegalArgumentException("员工查询最多 100 项");
        return employees.selectList(new LambdaQueryWrapper<Employee>().select(Employee::getEmployeeNumber, Employee::getName)
                .in(Employee::getEmployeeNumber,numbers)).stream()
                .map(employee -> new EmployeeLabel(employee.getEmployeeNumber(), employee.getName())).toList();
    }
    public List<EmployeeIdentity> findAll(Collection<Long> ids) {
        if (ids.isEmpty()) return List.of();
        if (ids.size() > 100) throw new IllegalArgumentException("员工查询最多 100 项");
        return employees.selectBatchIds(ids).stream().map(EmployeeDirectoryApiImpl::identity).toList();
    }
    public EmployeeIdentity lock(Long id) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("锁定员工必须在事务中执行");
        var employee = employees.selectOne(new LambdaQueryWrapper<Employee>().eq(Employee::getId, id).last("FOR UPDATE"));
        if (employee == null) throw new BusinessException(404, "员工不存在");
        return identity(employee);
    }
    @Override public PersonalProfile personalProfile(Long id) {
        var e=employees.selectById(id);
        if(e==null)throw new BusinessException(404,"人员资料不存在");
        return new PersonalProfile(e.getId(),e.getEmployeeNumber(),e.getName(),e.getContact(),e.getGender(),
                e.getEmployeeType(),e.getDepartment(),e.getHireDate(),e.getStatus(),e.getVersion());
    }
    @Override
    @org.springframework.cache.annotation.CacheEvict(cacheNames={"employee","device","dashboard"},allEntries=true)
    public PersonalProfile applyPersonalProfile(Long id,Integer version,String name,String contact,String gender) {
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("资料审核须在事务中执行");
        var update=new Employee();update.setId(id);update.setVersion(version);update.setName(name);
        update.setContact(contact);update.setGender(gender);update.setUpdatedTime(java.time.LocalDateTime.now());
        if(employees.updateById(update)!=1)throw new BusinessException(409,"人员资料已变化，请撤回申请并重新提交");
        return personalProfile(id);
    }
    private static EmployeeIdentity identity(Employee e) {
        return new EmployeeIdentity(e.getId(), e.getEmployeeNumber(), e.getName(), e.getStatus(), e.getEmployeeType(), e.getDepartmentId(), e.getDepartment());
    }
}
