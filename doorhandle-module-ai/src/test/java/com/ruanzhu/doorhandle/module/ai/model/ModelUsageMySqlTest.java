package com.ruanzhu.doorhandle.module.ai.model;

import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.module.ai.api.ModelUsageController;
import com.ruanzhu.doorhandle.module.ai.testsupport.CompactQuotaFixture;
import com.ruanzhu.doorhandle.module.ai.testsupport.FeatureMySql;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@EnabledIfSystemProperty(named="doorhandle.feature.mysql.config",matches=".+")
class ModelUsageMySqlTest {
    AnnotationConfigApplicationContext context;CompactQuotaFixture fixture;JdbcTemplate jdbc;
    ModelUsageService service;Directory users;

    @BeforeAll void start() {
        context=new AnnotationConfigApplicationContext();
        context.getEnvironment().getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource("quota-test",Map.of("app.model-budget.enabled","true")));
        context.register(Config.class,ModelUsageService.class);context.refresh();
        jdbc=context.getBean(JdbcTemplate.class);service=context.getBean(ModelUsageService.class);users=context.getBean(Directory.class);
    }
    @BeforeEach void setup()throws Exception {
        fixture=new CompactQuotaFixture(context.getBean(DataSource.class));
        jdbc.update("INSERT INTO users(id,username,password,role) VALUES(3,'boss','fixture','SUPERVISOR'),(4,'alice','fixture','INSPECTOR'),(5,'bob','fixture','OPERATOR'),(6,'admin','fixture','ADMIN')");
        as(4);
    }
    @AfterEach void clean(){if(fixture!=null){fixture.close();fixture=null;}users.identity.remove();}
    @AfterAll void stop(){if(context!=null)context.close();}
    void as(long id){users.identity.set(id);}
    void failure(Runnable operation,int code){assertThatThrownBy(operation::run).isInstanceOfSatisfying(BusinessException.class,error->assertThat(error.getCode()).isEqualTo(code));}

    private void settle(long actor, int tokens, java.time.LocalDate day) {
        String id = UUID.randomUUID().toString();
        String hash = "a".repeat(64);
        jdbc.update("""
                INSERT INTO workflow_instance(workflow_id,kind,idempotency_scope,request_id,request_sha256,
                    owner_user_id,actor_user_id,status,payload_version,payload_json)
                VALUES(?,'LLM_REQUEST',?,?,?,?,?,'OPEN',1,'{}')
                """, id, "OWNER:"+actor, id, hash, actor, actor);
        long root = jdbc.queryForObject("SELECT id FROM workflow_instance WHERE workflow_id=?", Long.class, id);
        String attempt = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO workflow_instance(workflow_id,kind,idempotency_scope,request_id,request_sha256,
                    owner_user_id,actor_user_id,parent_workflow_id,resource_type,resource_id,status,payload_version,payload_json)
                VALUES(?,'LLM_PROVIDER_ATTEMPT',?,?,?,?,?,?,'LLM_MODEL','fixture:usage','RESERVED',1,'{}')
                """, attempt, "LLM_REQUEST:"+root, attempt, hash, actor, actor, root);
        var midnight = day.atStartOfDay(ModelUsageTotals.BEIJING).withZoneSameInstant(java.time.ZoneOffset.UTC);
        jdbc.update("""
                INSERT INTO llm_usage(account_id,root_operation_id,operation_id,entry_key,entry_type,spent_delta,
                    input_tokens,output_tokens,cached_tokens,request_sha256,actor_user_id,created_at)
                SELECT q.id,?,w.id,'FINAL','SETTLE',?,?,2,1,?,?,?
                FROM llm_quota q JOIN workflow_instance w ON w.workflow_id=?
                WHERE q.model_id='fixture:usage'
                """, root, tokens, tokens-2, hash, actor, midnight.toLocalDateTime(), attempt);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "4,mine,7,1,12", "4,mine,30,2,54", "5,mine,7,1,22", "5,mine,30,1,22",
        "3,team,7,3,66", "3,team,30,4,108", "6,team,7,3,66", "6,team,30,4,108"
    })
    void totalsCountEachSettledModelCallOnce(long actor, String scope, int days, long calls, long tokens) {
        as(actor);
        jdbc.update("""
                INSERT INTO llm_quota(scope_type,owner_user_id,model_id,period_key,created_at,updated_at)
                VALUES('MODEL',NULL,'fixture:usage','TOTAL',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)),
                      ('USER',4,'fixture:usage','TOTAL',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """);
        var today = java.time.LocalDate.now(ModelUsageTotals.BEIJING);
        settle(4,12,today.minusDays(6));
        settle(5,22,today);
        settle(3,32,today);
        settle(4,42,today.minusDays(29));
        settle(5,52,today.minusDays(30));
        settle(4,62,today.plusDays(1));
        assertThat(service.analytics(scope,days)).isEqualTo(
                new ModelUsageTotals(scope,today.minusDays(days-1),today,calls,tokens));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"4,team,403","3,mine,403","4,all,400","3,user,400"})
    void invalidOrForeignScopeIsRejected(long actor, String scope, int code) {
        as(actor);
        failure(() -> service.analytics(scope,7),code);
    }

    @Test void roleChangesTakeEffectOnTheNextRead() {
        assertThat(service.analytics("mine",7).calls()).isZero();
        jdbc.update("UPDATE users SET role='SUPERVISOR' WHERE id=4");
        failure(() -> service.analytics("mine",7),403);
        assertThat(service.analytics("team",7).calls()).isZero();
    }

    @Test void usageScopeIsBoundToCurrentRoleAndNeverCached() throws Exception {
        var http=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new ModelUsageController(service))
                .setControllerAdvice(new com.ruanzhu.doorhandle.common.GlobalExceptionHandler()).build();
        http.perform(get("/api/agent/model-quotas/analytics").param("scope","mine"))
                .andExpect(header().string("Cache-Control","private, no-store"))
                .andExpect(jsonPath("$.data.calls").value(0)).andExpect(jsonPath("$.data.tokens").value(0));
        failure(()->service.analytics("team",7),403);
        as(3);
        failure(()->service.analytics("mine",7),403);
        assertThat(service.analytics("team",30).scope()).isEqualTo("team");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_instance",Long.class)).isZero();
    }

    static final class Directory implements BusinessUserDirectory {
        final JdbcTemplate jdbc;final ThreadLocal<Long> identity=ThreadLocal.withInitial(()->4L);
        Directory(JdbcTemplate jdbc){this.jdbc=jdbc;}
        public Identity authenticated(){return read(identity.get(),null,false);}
        public Identity current(long id,String name){return read(id,name,false);}
        public Identity lockCurrent(long id,String name){return read(id,name,true);}
        private Identity read(long id,String name,boolean lock) {
            var row=jdbc.queryForMap("SELECT username,role FROM users WHERE id=?"+(lock?" FOR SHARE":""),id);
            String username=row.get("username").toString();if(name!=null&&!name.equals(username))throw new SecurityException();
            return new Identity(id,username,Set.of("SUPERVISOR","ADMIN").contains(row.get("role")));
        }
    }
    @Configuration @EnableTransactionManagement static class Config {
        @Bean DataSource source(){return FeatureMySql.source();}
        @Bean JdbcTemplate jdbc(DataSource source){return new JdbcTemplate(source);}
        @Bean DataSourceTransactionManager transactions(DataSource source){return new DataSourceTransactionManager(source);}
        @Bean Directory users(JdbcTemplate jdbc){return new Directory(jdbc);}
    }
}
