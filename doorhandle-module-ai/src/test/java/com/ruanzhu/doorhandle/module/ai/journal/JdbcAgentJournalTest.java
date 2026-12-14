package com.ruanzhu.doorhandle.module.ai.journal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.module.ai.config.AgentJournalProperties;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.web.server.ResponseStatusException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;

class JdbcAgentJournalTest {
    protected AgentActor alice=new AgentActor(1,"alice",AgentActor.Role.INSPECTOR);
    protected AgentActor bob=new AgentActor(2,"bob",AgentActor.Role.SUPERVISOR);
    protected JdbcTemplate jdbc; protected JdbcAgentJournal journal;
    @BeforeEach void setup() throws Exception {
        var source=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa","");
        jdbc=new JdbcTemplate(source);
        com.ruanzhu.doorhandle.module.ai.testsupport.CompactAgentJournalFixture.install(jdbc);
        var settings=new AgentJournalProperties();settings.setEnabled(true);
        journal=new JdbcAgentJournal(jdbc,new DataSourceTransactionManager(source),new ObjectMapper(),settings);journal.verifySchema();
    }
    private AgentJournal.Run begin(String session,String request) {return journal.begin(alice,session,"employee-main","CHAT",request,"fixture-model");}
    @Test void utcPersistenceKeepsTheExistingBeijingPresentationContract() {
        var run=begin("time-session","time-request");run.finish("COMPLETED");
        var started=jdbc.queryForObject("SELECT started_at FROM agent_run WHERE run_id=?",java.time.LocalDateTime.class,run.id());
        var occurred=jdbc.queryForObject("SELECT occurred_at FROM audit_event WHERE kind='AGENT_RUN' AND journal_run_id=? AND sequence_no=1",java.time.LocalDateTime.class,run.id());
        assertThat(journal.get(alice,run.id()).startedAt()).isEqualTo(started.plusHours(8));
        assertThat(journal.events(alice,run.id(),0,100).get(0).occurredAt()).isEqualTo(occurred.plusHours(8));
    }
    @Test void journalEventsCannotReferenceAnotherOwnerOrAnAbsentRun() {
        var run=begin("owner-link-session","owner-link-request");
        String insert="INSERT INTO audit_event(event_id,kind,owner_user_id,run_id,journal_run_id,sequence_no,action,payload_version,payload_json) VALUES(?,'AGENT_RUN',?,?,?,2,'MODEL_STARTED',1,'{}')";
        assertThatThrownBy(()->jdbc.update(insert,UUID.randomUUID().toString(),bob.userId(),run.id(),run.id())).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        String absent=UUID.randomUUID().toString();
        assertThatThrownBy(()->jdbc.update(insert,UUID.randomUUID().toString(),alice.userId(),absent,absent)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(journal.events(alice,run.id(),0,100)).hasSize(1);run.finish("COMPLETED");
    }
    @Test void professionalRunsUseAnInternalRoleScopedEntryWithoutOpeningPublicConversationEntries(){
        var parent=begin("parent-session","parent-request");
        var child=journal.beginChild(alice,"child-session","detection-task","child-request","fixture-model");
        assertThat(journal.get(alice,child.id()).entryPoint()).isEqualTo("CHILD");
        assertThat(journal.get(alice,child.id()).mainAgent()).isEqualTo("detection-task");
        assertThatThrownBy(()->journal.begin(alice,"other","detection-task","CHAT","external-specialist","fixture-model")).hasMessageContaining("400");
        assertThatThrownBy(()->journal.checkRequest(alice,"CHILD","external-child")).hasMessageContaining("400");
        assertThatThrownBy(()->journal.beginChild(alice,"other","department-analytics","wrong-role","fixture-model")).hasMessageContaining("400");
        assertThatThrownBy(()->journal.get(bob,child.id())).hasMessageContaining("404");
        child.finish("COMPLETED");parent.finish("COMPLETED");
    }
    @Test void leaseUsesDatabaseWallClockWhenLegacyTimestampReadsHaveAnotherTimeZone() {
        var shifted=org.mockito.Mockito.spy(jdbc);
        org.mockito.Mockito.doReturn(java.sql.Timestamp.valueOf(java.time.LocalDateTime.now().minusHours(8)))
                .when(shifted).queryForObject("SELECT CURRENT_TIMESTAMP",java.sql.Timestamp.class);
        var settings=new AgentJournalProperties();settings.setEnabled(true);
        var tested=new JdbcAgentJournal(shifted,new DataSourceTransactionManager(jdbc.getDataSource()),new ObjectMapper(),settings);
        var run=tested.begin(alice,"clock-session","employee-main","CHAT","clock-request","fixture-model");
        assertThat(jdbc.queryForObject("SELECT TIMESTAMPDIFF(SECOND,UTC_TIMESTAMP(6),lease_expires_at) FROM agent_run WHERE run_id=?",Long.class,run.id())).isBetween(60L,95L);
        tested.maintainLeases();
        assertThat(tested.get(alice,run.id()).status()).isEqualTo("RUNNING");
        run.finish("COMPLETED");
    }
    @Test void dottedUsernameSessionCanRunAndReloadButPathAndQueryCharactersAreRejected() {
        String session="sess_inspector.demo_ab12cd34";var run=begin(session,"request-dot");run.finish("COMPLETED");
        assertThat(journal.list(alice,session,null,20)).extracting(AgentJournal.RunView::runId).containsExactly(run.id());
        assertThat(journal.list(bob,session,null,20)).isEmpty();
        for(String invalid:List.of("../secret","sess?user=2","sess/user"))assertThatThrownBy(()->begin(invalid,"request-invalid")).isInstanceOf(ResponseStatusException.class);
    }
    @Test void writesOrderedEventsAndKeepsOnlyOneTerminalAfterRepeatedFinish() {
        var run=begin("s1","request-1");
        run.event("TOOL_STARTED",Map.of("agent","detection-task","tool","get_my_detection_tasks","callId","call-1"));
        run.finish("COMPLETED");run.finish("CANCELLED");
        assertThat(journal.get(alice,run.id()).status()).isEqualTo("COMPLETED");
        assertThat(journal.events(alice,run.id(),0,100)).extracting(AgentJournal.EventView::sequence).containsExactly(1L,2L,3L);
        assertThat(journal.events(alice,run.id(),1,1)).singleElement().satisfies(e->assertThat(e.type()).isEqualTo("TOOL_STARTED"));
        assertThatThrownBy(()->run.event("TOOL_STARTED",Map.of())).isInstanceOf(IllegalStateException.class);
        var next=begin("s1","request-2");next.finish("COMPLETED");
        assertThat(journal.list(alice,"s1",next.id(),20)).extracting(AgentJournal.RunView::runId).containsExactly(run.id());
    }
    @Test void duplicateRequestAndConcurrentSessionCannotCreateAnotherRun() {
        var run=begin("s1","request-1");
        assertThatThrownBy(()->begin("s1","request-2")).isInstanceOf(ResponseStatusException.class).hasMessageContaining("409");
        run.finish("COMPLETED");
        assertThatThrownBy(()->begin("s1","request-1")).isInstanceOf(ResponseStatusException.class).hasMessageContaining("409");
        assertThat(journal.list(alice,"s1",null,100)).hasSize(1);
    }
    @Test void allReadsAndCancellationAreScopedToTheServerActor() {
        var run=begin("s1","request-1");
        assertThat(journal.list(bob,null,null,20)).isEmpty();
        assertThatThrownBy(()->journal.get(bob,run.id())).isInstanceOf(ResponseStatusException.class).hasMessageContaining("404");
        assertThatThrownBy(()->journal.events(bob,run.id(),0,100)).hasMessageContaining("404");
        assertThatThrownBy(()->journal.cancel(bob,run.id())).hasMessageContaining("404");
        assertThatThrownBy(()->journal.list(bob,null,run.id(),20)).hasMessageContaining("404");
        run.bindCancel(()->run.finish("CANCELLED"));
        assertThat(journal.cancel(alice,run.id()).status()).isEqualTo("CANCELLED");
        assertThat(journal.cancel(alice,run.id()).status()).isEqualTo("CANCELLED");
    }
    @Test void rejectsRawPayloadsAndBoundsPagination() {
        var run=begin("s1","request-1");
        assertThatThrownBy(()->run.event("TOOL_STARTED",Map.of("password","private"))).hasMessageContaining("400");
        assertThatThrownBy(()->run.event("TOOL_STARTED",Map.of("agent","PRIVATE secret body"))).hasMessageContaining("400");
        assertThatThrownBy(()->journal.events(alice,run.id(),-1,20)).hasMessageContaining("400");
        assertThatThrownBy(()->journal.events(alice,run.id(),0,101)).hasMessageContaining("400");
        assertThat(journal.events(alice,run.id(),0,100)).hasSize(1);
    }
    @Test void expiredLeaseIsInterruptedAndNeverReplaysTheTool() {
        var run=begin("s1","request-1");
        // 模拟重启后新实例：没有旧运行的本机取消句柄。
        var source=jdbc.getDataSource();var settings=new AgentJournalProperties();settings.setEnabled(true);
        var restarted=new JdbcAgentJournal(jdbc,new DataSourceTransactionManager(source),new ObjectMapper(),settings);
        jdbc.update("UPDATE agent_run SET lease_expires_at=? WHERE run_id=?",java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).minusMinutes(2),run.id());
        restarted.maintainLeases();
        assertThat(restarted.get(alice,run.id()).status()).isEqualTo("INTERRUPTED");
        assertThatThrownBy(()->run.finish("COMPLETED")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->run.event("TOOL_STARTED",Map.of())).isInstanceOf(IllegalStateException.class);
        assertThat(restarted.events(alice,run.id(),0,100)).extracting(AgentJournal.EventView::type).containsExactly("RUN_STARTED","RUN_INTERRUPTED");
        begin("s1","request-2").finish("COMPLETED");
    }
    @Test void concurrentEventProducersHaveUniqueStableSequenceNumbers() throws Exception {
        var run=begin("s1","request-1");var pool=Executors.newFixedThreadPool(4);
        try {
            var jobs=new ArrayList<Future<?>>();
            for(int i=0;i<20;i++)jobs.add(pool.submit(()->run.event("MODEL_STARTED",Map.of("agent","employee-main"))));
            for(var job:jobs)job.get(5,TimeUnit.SECONDS);
        } finally {pool.shutdownNow();}
        run.finish("COMPLETED");
        assertThat(journal.events(alice,run.id(),0,100)).extracting(AgentJournal.EventView::sequence).containsExactlyElementsOf(java.util.stream.LongStream.rangeClosed(1,22).boxed().toList());
    }
    @Test void activeLeaseRenewalDoesNotInterruptAHealthyRunAndOtherInstanceCannotCancelIt() {
        var run=begin("s1","request-1");run.bindCancel(()->run.finish("CANCELLED"));
        journal.maintainLeases();assertThat(journal.get(alice,run.id()).status()).isEqualTo("RUNNING");
        var settings=new AgentJournalProperties();settings.setEnabled(true);
        var other=new JdbcAgentJournal(jdbc,new DataSourceTransactionManager(jdbc.getDataSource()),new ObjectMapper(),settings);
        assertThatThrownBy(()->other.cancel(alice,run.id())).hasMessageContaining("409");
    }
    @Test void slashEventsRetainOnlyCommandAndVersionMetadataAndNeverRawQuestionOrGuidance(){
        var run=begin("slash-session","slash-request");
        run.event("COMMAND_RECEIVED",Map.of("command","skill","policyVersion","skill-command-v1"));
        run.event("SKILL_COMMAND_LOADED",Map.of("skillId","skill-00000000-0000-0000-0000-000000000000","version",1,"sha256","a".repeat(64)));
        assertThatThrownBy(()->run.event("SKILL_COMMAND_LOADED",Map.of("instructions","private"))).hasMessageContaining("400");
        assertThatThrownBy(()->run.event("COMMAND_RECEIVED",Map.of("command","/skill task-guide private-question"))).hasMessageContaining("400");
        run.finish("COMPLETED");assertThat(journal.events(alice,run.id(),0,100)).extracting(AgentJournal.EventView::type).contains("COMMAND_RECEIVED","SKILL_COMMAND_LOADED","RUN_COMPLETED");
        assertThat(journal.events(alice,run.id(),0,100).toString()).doesNotContain("private-question","instructions");
    }
    @Test void reportSummariesProtectTitlesEvenWhenLocalizedOrTruncated() {
        String title = "私人草稿标题";
        for (String status : List.of("DRAFT", "已保存（待提交）", "")) {
            String result = """
                    {"report":{"reportId":"r1","status":"%s","title":"%s"},"narrative":"报告正文"}
                    """.formatted(status, title);
            assertThat(ToolSummaryRedactor.summarizeResult("get_quality_report", result))
                    .contains("r1").doesNotContain(title, "报告正文");
            assertThat(ToolSummaryRedactor.summarizeResult("get_quality_report", result.strip().substring(0, result.strip().length()-1)))
                    .doesNotContain(title, "报告正文");
        }
        assertThat(ToolSummaryRedactor.summarizeArgs("create_report_draft", Map.of("title",title))).doesNotContain(title);
    }

