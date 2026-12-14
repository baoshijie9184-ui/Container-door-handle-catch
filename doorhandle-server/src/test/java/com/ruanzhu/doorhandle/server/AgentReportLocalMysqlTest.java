package com.ruanzhu.doorhandle.server;

import com.ruanzhu.doorhandle.module.detection.api.ReportInspectionAdapter;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.*;
import com.ruanzhu.doorhandle.contracts.agent.*;
import com.ruanzhu.doorhandle.contracts.organization.EmployeeDirectoryApi;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.module.ai.agent.*;
import com.ruanzhu.doorhandle.module.ai.config.*;
import com.ruanzhu.doorhandle.module.ai.journal.*;
import com.ruanzhu.doorhandle.module.ai.report.*;
import com.ruanzhu.doorhandle.module.ai.tool.BusinessToolkitFactory;
import com.ruanzhu.doorhandle.module.report.api.QualityReportAgentApiImpl;
import com.ruanzhu.doorhandle.module.detection.mapper.DetectionTaskMapper;
import com.ruanzhu.doorhandle.module.report.repository.QualityReportRepository;
import com.ruanzhu.doorhandle.module.detection.security.DetectionTaskAccessPolicy;
import com.ruanzhu.doorhandle.module.report.service.QualityReportService;
import com.ruanzhu.doorhandle.module.report.service.ReportDocumentRenderer;
import com.ruanzhu.doorhandle.module.device.api.EmployeeDirectoryApiImpl;
import com.ruanzhu.doorhandle.module.device.mapper.EmployeeMapper;
import com.ruanzhu.doorhandle.module.system.api.BusinessUserDirectoryImpl;
import com.ruanzhu.doorhandle.module.system.mapper.AccountEmployeeBindingMapper;
import com.ruanzhu.doorhandle.module.system.mapper.UserMapper;
import com.ruanzhu.doorhandle.module.system.security.LoginSessionProperties;
import com.ruanzhu.doorhandle.module.system.service.LoginEligibilityService;
import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import io.agentscope.core.tool.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import javax.sql.DataSource;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 真实 SDK → 工具 → 来源关联 → 业务事务 → MySQL。仅模型输出脚本化，不访问供应商。 */
@EnabledIfSystemProperty(named="agent.report.local.mysql",matches="true")
class AgentReportLocalMysqlTest {
    @Test void actualSdkDraftPersistsWithOwnerAuditAndTraceAndCannotApprove() throws Exception {
        Path root=Path.of(System.getProperty("agent.report.project",".." )).toAbsolutePath().normalize();
        try(var context=new AnnotationConfigApplicationContext(Config.class)){
            var jdbc=context.getBean(JdbcTemplate.class);var json=context.getBean(ObjectMapper.class);var users=context.getBean(UserMapper.class);
            var user=users.findByUsername("inspector.demo");var otherUser=users.findByUsername("inspector.demo2");var bossUser=users.findByUsername("supervisor.demo");
            var actor=new AgentActor(user.getId(),user.getUsername(),AgentActor.Role.INSPECTOR);
            var other=new AgentActor(otherUser.getId(),otherUser.getUsername(),AgentActor.Role.INSPECTOR);
            var boss=new AgentActor(bossUser.getId(),bossUser.getUsername(),AgentActor.Role.SUPERVISOR);
            String task="agent-report-fixture-"+UUID.randomUUID().toString().substring(0,8);
            jdbc.update("INSERT INTO detection_task(task_id,status,flow_status,created_by,assignee,total_images,processed_images,successful_images,failed_images,review_status,review_conclusion,created_at,updated_at) VALUES(?,'COMPLETED','REVIEWED',?,?,3,3,3,0,'REVIEWED','PASS',NOW(),NOW())",task,actor.username(),actor.username());
            var journal=context.getBean(JdbcAgentJournal.class);var api=context.getBean(QualityReportAgentApi.class);var gateway=context.getBean(AgentReportGateway.class);
            var run=journal.begin(actor,task,"employee-main","AGUI",task,"scripted-mysql-model");
            var args=Map.<String,Object>of("taskId",task,"title","真实 MySQL Agent 草稿","narrative","fixture 草稿，不代表审批通过");
            var model=mock(Model.class);when(model.getModelName()).thenReturn("scripted-mysql-model");var step=new AtomicInteger();
            when(model.stream(anyList(),anyList(),any())).thenAnswer(inv->{
                int index=step.getAndIncrement();ContentBlock block;
                if(index==0)block=ToolUseBlock.builder().id("delegate-report").name("delegate_report_assistant").input(Map.of("question","保存本人报告草稿")).content("{\"question\":\"保存本人报告草稿\"}").build();
                else if(index==1)block=ToolUseBlock.builder().id("mysql-draft-call").name("create_report_draft").input(args).content(json.writeValueAsString(args)).build();
                else block=TextBlock.builder().text("本人草稿已保存，尚未提交审批").build();
                return reactor.core.publisher.Flux.just(ChatResponse.builder().content(List.of(block)).build());
            });
            var toolkit=new BusinessToolkitFactory(mock(DetectionAgentReadApi.class),mock(ResourceAgentReadApi.class),mock(ModelAgentReadApi.class),json,null,gateway);
            var settings=new AgentScopeProperties();settings.setWorkspace(root.resolve("work/agent-report-sdk-fixture").toString());
            var factory=new RoleAgentFactory(settings,toolkit,id->model);
            String reportId;
            try{
                try(var agent=(io.agentscope.harness.agent.HarnessAgent)factory.create(actor,null,new AgentJournalMiddleware(run,actor,false,true,true))){
                    assertThat(agent.call("请为任务 "+task+" 保存本人报告草稿").block(Duration.ofSeconds(20)).getTextContent()).contains("尚未提交审批");
                }
                var page=api.list(actor,1,20,"DRAFT",task);assertThat(page.records()).hasSize(1);reportId=page.records().get(0).reportId();
                assertThat(api.get(actor,reportId).report().status()).isEqualTo("DRAFT");
                var again=gateway.write(actor,run.id(),"mysql-second-call","create_report_draft",new LinkedHashMap<>(args));assertThat(again.report().reportId()).isEqualTo(reportId);
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_instance WHERE kind='REPORT_AGENT_ORIGIN' AND resource_type='QUALITY_REPORT' AND resource_id=?",Long.class,reportId)).isEqualTo(1);
                var audit=context.getBean(QualityReportService.class).audit(new BusinessUserDirectory.Identity(actor.userId(),actor.username(),false),reportId);
                assertThat(audit).hasSize(1);assertThat(audit.get(0).runId()).isEqualTo(run.id());assertThat(audit.get(0).callId()).isEqualTo("mysql-draft-call");
                assertThatThrownBy(()->api.get(other,reportId)).isInstanceOf(com.ruanzhu.doorhandle.common.BusinessException.class);
                assertThatThrownBy(()->api.get(boss,reportId)).isInstanceOf(com.ruanzhu.doorhandle.common.BusinessException.class);
                assertThatThrownBy(()->gateway.write(other,run.id(),"foreign-call","create_report_draft",args)).isInstanceOf(SecurityException.class);
                var events=journal.events(actor,run.id(),0,100);
                assertThat(events).anySatisfy(e->{assertThat(e.type()).isEqualTo("AUTHORIZATION_ALLOWED");assertThat(e.payload()).containsEntry("tool","create_report_draft").containsEntry("policyVersion",AgentReportGateway.POLICY);});
                assertThat(events).anySatisfy(e->{assertThat(e.type()).isEqualTo("TOOL_COMPLETED");assertThat(e.payload()).containsEntry("tool","create_report_draft");});
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_instance WHERE kind='REPORT_DELIVERY' AND resource_type='QUALITY_REPORT' AND resource_id=?",Long.class,reportId)).isZero();
                assertThat(toolkit.create(actor,factory.definitions(actor).get(4),run.id()).getToolNames()).doesNotContain("approve_report","submit_report","export_report");
                var edited=gateway.write(actor,run.id(),"mysql-edit-call","edit_report_draft",Map.of("reportId",reportId,"expectedVersion",1,"title","修改后草稿","narrative","fixture 修订意见"));
                assertThat(edited.report().version()).isEqualTo(2);
            }finally{run.finish("COMPLETED");}
            assertThatThrownBy(()->gateway.write(actor,run.id(),"late-call","create_report_draft",args)).isInstanceOf(SecurityException.class);
            Files.createDirectories(root.resolve("work"));
            Files.writeString(root.resolve("work/agent-report-local-mysql.json"),json.writerWithDefaultPrettyPrinter().writeValueAsString(Map.of(
                    "taskId",task,"reportId",reportId,"runId",run.id(),"sdkModelCalls",step.get(),"actualMysqlAndServices",true,"modelResponsesScripted",true,"paidModelsCalled",false,"passed",true,"fixtureDataRetained",true)));
        }
    }
    @Configuration @EnableTransactionManagement static class Config {
        /** Requires an already provisioned compact fixture; never overlays new DDL on historical tables. */
        @Bean DataSource source() {
            var admitted=LocalMysqlFixture.source();
            if(!(admitted instanceof DriverManagerDataSource source))throw new IllegalStateException("Unexpected local fixture data source");
            source.setUrl(source.getUrl().replace("serverTimezone=Asia/Shanghai","connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"));
            requireCompactSchema(new JdbcTemplate(source));return source;
        }
        private static void requireCompactSchema(JdbcTemplate jdbc) {
            Path baseline=Path.of(System.getProperty("agent.report.project","..")).toAbsolutePath().normalize().resolve("sql/mysql/compact/baseline");
            var expectedTables=new TreeSet<String>();var expectedConstraints=new TreeSet<String>();var expectedTriggers=new TreeSet<String>();
            try(var files=Files.list(baseline)) {
                for(Path file:files.filter(path->path.getFileName().toString().endsWith(".sql")).sorted().toList()) {
                    String text=Files.readString(file);
                    collect(text,"(?im)^CREATE TABLE(?: IF NOT EXISTS)?\\s+`?([a-z_][a-z0-9_]*)`?\\s*\\(",expectedTables);
                    collect(text,"(?i)\\bCONSTRAINT\\s+`?([a-z_][a-z0-9_]*)`?\\s+(?:CHECK|FOREIGN KEY)\\b",expectedConstraints);
                    collect(text,"(?im)^CREATE TRIGGER\\s+([a-z_][a-z0-9_]*)\\b",expectedTriggers);
                }
            } catch(java.io.IOException error){throw new IllegalStateException("Compact baseline checkout is required for local fixture admission",error);}
            var actualTables=new TreeSet<>(jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema=DATABASE()",String.class));
            if(expectedTables.size()!=27||!actualTables.equals(expectedTables))
                throw new IllegalStateException("These server tests require exactly the current 27-table compact local fixture; historical or partial schemas are not supported");
            var constraints=new HashSet<>(jdbc.queryForList("SELECT constraint_name FROM information_schema.table_constraints WHERE table_schema=DATABASE() AND constraint_type IN ('CHECK','FOREIGN KEY')",String.class));
            var triggers=new HashSet<>(jdbc.queryForList("SELECT trigger_name FROM information_schema.triggers WHERE trigger_schema=DATABASE()",String.class));
            if(!constraints.containsAll(expectedConstraints)||!triggers.containsAll(expectedTriggers))
                throw new IllegalStateException("The compact local fixture is missing baseline CHECK/FK constraints or guards");
            var relation=jdbc.queryForList("SELECT update_rule,delete_rule FROM information_schema.referential_constraints WHERE constraint_schema=DATABASE() AND constraint_name='fk_workflow_legacy_chat_session'");
            if(relation.size()!=1||!"CASCADE".equals(relation.get(0).get("update_rule"))||!"CASCADE".equals(relation.get(0).get("delete_rule")))
                throw new IllegalStateException("Legacy action fixtures require the actual session UPDATE/DELETE CASCADE relation");
            jdbc.queryForList("SELECT chat_action_session_id,chat_action_id,confirmation_recorded_at,payload_json,legacy_source,legacy_key FROM workflow_instance WHERE 1=0");
            jdbc.queryForList("SELECT kind,owner_user_id,actor_user_id,resource_id,request_id,content_sha256,outcome,revision,payload_json FROM audit_event WHERE 1=0");
            jdbc.queryForList("SELECT namespace,owner_id,scope_key,revision,payload_version,payload_json FROM runtime_state WHERE 1=0");
            if(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE username IN ('inspector.demo','inspector.demo2','supervisor.demo')",Long.class)!=3L)
                throw new IllegalStateException("The compact local fixture must seed the three existing acceptance identities");
        }
        private static void collect(String text,String regex,Set<String> values) {
            var matcher=java.util.regex.Pattern.compile(regex).matcher(text);while(matcher.find())values.add(matcher.group(1));
        }
        @Bean JdbcTemplate jdbc(DataSource source){return new JdbcTemplate(source);}
        @Bean DataSourceTransactionManager transaction(DataSource source){return new DataSourceTransactionManager(source);}
        @Bean ObjectMapper json(){return new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).setSerializationInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL);}
        @Bean SqlSessionTemplate sql(DataSource source)throws Exception{var config=new MybatisConfiguration();config.setMapUnderscoreToCamelCase(true);for(var mapper:List.of(DetectionTaskMapper.class,UserMapper.class,AccountEmployeeBindingMapper.class,EmployeeMapper.class))config.addMapper(mapper);var factory=new MybatisSqlSessionFactoryBean();factory.setDataSource(source);factory.setConfiguration(config);return new SqlSessionTemplate(factory.getObject());}
        @Bean DetectionTaskMapper tasks(SqlSessionTemplate sql){return sql.getMapper(DetectionTaskMapper.class);}
        @Bean UserMapper users(SqlSessionTemplate sql){return sql.getMapper(UserMapper.class);}
        @Bean LoginSessionProperties sessionProperties(){return new LoginSessionProperties();}
        @Bean EmployeeDirectoryApi personnel(SqlSessionTemplate sql){return new EmployeeDirectoryApiImpl(sql.getMapper(EmployeeMapper.class));}
        @Bean LoginEligibilityService eligibility(UserMapper users,SqlSessionTemplate sql,EmployeeDirectoryApi employees,LoginSessionProperties properties){return new LoginEligibilityService(users,sql.getMapper(AccountEmployeeBindingMapper.class),employees,properties);}
        @Bean BusinessUserDirectory directory(UserMapper users){return new BusinessUserDirectoryImpl(users);}
        @Bean QualityReportRepository repository(JdbcTemplate jdbc){return new QualityReportRepository(jdbc);}
        @Bean ReportDocumentRenderer documentRenderer(){return new ReportDocumentRenderer();}
        @Bean QualityReportService reports(QualityReportRepository repository,DetectionTaskMapper tasks,BusinessUserDirectory directory,ObjectMapper json){return new QualityReportService(repository,new ReportInspectionAdapter(tasks,new DetectionTaskAccessPolicy(),repository.jdbc(),json),directory,json);}
        @Bean QualityReportAgentApi api(QualityReportService service,JdbcTemplate jdbc){return new QualityReportAgentApiImpl(service,jdbc);}
        @Bean JdbcAgentJournal journal(JdbcTemplate jdbc,DataSourceTransactionManager transaction,ObjectMapper json){var settings=new AgentJournalProperties();settings.setEnabled(true);return new JdbcAgentJournal(jdbc,transaction,json,settings);}
        @Bean AgentReportGateway gateway(QualityReportAgentApi api,JdbcAgentJournal journal,JdbcTemplate jdbc,DataSourceTransactionManager transaction,ObjectMapper json){return new AgentReportGateway(api,journal,jdbc,transaction,json);}
    }
}
