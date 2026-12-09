package com.ruanzhu.doorhandle.module.model.api;

import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.contracts.agent.ModelOperationsApi;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.framework.security.AgentBusinessInvocation;
import com.ruanzhu.doorhandle.module.model.entity.ModelInfo;
import com.ruanzhu.doorhandle.module.model.service.ModelInfoService;
import com.ruanzhu.doorhandle.module.model.service.ModelService;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.*;

/**
 * 智能体检测模型管理门面：复用 ModelService 与 ModelInfoService，全部走 @BusinessMutation 审计与乐观锁。
 */
@Service
public class ModelOperationsApiImpl implements ModelOperationsApi {
    private final ModelService modelService;
    private final ModelInfoService modelInfoService;
    private final BusinessUserDirectory accounts;

    public ModelOperationsApiImpl(ModelService modelService, ModelInfoService modelInfoService, BusinessUserDirectory accounts) {
        this.modelService = modelService;
        this.modelInfoService = modelInfoService;
        this.accounts = accounts;
    }

    @Override
    public ModelActionResult updateModelLifecycle(AgentActor actor, int modelId, String action) {
        AgentActor verified = requireSupervisor(actor);
        if (modelId < 1) throw new IllegalArgumentException("模型 ID 须为正整数");
        String op = action == null ? "" : action.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("PUBLISH", "SET_DEFAULT", "DISABLE", "ARCHIVE", "VALIDATE", "DELETE").contains(op)) {
            throw new IllegalArgumentException("模型操作仅支持 PUBLISH / SET_DEFAULT / DISABLE / ARCHIVE / VALIDATE / DELETE");
        }
        ModelInfo existing = modelInfoService.getModelInfoByModelId(modelId);
        if (existing == null) throw new BusinessException(404, "检测模型不存在：" + modelId);
        Long version = existing.getRowVersion() == null ? 0L : existing.getRowVersion();

        if ("DELETE".equals(op)) {
            AgentBusinessInvocation.runAs(verified, version, () -> {
                modelService.deleteModel(modelId);
                return Boolean.TRUE;
            });
            return new ModelActionResult(modelId, existing.getModelName(), existing.getVersion(), "DELETED", false, op, "模型登记已删除");
        }

