<template>
  <el-dialog
    :model-value="modelValue"
    title="选择模型"
    width="520px"
    top="8vh"
    class="dsh-model-picker-dialog"
    :close-on-click-modal="true"
    append-to-body
    destroy-on-close
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div class="dsh-picker-body">
      <p class="dsh-picker-desc">以下是模型提供商的可用模型，勾选的模型即为模型列表。</p>

      <div class="dsh-picker-toolbar">
        <el-input
          v-model="search"
          placeholder="搜索模型"
          clearable
          class="dsh-picker-search"
          aria-label="搜索可用模型"
        />
        <button
          type="button"
          class="dsh-picker-toggle-all"
          :disabled="!filteredModels.length"
          @click="toggleAllFiltered"
        >
          {{ allFilteredSelected ? '取消全选' : '全选' }}
        </button>
      </div>

      <p v-if="limitHint" class="dsh-picker-limit-hint">{{ limitHint }}</p>

      <div v-if="loading" class="dsh-picker-state">正在获取可用模型列表…</div>
      <div v-else-if="errorMessage" class="dsh-picker-state is-error">
        <span>{{ errorMessage }}</span>
        <button type="button" class="dsh-picker-retry" @click="emit('retry')">重新获取</button>
      </div>
      <div v-else-if="!filteredModels.length" class="dsh-picker-state">
        {{ models.length ? '没有匹配的模型，请调整关键词' : '该接口暂未返回可用模型列表' }}
      </div>
      <div v-else class="dsh-picker-list" role="listbox" aria-label="可用模型勾选列表">
        <label
          v-for="name in filteredModels"
          :key="name"
          class="dsh-picker-row"
          :class="{ 'is-disabled': isOptionDisabled(name) }"
          :title="isOptionDisabled(name) ? `单供应商最多勾选 ${maxSelect} 个模型` : name"
        >
          <input
            v-model="checked"
            type="checkbox"
            :value="name"
            :disabled="isOptionDisabled(name)"
            class="dsh-picker-checkbox"
          />
          <span class="dsh-picker-name">{{ name }}</span>
        </label>
      </div>
    </div>

    <template #footer>
      <div class="dsh-picker-footer">
        <span class="dsh-picker-count">
          已选 {{ checked.length }} / {{ maxSelect }} 个模型
          <template v-if="latencyMs"> · {{ latencyMs }} ms</template>
        </span>
        <div class="dsh-picker-actions">
          <button type="button" class="dsh-btn" @click="emit('update:modelValue', false)">取消</button>
          <button type="button" class="dsh-btn dsh-btn-ink" :disabled="loading" @click="confirm">确定</button>
        </div>
      </div>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, ref, watch } from 'vue'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  models: { type: Array, default: () => [] },
  selectedModels: { type: Array, default: () => [] },
  maxSelect: { type: Number, default: 16 },
  loading: { type: Boolean, default: false },
  errorMessage: { type: String, default: '' },
  latencyMs: { type: Number, default: 0 }
})

const emit = defineEmits(['update:modelValue', 'confirm', 'retry'])

const search = ref('')
const checked = ref([])
const limitHint = ref('')

function syncChecked() {
  const existing = new Set((props.selectedModels || []).map(item => String(item || '').trim()).filter(Boolean))
  const available = Array.isArray(props.models) ? props.models : []
  checked.value = available.filter(name => existing.has(name)).slice(0, props.maxSelect)
  limitHint.value = ''
}

watch(
  () => props.modelValue,
  (open, prevOpen) => {
    if (open && !prevOpen) {
      search.value = ''
      syncChecked()
    }
  },
  { immediate: true }
)

watch(
  () => props.models,
  () => {
    if (props.modelValue) {
      syncChecked()
    }
  }
)

const filteredModels = computed(() => {
  const list = Array.isArray(props.models) ? props.models : []
  const q = search.value.trim().toLowerCase()
  if (!q) return list
  return list.filter(name => name.toLowerCase().includes(q))
})

const checkedSet = computed(() => new Set(checked.value))

const allFilteredSelected = computed(() => {
  if (!filteredModels.value.length) return false
  const set = checkedSet.value
  const selectableCount = Math.min(filteredModels.value.length, props.maxSelect)
  let selectedInFilter = 0
  for (const name of filteredModels.value) {
    if (set.has(name)) selectedInFilter += 1
  }
  return selectedInFilter >= selectableCount && (
    selectedInFilter === filteredModels.value.length || checked.value.length >= props.maxSelect
  )
})

