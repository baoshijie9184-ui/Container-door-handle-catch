package com.ruanzhu.doorhandle.module.detection.service;

import com.ruanzhu.doorhandle.module.detection.api.ReportInspectionAdapter;

import com.ruanzhu.doorhandle.module.report.service.QualityReportService;

import com.ruanzhu.doorhandle.framework.sequence.TaskNumberSequence;
import com.ruanzhu.doorhandle.module.device.service.CollectionDispatchUploads;
import com.ruanzhu.doorhandle.module.device.service.FieldDispatchService;
import com.ruanzhu.doorhandle.module.device.entity.Device;
import com.ruanzhu.doorhandle.module.device.entity.Employee;
import com.ruanzhu.doorhandle.module.device.mapper.DeviceMapper;
import com.ruanzhu.doorhandle.module.device.mapper.EmployeeMapper;
import com.ruanzhu.doorhandle.contracts.agent.OperationsAuditApi;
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
import static org.mockito.Mockito.*;
import com.ruanzhu.doorhandle.contracts.agent.AgentUserDirectory;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.module.detection.service.impl.DetectionTaskServiceImpl;
import com.ruanzhu.doorhandle.module.detection.dto.detection.*;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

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
  context=new AnnotationConfigApplicationContext();context.register(Config.class);context.registerBean(DataSource.class,()->source);context.registerBean(JdbcTemplate.class,()->db);context.registerBean(ObjectMapper.class,()->json);context.registerBean(DataSourceTransactionManager.class,()->manager);context.register(TaskNumberSequence.class,TaskStageLedger.class,CollectionDispatchUploads.class);context.refresh();
  ledger=context.getBean(TaskStageLedger.class);sequence=context.getBean(TaskNumberSequence.class);
  var cfg=new MybatisConfiguration();cfg.setMapUnderscoreToCamelCase(true);cfg.addMapper(DetectionTaskMapper.class);
  var factory=new MybatisSqlSessionFactoryBean();factory.setDataSource(source);factory.setConfiguration(cfg);mapper=new SqlSessionTemplate(factory.getObject()).getMapper(DetectionTaskMapper.class);
 }
 @AfterAll static void close(){if(context!=null)context.close();}
 private DetectionTask task(){return insertTask("stage_"+UUID.randomUUID().toString().replace("-",""),"UPLOADED");}
 private DetectionTask insertTask(String id,String status){var t=new DetectionTask();t.setTaskId(id);t.setTaskType("BATCH");t.setStatus(status);t.setCreatedBy("stage-owner");t.setTotalImages(2);t.setProcessedImages(0);t.setCreatedAt(LocalDateTime.now());t.setUpdatedAt(t.getCreatedAt());mapper.insert(t);return t;}
 @Test void modelRegistrationFollowsWorkerMappingAndThresholdBelongsToEachCall() {
  var actors = mock(BusinessUserDirectory.class);
  var actor = new BusinessUserDirectory.Identity(19L, "SUP-001", true);
  when(actors.authenticated()).thenReturn(actor);
  when(actors.lockCurrent(19L, "SUP-001")).thenReturn(actor);
  var identity = org.mockito.Mockito.spy(new com.ruanzhu.doorhandle.module.model.service.ModelMutationIdentity(actors));
  org.mockito.Mockito.doReturn("register-731").when(identity).requestId();
  var worker = mock(com.ruanzhu.doorhandle.module.model.service.DetectionWorkerModels.class);
  var loaded = new java.util.LinkedHashMap<Integer,String>();
  when(worker.loaded()).thenReturn(loaded);
  var calls = new com.ruanzhu.doorhandle.module.model.service.DetectionModelCalls(
      db, actors, identity, context.getBeanProvider(OperationsAuditApi.class), worker);
  tx.executeWithoutResult(status -> {
   int id = 930731;
   var input = new com.ruanzhu.doorhandle.module.model.service.DetectionModelCalls.Input(
       java.math.BigDecimal.valueOf(id), "细部复核");
   var registered = calls.create(input);
   assertThat(registered.available()).isFalse();
   assertThat(calls.create(input)).isEqualTo(registered);
   assertThat(calls.list()).contains(registered);
   assertThatThrownBy(() -> calls.invocation(null,id,null,null,null)).hasMessageContaining("尚未映射");
   org.mockito.Mockito.doReturn("another-command").when(identity).requestId();
   assertThatThrownBy(() -> calls.create(input)).hasMessageContaining("编号已存在");
   loaded.put(id,"abcdef0123456789");
   assertThat(calls.list()).filteredOn(row -> row.modelId()==id).singleElement()
       .satisfies(row -> { assertThat(row.modelName()).isEqualTo("细部复核"); assertThat(row.available()).isTrue(); });
   var threshold = new java.math.BigDecimal("0.7315");
   for (var value : java.util.List.of(threshold, java.math.BigDecimal.ZERO, java.math.BigDecimal.ONE)) {
    var single = calls.invocation(null,id,value,null,null);
    var folder = calls.invocation(null,null,null,id,value);
    assertThat(single).isEqualTo(folder);
    assertThat(single.threshold()).isEqualByComparingTo(value);
    assertThat(single.version()).isEqualTo(loaded.get(id));
   }
   assertThat(calls.invocation(registered.id(),id,null,null,null).threshold()).isEqualByComparingTo("0.5");
   assertThatThrownBy(() -> calls.invocation(registered.id(),id+1,null,null,null)).hasMessageContaining("不一致");
   assertThatThrownBy(() -> calls.invocation(null,id,new java.math.BigDecimal("1.01"),null,null)).hasMessageContaining("阈值");
   assertThatThrownBy(() -> calls.remove(UUID.fromString(registered.id()))).hasMessageContaining("解除模型映射");
   loaded.put(id,"fedcba9876543210");
   assertThat(calls.invocation(null,id,null,null,null).version()).isEqualTo(loaded.get(id));
   loaded.clear();
   var linked = task();
   db.update("UPDATE detection_task SET model_id=? WHERE task_id=?", id,linked.getTaskId());
   assertThatThrownBy(() -> calls.remove(UUID.fromString(registered.id()))).hasMessageContaining("引用");
   db.update("DELETE FROM detection_task WHERE task_id=?",linked.getTaskId());
   calls.remove(UUID.fromString(registered.id()));
   assertThat(calls.list()).noneMatch(row -> row.modelId()==id);
   assertThat(db.queryForObject("SELECT COUNT(*) FROM model_management WHERE model_id=?",Integer.class,id)).isZero();
   status.setRollbackOnly();
  });
 }
 @Test void collectionOrdersAndConfirmedUploadsShareOneSuffix() throws Exception {
  var people = mock(EmployeeMapper.class);
  var devices = mock(DeviceMapper.class);
  var employee = new Employee();
  employee.setId(731L);employee.setName("采集员");employee.setEmployeeType("COLLECTION");
  employee.setStatus("ACTIVE");employee.setEmployeeNumber("COL-731");
  when(people.selectForUsageReference(731L)).thenReturn(employee);
  var camera = new Device();
  camera.setId(731L);camera.setDeviceCode("CAM-731");camera.setDeviceType(Device.IMAGE_CAPTURE);
  when(devices.selectForUsageReference(731L)).thenReturn(camera);
  var actors = mock(BusinessUserDirectory.class);
  when(actors.authenticated()).thenReturn(new BusinessUserDirectory.Identity(19,"SUP-001",true));
  var uploads = context.getBean(CollectionDispatchUploads.class);
  var service = new FieldDispatchService(db,people,devices,actors,context.getBeanProvider(OperationsAuditApi.class),json,sequence,uploads);
  var request = new FieldDispatchService.CreateRequest("COLLECTION",731L,731L,"现场采集","总装一线","上海",2,null,null,null,null);
  var order = tx.execute(s -> service.createTask(request));
  String cj = (String) order.get("dispatchId");
  assertThat(cj).matches("CJ-[0-9]{3,}");
  assertThat(order.get("city")).isEqualTo("上海市");
  assertThat(uploads.records()).doesNotContainKey(cj);
  assertThatThrownBy(() -> ledger.reserveForCollection("early",cj,"COL-731","CAM-731","上海市"))
      .hasMessageContaining("先完成采集");
  tx.execute(s->service.updateStatus(cj,new FieldDispatchService.StatusUpdateRequest("COMPLETED","硬盘交接")));
  assertThat(service.handoffs()).anyMatch(row->cj.equals(row.get("collectionNumber")));
  when(actors.authenticated()).thenReturn(new BusinessUserDirectory.Identity(28,"DET-001",false));
  assertThat(service.handoffs()).anyMatch(row->cj.equals(row.get("collectionNumber")));
  verify(actors).lockDetectionEmployee(28,"DET-001");
  when(actors.authenticated()).thenReturn(new BusinessUserDirectory.Identity(19,"SUP-001",true));
  assertThatThrownBy(() -> ledger.reserveForCollection("wrong-city",cj,"COL-731","CAM-731","天津市"))
      .hasMessageContaining("采集城市与派单不符");
  assertThatThrownBy(() -> ledger.reserveForCollection("wrong",cj,"COL-731","CAM-732","上海市"))
      .hasMessageContaining("设备与派单不符");
  assertThatThrownBy(() -> tx.execute(s -> {
      ledger.reserveForCollection("aborted",cj,"COL-731","CAM-731","上海市");
      throw new IllegalStateException("abort");
  })).hasMessage("abort");

  // A completed legacy CJ acquires the uploaded city in the same transaction as its SC.
  tx.executeWithoutResult(status -> {
      db.update("UPDATE runtime_state SET payload_json=JSON_REMOVE(payload_json,'$.city') WHERE namespace='FIELD_DISPATCH_TASK' AND scope_key=?",cj);
      ledger.reserveForCollection("legacy-city",cj,"COL-731","CAM-731","宁波");
      assertThat(db.queryForObject("SELECT payload_json->>'$.city' FROM runtime_state WHERE namespace='FIELD_DISPATCH_TASK' AND scope_key=?",String.class,cj)).isEqualTo("宁波市");
      status.setRollbackOnly();
  });
  assertThat(service.handoffs()).anyMatch(row -> cj.equals(row.get("collectionNumber")) && "上海市".equals(row.get("city")));

  // Two simultaneous uploads for one planned order must produce just one SC.
  var pool = Executors.newFixedThreadPool(2);
  var ready = new CountDownLatch(2);
  Callable<DetectionTask> submit = () -> {
      ready.countDown();ready.await(5,TimeUnit.SECONDS);
      try {
          return tx.execute(s -> {
              // Match the web flow's lock order. Reserve the collection before inserting its task.
              String id = "stage_"+UUID.randomUUID().toString().replace("-","");
              ledger.reserveForCollection(id,cj,"COL-731","CAM-731","上海市");
              var t = insertTask(id,"UPLOADING");
              ledger.upload(t);return t;
          });
      } catch(com.ruanzhu.doorhandle.common.BusinessException used) {
          if (used.getCode()!=409) throw used;
          return null;
      }
  };
  DetectionTask winner;
  try {
      var attempts=pool.invokeAll(List.of(submit,submit),18,TimeUnit.SECONDS);
      var successes=new ArrayList<DetectionTask>();
      for(var attempt:attempts){var t=attempt.get();if(t!=null)successes.add(t);}
      assertThat(successes).hasSize(1);winner=successes.get(0);
  } finally {pool.shutdownNow();}
  assertThat(winner.getUploadNumber()).isEqualTo("SC"+cj.substring(2));
  assertThat(uploads.records().get(cj).get("uploadNumber")).isNull();
  assertThat(service.handoffs()).noneMatch(row->cj.equals(row.get("collectionNumber")));
  var diskUploader = new BusinessUserDirectory.Identity(28,"DET-001",false);
  when(actors.authenticated()).thenReturn(diskUploader);
  var storage = mock(com.ruanzhu.doorhandle.module.infra.service.OssStorageService.class);
  var approval = new DetectionUploadApproval(db,actors,mock(DetectionWorkUnitAudit.class),storage);
  String prefix = "CDHC/员工/DET-001/SC/"+winner.getUploadNumber()+"/images/";
  var manifest = List.of(prefix+"front.jpg",prefix+"back.jpg");
  db.update("UPDATE detection_task SET created_by=?,source_oss_prefix=?,original_image_keys_json=? WHERE id=?",
      diskUploader.username(),prefix,json.writeValueAsString(manifest),winner.getId());
  when(storage.objectSize(manifest.get(0))).thenReturn(120L);
  assertThat(approval.inspectManifestObjects(prefix,manifest,Map.of(),1024).verified()).isFalse();
  assertThat(uploads.records().get(cj).get("uploadNumber")).isNull();
  when(storage.objectSize(manifest.get(1))).thenReturn(180L);
  tx.executeWithoutResult(s -> {
      assertThat(approval.inspectManifestObjects(prefix,manifest,Map.of(),1024).verified()).isTrue();
      assertThat(approval.markVerifiedUploadComplete(winner.getTaskId())).isFalse();
      ledger.confirmCollectionUpload(winner);
  });
  assertThat(db.queryForObject("SELECT upload_approval_status FROM detection_task WHERE id=?",String.class,winner.getId())).isEqualTo("DRAFT");
  ledger.confirmCollectionUpload(winner);
  when(actors.authenticated()).thenReturn(new BusinessUserDirectory.Identity(19,"SUP-001",true));
  assertThat(uploads.records().get(cj)).containsEntry("uploadNumber",winner.getUploadNumber());
  assertThat(db.queryForObject("SELECT state_code FROM runtime_state WHERE namespace='FIELD_DISPATCH_TASK' AND scope_key=?",String.class,cj)).isEqualTo("COMPLETED");
  var response=service.listTasks("COLLECTION",null,cj);
  assertThat((List<?>)response.get("records")).hasSize(1);
  var downstream=task();ledger.linkUpload(downstream,winner.getTaskId());
  assertThat(uploads.records().get(cj)).containsEntry("imageCount",2);
  var cancelled=tx.execute(s->service.createTask(request));
  String voidId=(String)cancelled.get("dispatchId");
  tx.execute(s->service.updateStatus(voidId,new FieldDispatchService.StatusUpdateRequest("CANCELLED","")));
  assertThatThrownBy(()->ledger.reserveForCollection("void",voidId,"COL-731","CAM-731","上海市")).hasMessageContaining("已取消");
 }
 @Test void stagesAreIndependentIdempotentAndOldResultsSurviveAnotherModelRound(){
  var t=task();tx.execute(s->{ledger.upload(t);ledger.detection(t);return null;});String upload=t.getUploadNumber(),first=t.getDetectionNumber();
  assertThat(upload).startsWith("SC-");assertThat(first).isEqualTo("JC"+upload.substring(2));assertThat(t.getVerificationNumber()).isNull();
  tx.execute(s->{ledger.upload(t);ledger.detection(t);return null;});assertThat(t.getDetectionNumber()).isEqualTo(first);
  t.setStatus("COMPLETED");t.setProcessedImages(2);t.setDefectCount(1);
  tx.execute(s->{ledger.verification(t);t.setReviewStatus("REVIEWED");t.setReviewConclusion("CONFIRMED_DEFECT");t.setReviewer("stage-owner");t.setReviewedAt(LocalDateTime.now());ledger.capture(t);mapper.updateById(t);return null;});String review=t.getVerificationNumber();assertThat(review).startsWith("FJ-");
  tx.execute(s->{ledger.nextDetection(t);t.setStatus("DETECTING");t.setProcessedImages(0);t.setReviewStatus("PENDING");t.setReviewConclusion(null);ledger.capture(t);mapper.updateById(t);return null;});
  assertThat(t.getUploadNumber()).isEqualTo(upload);assertThat(t.getDetectionNumber()).isNotEqualTo(first);assertThat(t.getVerificationNumber()).isNull();
  assertThat(ledger.snapshot(first).getProcessedImages()).isEqualTo(2);assertThat(ledger.snapshot(review).getReviewConclusion()).isEqualTo("CONFIRMED_DEFECT");
  assertThat(ledger.history(t).stream().filter(TaskStageLedger.Stage::historical)).hasSize(2);
  assertThatThrownBy(()->db.update("UPDATE runtime_state SET payload_json=JSON_OBJECT() WHERE namespace='BATCH_STAGE' AND scope_key=?",first)).isInstanceOf(Exception.class);
  assertThatThrownBy(()->db.update("DELETE FROM runtime_state WHERE namespace='BATCH_STAGE' AND scope_key=?",review)).isInstanceOf(Exception.class);
 }
 @Test void openReportMigrationEvidenceOnlyReversesTheExactPresentationChanges() throws Exception {
  var evidence=db.queryForList("SELECT scope_key,payload_json FROM runtime_state WHERE namespace='REPORT_SOURCE_RENUMBER'");
  assertThat(evidence).isNotEmpty();
  for(var row:evidence){
   var t=mapper.selectOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<DetectionTask>().eq("task_id",row.get("scope_key")));
   var delta=json.readTree(row.get("payload_json").toString());
   var previous=ReportInspectionAdapter.beforeRenumbering(t,delta);
   assertThat(previous).isNotNull();
   assertThat(previous.getVersion()).isEqualTo(delta.path("before").path("version").asLong());
   assertThat(previous.getTaskId()).isEqualTo(t.getTaskId());
   t.setReviewConclusion("CHANGED_BUSINESS_FACT");
   assertThat(ReportInspectionAdapter.beforeRenumbering(t,delta).getReviewConclusion()).isEqualTo("CHANGED_BUSINESS_FACT");
   t.setVersion(t.getVersion()+1);
   assertThat(ReportInspectionAdapter.beforeRenumbering(t,delta)).isNull();
  }
 }
 @Test void separateWorkOrdersForTheSameUploadGetDistinctRunsWithTheSameSuffix() {
  var source=task();var a=task();var b=task();
  tx.execute(s->{ledger.upload(source);ledger.linkUpload(a,source.getTaskId());ledger.detection(a);
    ledger.linkUpload(b,source.getTaskId());ledger.detection(b);ledger.verification(b);return null;});
  String suffix=source.getUploadNumber().substring(3);
  assertThat(a.getDetectionNumber()).isEqualTo("JC-"+suffix);
  assertThat(b.getDetectionNumber()).isEqualTo("JC-R2-"+suffix);
  assertThat(b.getVerificationNumber()).isEqualTo("FJ-R2-"+suffix);
  assertThat(ledger.snapshot(b.getVerificationNumber()).getTaskId()).isEqualTo(b.getTaskId());
 }
 @Test void reservedAgentTransferAndTaskUseTheSameUploadFolderAcrossTransactions() {
  var t=task();
  String first=ledger.reserveUpload(t.getTaskId());
  assertThat(ledger.reserveUpload(t.getTaskId())).isEqualTo(first);
  tx.execute(s->{ledger.upload(t);return null;});assertThat(t.getUploadNumber()).isEqualTo(first);
  assertThat(ledger.history(t).get(0).number()).isEqualTo(first);
 }
 @Test void verificationFollowsTheCurrentModelOperatorAcrossRounds() {
  var gate=new IndependentVerification(db);
  var task=task(); tx.execute(s->{ledger.upload(task);ledger.detection(task);ledger.recordDetector(task,28);ledger.capture(task);return null;});
  assertThat(gate.detector(task.getTaskId())).isEqualTo(28L);
  assertThatThrownBy(()->gate.check(task.getTaskId(),28)).hasMessage(IndependentVerification.SAME_OPERATOR);
  gate.check(task.getTaskId(),29);
  tx.execute(s->{ledger.nextDetection(task);return null;});
  assertThatThrownBy(()->gate.check(task.getTaskId(),29)).hasMessage(IndependentVerification.UNKNOWN_OPERATOR);
  tx.execute(s->{ledger.recordDetector(task,29);return null;});
  gate.check(task.getTaskId(),28);
  assertThatThrownBy(()->gate.check(task.getTaskId(),29)).hasMessage(IndependentVerification.SAME_OPERATOR);
 }
 @Test void supervisorHandsOffAndOnlyTheOtherInspectorCanSubmitOrClaim() {
  var detector=new BusinessUserDirectory.Identity(28,"DET-001",false);
  var reviewer=new BusinessUserDirectory.Identity(29,"DET-074",false);
  var supervisor=new BusinessUserDirectory.Identity(19,"SUP-001",true);
  var actors=mock(BusinessUserDirectory.class);
  var inspectors=mock(AgentUserDirectory.class);
  var gate=new IndependentVerification(db);
  for(var person:List.of(detector,reviewer)){
   var target=new AgentUserDirectory.Inspector(person.userId(),person.username(),"a".repeat(64));
   when(inspectors.inspector(person.username())).thenReturn(target);
   when(inspectors.lockInspector(target)).thenReturn(target);
   when(actors.lockCurrent(person.userId(),person.username())).thenReturn(person);
  }
  var policy=mock(DetectionTaskAccessPolicy.class);
  var service=new DetectionTaskServiceImpl(mapper,null,null,null,null,null,null,json,policy);
  service.setAssignmentDirectory(inspectors,actors);
  service.setReviewArchive(mock(ReviewImageArchive.class));
  ReflectionTestUtils.setField(service,"stageLedger",ledger);
  ReflectionTestUtils.setField(service,"verification",gate);
  var task=task(); var id=task.getTaskId();
  try {
   SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("SUP-001","",List.of()));
   when(actors.authenticated()).thenReturn(supervisor);
   tx.execute(s->{ledger.upload(task);ledger.detection(task);ledger.recordDetector(task,detector.userId());
    task.setStatus("COMPLETED");task.setFlowStatus("PENDING_REVIEW");task.setReviewStatus("PENDING");
    task.setProcessedImages(2);task.setDefectCount(0);mapper.updateById(task);ledger.capture(task);return null;});
   var assignment=new DetectionTaskAssignmentRequest();
   assignment.setAssignee(detector.username());assignment.setQualityStation("人工校验");
   assertThatThrownBy(()->tx.execute(s->service.assignQualityTask(id,assignment))).hasMessage(IndependentVerification.SAME_OPERATOR);
   var views=mock(DetectionTaskService.class);
   var claims=new DetectionTaskClaimService(mapper,views,policy,actors,inspectors,db,
           new org.springframework.beans.factory.support.DefaultListableBeanFactory().getBeanProvider(DetectionIdentityService.class));
   ReflectionTestUtils.setField(claims,"verification",gate);ReflectionTestUtils.setField(claims,"candidatesEnabled",true);
   var accounts=mock(com.ruanzhu.doorhandle.contracts.security.BusinessAccountLookupApi.class);
   when(accounts.username(28)).thenReturn("DET-001");when(accounts.username(29)).thenReturn("DET-074");claims.accounts(accounts);
   String version=db.queryForObject("SELECT CAST(version AS CHAR) FROM detection_task WHERE task_id=?",String.class,id);
   assertThatThrownBy(()->tx.execute(s->claims.authorize(id,new DetectionTaskClaimService.Candidates(List.of("28","29"),version,"grant-both"))))
       .hasMessage(IndependentVerification.SAME_OPERATOR);
   tx.execute(s->claims.authorize(id,new DetectionTaskClaimService.Candidates(List.of("29"),version,"grant-other")));
   // A pre-existing self-grant must still be refused under the task lock.
   db.update("UPDATE detection_task SET claim_candidate_ids='[\"28\",\"29\"]' WHERE task_id=?",id);
   when(actors.authenticated()).thenReturn(detector);
   String current=db.queryForObject("SELECT CAST(version AS CHAR) FROM detection_task WHERE task_id=?",String.class,id);
   assertThatThrownBy(()->tx.execute(s->claims.claim(id,new DetectionTaskClaimService.Claim(current,"claim-self"))))
       .hasMessage(IndependentVerification.SAME_OPERATOR);
   when(actors.authenticated()).thenReturn(reviewer);
   tx.execute(s->claims.claim(id,new DetectionTaskClaimService.Claim(current,"claim-other")));
   assertThat(db.queryForObject("SELECT assignee FROM detection_task WHERE task_id=?",String.class,id)).isEqualTo("DET-074");
   when(actors.authenticated()).thenReturn(supervisor);
   assignment.setAssignee(reviewer.username());
   tx.execute(s->service.assignQualityTask(id,assignment));
   var conclusion=new DetectionReviewRequest();conclusion.setReviewConclusion("NORMAL_RELEASE");conclusion.setSeverityLevel("MINOR");
   when(actors.authenticated()).thenReturn(detector);
   assertThatThrownBy(()->tx.execute(s->service.reviewTask(id,conclusion))).hasMessage(IndependentVerification.SAME_OPERATOR);
   when(actors.authenticated()).thenReturn(reviewer);
   SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(reviewer.username(),"",List.of()));
   var result=tx.execute(s->service.reviewTask(id,conclusion));
   assertThat(result.getReviewStatus()).isEqualTo("REVIEWED");
   assertThat(result.getReviewer()).isEqualTo("DET-074");
   assertThat(ledger.snapshot(result.getVerificationNumber()).getReviewer()).isEqualTo("DET-074");
  } finally {SecurityContextHolder.clearContext();}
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
  var reserved=new String[1];assertThatThrownBy(()->tx.execute(s->{reserved[0]=sequence.next("FJ");throw new IllegalStateException("rollback");})).isInstanceOf(IllegalStateException.class);
  assertThat(Long.parseLong(sequence.next("FJ").substring(3))).isGreaterThan(Long.parseLong(reserved[0].substring(3)));
 }
 @Test void signedHistoricalSelfReviewsUseTheIdentityForThatDetectionRound() {
  var task = task();
  ledger.upload(task);
  ledger.detection(task);
  String first = task.getDetectionNumber();
  long detector = db.queryForObject("SELECT id FROM users WHERE username='DET-001'", Long.class);
  ledger.recordDetector(task, detector);
  task.setReviewStatus("REVIEWED");
  task.setReviewer("DET-001");
  mapper.updateById(task);
  ledger.verification(task);
  assertThat(ledger.historicalSelfReview(task)).isFalse();

  db.update("UPDATE runtime_state SET payload_json=JSON_SET(payload_json,'$.origin','HISTORICAL_EVIDENCE') WHERE namespace='BATCH_STAGE' AND owner_id=? AND scope_key=?", task.getId(), first);
  assertThat(ledger.historicalSelfReview(task)).isTrue();
  db.update("UPDATE detection_task SET reviewer_user_id=? WHERE id=?", detector + 1, task.getId());
  assertThat(ledger.historicalSelfReview(task)).isFalse();
  db.update("UPDATE detection_task SET reviewer_user_id=? WHERE id=?", detector, task.getId());
  var actor = new AgentActor(1001, "stage-owner", AgentActor.Role.INSPECTOR);
  var api = new DetectionAgentReadApiImpl(mapper, new DetectionTaskAccessPolicy());
  ReflectionTestUtils.setField(api, "stages", ledger);
  assertThat(api.task(actor, first).historicalSelfReview()).isTrue();

  task.setReviewer("historical-login");
  mapper.updateById(task);
  ledger.nextDetection(task);
  assertThat(ledger.historicalSelfReviews(List.of(first, task.getDetectionNumber()))).containsExactly(first);
  assertThat(api.task(actor, first).historicalSelfReview()).isTrue();
  assertThat(ledger.history(task)).anySatisfy(stage -> {
   assertThat(stage.stage()).isEqualTo("FJ");
   assertThat(stage.result()).containsEntry("historicalSelfReview", true);
  });
 }
 @Test void historicalBackfillSnapshotsDeserializeAndNoDefaultPendingFlagInventsVerification(){
  var references=db.queryForList("SELECT scope_key FROM runtime_state WHERE namespace='BATCH_STAGE' AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.origin'))='HISTORICAL_EVIDENCE' ORDER BY owner_id LIMIT 1000",String.class);
  assertThat(references).isNotEmpty();for(String number:references)assertThat(ledger.snapshot(number).getTaskId()).isNotBlank();
  assertThat(db.queryForObject("SELECT COUNT(*) FROM detection_task t WHERE verification_number IS NOT NULL AND task_id NOT LIKE 'stage_%' AND NOT ((assigned_at IS NOT NULL AND NULLIF(assignee,'') IS NOT NULL AND status IN ('COMPLETED','PARTIAL_FAILED')) OR (review_status='REVIEWED' AND reviewed_at IS NOT NULL AND NULLIF(review_conclusion,'') IS NOT NULL) OR EXISTS (SELECT 1 FROM runtime_state j WHERE j.namespace='BATCH_STAGE' AND j.scope_key=t.verification_number AND j.owner_id=t.id AND j.payload_json->>'$.returnedAssignment.reason'='INDEPENDENT_REVIEW_REQUIRED' AND t.review_status='PENDING' AND t.flow_status='PENDING_REVIEW' AND t.assignee IS NULL))",Integer.class)).isZero();
 }
}
