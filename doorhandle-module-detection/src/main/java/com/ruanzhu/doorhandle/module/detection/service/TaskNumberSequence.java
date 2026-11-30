package com.ruanzhu.doorhandle.module.detection.service;

import com.ruanzhu.doorhandle.contracts.agent.TaskNumbers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.util.Objects;

/** Allocate across all stages. A rolled-back upload or model run never reuses an issued key. */
@Service
public class TaskNumberSequence {
    private final JdbcTemplate db;
    public TaskNumberSequence(JdbcTemplate db){this.db=db;}

    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public String next(String stage) {return TaskNumbers.format(stage,increment("BATCH"));}

    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public String detection(String batch) {
        return TaskNumbers.detection(batch,increment("ROUND-"+TaskNumbers.suffix(batch)));
    }

    private long increment(String key) {
        db.update("INSERT INTO runtime_state(namespace,owner_id,scope_key,counter_value) VALUES('TASK_NUMBER_SEQUENCE',0,?,0) ON DUPLICATE KEY UPDATE owner_id=owner_id",key);
        Long current=db.queryForObject("SELECT counter_value FROM runtime_state WHERE namespace='TASK_NUMBER_SEQUENCE' AND owner_id=0 AND scope_key=? FOR UPDATE",Long.class,key);
        long value=Math.incrementExact(Objects.requireNonNull(current));
        db.update("UPDATE runtime_state SET counter_value=?,updated_at=UTC_TIMESTAMP(6) WHERE namespace='TASK_NUMBER_SEQUENCE' AND owner_id=0 AND scope_key=?",value,key);
        return value;
    }
}
