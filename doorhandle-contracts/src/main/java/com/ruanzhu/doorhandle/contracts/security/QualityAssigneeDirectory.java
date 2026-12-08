package com.ruanzhu.doorhandle.contracts.security;

import java.util.List;

/** 复检人采用在岗检测员工账号；返回工号、姓名与部门供前端展示与检索，不返回凭证或联系方式。 */
public interface QualityAssigneeDirectory {
    record Option(String username,Long userId,String revision,String employeeNumber,String employeeName,String department) {
        public Option(String username){this(username,null,null,null,null,null);}
        public Option(String username,Long userId,String revision){this(username,userId,revision,null,null,null);}
    }
    List<Option> search(String keyword);
    default List<Option> search(String keyword, boolean includeSupervisors) { return search(keyword); }
    boolean exists(String username);
}
