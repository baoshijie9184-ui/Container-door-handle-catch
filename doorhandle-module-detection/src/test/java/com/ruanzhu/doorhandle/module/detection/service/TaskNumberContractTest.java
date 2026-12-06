package com.ruanzhu.doorhandle.module.detection.service;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.contracts.agent.TaskNumbers;
import com.ruanzhu.doorhandle.module.detection.entity.DetectionTask;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
class TaskNumberContractTest {
 @Test void prefixesCountersAndBoundsAreUnambiguous(){
  assertThat(TaskNumbers.normalize(" sc-1 ")).isEqualTo("SC-001");
  assertThat(TaskNumbers.normalize("JC-1000")).isEqualTo("JC-1000");
  assertThat(TaskNumbers.normalize("FJ-9223372036854775807")).isEqualTo("FJ-9223372036854775807");
  assertThat(TaskNumbers.normalize("JY-9223372036854775807")).isEqualTo("FJ-9223372036854775807");
  assertThat(TaskNumbers.display("JY-343")).isEqualTo("FJ-343");
  assertThat(TaskNumbers.display("JY-R2-343")).isEqualTo("FJ-R2-343");
  assertThat(TaskNumbers.legacyVerification("FJ-343")).isEqualTo("JY-343");
  assertThat(TaskNumbers.legacyVerification("FJ-R2-343")).isEqualTo("JY-R2-343");
  assertThat(TaskNumbers.legacyVerification("JC-343")).isNull();
  assertThat(TaskNumbers.lookupVariants("FJ-343")).containsExactly("FJ-343", "JY-343");
  assertThat(TaskNumbers.lookupVariants("jy-343")).containsExactly("FJ-343", "JY-343");
  assertThat(TaskNumbers.sameReference("FJ-343", "JY-343")).isTrue();
  for(String invalid:new String[]{"RW-001","SC-0","JC--1","FJ-9223372036854775808","JC-1' OR 1=1"})assertThat(TaskNumbers.normalize(invalid)).isNull();
 }
 @Test void publicNumbersDoNotInvalidateExistingCanonicalReportOrApprovalHashes()throws Exception{
  var json=new ObjectMapper().findAndRegisterModules();var task=new DetectionTask();task.setTaskId("original-key");task.setStatus("COMPLETED");String old=json.writeValueAsString(task);
  task.setUploadNumber("SC-001");task.setDetectionNumber("JC-001");task.setVerificationNumber("FJ-001");
  assertThat(json.writeValueAsString(task)).isEqualTo(old);
  assertThat(json.readValue("{\"taskId\":\"original-key\",\"detectionNumber\":\"JC-001\"}",DetectionTask.class).getDetectionNumber()).isEqualTo("JC-001");
 }
}
