package com.ruanzhu.doorhandle.module.model.service;

import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.contracts.agent.OperationsAuditApi;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Call configurations bind a published Worker model version to the threshold used for inference. */
@Service
public class DetectionModelCalls {
    public record Input(String name, Integer modelId, String version, BigDecimal threshold) {}
    public record Config(String id, String name, int modelId, String modelName, String version,
                         BigDecimal threshold, boolean builtIn, boolean available) {}
    private static final String NAMESPACE = "DETECTION_MODEL_CALL";
    private static final BigDecimal DEFAULT_THRESHOLD = new BigDecimal("0.50");
    private static final String SAVED = """
        SELECT payload_json->>'$.id' AS config_id,scope_key,CAST(current_ref AS SIGNED) AS model_id,
               payload_json->>'$.modelName' AS model_name,payload_json->>'$.version' AS model_version,
               CAST(payload_json->>'$.threshold' AS DECIMAL(5,4)) AS threshold
          FROM runtime_state WHERE namespace=? AND owner_id=0
        """;
    private final JdbcTemplate db;
    private final BusinessUserDirectory users;
    private final ModelMutationIdentity identity;
    private final ObjectProvider<OperationsAuditApi> audit;
    private final int primary;
    private final Integer secondary;

    public DetectionModelCalls(JdbcTemplate db, BusinessUserDirectory users, ModelMutationIdentity identity,
            ObjectProvider<OperationsAuditApi> audit, @Value("${DETECTION_PRIMARY_MODEL_ID:0}") int primary,
            @Value("${DETECTION_SECONDARY_MODEL_ID:}") Integer secondary) {
        this.db=db;
        this.users=users;
        this.identity=identity;
        this.audit=audit;
        this.primary=primary;
        this.secondary=secondary;
    }

    public List<Config> deployed() {
        return db.query("""
            SELECT model_id,model_name,version FROM model_management
             WHERE status='PUBLISHED' AND model_id>0 AND model_id IN (?,?)
             ORDER BY (model_id=?) DESC,model_id
            """, (rs,i) -> new Config("model-"+rs.getInt(1),rs.getString(2),rs.getInt(1),rs.getString(2),
                    rs.getString(3),DEFAULT_THRESHOLD,true,true), primary,secondary,primary);
    }

    @Transactional(readOnly=true)
    public List<Config> list() {
        var models=deployed();
        var result=new ArrayList<>(models);
        result.addAll(saved(models," ORDER BY scope_key",NAMESPACE));
        return result;
    }

    @Transactional(readOnly=true)
    public Config resolve(String id) {
        if(id==null || id.isBlank() || id.length()>48)throw new BusinessException(400,"请选择模型调用配置");
        var models=deployed();
        for(var model:models) if(model.id().equals(id)) return model;
        var rows=saved(models," AND payload_json->>'$.id'=?",NAMESPACE,id);
        if(rows.isEmpty() || !rows.get(0).available())throw new BusinessException(409,"调用配置或对应模型版本已不可用，请重新选择");
        return rows.get(0);
    }

    public record Invocation(int modelId, String version, BigDecimal threshold) {}

    @Transactional(readOnly=true)
    public Invocation invocation(String configId, Integer modelId, BigDecimal threshold,
                                 Integer fallbackModel, BigDecimal fallbackThreshold) {
        Config model;
        if (configId != null) {
            model = resolve(configId);
            if ((modelId != null && modelId != model.modelId()) ||
                    (threshold != null && !model.builtIn() && threshold.compareTo(model.threshold()) != 0))
                throw new BusinessException(409, "请求参数与所选模型调用配置不一致");
        } else {
            int id = modelId != null ? modelId : fallbackModel != null ? fallbackModel : primary;
            model = resolve("model-" + id);
        }
        var value = threshold != null ? threshold : configId != null || fallbackThreshold == null
                ? model.threshold() : fallbackThreshold;
        if (value.signum() < 0 || value.compareTo(BigDecimal.ONE) > 0 || value.stripTrailingZeros().scale() > 4)
            throw new BusinessException(400, "置信度阈值须在 0 至 1 之间，最多四位小数");
        return new Invocation(model.modelId(), model.version(), value);
    }

