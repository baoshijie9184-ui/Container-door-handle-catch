package com.ruanzhu.doorhandle.module.model.service;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.contracts.agent.OperationsAuditApi;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The directory identifies models by number. Thresholds belong to individual inference calls. */
@Service
public class DetectionModelCalls {
    public record Input(BigDecimal modelId, @JsonAlias("name") String modelName) {}
    public record Config(String id, int modelId, String modelName, String version, boolean builtIn, boolean available) {}
    public record Invocation(int modelId, String modelName, String version, BigDecimal threshold) {}

    private static final String REGISTRY = "DETECTION_MODEL_REGISTRATION";
    private static final String LEGACY = "DETECTION_MODEL_CALL";
    private static final BigDecimal DEFAULT_THRESHOLD = new BigDecimal("0.50");
    private static final String SAVED = """
            SELECT namespace, scope_key, current_ref, payload_json->>'$.id' AS config_id,
                   payload_json->>'$.modelName' AS model_name, payload_json->>'$.version' AS legacy_version
              FROM runtime_state WHERE owner_id=0
            """;
    private final JdbcTemplate db;
    private final BusinessUserDirectory users;
    private final ModelMutationIdentity identity;
    private final ObjectProvider<OperationsAuditApi> audit;
    private final DetectionWorkerModels worker;

    public DetectionModelCalls(JdbcTemplate db, BusinessUserDirectory users, ModelMutationIdentity identity,
            ObjectProvider<OperationsAuditApi> audit, DetectionWorkerModels worker) {
        this.db = db;
        this.users = users;
        this.identity = identity;
        this.audit = audit;
        this.worker = worker;
    }

    private Map<Integer, Config> deployed() {
        var loaded = worker.loaded();
        var known = new LinkedHashMap<Integer, Config>();
        db.query("""
                SELECT model_id,model_name,version,model_path FROM model_management
                 WHERE status='PUBLISHED' OR (status='READY' AND model_path=CONCAT('inference://models/',model_id))
                """, rs -> {
            int id = rs.getInt("model_id");
            if (loaded.containsKey(id)) {
                boolean byNumber = serviceReference(id).equals(rs.getString("model_path"));
                String version = byNumber ? loaded.get(id) : rs.getString("version");
                known.put(id, new Config("model-" + id, id, rs.getString("model_name"), version, true, true));
            }
        });
        var ordered = new LinkedHashMap<Integer, Config>();
        loaded.keySet().forEach(id -> { if (known.containsKey(id)) ordered.put(id, known.get(id)); });
        return ordered;
    }

    private static String serviceReference(int id) {
        return "inference://models/" + id;
    }

    @Transactional(readOnly = true)
    public List<Config> list() {
        var deployed = deployed();
        var directory = new LinkedHashMap<>(deployed);
        for (var row : saved(deployed, " AND namespace=? ORDER BY CAST(current_ref AS UNSIGNED)", REGISTRY)) {
            directory.put(row.modelId(), row);
        }
        return List.copyOf(directory.values());
    }

    private List<Config> saved(Map<Integer, Config> deployed, String clause, Object... args) {
        return db.query(SAVED + clause, (rs, i) -> {
            int id = rs.getInt("current_ref");
            var runtime = deployed.get(id);
            boolean legacy = LEGACY.equals(rs.getString("namespace"));
            String name = legacy ? rs.getString("scope_key") : rs.getString("model_name");
            boolean available = runtime != null && (!legacy || runtime.version().equals(rs.getString("legacy_version")));
            return new Config(rs.getString("config_id"), id, name, available ? runtime.version() : null, false, available);
        }, args);
    }

    @Transactional(readOnly = true)
    public Invocation invocation(String configId, Integer modelId, BigDecimal threshold,
                                 Integer fallbackModel, BigDecimal fallbackThreshold) {
        var deployed = deployed();
        Integer id = modelId != null ? modelId : fallbackModel;
        if (configId != null) {
            // Compatibility with older pages that submitted a preset UUID alongside the model number.
            Config config = deployed.values().stream().filter(row -> row.id().equals(configId)).findFirst().orElse(null);
            if (config == null && configId.length() <= 48) {
                config = saved(deployed, " AND namespace IN (?,?) AND payload_json->>'$.id'=?", LEGACY, REGISTRY, configId)
                        .stream().findFirst().orElse(null);
            }
            if (config == null || !config.available()) throw unavailable();
            if (modelId != null && modelId != config.modelId()) throw new BusinessException(409, "模型编号与所选模型不一致");
            id = config.modelId();
        }
        var runtime = id == null ? deployed.values().stream().findFirst().orElse(null) : deployed.get(id);
        if (runtime == null) throw unavailable();
        BigDecimal value = threshold != null ? threshold : fallbackThreshold != null ? fallbackThreshold : DEFAULT_THRESHOLD;
        if (value.signum() < 0 || value.compareTo(BigDecimal.ONE) > 0 || value.stripTrailingZeros().scale() > 4)
            throw new BusinessException(400, "置信度阈值须在 0 至 1 之间，最多四位小数");
        return new Invocation(runtime.modelId(), runtime.modelName(), runtime.version(), value);
    }

