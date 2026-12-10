<template>
  <div class="assignee-picker">
    <el-select
      :model-value="userId ?? undefined"
      :disabled="disabled"
      filterable
      remote
      clearable
      :remote-method="queueSearch"
      :loading="loading"
      :placeholder="placeholderText"
      :aria-label="accountLabel"
      @change="choose"
      @visible-change="opened"
    >
      <el-option
        v-for="option in options"
        :key="option.userId"
        :value="option.userId"
        :label="formatOptionLabel(option)"
      >
        <div class="assignee-option-row">
          <span class="assignee-option-main">
            <strong class="assignee-option-code">{{ option.employeeNumber || option.username }}</strong>
            <span v-if="option.employeeName" class="assignee-option-name">{{ option.employeeName }}</span>
            <span v-if="option.recommended" class="assignee-option-recommended">推荐</span>
            <span
              v-if="option.employeeNumber && option.username && option.employeeNumber !== option.username"
              class="assignee-option-account"
            >{{ option.username }}</span>
          </span>
          <span class="assignee-option-meta">
            <span v-if="Number.isFinite(option.activeTaskCount)" class="assignee-option-load">在办 {{ option.activeTaskCount }} 项</span>
            <span class="assignee-option-dept">{{ option.department || (includeSupervisors ? '检测人员' : '检测员工') }}</span>
          </span>
        </div>
      </el-option>
    </el-select>
    <span v-if="userId && revision" class="assignee-proof">
      <el-icon><User /></el-icon>{{ selectedProofText }}
    </span>
    <span v-if="error" role="alert" class="assignee-error">{{ error }}</span>
  </div>
</template>
<script setup>
import { computed, ref, watch, onBeforeUnmount } from 'vue'
import { User } from '@element-plus/icons-vue'
import { captureAccountRequest } from '@/api/request'

const request = captureAccountRequest()
const props = defineProps({
  modelValue: String,
  taskId: String,
  userId: [String, Number],
  revision: String,
  disabled: Boolean,
  includeSupervisors: Boolean,
  accountLabel: { type: String, default: '复检人账号' }
})
const emit = defineEmits(['update:modelValue', 'update:userId', 'update:revision'])

const options = ref([])
const selectedAccount = ref(null)
const loading = ref(false)
const error = ref('')
let generation = 0
let searchDelay

const placeholderText = computed(() => {
  if (props.includeSupervisors) {
    return props.modelValue
      ? '原检测人员 ' + props.modelValue + '，请重新选择在岗检测员工或主管'
      : '搜索工号或姓名（支持在岗检测员工或主管）'
  }
  return props.modelValue
    ? '原责任人 ' + props.modelValue + '，请重新选择在岗检测员工'
    : '搜索工号或姓名（仅限在岗检测员工）'
})

function formatOptionLabel(option) {
  const code = option?.employeeNumber || option?.username || ''
  return code + (option?.employeeName ? ' · ' + option.employeeName : '')
}

const selectedProofText = computed(() => {
  const current = selectedAccount.value && String(selectedAccount.value.userId) === String(props.userId)
    ? selectedAccount.value
    : options.value.find(row => String(row.userId) === String(props.userId))
  const code = current?.employeeNumber || props.modelValue || ''
  const name = current?.employeeName ? ' · ' + current.employeeName : ''
  const identity = code ? `${code}${name}` : (props.includeSupervisors ? '已选检测人员' : '已选检测员工')
  const roleLabel = props.includeSupervisors
    ? (current?.department === '主管' ? '主管' : '在岗检测人员')
    : '在岗检测员工'
  return `${identity} · ${roleLabel}`
})

function queueSearch(keyword) {
  if (props.disabled) return
  generation++
  loading.value = true
  clearTimeout(searchDelay)
  searchDelay = setTimeout(() => search(keyword), 180)
}