    private List<Config> saved(List<Config> models,String clause,Object... args) {
        return db.query(SAVED+clause,(rs,i)->{
            int modelId=rs.getInt("model_id");
            String version=rs.getString("model_version");
            boolean available=models.stream().anyMatch(m->m.modelId()==modelId && version.equals(m.version()));
            return new Config(rs.getString("config_id"),rs.getString("scope_key"),modelId,rs.getString("model_name"),
                    version,rs.getBigDecimal("threshold"),false,available);
        },args);
    }

    private AgentActor supervisor() {
        var actor=identity.supervisor();
        if(!users.lockCurrent(actor.userId(),actor.username()).supervisor())throw new BusinessException(403,"仅主管可管理模型调用配置");
        return actor;
    }

    @Transactional
    public Config create(Input input) {
        var actor=supervisor();
        String name=input==null || input.name()==null ? "" : input.name().strip();
        if(name.isEmpty() || name.length()>80 || name.chars().anyMatch(Character::isISOControl))
            throw new BusinessException(400,"请输入 1 至 80 个字符的配置名称");
        if(input.modelId()==null || input.version()==null || input.threshold()==null
                || input.threshold().signum()<0 || input.threshold().compareTo(BigDecimal.ONE)>0
                || input.threshold().stripTrailingZeros().scale()>4)
            throw new BusinessException(400,"请选择模型版本，置信度阈值须在 0 至 1 之间，最多四位小数");
        var models=deployed();
        String requestId=identity.requestId();
        var previous=saved(models," AND payload_json->>'$.creatorId'=? AND payload_json->>'$.requestId'=? FOR UPDATE",NAMESPACE,actor.userId(),requestId);
        if(!previous.isEmpty()) {
            var row=previous.get(0);
            if(row.name().equals(name) && row.modelId()==input.modelId() && row.version().equals(input.version())
                    && row.threshold().compareTo(input.threshold())==0)return row;
            throw new BusinessException(409,"相同请求编号已用于其他调用参数");
        }
        var model=models.stream().filter(m->m.modelId()==input.modelId() && m.version().equals(input.version())).findFirst()
                .orElseThrow(()->new BusinessException(409,"所选模型版本尚未部署或已停用，请刷新模型列表"));
        String id=UUID.randomUUID().toString();
        try {
            db.update("""
                INSERT INTO runtime_state(namespace,owner_id,scope_key,current_ref,
                                          revision,payload_json,created_at,updated_at)
                VALUES(?,0,?,?,1,JSON_OBJECT('id',?,'creatorId',?,'requestId',?,'modelName',?,'version',?,
                      'threshold',CAST(? AS DECIMAL(5,4))),UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """,NAMESPACE,name,String.valueOf(model.modelId()),id,actor.userId(),requestId,model.modelName(),model.version(),input.threshold());
        } catch(DuplicateKeyException duplicate) {
            throw new BusinessException(409,"配置名称已存在，请使用其他名称");
        }
        audit.ifAvailable(sink -> sink.append(new OperationsAuditApi.Event(actor,"ENTERPRISE","DETECTION_MODEL","CALL_CONFIG_CREATED",id,requestId,"APPLIED",1L)));
        return new Config(id,name,model.modelId(),model.modelName(),model.version(),input.threshold(),false,true);
    }

    @Transactional
    public void remove(UUID id) {
        var actor=supervisor();
        if(db.update("DELETE FROM runtime_state WHERE namespace=? AND owner_id=0 AND payload_json->>'$.id'=?",NAMESPACE,id.toString())==1)
            audit.ifAvailable(sink -> sink.append(new OperationsAuditApi.Event(actor,"ENTERPRISE","DETECTION_MODEL","CALL_CONFIG_REMOVED",
                    id.toString(),identity.requestId(),"APPLIED",2L)));
    }
}