    private static BusinessException unavailable() {
        return new BusinessException(409, "检测服务尚未映射该模型编号，或该模型已停用");
    }

    private AgentActor supervisor() {
        var actor = identity.supervisor();
        if (!users.lockCurrent(actor.userId(), actor.username()).supervisor())
            throw new BusinessException(403, "仅主管可管理检测模型");
        return actor;
    }

    private static int modelNumber(BigDecimal value) {
        if (value == null || value.signum() <= 0 || value.compareTo(BigDecimal.valueOf(Integer.MAX_VALUE)) > 0
                || value.stripTrailingZeros().scale() > 0)
            throw new BusinessException(400, "模型编号须为 1 至 2147483647 的整数");
        return value.intValueExact();
    }

    @Transactional
    public Config create(Input input) {
        var actor = supervisor();
        int id = modelNumber(input == null ? null : input.modelId());
        String name = input.modelName() == null ? "" : input.modelName().strip();
        if (name.isEmpty() || name.length() > 80 || name.chars().anyMatch(Character::isISOControl))
            throw new BusinessException(400, "请输入 1 至 80 个字符的模型名称");

        String requestId = identity.requestId();
        var previous = saved(Map.of(), " AND namespace IN (?,?) AND payload_json->>'$.creatorId'=? AND payload_json->>'$.requestId'=?",
                LEGACY, REGISTRY, actor.userId(), requestId);
        if (!previous.isEmpty()) {
            var row = previous.get(0);
            if (row.modelId() == id && row.modelName().equals(name)) return registrationReceipt(row.id(), id, name);
            throw new BusinessException(409, "相同请求编号已用于其他模型");
        }
        if (Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM model_management WHERE model_id=?)",
                Boolean.class, id))) throw new BusinessException(409, "模型编号已存在");

        String key = UUID.randomUUID().toString();
        try {
            // The logical service reference reserves the same numeric foreign key used by folder tasks.
            // The worker supplies the actual checkpoint revision at inference time.
            db.update("""
                    INSERT INTO model_management(model_id,model_name,model_path,version,status,creator)
                    VALUES(?,?,?,'','READY',?)
                    """, id, name, serviceReference(id), actor.username());
            db.update("""
                    INSERT INTO runtime_state(namespace,owner_id,scope_key,current_ref,revision,payload_json,created_at,updated_at)
                    VALUES(?,0,?,?,1,JSON_OBJECT('id',?,'modelName',?,'creatorId',?,'requestId',?),UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                    """, REGISTRY, String.valueOf(id), String.valueOf(id), key, name, actor.userId(), requestId);
        } catch (DuplicateKeyException duplicate) {
            throw new BusinessException(409, "模型编号或名称已存在");
        }
        audit.ifAvailable(sink -> sink.append(new OperationsAuditApi.Event(actor, "ENTERPRISE", "DETECTION_MODEL",
                "CALL_CONFIG_CREATED", key, requestId, "APPLIED", 1L)));
        return registrationReceipt(key, id, name);
    }

    private Config registrationReceipt(String key, int id, String name) {
        // Registration can also take place while inference is being deployed.
        try {
            var model = deployed().get(id);
            if (model != null) return new Config(key, id, name, model.version(), false, true);
        } catch (BusinessException offline) {
            if (offline.getCode() != 503) throw offline;
        }
        return new Config(key, id, name, null, false, false);
    }

    @Transactional
    public void remove(UUID id) {
        var actor = supervisor();
        var registered = db.queryForList("""
                SELECT CAST(current_ref AS SIGNED) FROM runtime_state
                 WHERE namespace=? AND owner_id=0 AND payload_json->>'$.id'=? FOR UPDATE
                """, Integer.class, REGISTRY, id.toString());
        if (!registered.isEmpty()) {
            int modelId = registered.get(0);
            if (worker.loaded().containsKey(modelId))
                throw new BusinessException(409, "请先在检测服务解除模型映射");
            if (db.update("""
                    DELETE FROM model_management WHERE model_id=? AND model_path=? AND usage_count=0
                       AND NOT EXISTS (SELECT 1 FROM detection_task WHERE model_id=?)
                       AND NOT EXISTS (SELECT 1 FROM historical_detection_summary WHERE model_id=?)
                       AND NOT EXISTS (SELECT 1 FROM audit_event WHERE detection_model_id=?)
                    """, modelId, serviceReference(modelId), modelId, modelId, modelId) != 1)
                throw new BusinessException(409, "已有业务记录引用此模型，请保留模型登记");
        }
        if (db.update("DELETE FROM runtime_state WHERE namespace IN (?,?) AND owner_id=0 AND payload_json->>'$.id'=?",
                REGISTRY, LEGACY, id.toString()) == 1) {
            audit.ifAvailable(sink -> sink.append(new OperationsAuditApi.Event(actor, "ENTERPRISE", "DETECTION_MODEL",
                    "CALL_CONFIG_REMOVED", id.toString(), identity.requestId(), "APPLIED", 2L)));
        }
    }
}
