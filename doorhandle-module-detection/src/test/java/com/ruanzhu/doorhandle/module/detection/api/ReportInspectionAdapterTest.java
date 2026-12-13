package com.ruanzhu.doorhandle.module.detection.api;

import com.fasterxml.jackson.databind.*;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.detection.ReportInspectionV1.Candidate;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory.Identity;
import com.ruanzhu.doorhandle.module.detection.entity.DetectionTask;
import com.ruanzhu.doorhandle.module.detection.mapper.DetectionTaskMapper;
import com.ruanzhu.doorhandle.module.detection.security.DetectionTaskAccessPolicy;
import com.ruanzhu.doorhandle.module.detection.service.detection.DetectionExecutionPersistence;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ReportInspectionAdapterTest {
    @Test void frozenDigestRetainsNonDisplayFieldsAndAccessChecks() throws Exception {
        var mapper=mock(DetectionTaskMapper.class);
        var task=new DetectionTask();
        task.setTaskId("task-a");
        task.setCreatedBy("alice");
        task.setReviewRemark("original");
        when(mapper.selectOne(any())).thenReturn(task);
        var json=new ObjectMapper();
        var jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:reportScope;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        jdbc.execute("CREATE TABLE detection_task(task_id VARCHAR,created_by VARCHAR,assignee VARCHAR)");
        jdbc.execute("CREATE TABLE runtime_state(namespace VARCHAR,owner_id BIGINT,scope_key VARCHAR,state_code VARCHAR,payload_json VARCHAR)");
        jdbc.update("INSERT INTO detection_task VALUES('task-a','alice',NULL),('task-b','bob',NULL)");
        var api=new ReportInspectionAdapter(mapper,new DetectionTaskAccessPolicy(),jdbc,json);
        var alice=new Identity(1,"alice",false);
        var snapshot=api.snapshot(alice,"task-a",true,null);
        var original=json.copy().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY);
        assertEquals(DetectionExecutionPersistence.sha(original.writeValueAsString(task)),snapshot.sourceSha256());
        task.setReviewRemark("changed");
        assertNotEquals(snapshot.sourceSha256(),api.snapshot(alice,"task-a",true,null).sourceSha256());
        assertThrows(BusinessException.class,()->api.snapshot(new Identity(2,"bob",false),"task-a",false,null));
        var refs=List.of(new Candidate("a","task-a"),new Candidate("b","task-b"),new Candidate("c","task-b"));
        assertEquals(Set.of("a"),api.matchingReports(alice,refs,null,null));
        jdbc.update("INSERT INTO runtime_state VALUES('STAFF_REPORT_TRANSFER',1,'b','ASSIGNED',NULL)");
        assertEquals(Set.of("a","b"),api.matchingReports(alice,refs,null,null));
    }
}
