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
import com.ruanzhu.doorhandle.framework.security.*;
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

/** Actual MySQL, mappers, row locks, transactions and method security; owned local fixture only. */
@EnabledIfSystemProperty(named="doorhandle.profile.mysql.config",matches=".+")
class PersonalProfileFlowMySqlTest {
    static DriverManagerDataSource source;static final AtomicInteger numbers=new AtomicInteger(900);
    static final ObjectMapper JSON=new ObjectMapper();
    AnnotationConfigApplicationContext context;JdbcTemplate jdbc;PersonalProfileService service;
    PersonalProfileController controller;EmployeeDirectoryApi employees;EmployeeController personnel;
    final AtomicBoolean failAudit=new AtomicBoolean();
    final Map<String,Long> ids=new HashMap<>();final Map<Long,String> usernames=new HashMap<>();final Map<Long,Long> employeeIds=new HashMap<>();
    @Configuration @EnableTransactionManagement @EnableMethodSecurity static class Config { }
    @BeforeAll static void admission()throws Exception {
        Path path=Path.of(System.getProperty("doorhandle.profile.mysql.config"));
        if(!path.isAbsolute())throw new SecurityException("Absolute local fixture config required");
        var cfg=JSON.readTree(path.toFile());String db=cfg.path("database").asText(),url=cfg.path("url").asText(),user=cfg.path("username").asText();
        if(!"local-disposable-profile".equals(cfg.path("scope").asText())||!db.matches("profile_verify_[a-f0-9]{12}")||!user.equals("profile_verify")
                ||!url.matches("jdbc:mysql://127\\.0\\.0\\.1:[1-9][0-9]{3,4}/"+db+"\\?sslMode=DISABLED&allowPublicKeyRetrieval=true&serverTimezone=UTC"))
            throw new SecurityException("Only a disposable loopback MySQL fixture is accepted");
        source=new DriverManagerDataSource(url,user,cfg.path("password").asText());
        var actual=new JdbcTemplate(source).queryForMap("SELECT DATABASE() db,CURRENT_USER() account,@@server_uuid uuid");
        assertThat(actual.get("db")).isEqualTo(db);assertThat(actual.get("account").toString()).startsWith(user+"@");
        assertThat(actual.get("uuid")).isEqualTo(cfg.path("serverUuid").asText());
        assertThat(new JdbcTemplate(source).queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='workflow_instance' AND column_name='profile_pending_employee'",Integer.class)).isEqualTo(1);
        // Fresh snapshots can legitimately retain old, disabled acceptance identities.
        // Reserve an unused three-digit range instead of deleting those historical accounts.
        var fixture=new JdbcTemplate(source);
        for(int start=100;start<=800;start+=100) {
            int occupied=fixture.queryForObject("SELECT (SELECT COUNT(*) FROM employee WHERE employee_number REGEXP '^(SUP|DET|COL|MNT)-[0-9]{3}$' AND CAST(RIGHT(employee_number,3) AS UNSIGNED)>? AND CAST(RIGHT(employee_number,3) AS UNSIGNED)<=?)+(SELECT COUNT(*) FROM users WHERE username REGEXP '^(SUP|DET|COL|MNT)-[0-9]{3}$' AND CAST(RIGHT(username,3) AS UNSIGNED)>? AND CAST(RIGHT(username,3) AS UNSIGNED)<=?)",Integer.class,start,start+100,start,start+100);
            if(occupied==0){numbers.set(start);return;}
        }
        throw new IllegalStateException("No unused personnel range for isolated acceptance");
    }
    @BeforeEach void setup()throws Exception {
        jdbc=new JdbcTemplate(source);
        for(String type:List.of("DETECTION","COLLECTION","MAINTENANCE","SUPERVISOR","SECOND_SUPERVISOR")){
            int n=numbers.incrementAndGet();String position=type.endsWith("SUPERVISOR")?"SUPERVISOR":type;
            String number=(switch(position){case "DETECTION"->"DET";case "COLLECTION"->"COL";case "MAINTENANCE"->"MNT";default->"SUP";})+"-"+n;
            jdbc.update("INSERT INTO employee(name,employee_number,contact,gender,department,employee_type,hire_date,status,version) VALUES(?,?,?,'男','Isolated fixture',?,'2020-01-01','ACTIVE',0)","员工"+n,number,"original"+n+"@example.invalid",position);
            long employee=jdbc.queryForObject("SELECT id FROM employee WHERE employee_number=?",Long.class,number);
            jdbc.update("INSERT INTO users(username,password,role,enabled,employee_id,binding_history_present) VALUES(?,'isolated-fixture',?,1,?,1)",number,position.equals("SUPERVISOR")?"SUPERVISOR":"INSPECTOR",employee);
            long user=jdbc.queryForObject("SELECT id FROM users WHERE username=?",Long.class,number);ids.put(type,user);usernames.put(user,number);employeeIds.put(user,employee);
        }
        var config=new MybatisConfiguration();config.setMapUnderscoreToCamelCase(true);config.addMapper(EmployeeMapper.class);config.addMapper(UserMapper.class);config.addMapper(AccountEmployeeBindingMapper.class);
        var factory=new MybatisSqlSessionFactoryBean();factory.setDataSource(source);factory.setConfiguration(config);
        var interceptor=new MybatisPlusInterceptor();interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());factory.setPlugins(interceptor);
        var sql=new SqlSessionTemplate(factory.getObject());employees=new EmployeeDirectoryApiImpl(sql.getMapper(EmployeeMapper.class));
        var props=new LoginSessionProperties();props.setEnabled(true);
        var eligibility=new LoginEligibilityService(sql.getMapper(UserMapper.class),sql.getMapper(AccountEmployeeBindingMapper.class),employees,props);
        var realAudit=new OperationsAuditService(jdbc,mock(BusinessUserDirectory.class));
        realAudit.collaboration(List.of(),event->{},sql.getMapper(AccountEmployeeBindingMapper.class),employees);
        OperationsAuditApi audit=new OperationsAuditApi(){public void append(Event e){realAudit.append(e);}public void appendChange(ChangeEvent e){if(failAudit.get())throw new IllegalStateException("audit unavailable");realAudit.appendChange(e);}};
        context=new AnnotationConfigApplicationContext();context.register(Config.class);
        context.registerBean(JdbcTemplate.class,()->jdbc);context.registerBean(org.springframework.transaction.PlatformTransactionManager.class,()->new DataSourceTransactionManager(source));
        context.registerBean(LoginEligibilityService.class,()->eligibility);context.registerBean(EmployeeDirectoryApi.class,()->employees);context.registerBean(OperationsAuditApi.class,()->audit);context.registerBean(ObjectMapper.class,()->JSON);
        context.registerBean(EmployeeService.class,()->mock(EmployeeService.class));context.registerBean(DeviceMapper.class,()->mock(DeviceMapper.class));
        context.register(PersonalProfileService.class,PersonalProfileController.class,EmployeeController.class);context.refresh();
        service=context.getBean(PersonalProfileService.class);controller=context.getBean(PersonalProfileController.class);personnel=context.getBean(EmployeeController.class);
    }
    @AfterEach void close(){SecurityContextHolder.clearContext();if(context!=null)context.close();}
    long as(String type){long id=ids.get(type);String role=type.endsWith("SUPERVISOR")?"SUPERVISOR":"INSPECTOR";
        var authorities=List.of(new SimpleGrantedAuthority("ROLE_"+role));var principal=new TenantPrincipal(id,usernames.get(id),"",authorities);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,null,authorities));return id;}
    String uuid(){return UUID.randomUUID().toString();}
    Apply proposal(){var current=service.mine();return new Apply(uuid(),current.version(),new Changes(current.name()+"新", "changed"+current.id()+"@example.invalid","女"),"更新个人联系资料\n已核对本人信息");}
    Application apply(){return service.apply(proposal());}
    void code(int code,org.assertj.core.api.ThrowableAssert.ThrowingCallable action){assertThatThrownBy(action).isInstanceOfSatisfying(BusinessException.class,e->assertThat(e.getCode()).isEqualTo(code));}
    @ParameterizedTest @ValueSource(strings={"DETECTION","COLLECTION","MAINTENANCE"})
    void eachStaffTypeNeedsSupervisorApprovalAndCannotCreateOrDirectlyEditPersonnel(String type){
        long owner=as(type);var original=service.mine();var command=proposal();var pending=service.apply(command);
        assertThat(employees.personalProfile(original.id())).isEqualTo(original);
        assertThat(service.apply(command).id()).isEqualTo(pending.id());assertThat(service.list("mine",null,1,20).total()).isEqualTo(1);
        assertThatThrownBy(()->personnel.add(new Employee())).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(()->personnel.update(original.id(),new Employee())).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(()->personnel.delete(original.id())).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(()->controller.decide(pending.id(),JSON.valueToTree(new Decide(uuid(),0L,"APPROVE","")))).isInstanceOf(AccessDeniedException.class);
        as("SUPERVISOR");var decision=new Decide(uuid(),0L,"APPROVE","已核对员工申请");
        var approved=service.decide(pending.id(),decision);assertThat(approved.status()).isEqualTo("APPROVED");
        assertThat(service.decide(pending.id(),decision)).isEqualTo(approved);
        var current=employees.personalProfile(original.id());assertThat(current.name()).isEqualTo(command.changes().name());assertThat(current.contact()).isEqualTo(command.changes().contact());
        assertThat(current.version()).isEqualTo(original.version()+1);assertThat(current.employeeNumber()).isEqualTo(original.employeeNumber());assertThat(current.employeeType()).isEqualTo(original.employeeType());assertThat(current.hireDate()).isEqualTo(original.hireDate());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_event WHERE kind='OPERATIONS' AND operation_domain='EMPLOYEE_PROFILE' AND resource_id=?",Long.class,pending.id())).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_event WHERE kind='OPERATIONS' AND operation_domain='EMPLOYEE' AND request_id=? AND payload_json LIKE ?",Long.class,decision.requestId(),"%"+current.contact()+"%")).isZero();
        as(type);assertThat(service.mine()).isEqualTo(current);assertThat(service.apply(command).status()).isEqualTo("APPROVED");
        assertThat(owner).isPositive();
    }
    @Test void rejectsMassAssignmentCrossAccountReadsAndCrossAccountWithdrawal(){
        as("DETECTION");var mine=apply();as("COLLECTION");var own=proposal();
        var forged=JSON.valueToTree(own);((com.fasterxml.jackson.databind.node.ObjectNode)forged).put("employeeId",employeeIds.get(ids.get("DETECTION")));
        code(400,()->controller.apply(forged));
        var changed=JSON.valueToTree(own);((com.fasterxml.jackson.databind.node.ObjectNode)changed.get("changes")).put("employeeType","SUPERVISOR");code(400,()->controller.apply(changed));
        code(403,()->service.get(mine.id()));code(403,()->service.list("team",null,1,20));code(403,()->service.withdraw(mine.id(),new Withdraw(uuid(),0L)));
        assertThat(service.list("mine",null,1,20).records()).isEmpty();assertThat(service.mine().employeeType()).isEqualTo("COLLECTION");
    }
    @Test void rejectionAndWithdrawalKeepOfficialFactsAndAllowResubmission(){
        as("MAINTENANCE");var original=service.mine();var first=apply();as("SUPERVISOR");code(400,()->service.decide(first.id(),new Decide(uuid(),0L,"REJECT","")));
        assertThat(service.decide(first.id(),new Decide(uuid(),0L,"REJECT","请核对联系方式")).status()).isEqualTo("REJECTED");
        as("MAINTENANCE");assertThat(service.mine()).isEqualTo(original);var second=apply();var command=new Withdraw(uuid(),0L);
        assertThat(service.withdraw(second.id(),command).status()).isEqualTo("WITHDRAWN");assertThat(service.withdraw(second.id(),command).status()).isEqualTo("WITHDRAWN");
        assertThat(service.mine()).isEqualTo(original);assertThat(service.list("mine",null,1,1).total()).isEqualTo(2);assertThat(service.list("mine",null,2,1).records().get(0).id()).isEqualTo(first.id());
    }
    @Test void staleProfileAndChangedAccountBindingCannotBeApproved(){
        as("DETECTION");var original=service.mine();var application=apply();jdbc.update("UPDATE employee SET name='主管更新的姓名',version=version+1 WHERE id=?",original.id());
        as("SUPERVISOR");code(409,()->service.decide(application.id(),new Decide(uuid(),0L,"APPROVE","")));assertThat(service.get(application.id()).status()).isEqualTo("PENDING");
        service.decide(application.id(),new Decide(uuid(),0L,"REJECT","请按新资料重提"));as("DETECTION");var second=apply();
        jdbc.update("UPDATE users SET employee_id=NULL,binding_version=binding_version+1 WHERE id=?",ids.get("DETECTION"));
        as("SUPERVISOR");code(409,()->service.decide(second.id(),new Decide(uuid(),0L,"APPROVE","")));assertThat(employees.personalProfile(original.id()).name()).isEqualTo("主管更新的姓名");
        assertThat(service.decide(second.id(),new Decide(uuid(),0L,"REJECT","人员关联已调整")).status()).isEqualTo("REJECTED");
    }
    @Test void auditFailureRollsBackBothApprovalAndActualEmployeeUpdate(){
        as("COLLECTION");var original=service.mine();var pending=apply();as("SUPERVISOR");failAudit.set(true);
        assertThatThrownBy(()->service.decide(pending.id(),new Decide(uuid(),0L,"APPROVE",""))).isInstanceOf(IllegalStateException.class);
        assertThat(employees.personalProfile(original.id())).isEqualTo(original);assertThat(service.get(pending.id()).status()).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_event WHERE operation_domain='EMPLOYEE_PROFILE' AND resource_id=?",Long.class,pending.id())).isEqualTo(1);
    }
    @Test void duplicatePendingAndReusedRequestWithChangedContentAreRejected(){
        as("DETECTION");var proposal=proposal();var pending=service.apply(proposal);
        code(409,()->service.apply(proposal()));
        code(409,()->service.apply(new Apply(proposal.requestId(),proposal.expectedEmployeeVersion(),proposal.changes(),"不同说明")));
        as("SUPERVISOR");code(409,()->service.decide(pending.id(),new Decide(uuid(),9L,"APPROVE","")));
        assertThat(service.get(pending.id()).version()).isZero();
    }
    @Test void profileReviewersDoNotWeakenQuotaApplicationConstraints(){
        long owner=as("DETECTION");var pending=apply();
        assertThatThrownBy(()->jdbc.update("UPDATE workflow_instance SET requested_tokens=1 WHERE workflow_id=?",pending.id()))
                .hasMessageContaining("ck_workflow_quota_application");
        String quota=uuid();
        jdbc.update("INSERT INTO workflow_instance(workflow_id,kind,idempotency_scope,request_id,request_sha256,owner_user_id,actor_user_id,resource_type,resource_id,status,payload_version,payload_json,requested_tokens) VALUES(?,'LLM_QUOTA_APPLICATION',?,?,?, ?,?,'LLM_MODEL','profile-fixture-model','PENDING',1,'{}',10)",
                quota,"OWNER:"+owner,uuid(),"a".repeat(64),owner,owner);
        assertThatThrownBy(()->jdbc.update("UPDATE workflow_instance SET requested_tokens=0 WHERE workflow_id=?",quota))
                .hasMessageContaining("ck_workflow_quota_application");
        assertThatThrownBy(()->jdbc.update("UPDATE workflow_instance SET status='APPROVED',finished_at=UTC_TIMESTAMP(6) WHERE workflow_id=?",quota))
                .hasMessageContaining("ck_workflow_quota_application");
        assertThat(jdbc.update("UPDATE workflow_instance SET status='APPROVED',decider_user_id=?,finished_at=UTC_TIMESTAMP(6) WHERE workflow_id=?",ids.get("SUPERVISOR"),quota)).isEqualTo(1);
    }
    @Test void concurrentSubmissionsAndSupervisorsOnlyProduceOneChange()throws Exception{
        as("MAINTENANCE");var original=service.mine();var a=proposal();var b=proposal();var pool=Executors.newFixedThreadPool(2);
        try{
            var start=new CountDownLatch(1);var futures=new ArrayList<Future<Application>>();
            for(var input:List.of(a,b))futures.add(pool.submit(()->{as("MAINTENANCE");start.await(5,TimeUnit.SECONDS);try{return service.apply(input);}catch(BusinessException failure){assertThat(failure.getCode()).isEqualTo(409);return null;}finally{SecurityContextHolder.clearContext();}}));start.countDown();
            var results=new ArrayList<Application>();for(var future:futures){var value=future.get(20,TimeUnit.SECONDS);if(value!=null)results.add(value);}assertThat(results).hasSize(1);String id=results.get(0).id();
            var reviewStart=new CountDownLatch(1);var reviews=new ArrayList<Future<Boolean>>();
            for(String reviewer:List.of("SUPERVISOR","SECOND_SUPERVISOR"))reviews.add(pool.submit(()->{as(reviewer);reviewStart.await(5,TimeUnit.SECONDS);try{service.decide(id,new Decide(uuid(),0L,"APPROVE",""));return true;}catch(BusinessException failure){assertThat(failure.getCode()).isEqualTo(409);return false;}finally{SecurityContextHolder.clearContext();}}));reviewStart.countDown();
            int success=0;for(var future:reviews)if(future.get(20,TimeUnit.SECONDS))success++;assertThat(success).isEqualTo(1);
            assertThat(employees.personalProfile(original.id()).version()).isEqualTo(original.version()+1);
        }finally{pool.shutdownNow();}
    }
}
