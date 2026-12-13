package com.ruanzhu.doorhandle.module.detection.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.contracts.detection.DetectionTaskCreatedEvent;
import com.ruanzhu.doorhandle.module.detection.config.properties.KafkaTaskProperties;
import com.ruanzhu.doorhandle.module.detection.service.detection.DetectionProgressListener;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

class VisionBoundaryTest {
    private static final String KEY = "fixture-".repeat(5);

    @Test void signsActualKafkaValueWithoutChangingBody() throws Exception {
        var config = new KafkaConfig();
        var properties = new KafkaTaskProperties();
        properties.setEnabled(true);
        assertThrows(IllegalStateException.class, () -> config.detectionTaskCreatedProducerFactory(properties));
        ReflectionTestUtils.setField(config,"eventKey",KEY);
        var factory=(DefaultKafkaProducerFactory<String, DetectionTaskCreatedEvent>)
                config.detectionTaskCreatedProducerFactory(properties);
        var headers=new RecordHeaders();
        var task=DetectionTaskCreatedEvent.builder().taskId("task").dispatchId("dispatch").resultPrefix("目录/").build();
        byte[] value=factory.getValueSerializer().serialize("created",headers,task);
        assertEquals("目录/",new ObjectMapper().readTree(value).get("resultPrefix").asText());
        assertArrayEquals(VisionSignatures.sign(KEY,"dispatch",value),headers.lastHeader(VisionSignatures.HEADER).value());
    }

    @Test void progressCannotRegressCrossDispatchOrReopenCompletedTask() {
        var jdbc = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:progress;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        jdbc.execute("""
                CREATE TABLE detection_task(task_id VARCHAR,dispatch_id VARCHAR,task_type VARCHAR,status VARCHAR,
                stage VARCHAR,processed_images INT,successful_images INT,failed_images INT,started_at TIMESTAMP,total_images INT)
                """);
        jdbc.update("INSERT INTO detection_task VALUES('t','d','OSS_FOLDER','QUEUED',NULL,0,0,0,NULL,10)");
        var listener=new DetectionProgressListener(jdbc,new ObjectMapper(),KEY);
        progress(listener,"d",5,KEY);
        progress(listener,"d",2,KEY);
        progress(listener,"other",7,KEY);
        progress(listener,"d",8,"wrong".repeat(8));
        progress(listener,"d",11,KEY);
        assertEquals(5,jdbc.queryForObject("SELECT processed_images FROM detection_task",Integer.class));
        jdbc.update("UPDATE detection_task SET status='COMPLETED'");
        progress(listener,"d",9,KEY);
        assertEquals("COMPLETED",jdbc.queryForObject("SELECT status FROM detection_task",String.class));
    }

    private void progress(DetectionProgressListener listener,String dispatch,int n,String key) {
        byte[] body = """
                {"schemaVersion":1,"taskId":"t","dispatchId":"%s","processed":%d,"successful":%d,"failed":0}
                """.formatted(dispatch,n,n).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var record=new ConsumerRecord<>("progress",0,0L,"t",body);
        record.headers().add(VisionSignatures.HEADER,VisionSignatures.sign(key,"progress",body));
        listener.onProgress(record);
    }
}
