package com.ruanzhu.doorhandle.module.detection.service;

import com.ruanzhu.doorhandle.contracts.agent.TaskNumbers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.util.Objects;

/** Reservations survive a failed business transaction, so an OSS orphan can never reuse another task's number. */
@Service
public class TaskNumberSequence {
    private final JdbcTemplate db;
    public TaskNumberSequence(JdbcTemplate db){this.db=db;}
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public String next(String prefix){
        if(!prefix.matches("SC|JC|JY"))throw new IllegalArgumentException("Invalid stage");
        db.update("INSERT INTO runtime_state(namespace,owner_id,scope_key,counter_value) VALUES('TASK_NUMBER_SEQUENCE',0,?,0) ON DUPLICATE KEY UPDATE owner_id=owner_id",prefix);
        Long value=db.queryForObject("SELECT counter_value FROM runtime_state WHERE namespace='TASK_NUMBER_SEQUENCE' AND owner_id=0 AND scope_key=? FOR UPDATE",Long.class,prefix);
        long next=Math.addExact(Objects.requireNonNull(value),1);
        db.update("UPDATE runtime_state SET counter_value=?,updated_at=UTC_TIMESTAMP(6) WHERE namespace='TASK_NUMBER_SEQUENCE' AND owner_id=0 AND scope_key=?",next,prefix);
        return TaskNumbers.format(prefix,next);
    }
}
