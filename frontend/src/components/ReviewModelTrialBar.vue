<template>
  <section class="review-model-trial" aria-label="复检模型试跑对照">
    <div class="trial-controls-row">
      <div class="trial-title">
        <AppIcon name="Cpu" :size="15" />
        <strong>换模型试跑对照</strong>
      </div>
      <div class="trial-inputs">
        <el-select
          v-model="selectedModelId"
          size="small"
          class="trial-model-select"
          :loading="modelsLoading"
          :disabled="running || !availableModels.length"
          placeholder="选择已部署模型"
          aria-label="选择复检试跑模型"
        >
          <el-option
            v-for="row in availableModels"
            :key="row.modelId"
            :value="row.modelId"
            :label="`${row.modelName} · #${row.modelId}`"
          />
        </el-select>
        <label class="trial-threshold-field">
          <span>阈值</span>
          <el-input-number
            v-model="threshold"
            size="small"
            :min="0.3"
            :max="0.8"
            :step="0.01"
            :precision="2"
            :controls="false"
            :disabled="running"
            aria-label="复检试跑置信度阈值"
          />
        </label>
        <el-button
          size="small"
          type="primary"
          plain
          :loading="running"
          :disabled="!selectedModelId || !sourceKey || modelsLoading"
          @click="runTrial"
        >
          <AppIcon v-if="!running" name="MagicStick" :size="14" />
          {{ running ? '试跑中…' : '试跑当前图' }}
        </el-button>
      </div>
    </div>

    <p v-if="modelsError" class="trial-feedback is-error" role="alert">
      {{ modelsError }}
      <button type="button" class="trial-inline-link" @click="loadModels">重试读取模型</button>
    </p>
    <p v-else-if="!modelsLoading && !availableModels.length" class="trial-feedback">
      当前暂无已部署的可试跑检测模型。
    </p>
    <p v-if="runError" class="trial-feedback is-error" role="alert">{{ runError }}</p>

    <div v-if="trial" class="trial-result-strip" role="status">
      <div class="trial-result-meta">
        <span class="trial-model-pill">{{ trial.modelName || ('模型 #' + trial.modelId) }}</span>
        <span class="trial-meta-item">阈值 {{ formatTrialThreshold(trial.threshold) }}</span>
        <span class="trial-meta-item">检出 {{ trial.targetCount ?? 0 }} 个目标</span>
        <span v-for="row in maintenanceRows" :key="row.code" class="trial-defect-pill">
          {{ row.label }} × {{ row.count }}
        </span>
      </div>
      <div class="trial-result-actions">
        <el-button
          v-if="canImport"
          size="small"
          type="primary"
          :disabled="running"
          @click="emit('import', trial)"
        >
          <AppIcon name="Edit" :size="14" />
          {{ (trial.detections?.length || 0) > 0 ? `导入 ${trial.detections.length} 个框到人工标注` : '导入空结果到人工标注' }}
        </el-button>
        <el-button size="small" link @click="emit('clear')">清除对照</el-button>
      </div>
    </div>
  </section>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { captureAccountRequest } from '@/api/request'
import { useModelCalls } from '../composables/useModelCalls'
import { buildTrialMaintenanceRows, formatTrialThreshold } from '../utils/reviewModelPreview'
import AppIcon from './AppIcon.vue'

const props = defineProps({
  taskId: { type: String, required: true },
  sourceKey: { type: String, required: true },
  canImport: { type: Boolean, default: false },
  trial: { type: Object, default: null }
})

const emit = defineEmits(['result', 'clear', 'import'])

const { rows: modelRows, loading: modelsLoading, error: modelsError, load: loadModels } = useModelCalls()
const availableModels = computed(() => modelRows.value.filter(row => row.available))
const selectedModelId = ref(null)
const threshold = ref(0.5)
const running = ref(false)
const runError = ref('')
let activeController = null

const maintenanceRows = computed(() => buildTrialMaintenanceRows(props.trial))

watch(availableModels, (list) => {
  if (!list.length) {
    selectedModelId.value = null
    return
  }
  if (!list.some(row => row.modelId === selectedModelId.value)) {
    selectedModelId.value = list[0].modelId
  }
}, { immediate: true })

function abortActive() {
  if (activeController) {
    activeController.abort()
    activeController = null
  }
  running.value = false
}

watch(() => [props.taskId, props.sourceKey], () => {
  abortActive()
  runError.value = ''
})

async function runTrial() {
  if (running.value || !selectedModelId.value || !props.taskId || !props.sourceKey) return
  abortActive()
  const controller = new AbortController()
  activeController = controller
  running.value = true
  runError.value = ''
  const requestTaskId = props.taskId
  const requestSourceKey = props.sourceKey
  try {
    const api = captureAccountRequest()
    const parsedThreshold = Number.isFinite(Number(threshold.value)) ? Number(threshold.value) : 0.5
    const response = await api.post(
      `/api/detection/tasks/${encodeURIComponent(requestTaskId)}/annotations/model-preview`,
      {
        sourceKey: requestSourceKey,
        modelId: selectedModelId.value,
        threshold: parsedThreshold
      },
      { signal: controller.signal }
    )
    if (controller.signal.aborted) return
    if (response.data?.code !== 200 || !response.data?.data?.annotationBase64) {
      throw new Error(response.data?.message || '模型试跑未返回有效标注图')
    }
    const payload = response.data.data
    emit('result', {
      sourceKey: requestSourceKey,
      preview: {
        ...payload,
        annotationUrl: `data:image/jpeg;base64,${payload.annotationBase64}`
      }
    })
  } catch (error) {
    if (controller.signal.aborted || error?.code === 'ERR_CANCELED' || error?.name === 'CanceledError') return
    runError.value = error?.response?.data?.message || error?.message || '模型试跑失败，请稍后重试'
  } finally {
    if (activeController === controller) {
      activeController = null
      running.value = false
    }
  }
}

onBeforeUnmount(abortActive)
</script>

<style scoped>
.review-model-trial {
  display: grid;
  gap: 8px;
  margin-bottom: 12px;
  padding: 10px 12px;
  border: 1px solid #d9e4f5;
  border-radius: 10px;
  background: linear-gradient(180deg, #f8fbff 0%, #f3f7fd 100%);
}
.trial-controls-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
}
.trial-title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--app-primary-deep, #143967);
  font-size: 13px;
}
.trial-inputs {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.trial-model-select {
  width: min(240px, 64vw);
}
.trial-threshold-field {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  color: var(--app-text-secondary);
}
.trial-threshold-field :deep(.el-input-number) {
  width: 68px;
}
.trial-feedback {
  margin: 0;
  font-size: 12px;
  color: var(--app-text-secondary);
}
.trial-feedback.is-error {
  color: #b42318;
}
.trial-inline-link {
  margin-left: 6px;
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--app-primary);
  font: inherit;
  cursor: pointer;
  text-decoration: underline;
}
.trial-result-strip {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
  padding-top: 8px;
  border-top: 1px solid #dbe6f6;
}
.trial-result-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 10px;
  font-size: 12px;
  color: var(--app-text-secondary);
  font-variant-numeric: tabular-nums;
}
.trial-model-pill {
  padding: 2px 8px;
  border-radius: 999px;
  background: #e6f0ff;
  color: var(--app-primary-deep, #143967);
  font-weight: 600;
}
.trial-defect-pill {
  padding: 2px 7px;
  border-radius: 6px;
  background: #ffffff;
  border: 1px solid #d5e0f0;
  color: var(--app-text);
  font-weight: 500;
}
.trial-result-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
</style>
