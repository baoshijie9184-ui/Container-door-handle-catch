package com.ruanzhu.doorhandle.contracts.agent;

import java.util.Map;

/**
 * 智能体检测模型管理业务门面（发布、设为默认、停用、归档、校验、删除、编辑、记录评估指标、配置灰度与回滚）。
 */
public interface ModelOperationsApi {

    record ModelActionResult(
            Integer modelId,
            String modelName,
            String version,
            String status,
            Boolean isDefault,
            String action,
            String message) {}

    ModelActionResult updateModelLifecycle(AgentActor actor, int modelId, String action);

    ModelActionResult updateModelInfo(AgentActor actor, int modelId, String modelName, String version, String description);

    Map<String, Object> recordModelEvaluation(
            AgentActor actor,
            int modelId,
            Double precisionScore,
            Double recallScore,
            Double mapScore,
            Double f1Score,
            Double avgInferenceMs,
            String evaluationDataset);

    Map<String, Object> configureModelRollout(
            AgentActor actor,
            int modelId,
            String deploymentStrategy,
            Integer canaryPercent,
            String abGroup,
            Integer rollbackFromModelId);
}
