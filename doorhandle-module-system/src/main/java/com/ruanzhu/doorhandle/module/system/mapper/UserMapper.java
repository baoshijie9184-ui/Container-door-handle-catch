package com.ruanzhu.doorhandle.module.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ruanzhu.doorhandle.module.system.entity.User;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface UserMapper extends BaseMapper<User> {
    @Select("SELECT u.username FROM users u "
            + "INNER JOIN employee e ON e.id = u.employee_id "
            + "WHERE u.enabled = 1 AND UPPER(u.role) IN ('INSPECTOR','OPERATOR') "
            + "AND e.status = 'ACTIVE' AND e.employee_type = 'DETECTION' "
            + "AND (#{keyword} = '' "
            + "  OR LOCATE(LOWER(#{keyword}), LOWER(u.username)) > 0 "
            + "  OR LOCATE(LOWER(#{keyword}), LOWER(COALESCE(e.employee_number, ''))) > 0 "
            + "  OR LOCATE(LOWER(#{keyword}), LOWER(COALESCE(e.name, ''))) > 0 "
            + "  OR LOCATE(LOWER(#{keyword}), LOWER(COALESCE(e.department, ''))) > 0) "
            + "ORDER BY COALESCE(e.employee_number, u.username), u.username LIMIT 50")
    java.util.List<String> findQualityAssignees(@Param("keyword") String keyword);

    @Select("SELECT u.username FROM users u "
            + "LEFT JOIN employee e ON e.id = u.employee_id "
            + "WHERE u.enabled = 1 "
            + "AND ((UPPER(u.role) IN ('INSPECTOR','OPERATOR') AND e.status = 'ACTIVE' AND e.employee_type = 'DETECTION') "
            + "  OR (UPPER(u.role) IN ('SUPERVISOR','ADMIN') AND (e.id IS NULL OR (e.status = 'ACTIVE' AND e.employee_type IN ('SUPERVISOR','DETECTION'))))) "
            + "AND (#{keyword} = '' "
            + "  OR LOCATE(LOWER(#{keyword}), LOWER(u.username)) > 0 "
            + "  OR LOCATE(LOWER(#{keyword}), LOWER(COALESCE(e.employee_number, ''))) > 0 "
            + "  OR LOCATE(LOWER(#{keyword}), LOWER(COALESCE(e.name, ''))) > 0 "
            + "  OR LOCATE(LOWER(#{keyword}), LOWER(COALESCE(e.department, ''))) > 0) "
            + "ORDER BY CASE WHEN UPPER(u.role) IN ('SUPERVISOR','ADMIN') THEN 0 ELSE 1 END, "
            + "  COALESCE(e.employee_number, u.username), u.username LIMIT 50")
    java.util.List<String> findDetectionOperators(@Param("keyword") String keyword);

    @Select("SELECT * FROM users WHERE username = #{username}")
    User findByUsername(@Param("username") String username);
} 
