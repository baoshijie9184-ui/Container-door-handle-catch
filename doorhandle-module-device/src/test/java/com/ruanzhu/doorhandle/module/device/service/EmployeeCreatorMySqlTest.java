package com.ruanzhu.doorhandle.module.device.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.agent.OperationsAuditApi;
import com.ruanzhu.doorhandle.contracts.organization.EmployeeDirectoryApi;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.module.device.api.EmployeeDirectoryApiImpl;
import com.ruanzhu.doorhandle.module.device.controller.EmployeeController;
import com.ruanzhu.doorhandle.module.device.entity.Employee;
import com.ruanzhu.doorhandle.module.device.mapper.*;
import com.ruanzhu.doorhandle.module.system.controller.PersonalProfileController;
import com.ruanzhu.doorhandle.module.system.mapper.*;
import com.ruanzhu.doorhandle.module.system.security.*;
import com.ruanzhu.doorhandle.module.system.service.*;
import com.ruanzhu.doorhandle.module.system.service.PersonalProfileService.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Creator persistence plus inherited profile approval regression against the same isolated database. */
@EnabledIfSystemProperty(named="doorhandle.profile.mysql.config",matches=".+")
class EmployeeCreatorMySqlTest extends PersonalProfileFlowMySqlTest {
    // Creator attribution uses the real identity directory, mapper and transaction on the disposable database.
    private com.ruanzhu.doorhandle.module.device.service.impl.EmployeeServiceImpl creatorService() {
        var config=new MybatisConfiguration();config.setMapUnderscoreToCamelCase(true);
        config.addMapper(EmployeeMapper.class);config.addMapper(UserMapper.class);config.addMapper(AccountEmployeeBindingMapper.class);
        var factory=new MybatisSqlSessionFactoryBean();factory.setDataSource(source);factory.setConfiguration(config);
        var interceptor=new MybatisPlusInterceptor();interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());factory.setPlugins(interceptor);
        try {
            var sql=new SqlSessionTemplate(factory.getObject());
            var directory=new com.ruanzhu.doorhandle.module.system.api.BusinessUserDirectoryImpl(sql.getMapper(UserMapper.class));
            var props=new LoginSessionProperties();props.setEnabled(true);
            directory.eligibility(new LoginEligibilityService(sql.getMapper(UserMapper.class),sql.getMapper(AccountEmployeeBindingMapper.class),employees,props),props);
            var organization=mock(com.ruanzhu.doorhandle.contracts.organization.OrganizationDirectoryApi.class);
            when(organization.requireDepartment(any(),any())).thenReturn(new com.ruanzhu.doorhandle.contracts.organization.OrganizationDirectoryApi.DepartmentIdentity(1L,"检测部一组"));
            var value=new com.ruanzhu.doorhandle.module.device.service.impl.EmployeeServiceImpl();
            org.springframework.test.util.ReflectionTestUtils.setField(value,"employeeMapper",sql.getMapper(EmployeeMapper.class));
            org.springframework.test.util.ReflectionTestUtils.setField(value,"baseMapper",sql.getMapper(EmployeeMapper.class));
            org.springframework.test.util.ReflectionTestUtils.setField(value,"users",directory);
            org.springframework.test.util.ReflectionTestUtils.setField(value,"organization",organization);
            return value;
        } catch(Exception error){throw new IllegalStateException(error);}
    }
    private Employee newStaff() {
        var value=new Employee();value.setName("创建来源核验");value.setEmployeeType("DETECTION");
        value.setEmployeeNumber("DET-"+numbers.incrementAndGet());value.setStatus("ACTIVE");return value;
    }
    @Test void creatorComesFromAuthenticatedIdentityAndSurvivesEditsAndAccountRename() {
        var value=newStaff();long supervisor=as("SUPERVISOR");var staff=employees.personalProfile(employeeIds.get(supervisor));
        value.setId(staff.id());value.setCreatedByUserId(ids.get("DETECTION"));value.setCreatedByUsername("forged");value.setCreatedByName("forged");
        var personnel=creatorService();var tx=new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(source));
        tx.execute(status->{assertThat(personnel.add(value)).isTrue();return null;});
        var saved=personnel.getById(value.getId());assertThat(saved.getId()).isNotEqualTo(staff.id());
        assertThat(saved.getCreatedTime()).isEqualTo(value.getCreatedTime());
        assertThat(saved.getCreatedByUserId()).isEqualTo(supervisor);assertThat(saved.getCreatedByUsername()).isEqualTo(usernames.get(supervisor));
        assertThat(saved.getCreatedByName()).isEqualTo(staff.name());assertThat(saved.getCreatedByEmployeeNumber()).isEqualTo(staff.employeeNumber());
        // Later identity changes must not rewrite an operation-time snapshot.
        jdbc.update("UPDATE users SET username=CONCAT('renamed-',id) WHERE id=?",supervisor);
        jdbc.update("UPDATE employee SET name='改名主管' WHERE id=?",staff.id());
        as("SECOND_SUPERVISOR");var update=new Employee();update.setId(saved.getId());update.setVersion(saved.getVersion());update.setName("更新资料");
        update.setCreatedByUserId(ids.get("SECOND_SUPERVISOR"));update.setCreatedByName("forged");update.setCreatedTime(java.time.LocalDateTime.MIN);
        tx.execute(status->{assertThat(personnel.update(update)).isTrue();return null;});
        var after=personnel.getById(saved.getId());assertThat(after.getName()).isEqualTo("更新资料");
        assertThat(after.getCreatedByUserId()).isEqualTo(supervisor);assertThat(after.getCreatedByUsername()).isEqualTo(saved.getCreatedByUsername());
        assertThat(after.getCreatedByName()).isEqualTo(saved.getCreatedByName());assertThat(after.getCreatedByEmployeeNumber()).isEqualTo(saved.getCreatedByEmployeeNumber());
        assertThat(after.getCreatedTime()).isEqualTo(saved.getCreatedTime());
        for(String field:List.of("created_by_user_id","created_by_username","created_by_name","created_by_employee_number"))
            assertThatThrownBy(()->jdbc.update("UPDATE employee SET "+field+"=NULL WHERE id=?",saved.getId())).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(()->jdbc.update("UPDATE employee SET created_by_username=LOWER(created_by_username) WHERE id=?",saved.getId())).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void creatorResolutionRejectsEmployeeAndUnauthenticatedCalls() {
        var personnel=creatorService();var tx=new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(source));
        for(String role:List.of("DETECTION","COLLECTION","MAINTENANCE")) {
            as(role);var value=newStaff();
            assertThatThrownBy(()->tx.execute(status->personnel.add(value))).isInstanceOf(AccessDeniedException.class);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM employee WHERE employee_number=?",Integer.class,value.getEmployeeNumber())).isZero();
        }
        SecurityContextHolder.clearContext();assertThatThrownBy(()->tx.execute(status->personnel.add(newStaff()))).isInstanceOf(SecurityException.class);
    }
    @Test void creatorFieldsCannotBeMassAssignedThroughJson() throws Exception {
        var value=JSON.readValue("{\"createdByUserId\":99,\"createdByUsername\":\"forged\",\"createdByEmployeeNumber\":\"SUP-999\",\"createdByName\":\"forged\",\"createdTime\":\"2020-01-01T00:00:00\"}",Employee.class);
        assertThat(value.getCreatedByUserId()).isNull();assertThat(value.getCreatedByUsername()).isNull();
        assertThat(value.getCreatedByEmployeeNumber()).isNull();assertThat(value.getCreatedByName()).isNull();assertThat(value.getCreatedTime()).isNull();
        value.setCreatedByUserId(19L);value.setCreatedByUsername("SUP-001");assertThat(JSON.valueToTree(value).path("createdByUsername").asText()).isEqualTo("SUP-001");
    }
}