        ModelInfo updated = AgentBusinessInvocation.runAs(verified, version, () -> switch (op) {
            case "PUBLISH" -> modelService.publishModel(modelId);
            case "SET_DEFAULT" -> modelService.setDefaultModel(modelId);
            case "DISABLE" -> modelService.disableModel(modelId);
            case "ARCHIVE" -> modelService.archiveModel(modelId);
            case "VALIDATE" -> modelService.validateModel(modelId);
            default -> throw new IllegalArgumentException("不支持的模型操作");
        });
        return new ModelActionResult(
                updated.getModelId(),
                updated.getModelName(),
                updated.getVersion(),
                updated.getStatus(),
                updated.getIsDefault(),
                op,
                "模型操作 " + op + " 已执行完成");
    }

    @Override
    public ModelActionResult updateModelInfo(AgentActor actor, int modelId, String modelName, String versionNumber, String description) {
        AgentActor verified = requireSupervisor(actor);
        ModelInfo existing = modelInfoService.getModelInfoByModelId(modelId);
        if (existing == null) throw new BusinessException(404, "检测模型不存在：" + modelId);
        ModelInfo patch = new ModelInfo();
        patch.setModelId(modelId);
        patch.setModelName(modelName != null && !modelName.isBlank() ? modelName.trim() : existing.getModelName());
        patch.setVersion(versionNumber != null && !versionNumber.isBlank() ? versionNumber.trim() : existing.getVersion());
        patch.setUpdateDescription(description != null ? description.trim() : existing.getUpdateDescription());
        Long rowVersion = existing.getRowVersion() == null ? 0L : existing.getRowVersion();
        ModelInfo updated = AgentBusinessInvocation.runAs(verified, rowVersion, () -> modelService.updateModel(patch));
        return new ModelActionResult(
                updated.getModelId(),
                updated.getModelName(),
                updated.getVersion(),
                updated.getStatus(),
                updated.getIsDefault(),
                "UPDATE",
                "模型信息已更新");
    }

    @Override
    public Map<String, Object> recordModelEvaluation(
            AgentActor actor,
            int modelId,
            Double precisionScore,
            Double recallScore,
            Double mapScore,
            Double f1Score,
            Double avgInferenceMs,
            String evaluationDataset) {
        AgentActor verified = requireSupervisor(actor);
        ModelInfo existing = modelInfoService.getModelInfoByModelId(modelId);
        if (existing == null) throw new BusinessException(404, "检测模型不存在：" + modelId);
        ModelInfo eval = new ModelInfo();
        eval.setPrecisionScore(precisionScore != null ? BigDecimal.valueOf(precisionScore) : existing.getPrecisionScore());
        eval.setRecallScore(recallScore != null ? BigDecimal.valueOf(recallScore) : existing.getRecallScore());
        eval.setMapScore(mapScore != null ? BigDecimal.valueOf(mapScore) : existing.getMapScore());
        eval.setF1Score(f1Score != null ? BigDecimal.valueOf(f1Score) : existing.getF1Score());
        eval.setAvgInferenceMs(avgInferenceMs != null ? (int) Math.round(avgInferenceMs) : existing.getAvgInferenceMs());
        eval.setEvaluationDataset(evaluationDataset != null && !evaluationDataset.isBlank() ? evaluationDataset.trim() : existing.getEvaluationDataset());
        Long rowVersion = existing.getRowVersion() == null ? 0L : existing.getRowVersion();
        boolean ok = AgentBusinessInvocation.runAs(verified, rowVersion, () -> modelInfoService.recordEvaluation(modelId, eval));
        ModelInfo latest = modelInfoService.getModelInfoByModelId(modelId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("updated", ok);
        result.put("modelId", modelId);
        result.put("modelName", latest == null ? existing.getModelName() : latest.getModelName());
        result.put("precisionScore", latest == null ? eval.getPrecisionScore() : latest.getPrecisionScore());
        result.put("recallScore", latest == null ? eval.getRecallScore() : latest.getRecallScore());
        result.put("mapScore", latest == null ? eval.getMapScore() : latest.getMapScore());
        result.put("f1Score", latest == null ? eval.getF1Score() : latest.getF1Score());
        result.put("avgInferenceMs", latest == null ? eval.getAvgInferenceMs() : latest.getAvgInferenceMs());
        result.put("evaluationDataset", latest == null ? eval.getEvaluationDataset() : latest.getEvaluationDataset());
        return result;
    }

    @Override
    public Map<String, Object> configureModelRollout(
            AgentActor actor,
            int modelId,
            String deploymentStrategy,
            Integer canaryPercent,
            String abGroup,
            Integer rollbackFromModelId) {
        AgentActor verified = requireSupervisor(actor);
        ModelInfo existing = modelInfoService.getModelInfoByModelId(modelId);
        if (existing == null) throw new BusinessException(404, "检测模型不存在：" + modelId);
        Long rowVersion = existing.getRowVersion() == null ? 0L : existing.getRowVersion();
        boolean ok = AgentBusinessInvocation.runAs(verified, rowVersion, () ->
                modelInfoService.configureRollout(modelId, deploymentStrategy, canaryPercent, abGroup, rollbackFromModelId));
        ModelInfo latest = modelInfoService.getModelInfoByModelId(modelId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("updated", ok);
        result.put("modelId", modelId);
        result.put("modelName", latest == null ? existing.getModelName() : latest.getModelName());
        result.put("deploymentStrategy", latest == null ? deploymentStrategy : latest.getDeploymentStrategy());
        result.put("canaryPercent", latest == null ? canaryPercent : latest.getCanaryPercent());
        result.put("abGroup", latest == null ? abGroup : latest.getAbGroup());
        result.put("rollbackFromModelId", latest == null ? rollbackFromModelId : latest.getRollbackFromModelId());
        return result;
    }

    private AgentActor requireSupervisor(AgentActor actor) {
        Objects.requireNonNull(actor, "需要已认证账号").requireSupervisor();
        BusinessUserDirectory.Identity current = accounts.current(actor.userId(), actor.username());
        if (current == null || current.userId() != actor.userId()
                || !actor.username().equals(current.username()) || !current.supervisor()) {
            throw new SecurityException("此模型管理操作仅对主管账号开放");
        }
        return new AgentActor(current.userId(), current.username(), AgentActor.Role.SUPERVISOR);
    }
}