    @Test void persistsRedactedBoundedToolSummariesAndRejectsUnredactedSecrets(){
        var run=begin("summary-session","summary-request");
        String args=ToolSummaryRedactor.summarizeArgs("create_artifact",Map.of("filename","note.md","content","正文内容","apiKey","sk-secret1234567890","url","https://example.com/a?token=hidden"));
        String result=ToolSummaryRedactor.summarizeResult("get_my_detection_tasks","{\"status\":\"OK\",\"source\":\"get_my_detection_tasks\",\"traceId\":\"uuid-1\",\"data\":{\"total\":3,\"items\":[{\"taskId\":\"JC-01\",\"token\":\"Bearer raw-jwt\"}]}}");
        assertThat(args).contains("note.md","[正文 4 字]","[已脱敏]").doesNotContain("正文内容","sk-secret1234567890","hidden");
        assertThat(result).contains("\"status\": \"OK\"","\"total\": 3","JC-01","[已脱敏]").doesNotContain("uuid-1","raw-jwt");
        run.event("TOOL_STARTED",Map.of("agent","detection-task","tool","create_artifact","callId","c1","argsSummary",args));
        run.event("TOOL_COMPLETED",Map.of("agent","detection-task","tool","get_my_detection_tasks","callId","c1","result","SUCCESS","resultSummary",result));
        assertThatThrownBy(()->run.event("TOOL_STARTED",Map.of("agent","detection-task","tool","create_artifact","callId","c2","argsSummary","Bearer unredacted-token"))).hasMessageContaining("400");
        assertThatThrownBy(()->run.event("TOOL_COMPLETED",Map.of("agent","detection-task","tool","create_artifact","callId","c2","resultSummary","x".repeat(301)))).hasMessageContaining("400");
        run.finish("COMPLETED");
        var events=journal.events(alice,run.id(),0,100);
        assertThat(events).anySatisfy(e->{assertThat(e.type()).isEqualTo("TOOL_STARTED");assertThat(e.payload()).containsEntry("argsSummary",args);});
        assertThat(events).anySatisfy(e->{assertThat(e.type()).isEqualTo("TOOL_COMPLETED");assertThat(e.payload()).containsEntry("resultSummary",result);});
    }
}
