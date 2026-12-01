<template>
  <div class="call-fields">
    <label>检测模型
      <el-select :model-value="modelValue?.modelId" :placeholder="fallback" :loading="loading" :disabled="disabled"
        clearable aria-label="检测模型" @change="select">
        <el-option v-for="row in available" :key="row.modelId" :value="row.modelId" :label="row.modelName+' · #'+row.modelId" />
      </el-select>
    </label>
    <label>置信度阈值
      <el-input-number :model-value="modelValue?.threshold ?? fallbackThreshold" :min="0" :max="1"
        :step="0.0001" :precision="4" :controls="false" :disabled="disabled" placeholder="沿用工单阈值"
        aria-label="置信度阈值" @update:model-value="setThreshold" />
    </label>
    <p v-if="error" role="alert">{{ error }} <el-button link type="primary" :disabled="loading" @click="load">重新读取</el-button></p>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { useModelCalls } from '../composables/useModelCalls'

const props = defineProps({
  modelValue: Object,
  disabled: Boolean,
  fallback: { type: String, default: '使用默认模型' },
  fallbackThreshold: { type: Number, default: null },
})
const emit = defineEmits(['update:modelValue'])
const { rows, loading, error, load } = useModelCalls()
const available = computed(() => rows.value.filter(row => row.available))

function select(id) {
  const row = available.value.find(item => item.modelId === id)
  emit('update:modelValue', { ...props.modelValue, modelId: row?.modelId, name: row?.modelName })
}

function setThreshold(value) {
  emit('update:modelValue', { ...props.modelValue, threshold: Number.isFinite(value) ? value : undefined })
}
</script>

<style scoped>
.call-fields{display:flex;align-items:end;flex-wrap:wrap;gap:12px}.call-fields label{display:grid;gap:5px;font-size:14px;color:var(--app-text-secondary)}.call-fields .el-select{width:min(330px,76vw)}.call-fields p{color:var(--app-danger);margin:0}
</style>
