package com.ruanzhu.doorhandle.module.ai.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory.Identity;
import com.ruanzhu.doorhandle.module.ai.config.AgentModelProperties;
import com.ruanzhu.doorhandle.module.ai.testsupport.FeatureMySql;
import com.ruanzhu.doorhandle.module.ai.testsupport.CompactQuotaFixture;
import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import reactor.core.publisher.Flux;
import javax.sql.DataSource;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@EnabledIfSystemProperty(named="doorhandle.feature.mysql.config",matches=".+")
class ModelUsageRecorderMySqlTest {
    AnnotationConfigApplicationContext context;JdbcTemplate jdbc;ModelUsageRecorder service;Directory directory;CompactQuotaFixture fixture;
    final Map<String,ModelUsageRecorder.Ticket> tickets=new ConcurrentHashMap<>();
    static final String FIRST="dashscope:qwen-feature",SECOND="dashscope:glm-feature";
    @BeforeAll void start()throws Exception{context=new AnnotationConfigApplicationContext();context.register(Config.class,ModelUsageRecorder.class);context.refresh();jdbc=context.getBean(JdbcTemplate.class);service=context.getBean(ModelUsageRecorder.class);directory=context.getBean(Directory.class);fixture=new CompactQuotaFixture(context.getBean(DataSource.class));}
    @AfterAll void close(){try{if(fixture!=null)fixture.close();}finally{if(context!=null)context.close();}}
    @BeforeEach void reset(){jdbc.update("DELETE FROM audit_event");jdbc.update("DELETE FROM llm_usage");jdbc.update("DELETE FROM workflow_instance WHERE parent_workflow_id IS NOT NULL");jdbc.update("DELETE FROM workflow_instance");jdbc.update("DELETE FROM llm_quota");jdbc.update("DELETE FROM users");jdbc.update("INSERT INTO users(id,username,password) VALUES(3,'boss','fixture'),(4,'member','fixture')");tickets.clear();directory.roles.put(3L,true);directory.account.set(new Identity(3,"boss",true));}
    String key(){return UUID.randomUUID().toString();}
    Map<String,Object> usage(long input,long output){return Map.of("modelId",FIRST,"status","COMPLETED","inputTokens",input,"outputTokens",output,"cachedTokens",5);}
    Map<String,Object> entry(String id) {
        return jdbc.queryForMap("SELECT reserved_tokens,spent_tokens FROM llm_quota WHERE scope_type='MODEL' AND model_id=? AND period_key='TOTAL'",id);
    }

