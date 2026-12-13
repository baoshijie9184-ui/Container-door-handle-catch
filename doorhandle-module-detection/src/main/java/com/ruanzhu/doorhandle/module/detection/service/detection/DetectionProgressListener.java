package com.ruanzhu.doorhandle.module.detection.service.detection;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.module.detection.config.VisionSignatures;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.security.MessageDigest;

@Component
@lombok.extern.slf4j.Slf4j
public class DetectionProgressListener {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final String key;

    public DetectionProgressListener(JdbcTemplate jdbc,ObjectMapper json,@Value("${DETECTION_EVENT_KEY:}") String key) {
        this.jdbc=jdbc;
        this.json=json;
        this.key=key;
    }

    record Progress(int schemaVersion, String taskId, String dispatchId, int processed, int successful, int failed) {}

    @KafkaListener(topics="#{@kafkaTaskProperties.topics.taskProgress}",
            groupId="#{@kafkaTaskProperties.consumerGroup}",containerFactory="visionProgressFactory")
    public void onProgress(ConsumerRecord<String,byte[]> record) {
        var headers=record.headers().headers(VisionSignatures.HEADER).iterator();
        byte[] signature=headers.hasNext() ? headers.next().value() : null;
        if (signature==null || headers.hasNext() || record.value()==null || record.value().length>1024
                || !MessageDigest.isEqual(signature,VisionSignatures.sign(key,"progress",record.value()))) {
            log.warn("Ignoring unauthenticated vision progress");
            return;
        }
        Progress p;
        try { p=json.readValue(record.value(), Progress.class); }
        catch(java.io.IOException invalid) { log.warn("Invalid vision progress"); return; }
        if (p==null || p.schemaVersion()!=1 || p.taskId()==null || !p.taskId().equals(record.key())
                || p.dispatchId()==null || p.dispatchId().isBlank() || p.processed()<1 || p.successful()<0 || p.failed()<0
                || (long)p.successful()+p.failed()!=p.processed()) return;
        jdbc.update("""
                UPDATE detection_task SET status='DETECTING',stage='DETECTING',processed_images=?,
                  successful_images=?,failed_images=?,started_at=COALESCE(started_at,NOW())
                WHERE task_id=? AND dispatch_id=? AND task_type='OSS_FOLDER'
                  AND status IN ('QUEUED','DETECTING') AND COALESCE(processed_images,0)<?
                  AND (COALESCE(total_images,0)=0 OR total_images>=?)
                """,p.processed(),p.successful(),p.failed(),p.taskId(),p.dispatchId(),p.processed(),p.processed());
    }
}