function isOptionDisabled(name) {
  return !checkedSet.value.has(name) && checked.value.length >= props.maxSelect
}

function toggleAllFiltered() {
  limitHint.value = ''
  const set = new Set(checked.value)
  if (allFilteredSelected.value) {
    for (const name of filteredModels.value) set.delete(name)
  } else {
    let capped = false
    for (const name of filteredModels.value) {
      if (set.has(name)) continue
      if (set.size >= props.maxSelect) {
        capped = true
        break
      }
      set.add(name)
    }
    if (capped) {
      limitHint.value = `单供应商最多勾选 ${props.maxSelect} 个模型，已按上限选取。`
    }
  }
  checked.value = [...set]
}

function confirm() {
  emit('confirm', {
    checkedModels: [...checked.value],
    availableModels: [...(props.models || [])]
  })
  emit('update:modelValue', false)
}
</script>

<style scoped>
.dsh-picker-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.dsh-picker-desc {
  margin: 0;
  font-size: 13.5px;
  line-height: 1.6;
  color: #3f3f46;
}
.dsh-picker-toolbar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.dsh-picker-search {
  flex: 1;
}
.dsh-picker-search :deep(.el-input__wrapper) {
  border-radius: 10px;
}
.dsh-picker-toggle-all {
  flex-shrink: 0;
  border: 0;
  background: transparent;
  color: #27272a;
  font-size: 13.5px;
  font-weight: 500;
  cursor: pointer;
  padding: 6px 4px;
  white-space: nowrap;
}
.dsh-picker-toggle-all:hover:not(:disabled) {
  color: #18181b;
  text-decoration: underline;
}
.dsh-picker-toggle-all:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
.dsh-picker-limit-hint {
  margin: -6px 0 0;
  font-size: 12px;
  color: #b45309;
}
.dsh-picker-list {
  max-height: 360px;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding-right: 4px;
}
.dsh-picker-row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 9px 8px;
  border-radius: 8px;
  cursor: pointer;
  user-select: none;
  transition: background-color 120ms ease;
}
.dsh-picker-row:hover:not(.is-disabled) {
  background: #f4f4f5;
}
.dsh-picker-row.is-disabled {
  opacity: 0.48;
  cursor: not-allowed;
}
.dsh-picker-checkbox {
  width: 17px;
  height: 17px;
  margin: 0;
  accent-color: #2563eb;
  cursor: pointer;
  flex-shrink: 0;
}
.dsh-picker-row.is-disabled .dsh-picker-checkbox {
  cursor: not-allowed;
}
.dsh-picker-name {
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
  font-size: 14px;
  color: #18181b;
  overflow-wrap: anywhere;
}
.dsh-picker-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  padding: 28px 14px;
  text-align: center;
  font-size: 13.5px;
  color: #71717a;
  border: 1px dashed #e4e4e7;
  border-radius: 10px;
}
.dsh-picker-state.is-error {
  color: #dc2626;
  border-color: #fecaca;
  background: #fef2f2;
}
.dsh-picker-retry {
  border: 1px solid #fca5a5;
  background: #ffffff;
  color: #b91c1c;
  border-radius: 7px;
  padding: 5px 12px;
  font: inherit;
  font-size: 12.5px;
  font-weight: 500;
  cursor: pointer;
}
.dsh-picker-retry:hover {
  background: #fee2e2;
}
.dsh-picker-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.dsh-picker-count {
  font-size: 12.5px;
  color: #71717a;
}
.dsh-picker-actions {
  display: flex;
  align-items: center;
  gap: 10px;
}
.dsh-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 34px;
  padding: 0 16px;
  border: 1px solid #d4d4d8;
  border-radius: 8px;
  background: #ffffff;
  color: #18181b;
  font: inherit;
  font-size: 13.5px;
  font-weight: 500;
  cursor: pointer;
}
.dsh-btn:hover:not(:disabled) {
  background: #f4f4f5;
}
.dsh-btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
.dsh-btn-ink {
  background: #18181b;
  border-color: #18181b;
  color: #ffffff;
}
.dsh-btn-ink:hover:not(:disabled) {
  background: #27272a;
  border-color: #27272a;
}
</style>