    @Test void totalsCountSettledModelEntriesOnceAndExcludeOtherOwners() {

        start("aggregate-one",FIRST);
        finish("aggregate-one",usage(100,20));
        var today=java.time.LocalDate.now(ModelUsageTotals.BEIJING);
        assertThat(ModelUsageTotals.read(jdbc,null,7,today).tokens()).isEqualTo(120);
        assertThat(ModelUsageTotals.read(jdbc,3L,7,today).calls()).isEqualTo(1);
        assertThat(ModelUsageTotals.read(jdbc,4L,7,today).tokens()).isZero();
        assertThat(ModelUsageTotals.read(jdbc,null,7,today.minusDays(1)).calls()).isZero();
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "dashscope:qwen-plus,0", "deepseek:deepseek-chat,0", "openai-official:gpt-fixture,0",
        "gemini:gemini-4-hydrogen,0", "dashscope:qwen-plus,1", "deepseek:deepseek-chat,1",
        "openai-official:gpt-fixture,1", "custom:local,1"
    })
    void noProviderConfigurationOrAvailableBalanceIsNeeded(String model, int oldLimit) {
        jdbc.update("""
                INSERT INTO llm_quota(scope_type,model_id,period_key,total_tokens,expires_at,created_at,updated_at)
                VALUES('MODEL',?,'TOTAL',?,UTC_TIMESTAMP(6)-INTERVAL 1 DAY,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """,model,oldLimit);
        var ticket=start("expired",model);
        service.finished(ticket,Map.of("modelId",model,"status","COMPLETED","inputTokens",100,"outputTokens",20,"cachedTokens",50));
        assertThat(entry(model)).containsEntry("spent_tokens",120L).containsEntry("reserved_tokens",0L);
        assertThat(ModelUsageTotals.read(jdbc,null,7,LocalDate.now(ModelUsageTotals.BEIJING)).tokens()).isEqualTo(120L);
    }

    @Test void missingUsageDoesNotCountAsASettledCall() {
        var ticket=start("missing",FIRST);
        service.finished(ticket,Map.of("modelId",FIRST,"status","COMPLETED"));
        assertThat(ModelUsageTotals.read(jdbc,null,7,LocalDate.now(ModelUsageTotals.BEIJING)).calls()).isZero();
    }

    @Test void confirmedUnsentCallDoesNotIncreaseUsage() {
        var ticket=start("unsent",FIRST);
        service.cancelUnsent(ticket);
        assertThat(entry(FIRST)).containsEntry("reserved_tokens",0L).containsEntry("spent_tokens",0L);
        assertThat(ModelUsageTotals.read(jdbc,null,7,LocalDate.now(ModelUsageTotals.BEIJING)).calls()).isZero();
    }

    @Test void emptyLegacyBalanceDoesNotRerouteTheActualRequest() {
        jdbc.update("""
                INSERT INTO llm_quota(scope_type,model_id,period_key,total_tokens,created_at,updated_at)
                VALUES('MODEL',?,'TOTAL',0,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """,FIRST);
        var primary=mock(Model.class);
        var fallback=mock(Model.class);
        when(primary.getModelName()).thenReturn("primary");
        when(fallback.getModelName()).thenReturn("backup");
        var response=ChatResponse.builder().content(List.of(TextBlock.builder().text("本地脚本响应").build())).build();
        when(primary.stream(anyList(),anyList(),any())).thenReturn(Flux.just(response));
        var settings=new AgentModelProperties();
        settings.setMaxOutputTokens(64);
        var route=new ManagedAgentModel(List.of(new ManagedAgentModel.Candidate(FIRST,"dashscope",primary,circuit()),
                new ManagedAgentModel.Candidate(SECOND,"dashscope",fallback,circuit())),null,settings,true).recorder(service);
        assertThat(routed(route)).isSameAs(response);
        verify(primary,times(1)).stream(anyList(),anyList(),any());
        verify(fallback,never()).stream(anyList(),anyList(),any());
    }
    @Test void failedLedgerCannotEmitAProviderRequestOrTryAnotherProvider(){var primary=mock(Model.class);var fallback=mock(Model.class);when(primary.getModelName()).thenReturn("primary");when(fallback.getModelName()).thenReturn("backup");jdbc.execute("ALTER TABLE workflow_instance ADD CONSTRAINT deny_attempt CHECK(kind<>'LLM_PROVIDER_ATTEMPT' OR resource_id<>'"+FIRST+"')");try{var route=new ManagedAgentModel(List.of(new ManagedAgentModel.Candidate(FIRST,"dashscope",primary,circuit()),new ManagedAgentModel.Candidate(SECOND,"dashscope",fallback,circuit())),null,new AgentModelProperties(),true).recorder(service);assertThatThrownBy(()->routed(route)).isInstanceOf(IllegalStateException.class);verify(primary,never()).stream(anyList(),anyList(),any());verify(fallback,never()).stream(anyList(),anyList(),any());}finally{jdbc.execute("ALTER TABLE workflow_instance DROP CHECK deny_attempt");}}
    @Test void replayedAdmissionCannotAuthorizeAnotherProviderCall() {
        String request=key(),attempt=key();
        var ticket=service.started(identity(),request,attempt,FIRST,200,"TEXT_UTF8_ESTIMATE_V1");
        assertThatThrownBy(()->service.started(identity(),request,attempt,FIRST,200,"TEXT_UTF8_ESTIMATE_V1"))
                .isInstanceOf(ModelAttemptTrace.RecordingException.class);
        assertThat(entry(FIRST)).containsEntry("reserved_tokens",200L);
        service.finished(ticket,usage(20,10));service.finished(ticket,usage(20,10));
        assertThat(entry(FIRST)).containsEntry("reserved_tokens",0L).containsEntry("spent_tokens",30L);
        assertThatThrownBy(()->service.finished(ticket,usage(20,11))).isInstanceOf(ModelAttemptTrace.RecordingException.class);
    }
    @Test void partialUsageOnFailureStaysReservedAndLogoutDoesNotEraseAccounting() {
        var ticket=start("partial",FIRST);
        directory.roles.put(3L,false);
        var partial=Map.<String,Object>of("modelId",FIRST,"status","FAILED","inputTokens",20,"outputTokens",2);
        service.finished(ticket,partial);service.finished(ticket,partial);
        assertThat(jdbc.queryForMap("SELECT reserved_tokens,spent_tokens FROM llm_quota WHERE scope_type='MODEL'"))
                .containsEntry("reserved_tokens",200L).containsEntry("spent_tokens",0L);
        assertThat(jdbc.queryForObject("SELECT status FROM workflow_instance WHERE id=?",String.class,ticket.attemptId()))
                .isEqualTo("NEEDS_REVIEW");
        assertThatThrownBy(()->service.finished(ticket,usage(20,5))).isInstanceOf(ModelAttemptTrace.RecordingException.class);
    }
    private void startMember(String key) {
        var context = new ModelUsageContext(new AgentActor(4,"member",AgentActor.Role.INSPECTOR),"member-fixture-run");
        tickets.put(key, service.started(context,key(),key(),FIRST,200,"TEXT_UTF8_ESTIMATE_V1"));
    }

    @Test void usageOnlyIgnoresOldPersonalLimitsAndCountsBothRolesOnce() {

        jdbc.update("INSERT INTO llm_quota(scope_type,owner_user_id,model_id,total_tokens,created_at,updated_at) VALUES('USER',4,?,0,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))",FIRST);
        startMember("staff");
        finish("staff",usage(10,5));
        start("boss",FIRST);
        finish("boss",usage(20,5));
        var today=java.time.LocalDate.now(ModelUsageTotals.BEIJING);
        var team=ModelUsageTotals.read(jdbc,null,7,today);
        assertThat(team.calls()).isEqualTo(2);
        assertThat(team.tokens()).isEqualTo(40);
        assertThat(ModelUsageTotals.read(jdbc,4L,7,today).tokens()).isEqualTo(15);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM llm_usage u JOIN llm_quota q ON q.id=u.account_id WHERE q.scope_type='USER'",Long.class)).isZero();
    }

    @Test void modelBudgetNeverConsumesAnOldPersonalBalance() {
        startMember("before-grant");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM llm_quota WHERE scope_type='USER'",Long.class)).isZero();
        jdbc.update("INSERT INTO llm_quota(scope_type,owner_user_id,model_id,total_tokens,created_at,updated_at) VALUES('USER',4,?,0,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))",FIRST);
        finish("before-grant",usage(20,10));startMember("after-grant");
        finish("after-grant",usage(40,20));
        assertThat(jdbc.queryForMap("SELECT reserved_tokens,spent_tokens FROM llm_quota WHERE scope_type='USER'"))
                .containsEntry("reserved_tokens",0L).containsEntry("spent_tokens",0L);
        assertThat(entry(FIRST)).containsEntry("spent_tokens",90L);
    }
    @Test void settlementFailureRollsBackBalancesAndLeavesAttemptUnconfirmed() {
        var ticket=start("write-failure",FIRST);
        jdbc.execute("ALTER TABLE llm_usage ADD CONSTRAINT reject_settlement CHECK(entry_type<>'SETTLE')");
        try {
            assertThatThrownBy(()->service.finished(ticket,usage(20,10))).isInstanceOf(ModelAttemptTrace.RecordingException.class);
            assertThat(entry(FIRST)).containsEntry("reserved_tokens",200L).containsEntry("spent_tokens",0L);
            assertThat(jdbc.queryForObject("SELECT status FROM workflow_instance WHERE id=?",String.class,ticket.attemptId())).isEqualTo("STARTED");
        } finally {jdbc.execute("ALTER TABLE llm_usage DROP CHECK reject_settlement");}
        service.finished(ticket,usage(20,10));
        assertThat(entry(FIRST)).containsEntry("spent_tokens",30L).containsEntry("reserved_tokens",0L);
    }
    @Test void officialOpenAiModelIdRecordsUsage() {
        String id="openai-official:gpt-fixture";
        var ticket=start("official",id);
        service.finished(ticket,Map.of("modelId",id,"status","COMPLETED","inputTokens",10,"outputTokens",5));
        assertThat(entry(id)).containsEntry("spent_tokens",15L);
    }

    ModelUsageContext identity(){return new ModelUsageContext(new AgentActor(3,"boss",AgentActor.Role.SUPERVISOR),"quota-fixture-run");}
    ModelUsageRecorder.Ticket start(String key,String model){
        var ticket=service.started(identity(),UUID.randomUUID().toString(),UUID.randomUUID().toString(),model,200,"TEXT_UTF8_ESTIMATE_V1");
        tickets.put(key,ticket);return ticket;
    }
    void finish(String key,Map<String,Object> fields){service.finished(tickets.get(key),fields);}
    ChatResponse routed(ManagedAgentModel route){return route.stream(List.of(),List.of(),null)
            .contextWrite(ctx->ctx.put(ModelUsageContext.CONTEXT_KEY,identity())).blockLast();}

    ModelCircuit circuit(){return new ModelCircuit(2,Duration.ofSeconds(1),Duration.ofSeconds(1));}
    static class Directory implements BusinessUserDirectory{final Map<Long,Boolean> roles=new ConcurrentHashMap<>(Map.of(3L,true));final ThreadLocal<Identity> account=ThreadLocal.withInitial(()->new Identity(3,"boss",true));public Identity authenticated(){return account.get();}public Identity current(long id,String name){return new Identity(id,name,roles.getOrDefault(id,false));}final JdbcTemplate jdbc;Directory(JdbcTemplate jdbc){this.jdbc=jdbc;}public Identity lockCurrent(long id,String name){jdbc.queryForObject("SELECT id FROM users WHERE id=? FOR SHARE",Long.class,id);return current(id,name);}}
    @Configuration @EnableTransactionManagement static class Config {
        @Bean DataSource source(){return FeatureMySql.source();}@Bean JdbcTemplate jdbc(DataSource source){return new JdbcTemplate(source);}@Bean DataSourceTransactionManager transactions(DataSource source){return new DataSourceTransactionManager(source);}@Bean Directory users(JdbcTemplate jdbc){return new Directory(jdbc);}@Bean ObjectMapper json(){return new ObjectMapper().findAndRegisterModules();}
    }
}
