package com.ruanzhu.doorhandle.module.ai.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.contracts.agent.ModelOperationsApi;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.ToolCallParam;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import java.time.Duration;
import java.util.*;

import static com.ruanzhu.doorhandle.module.ai.tool.ToolSupport.*;

/** Consolidated detection model management tool (lifecycle, info, evaluation, rollout). */
final class ModelOperationTools implements AgentTool {
    static final Set<String> WRITE_NAMES = Set.of("manage_detection_model");
    static final Set<String> NAMES = WRITE_NAMES;

    private static final Map<String, Object> SCHEMA;
    static {
        var props = new LinkedHashMap<String, Object>();
        props.put("action", Map.of("type", "string", "enum", List.of("LIFECYCLE", "UPDATE_INFO", "EVALUATION", "ROLLOUT")));
        props.put("modelId", Map.of("type", "integer", "minimum", 1, "maximum", 2147483647));
        props.put("lifecycleAction", Map.of("type", "string", "enum", List.of("PUBLISH", "SET_DEFAULT", "DISABLE", "ARCHIVE", "VALIDATE", "DELETE")));
        props.put("modelName", Map.of("type", "string", "maxLength", 120));
        props.put("version", Map.of("type", "string", "maxLength", 64));
        props.put("description", Map.of("type", "string", "maxLength", 500));
        props.put("precisionScore", Map.of("type", "number", "minimum", 0, "maximum", 1));
        props.put("recallScore", Map.of("type", "number", "minimum", 0, "maximum", 1));
        props.put("mapScore", Map.of("type", "number", "minimum", 0, "maximum", 1));
        props.put("f1Score", Map.of("type", "number", "minimum", 0, "maximum", 1));
        props.put("avgInferenceMs", Map.of("type", "number", "minimum", 0, "maximum", 100000));
        props.put("evaluationDataset", Map.of("type", "string", "maxLength", 200));
        props.put("deploymentStrategy", Map.of("type", "string", "maxLength", 40));
        props.put("canaryPercent", Map.of("type", "integer", "minimum", 0, "maximum", 100));
        props.put("abGroup", Map.of("type", "string", "maxLength", 40));
        props.put("rollbackFromModelId", Map.of("type", "integer", "minimum", 1, "maximum", 2147483647));
        SCHEMA = schema(props, List.of("action", "modelId"));
    }

    private final AgentActor actor;
    private final String name;
    private final ModelOperationsApi api;
    private final ObjectMapper json;

    ModelOperationTools(AgentActor actor, String name, ModelOperationsApi api, ObjectMapper json) {
        this.actor = actor;
        this.name = name;
        this.api = api;
        this.json = json;
    }

    @Override public String getName() { return name; }
    @Override public boolean isReadOnly() { return false; }
    @Override public Map<String, Object> getParameters() { return SCHEMA; }
    @Override public String getDescription() { return "管理检测模型：LIFECYCLE(发布/设默认/停用/下线/校验/删除) / UPDATE_INFO / EVALUATION / ROLLOUT。"; }

    @Override
    public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        return Mono.fromCallable(() -> {
            if (api == null) throw new IllegalStateException("模型管理执行门面未启用");
            Map<String, Object> input = param.getInput() == null ? Map.of() : param.getInput();
            checkAllowedKeys(SCHEMA, input);
            int id = intInRange(input, "modelId", 1, Integer.MAX_VALUE);
            Object data = switch (string(input, "action")) {
                case "LIFECYCLE" -> api.updateModelLifecycle(actor, id, string(input, "lifecycleAction"));
                case "UPDATE_INFO" -> api.updateModelInfo(actor, id, optionalString(input, "modelName", null),
                        optionalString(input, "version", null), optionalString(input, "description", null));
                case "EVALUATION" -> api.recordModelEvaluation(actor, id,
                        optionalDouble(input, "precisionScore", 0.0, 1.0),
                        optionalDouble(input, "recallScore", 0.0, 1.0),
                        optionalDouble(input, "mapScore", 0.0, 1.0),
                        optionalDouble(input, "f1Score", 0.0, 1.0),
                        optionalDouble(input, "avgInferenceMs", 0.0, 100000.0),
                        optionalString(input, "evaluationDataset", null));
                case "ROLLOUT" -> api.configureModelRollout(actor, id, optionalString(input, "deploymentStrategy", null),
                        optionalInteger(input, "canaryPercent", 0, 100), optionalString(input, "abGroup", null),
                        optionalInteger(input, "rollbackFromModelId", 1, Integer.MAX_VALUE));
                default -> throw new IllegalArgumentException("不支持的模型操作类型");
            };
            return ok(json, name, data, false, "", "模型管理操作已执行完成并写入审计日志");
        }).subscribeOn(Schedulers.boundedElastic()).timeout(Duration.ofSeconds(20))
                .onErrorResume(error -> Mono.just(ToolResultBlock.error(
                        error instanceof SecurityException || error instanceof org.springframework.security.access.AccessDeniedException ? "当前账号无权执行该模型管理操作"
                                : error instanceof com.ruanzhu.doorhandle.common.BusinessException || error instanceof IllegalArgumentException ? error.getMessage()
                                : "模型管理操作未能完成，请核对模型状态后重试")));
    }
}
