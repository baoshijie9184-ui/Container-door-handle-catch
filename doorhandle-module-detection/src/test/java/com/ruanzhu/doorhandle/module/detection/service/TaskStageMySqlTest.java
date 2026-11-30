package com.ruanzhu.doorhandle.module.detection.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.*;
import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.module.detection.api.DetectionAgentReadApiImpl;
import com.ruanzhu.doorhandle.module.detection.entity.DetectionTask;
import com.ruanzhu.doorhandle.module.detection.mapper.DetectionTaskMapper;
import com.ruanzhu.doorhandle.module.detection.security.DetectionTaskAccessPolicy;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import javax.sql.DataSource;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;

/** Real local MySQL schema copy only. Never connects to the 8080 business database. */
@EnabledIfSystemProperty(named="doorhandle.tasknumbers.mysql.config",matches=".+")
class TaskStageMySqlTest {
 static AnnotationConfigApplicationContext context;static JdbcTemplate db;static TaskStageLedger ledger;static TaskNumberSequence sequence;static DetectionTaskMapper mapper;static TransactionTemplate tx;static ObjectMapper json;
 @Configuration @EnableTransactionManagement static class Config {}
 @BeforeAll static void setup()throws Exception{
  json=new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
  var config=json.readTree(Files.readString(Path.of(System.getProperty("doorhandle.tasknumbers.mysql.config"))));
  assertThat(config.path("scope").asText()).isEqualTo("local-disposable-task-numbers");
  assertThat(config.path("database").asText()).matches("stage_verify_[a-f0-9]{12}");
  var source=new DriverManagerDataSource(config.path("url").asText(),config.path("username").asText(),config.path("password").asText());
  db=new JdbcTemplate(source);assertThat(db.queryForObject("SELECT DATABASE()",String.class)).isEqualTo(config.path("database").asText());
  assertThat(db.queryForObject("SELECT @@server_uuid",String.class)).isEqualTo(config.path("serverUuid").asText());
  var manager=new DataSourceTransactionManager(source);tx=new TransactionTemplate(manager);
  context=new AnnotationConfigApplicationContext();context.register(Config.class);context.registerBean(DataSource.class,()->source);context.registerBean(JdbcTemplate.class,()->db);context.registerBean(ObjectMapper.class,()->json);context.registerBean(DataSourceTransactionManager.class,()->manager);context.register(TaskNumberSequence.class,TaskStageLedger.class);context.refresh();
  ledger=context.getBean(TaskStageLedger.class);sequence=context.getBean(TaskNumberSequence.class);
  var cfg=new MybatisConfiguration();cfg.setMapUnderscoreToCamelCase(true);cfg.addMapper(DetectionTaskMapper.class);
  var factory=new MybatisSqlSessionFactoryBean();factory.setDataSource(source);factory.setConfiguration(cfg);mapper=new SqlSessionTemplate(factory.getObject()).getMapper(DetectionTaskMapper.class);
 }
 @AfterAll static void close(){if(context!=null)context.close();}
 private DetectionTask task(){var t=new DetectionTask();t.setTaskId("stage_"+UUID.randomUUID().toString().replace("-",""));t.setTaskType("BATCH");t.setStatus("UPLOADED");t.setCreatedBy("stage-owner");t.setTotalImages(2);t.setProcessedImages(0);t.setCreatedAt(LocalDateTime.now());t.setUpdatedAt(t.getCreatedAt());mapper.insert(t);return t;}
 @Test void stagesAreIndependentIdempotentAndOldResultsSurviveAnotherModelRound(){
  var t=task();tx.execute(s->{ledger.upload(t);ledger.detection(t);return null;});String upload=t.getUploadNumber(),first=t.getDetectionNumber();
  assertThat(upload).startsWith("SC-");assertThat(first).startsWith("JC-");assertThat(t.getVerificationNumber()).isNull();
  tx.execute(s->{ledger.upload(t);ledger.detection(t);return null;});assertThat(t.getDetectionNumber()).isEqualTo(first);
  t.setStatus("COMPLETED");t.setProcessedImages(2);t.setDefectCount(1);
  tx.execute(s->{ledger.verification(t);t.setReviewStatus("REVIEWED");t.setReviewConclusion("CONFIRMED_DEFECT");t.setReviewer("stage-owner");t.setReviewedAt(LocalDateTime.now());ledger.capture(t);mapper.updateById(t);return null;});String review=t.getVerificationNumber();assertThat(review).startsWith("JY-");
  tx.execute(s->{ledger.nextDetection(t);t.setStatus("DETECTING");t.setProcessedImages(0);t.setReviewStatus("PENDING");t.setReviewConclusion(null);ledger.capture(t);mapper.updateById(t);return null;});
  assertThat(t.getUploadNumber()).isEqualTo(upload);assertThat(t.getDetectionNumber()).isNotEqualTo(first);assertThat(t.getVerificationNumber()).isNull();
  assertThat(ledger.snapshot(first).getProcessedImages()).isEqualTo(2);assertThat(ledger.snapshot(review).getReviewConclusion()).isEqualTo("CONFIRMED_DEFECT");
  assertThat(ledger.history(t).stream().filter(TaskStageLedger.Stage::historical)).hasSize(2);
  assertThatThrownBy(()->db.update("UPDATE runtime_state SET payload_json=JSON_OBJECT() WHERE namespace='TASK_STAGE' AND scope_key=?",first)).isInstanceOf(Exception.class);
  assertThatThrownBy(()->db.update("DELETE FROM runtime_state WHERE namespace='TASK_STAGE' AND scope_key=?",review)).isInstanceOf(Exception.class);
 }
 @Test void publicLookupAndHistoricalAgentReadEnforceCurrentOwnership(){
  var t=task();tx.execute(s->{ledger.upload(t);ledger.detection(t);return null;});String first=t.getDetectionNumber();
  t.setStatus("COMPLETED");t.setProcessedImages(2);tx.execute(s->{ledger.capture(t);mapper.updateById(t);return null;});
  tx.execute(s->{ledger.nextDetection(t);t.setProcessedImages(0);mapper.updateById(t);ledger.capture(t);return null;});
  var policy=new DetectionTaskAccessPolicy();var lookup=new DetectionTaskReferences(mapper,policy,db);
  var own=new AgentActor(1001,"stage-owner",AgentActor.Role.INSPECTOR);var other=new AgentActor(1002,"stage-other",AgentActor.Role.INSPECTOR);
  assertThat(lookup.readable(own,List.of(first))).singleElement().satisfies(r->assertThat(r.taskNumber()).isEqualTo(first));
  assertThat(lookup.readable(other,List.of(first,t.getTaskId()))).isEmpty();
  var api=new DetectionAgentReadApiImpl(mapper,policy);ReflectionTestUtils.setField(api,"stages",ledger);
  assertThat(api.task(own,first).processedImages()).isEqualTo(2);assertThat(api.task(own,t.getTaskId()).processedImages()).isEqualTo(0);
  assertThatThrownBy(()->api.task(other,first)).isInstanceOf(SecurityException.class);
 }
 @Test void concurrentNumbersAreUniqueAndRollbackDoesNotReuseAReservedNumber()throws Exception{
  var pool=Executors.newFixedThreadPool(4);try{var results=new HashSet<String>();var jobs=new ArrayList<Future<String>>();for(int n=0;n<16;n++)jobs.add(pool.submit(()->sequence.next("JC")));for(var f:jobs)results.add(f.get(15,TimeUnit.SECONDS));assertThat(results).hasSize(16);}finally{pool.shutdownNow();}
  var reserved=new String[1];assertThatThrownBy(()->tx.execute(s->{reserved[0]=sequence.next("JY");throw new IllegalStateException("rollback");})).isInstanceOf(IllegalStateException.class);
  assertThat(Long.parseLong(sequence.next("JY").substring(3))).isGreaterThan(Long.parseLong(reserved[0].substring(3)));
 }
 @Test void historicalBackfillSnapshotsDeserializeAndNoDefaultPendingFlagInventsVerification(){
  var references=db.queryForList("SELECT scope_key FROM runtime_state WHERE namespace='TASK_STAGE' AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.origin'))='HISTORICAL_EVIDENCE' ORDER BY owner_id LIMIT 1000",String.class);
  assertThat(references).isNotEmpty();for(String number:references)assertThat(ledger.snapshot(number).getTaskId()).isNotBlank();
  assertThat(db.queryForObject("SELECT COUNT(*) FROM detection_task WHERE verification_number IS NOT NULL AND task_id NOT LIKE 'stage_%' AND NOT ((assigned_at IS NOT NULL AND NULLIF(assignee,'') IS NOT NULL AND status IN ('COMPLETED','PARTIAL_FAILED')) OR (review_status='REVIEWED' AND reviewed_at IS NOT NULL AND NULLIF(review_conclusion,'') IS NOT NULL))",Integer.class)).isZero();
 }
}