async function search(keyword = '') {
  if (props.disabled) return
  const id = ++generation
  loading.value = true
  error.value = ''
  try {
    const response = await request.get('/api/detection/quality-assignees', {
      params: {
        keyword: String(keyword).slice(0, 50),
        taskId: props.taskId || undefined,
        includeSupervisors: props.includeSupervisors ? 'true' : undefined
      },
      headers: { 'Cache-Control': 'no-cache' }
    })
    if (id !== generation) return
    if (response.data?.code !== 200 || !Array.isArray(response.data.data)) throw Error(response.data?.message || '无法核对员工账号')
    options.value = response.data.data.filter(
      row => typeof row.username === 'string'
        && (typeof row.userId === 'string'
          ? /^[1-9]\d*$/.test(row.userId)
          : Number.isSafeInteger(row.userId) && row.userId > 0)
        && /^[a-f0-9]{64}$/.test(row.revision)
    )
    if (props.userId != null && props.userId !== '') {
      const matched = options.value.find(row => String(row.userId) === String(props.userId))
      if (matched) selectedAccount.value = matched
    }
    if (response.data.data.length && !options.value.length) {
      error.value = '当前服务未返回可核对的员工账号资料，请刷新后重试'
    }
  } catch (failure) {
    if (id === generation) {
      options.value = []
      error.value = failure.response?.data?.message || failure.message || '无法核对员工账号，请重新查询'
    }
  } finally {
    if (id === generation) loading.value = false
  }
}

function opened(visible) {
  if (visible && !props.disabled) {
    clearTimeout(searchDelay)
    search('')
  }
}

function choose(id) {
  if (props.disabled) return
  const account = options.value.find(row => row.userId === id) || null
  selectedAccount.value = account
  emit('update:modelValue', account?.username || '')
  emit('update:userId', account?.userId ?? null)
  emit('update:revision', account?.revision ?? null)
}

watch(() => [props.taskId, props.includeSupervisors], () => {
  clearTimeout(searchDelay)
  generation++
  loading.value = false
  options.value = []
  selectedAccount.value = null
  error.value = ''
})

watch(() => props.userId, value => {
  if (value == null || value === '') {
    selectedAccount.value = null
  } else if (!selectedAccount.value || String(selectedAccount.value.userId) !== String(value)) {
    selectedAccount.value = options.value.find(row => String(row.userId) === String(value)) || null
  }
})

watch(() => props.disabled, disabled => {
  if (disabled) {
    generation++
    clearTimeout(searchDelay)
    loading.value = false
  }
})

onBeforeUnmount(() => {
  generation++
  clearTimeout(searchDelay)
})
</script>
<style scoped>
.assignee-picker {
  width: 100%;
  min-width: 0;
}
.assignee-picker .el-select {
  width: 100%;
}
.assignee-option-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  min-width: 0;
  line-height: 1.4;
}
.assignee-option-main {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  overflow: hidden;
}
.assignee-option-code {
  color: var(--app-text, #181b23);
  font-size: 17.5px;
  font-weight: 600;
  white-space: nowrap;
}
.assignee-option-name {
  color: var(--app-text, #181b23);
  font-size: 17.5px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.assignee-option-account {
  color: var(--app-text-muted, #687080);
  font-size: 16px;
  white-space: nowrap;
}
.assignee-option-recommended {
  flex: none;
  padding: 1px 7px;
  border-radius: 999px;
  background: #e6f6ec;
  color: #157347;
  font-size: 13px;
  font-weight: 600;
  line-height: 1.5;
  white-space: nowrap;
}
.assignee-option-meta {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex: none;
}
.assignee-option-load {
  flex: none;
  padding: 2px 8px;
  border-radius: 999px;
  background: #f3f5f8;
  color: #4b5563;
  font-size: 14px;
  line-height: 1.5;
  white-space: nowrap;
}
.assignee-option-dept {
  flex: none;
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--app-primary-soft, #eef3ff);
  color: var(--app-primary-deep, #16345c);
  font-size: 15px;
  line-height: 1.5;
  white-space: nowrap;
}
.assignee-proof {
  display: flex;
  align-items: center;
  gap: 6px;
  color: #215cc0;
  font-size: 16px;
  margin-top: 6px;
  overflow-wrap: anywhere;
}
.assignee-error {
  display: block;
  color: #b91c1c;
  font-size: 16px;
  margin-top: 6px;
}
</style>
