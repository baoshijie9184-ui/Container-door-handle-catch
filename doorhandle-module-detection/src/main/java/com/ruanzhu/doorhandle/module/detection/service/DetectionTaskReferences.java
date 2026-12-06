package com.ruanzhu.doorhandle.module.detection.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.ruanzhu.doorhandle.contracts.agent.*;
import com.ruanzhu.doorhandle.module.detection.entity.DetectionTask;
import com.ruanzhu.doorhandle.module.detection.mapper.DetectionTaskMapper;
import com.ruanzhu.doorhandle.module.detection.security.DetectionTaskAccessPolicy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;

@Service
public class DetectionTaskReferences {
    public record Reference(String taskId,String taskNumber,String uploadNumber,String detectionNumber,String verificationNumber) {}
    private final DetectionTaskMapper mapper;
    private final DetectionTaskAccessPolicy access;
    private final JdbcTemplate jdbc;
    public DetectionTaskReferences(DetectionTaskMapper mapper,DetectionTaskAccessPolicy access,JdbcTemplate jdbc){this.mapper=mapper;this.access=access;this.jdbc=jdbc;}
    public List<Reference> readable(AgentActor actor,List<String> references){
        if(references==null||references.isEmpty()||references.size()>100||references.stream().anyMatch(v->v==null||!v.matches("[A-Za-z0-9_-]{1,128}")))
            throw new IllegalArgumentException("一次可查询 1 至 100 个任务编号");
        var numbers=references.stream().flatMap(v->TaskNumbers.lookupVariants(v).stream()).distinct().toList();
        var aliases=new LinkedHashMap<String,Long>();
        if(!numbers.isEmpty())jdbc.query("SELECT scope_key,owner_id FROM runtime_state WHERE namespace='BATCH_STAGE' AND scope_key IN ("+String.join(",",Collections.nCopies(numbers.size(),"?"))+")",rs->{aliases.put(TaskNumbers.display(rs.getString(1)),rs.getLong(2));},numbers.toArray());
        var query=new QueryWrapper<DetectionTask>().select("id","task_id","upload_number","detection_number","verification_number");
        access.applyAgentReadScope(query,actor);
        query.and(q->{q.in("task_id",references);if(!aliases.isEmpty())q.or().in("id",aliases.values());});
        var result=new ArrayList<Reference>();
        for(var t:mapper.selectList(query)){
            String verificationNumber=TaskNumbers.display(t.getVerificationNumber());
            if(references.contains(t.getTaskId()))result.add(new Reference(t.getTaskId(),t.displayNumber(),t.getUploadNumber(),t.getDetectionNumber(),verificationNumber));
            aliases.forEach((number,id)->{if(id.equals(t.getId()))result.add(new Reference(t.getTaskId(),number,t.getUploadNumber(),t.getDetectionNumber(),verificationNumber));});
        }
        return result;
    }
}
