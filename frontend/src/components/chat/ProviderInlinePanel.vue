<template>
  <article ref="cardEl" class="dsh-provider-card" :class="{ 'is-expanded': expanded }">
    <!-- Calm Header Bar (matching minimal provider card design) -->
    <header class="dsh-card-head">
      <div class="dsh-card-title-group" @click="toggleExpand">
        <span
          class="cc-provider-badge"
          :style="{ color: meta.color, background: meta.bg, borderColor: meta.border }"
          aria-hidden="true"
        >{{ meta.code }}</span>
        <strong class="dsh-card-name">{{ meta.label }}</strong>
        <i
          class="dsh-status-dot"
          :class="hasCredential ? 'ok' : 'idle'"
          :title="hasCredential ? '已保存 API 密钥' : '未配置 API 密钥'"
        />
        <span v-if="!expanded" class="dsh-card-summary">
          {{ enabledCount }} / {{ models.length }} 个模型启用
        </span>
      </div>

      <div class="dsh-card-head-actions">
        <button
          type="button"
          class="dsh-btn-ghost"
          :disabled="saving || busy"
          @click="toggleExpand"
        >
          {{ expanded ? '收起' : '编辑' }}
        </button>
        <button
          v-if="!builtIn"
          type="button"
          class="dsh-btn-danger-text"
          :disabled="saving || busy"
          @click="emit('remove', providerKey)"
        >
          删除
        </button>
        <button
          v-else-if="hasCredential"
          type="button"
          class="dsh-btn-danger-text"
          :disabled="saving || busy"
          @click="emit('revoke', providerKey)"
        >
          撤销密钥
        </button>
      </div>
    </header>

    <!-- Compact Collapsed Model Pills Preview -->
    <div v-if="!expanded && models.length" class="dsh-collapsed-models">
      <span
        v-for="m in models"
        :key="m.id"
        class="dsh-model-chip"
        :class="{ 'is-default': defaultModel === m.id, 'is-disabled': !m.enabled }"
      >
        <span>{{ m.displayName || stripProviderPrefix(m.id) }}</span>
        <em v-if="defaultModel === m.id">默认</em>
      </span>
    </div>

    <!-- Expanded Inline Configuration Panel -->
    <div v-if="expanded" class="dsh-panel">
      <div class="dsh-panel-top">
        <h3 class="dsh-panel-title">{{ form.name || meta.label }}</h3>
        <div class="dsh-panel-links">
          <a
            v-if="preset.apiKeyUrl"
            :href="preset.apiKeyUrl"
            target="_blank"
            rel="noopener noreferrer"
            class="dsh-link"
          >获取 API Key ↗</a>
          <button
            type="button"
            class="dsh-link-btn"
            :disabled="testing || !effectiveEndpoint"
            @click="runSpeedTest"
          >
            {{ testing ? '测试中…' : '测试连接' }}
          </button>
        </div>
      </div>

      <el-alert v-if="localError || saveError" :title="localError || saveError" type="error" :closable="false" class="dsh-alert" />

      <!-- 1. API Key Field -->
      <div class="dsh-field">
        <label class="dsh-label" :for="`dsh-key-${providerKey}`">
          <span>API 密钥</span>
          <span class="dsh-help-badge" title="密钥仅保存在服务端加密存储中，浏览器不会缓存；留空则沿用已保存的密钥">?</span>
        </label>
        <el-input
          :id="`dsh-key-${providerKey}`"
          v-model="form.apiKey"
          type="password"
          show-password
          autocomplete="new-password"
          :disabled="saving || busy"
          :placeholder="hasCredential ? '••••••••••••••••••••••••••••••' : '请输入 API 密钥'"
          class="dsh-input"
        />
        <p v-if="hasCredential && !cleanApiKey(form.apiKey)" class="dsh-key-status ok">
          使用已保存的 API key。
        </p>
        <p v-else-if="cleanApiKey(form.apiKey)" class="dsh-key-status pending">
          已输入新密钥，点击下方「保存」后立即生效。
        </p>
        <p v-else class="dsh-key-status muted">
          尚未保存 API key，请输入后点击下方「保存」。
        </p>

        <div v-if="testResult" class="dsh-probe-pill" :class="testResult.ok ? 'ok' : 'err'">
          <span>{{ testResult.ok ? '✓' : '✕' }} {{ testResult.message }}</span>
          <strong v-if="testResult.latencyMs">{{ testResult.latencyMs }} ms</strong>
        </div>
      </div>

      <!-- 2. Collapsible Custom Settings (API Address, Regions, Format, Auth) -->
      <div class="dsh-divider" />
      <div class="dsh-collapsible">
        <button
          type="button"
          class="dsh-collapse-trigger"
          :aria-expanded="customOpen"
          @click="customOpen = !customOpen"
        >
          <AppIcon :name="customOpen ? 'ArrowDown' : 'ArrowRight'" :size="14" />
          <span>自定义设置</span>
          <span v-if="!customOpen && form.endpointUrl" class="dsh-collapse-hint">{{ form.endpointUrl }}</span>
        </button>

        <div v-show="customOpen" class="dsh-custom-body">
          <div v-if="preset.regions?.length" class="dsh-regions">
            <span class="dsh-sub-label">接口节点</span>
            <div class="dsh-region-pills">
              <button
                v-for="region in preset.regions"
                :key="region.id"
                type="button"
                class="dsh-region-pill"
                :class="{ active: form.endpointUrl === region.endpointUrl }"
                @click="selectRegion(region)"
              >{{ region.label }}</button>
            </div>
          </div>

          <div class="dsh-field">
            <label class="dsh-label" :for="`dsh-url-${providerKey}`">API 地址</label>
            <el-input
              :id="`dsh-url-${providerKey}`"
              v-model="form.endpointUrl"
              maxlength="512"
              :disabled="saving || busy"
              :placeholder="defaultEndpoint || 'https://api.example.com/v1'"
              class="dsh-input"
            />
          </div>

          <div class="dsh-field">
            <label class="dsh-label" :for="`dsh-retry-${providerKey}`">重试策略</label>
            <el-select
              :id="`dsh-retry-${providerKey}`"
              v-model="form.retryPolicy"
              :disabled="saving || busy"
              class="dsh-retry-select"
            >
              <el-option
                v-for="opt in RETRY_POLICY_OPTIONS"
                :key="opt.value"
                :value="opt.value"
                :label="opt.label"
              />
            </el-select>
          </div>

          <div class="dsh-two-col">
            <div class="dsh-field">
              <label class="dsh-label">上游协议</label>
              <el-select v-model="form.upstreamFormat" :disabled="saving || busy" @change="onFormatChange">
                <el-option
                  v-for="opt in UPSTREAM_FORMAT_OPTIONS"
                  :key="opt.value"
                  :value="opt.value"
                  :label="opt.label"
                />
              </el-select>
            </div>
            <div class="dsh-field">
              <label class="dsh-label">认证字段</label>
              <el-select v-model="form.authField" :disabled="saving || busy">
                <el-option
                  v-for="opt in AUTH_FIELD_OPTIONS"
                  :key="opt.value"
                  :value="opt.value"
                  :label="opt.label"
                />
              </el-select>
            </div>
          </div>

          <div class="dsh-two-col">
            <div class="dsh-field">
              <label class="dsh-label">显示名称</label>
              <el-input v-model="form.name" maxlength="64" :disabled="saving || busy" placeholder="供应商显示名称" />
            </div>
            <div class="dsh-field">
              <label class="dsh-label">备注</label>
              <el-input v-model="form.notes" maxlength="200" :disabled="saving || busy" placeholder="可选备注说明" />
            </div>
          </div>

          <div class="dsh-inline-toggle">
            <div>
              <span class="dsh-sub-label">完整 URL</span>
              <small>开启后直接使用上方地址发请求，不再自动拼接 <code>/chat/completions</code></small>
            </div>
            <el-switch v-model="form.fullUrl" :disabled="saving || busy || form.upstreamFormat === 'GEMINI_NATIVE'" />
          </div>
        </div>
      </div>

      <!-- 3. Model Catalog Section -->
      <div class="dsh-divider" />
      <div class="dsh-catalog">
        <div class="dsh-catalog-head">
          <div>
            <div class="dsh-label">模型目录</div>
            <p class="dsh-catalog-sub">
              {{ form.models.length ? `已配置 ${form.models.length} 个模型，其中 ${form.models.filter(m => m.enabled).length} 个已启用` : '暂未配置模型，可点击右侧一键获取' }}
            </p>
          </div>
          <div class="dsh-catalog-head-actions">
            <button
              v-if="preset.defaultModels?.length"
              type="button"
              class="dsh-link-btn"
              :disabled="saving || busy"
              @click="fillPresetModels"
            >一键预置</button>
            <button
              type="button"
              class="dsh-link-btn strong"
              :disabled="fetchingModels || !effectiveEndpoint"
              @click="openModelPicker"
            >
              {{ fetchingModels ? '获取中…' : '获取可用模型' }}
            </button>
          </div>
        </div>

        <div v-if="!form.models.length" class="dsh-empty-catalog">
          模型选择器中将不显示该供应商模型；点击右上角「获取可用模型」勾选，或点击下方「+ 添加模型」。
        </div>

        <div v-else class="dsh-model-rows">
          <div v-for="(row, idx) in form.models" :key="row._uid" class="dsh-model-row-box">
            <div class="dsh-model-row">
              <el-input
                v-model="row.model"
                size="small"
                maxlength="128"
                :disabled="saving || busy"
                placeholder="输入模型 ID（如 deepseek-chat）"
                class="dsh-model-id-input"
              />
              <el-select
                v-model="row.thinkingMode"
                size="small"
                :disabled="saving || busy"
                class="dsh-thinking-select"
                aria-label="思考程度"
                @change="onRowThinkingModeChange(row)"
              >
                <el-option
                  v-for="opt in THINKING_MODE_OPTIONS"
                  :key="opt.value"
                  :value="opt.value"
                  :label="opt.label"
                />
              </el-select>
              <label
                v-if="form.upstreamFormat === 'GEMINI_NATIVE'"
                class="dsh-thought-toggle"
                title="流式返回思考摘要"
              >
                <el-checkbox v-model="row.includeThoughts" :disabled="saving || busy" />
                <span>思考流</span>
              </label>
              <button
                v-if="row.enabled && fullModelId(row.model) === form.defaultModel"
                type="button"
                class="dsh-default-badge"
                disabled
              >默认</button>
              <button
                v-else-if="row.enabled && row.model.trim()"
                type="button"
                class="dsh-mini-btn"
                :disabled="saving || busy"
                @click="setRowAsDefault(row)"
              >设为默认</button>
              <span
                v-if="memoryModel && fullModelId(row.model) === memoryModel"
                class="dsh-memory-badge"
                title="当前用于后台记忆提炼"
              >记忆</span>
              <el-switch v-model="row.enabled" size="small" :disabled="saving || busy" />
              <button
                type="button"
                class="dsh-row-del"
                title="移除此模型"
                aria-label="移除此模型"
                :disabled="saving || busy"
                @click="removeModelRow(idx)"
              >
                <AppIcon name="Close" :size="14" />
              </button>
            </div>

            <div v-if="row.thinkingMode === 'CUSTOM'" class="dsh-custom-param">
              <span class="dsh-param-tag">自定义参数</span>
              <el-input
                v-model="row.paramName"
                size="small"
                maxlength="64"
                :placeholder="`参数名，如 ${customHint.name}`"
              />
              <span class="dsh-eq">=</span>
              <el-input
                v-model="row.paramValue"
                size="small"
                maxlength="512"
                :placeholder="`参数值，如 ${customHint.value}`"
              />
            </div>
          </div>
        </div>

        <button
          type="button"
          class="dsh-add-model-btn"
          :disabled="saving || busy"
          @click="appendBlankModelRow"
        >
          <AppIcon name="Plus" :size="14" />
          <span>添加模型</span>
        </button>
      </div>

      <!-- 4. Footer Actions (Cancel + Dark Save Button) -->
      <footer class="dsh-panel-footer">
        <button type="button" class="dsh-btn" :disabled="saving || busy" @click="cancelEdit">取消</button>
        <button type="button" class="dsh-btn dsh-btn-ink" :disabled="saving || busy" @click="submit">
          {{ saving ? '保存中…' : '保存' }}
        </button>
      </footer>
    </div>

    <!-- Dedicated Model Picker Modal -->
    <ModelPickerDialog
      v-model="pickerOpen"
      :models="remoteModels"
      :selected-models="currentModelNames"
      :max-select="16"
      :loading="fetchingModels"
      :error-message="pickerError"
      :latency-ms="pickerLatencyMs"
      @confirm="applyPickedModels"
      @retry="openModelPicker"
    />
  </article>
</template>

<script setup>
import { computed, nextTick, reactive, ref, watch } from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import ModelPickerDialog from '@/components/chat/ModelPickerDialog.vue'
import {
  AUTH_FIELD_OPTIONS,
  RETRY_POLICY_OPTIONS,
  THINKING_MODE_OPTIONS,
  UPSTREAM_FORMAT_OPTIONS,
  customThinkingPlaceholder,
  findPreset,
  normalizeThinkingPolicy
} from '@/utils/providerPresets'
import { stripProviderPrefix } from '@/utils/ccSwitchProviders'

const DEFAULT_ENDPOINTS = {
  dashscope: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
  deepseek: 'https://api.deepseek.com',
  openai: 'https://api.openai.com/v1',
  gemini: 'https://generativelanguage.googleapis.com'
}

const props = defineProps({
  providerKey: { type: String, required: true },
  meta: { type: Object, required: true },
  profile: { type: Object, default: null },
  models: { type: Array, default: () => [] },
  hasCredential: { type: Boolean, default: false },
  builtIn: { type: Boolean, default: false },
  defaultModel: { type: String, default: '' },
  memoryModel: { type: String, default: '' },
  configRevision: { type: Number, default: 0 },
  expanded: { type: Boolean, default: false },
  saving: { type: Boolean, default: false },
  busy: { type: Boolean, default: false },
  saveError: { type: String, default: '' },
  requestClient: { type: Object, required: true }
})

const emit = defineEmits(['toggle', 'save', 'cancel', 'remove', 'revoke'])

let rowSeq = 1
function makeRow(src = {}) {
  const norm = normalizeThinkingPolicy(src.thinking)
  return {
    _uid: rowSeq++,
    model: src.model || '',
    displayName: src.displayName || '',
    enabled: src.enabled !== false,
    thinkingMode: norm?.mode || 'AUTO',
    includeThoughts: norm?.includeThoughts === true,
    includeThoughtsTouched: norm?.includeThoughts !== undefined,
    paramName: norm?.paramName || '',
    paramValue: norm?.paramValue || ''
  }
}

function cleanApiKey(raw) {
  let value = typeof raw === 'string' ? raw.trim() : ''
  if (
    value.length >= 2 &&
    ((value.startsWith('"') && value.endsWith('"')) || (value.startsWith("'") && value.endsWith("'")))
  ) {
    value = value.slice(1, -1).trim()
  }
  if (/^bearer\s+/i.test(value)) {
    value = value.replace(/^bearer\s+/i, '').trim()
  }
  return value
}

const preset = computed(() => findPreset(props.profile?.presetId || props.providerKey))
const defaultEndpoint = computed(() => DEFAULT_ENDPOINTS[props.providerKey] || preset.value?.endpointUrl || '')
const enabledCount = computed(() => (props.models || []).filter(m => m.enabled).length)

const form = reactive({
  name: '',
  notes: '',
  websiteUrl: '',
  apiKey: '',
  endpointUrl: '',
  upstreamFormat: 'OPENAI_CHAT_COMPLETIONS',
  authField: 'BEARER',
  retryPolicy: 'DEFAULT',
  fullUrl: false,
  defaultModel: '',
  models: []
})

const cardEl = ref(null)

const customOpen = ref(false)
const localError = ref('')
const testing = ref(false)
const testResult = ref(null)
const fetchingModels = ref(false)
const pickerOpen = ref(false)
const remoteModels = ref([])
const pickerError = ref('')
const pickerLatencyMs = ref(0)

const effectiveEndpoint = computed(() => form.endpointUrl.trim() || defaultEndpoint.value)
const customHint = computed(() => customThinkingPlaceholder(form.upstreamFormat))
const currentModelNames = computed(() => form.models.map(m => m.model.trim()).filter(Boolean))

function fullModelId(modelName) {
  const clean = String(modelName || '').trim()
  if (!clean) return ''
  const prefix = props.providerKey === 'openai' ? 'openai-official' : props.providerKey
  return `${prefix}:${clean}`
}

function hydrate() {
  localError.value = ''
  testResult.value = null
  const p = props.profile || {}
  const pr = preset.value || {}
  form.name = p.name || props.meta.label || pr.name || props.providerKey
  form.notes = p.notes || ''
  form.websiteUrl = p.websiteUrl || pr.websiteUrl || ''
  form.apiKey = ''
  form.endpointUrl = p.endpointUrl || defaultEndpoint.value || ''
  form.upstreamFormat = p.upstreamFormat || pr.upstreamFormat || (props.providerKey === 'gemini' ? 'GEMINI_NATIVE' : props.providerKey === 'dashscope' ? 'DASHSCOPE_COMPATIBLE' : 'OPENAI_CHAT_COMPLETIONS')
  form.authField = p.authField || pr.authField || (form.upstreamFormat === 'GEMINI_NATIVE' ? 'X_GOOG_API_KEY' : 'BEARER')
  form.retryPolicy = p.retryPolicy || 'DEFAULT'
  form.fullUrl = Boolean(p.fullUrl)
  form.defaultModel = props.defaultModel || ''
  form.models = (props.models || []).map(item => makeRow({
    model: stripProviderPrefix(item.id),
    displayName: item.displayName || '',
    enabled: item.enabled !== false,
    thinking: item.thinking
  }))
  customOpen.value = false
}

watch(
  [() => props.expanded, () => props.providerKey, () => props.configRevision],
  ([open, key, rev], prev) => {
    const [prevOpen, prevKey, prevRev] = prev || []
    if (open && (!prevOpen || key !== prevKey || rev !== prevRev)) {
      hydrate()
    }
  },
  { immediate: true }
)

function toggleExpand() {
  emit('toggle', props.providerKey)
}

function selectRegion(region) {
  form.endpointUrl = region.endpointUrl
  testResult.value = null
}

function onFormatChange(format) {
  if (format === 'GEMINI_NATIVE') {
    form.authField = 'X_GOOG_API_KEY'
    form.fullUrl = false
  } else if (form.authField === 'X_GOOG_API_KEY') {
    form.authField = 'BEARER'
  }
}

function onRowThinkingModeChange(row) {
  if (
    form.upstreamFormat === 'GEMINI_NATIVE' &&
    ['MINIMAL', 'LOW', 'MEDIUM', 'HIGH', 'XHIGH'].includes(row.thinkingMode) &&
    !row.includeThoughtsTouched
  ) {
    row.includeThoughts = true
  }
}

function setRowAsDefault(row) {
  const id = fullModelId(row.model)
  if (id) form.defaultModel = id
}

async function appendBlankModelRow() {
  if (form.models.length >= 16) {
    localError.value = '单个供应商最多配置 16 个模型'
    return
  }
  localError.value = ''
  form.models.push(makeRow({
    thinking: form.upstreamFormat === 'GEMINI_NATIVE' ? { mode: 'AUTO', includeThoughts: undefined } : null
  }))
  await nextTick()
  const inputs = cardEl.value?.querySelectorAll?.('.dsh-model-id-input input')
  if (inputs?.length) inputs[inputs.length - 1].focus()
}

function removeModelRow(index) {
  form.models.splice(index, 1)
}

function fillPresetModels() {
  const existing = new Set(form.models.map(m => m.model.trim()).filter(Boolean))
  const additions = (preset.value?.defaultModels || [])
    .filter(item => !existing.has(item.model))
    .map(item => makeRow({
      model: item.model,
      displayName: item.displayName,
      enabled: true,
      thinking: item.thinking
    }))
  const nonEmpty = form.models.filter(m => m.model.trim())
  form.models = [...nonEmpty, ...additions]
}

async function runSpeedTest() {
  if (testing.value || !effectiveEndpoint.value) return
  testing.value = true
  testResult.value = null
  localError.value = ''
  try {
    const res = await props.requestClient.post(
      '/api/agent/model-config/provider-test',
      {
        providerKey: props.providerKey,
        endpointUrl: effectiveEndpoint.value,
        apiKey: cleanApiKey(form.apiKey) || null,
        upstreamFormat: form.upstreamFormat,
        authField: form.authField,
        fullUrl: form.fullUrl
      },
      { headers: { 'X-Model-Action': 'update' }, timeout: 20000 }
    )
    testResult.value = res.data
  } catch (e) {
    testResult.value = {
      ok: false,
      latencyMs: 0,
      message: e.response?.data?.message || '测速失败，请核对 API 地址与密钥'
    }
  } finally {
    testing.value = false
  }
}

async function openModelPicker() {
  if (fetchingModels.value || !effectiveEndpoint.value) return
  fetchingModels.value = true
  pickerError.value = ''
  pickerLatencyMs.value = 0
  remoteModels.value = []
  pickerOpen.value = true
  try {
    const res = await props.requestClient.post(
      '/api/agent/model-config/provider-models',
      {
        providerKey: props.providerKey,
        endpointUrl: effectiveEndpoint.value,
        apiKey: cleanApiKey(form.apiKey) || null,
        upstreamFormat: form.upstreamFormat,
        authField: form.authField,
        fullUrl: form.fullUrl
      },
      { headers: { 'X-Model-Action': 'update' }, timeout: 20000 }
    )
    const data = res.data || {}
    pickerLatencyMs.value = data.latencyMs || 0
    if (data.ok) {
      remoteModels.value = Array.isArray(data.models) ? data.models : []
      testResult.value = { ok: true, latencyMs: data.latencyMs || 0, message: data.message || '' }
    } else {
      pickerError.value = data.message || '获取模型列表失败，请检查 API 密钥与地址'
    }
  } catch (e) {
    pickerError.value = e.response?.data?.message || '获取模型列表失败，请核对 API 密钥与地址'
  } finally {
    fetchingModels.value = false
  }
}

function applyPickedModels({ checkedModels, availableModels }) {
  const availableSet = new Set(availableModels || [])
  const checkedSet = new Set(checkedModels || [])
  const existingByName = new Map()
  for (const row of form.models) {
    const name = row.model.trim()
    if (name) existingByName.set(name, row)
  }

  // Keep manually added models not in remote list + all checked remote models in order
  const kept = []
  for (const row of form.models) {
    const name = row.model.trim()
    if (!name) continue
    if (!availableSet.has(name) || checkedSet.has(name)) {
      kept.push(row)
    }
  }
  const keptNames = new Set(kept.map(r => r.model.trim()))
  for (const name of checkedModels || []) {
    if (keptNames.has(name)) continue
    kept.push(makeRow({
      model: name,
      enabled: true,
      thinking: form.upstreamFormat === 'GEMINI_NATIVE' && name.startsWith('gemini-4-')
        ? { mode: 'LOW', includeThoughts: true }
        : null
    }))
  }
  form.models = kept
}

function cancelEdit() {
  hydrate()
  emit('cancel', props.providerKey)
}

function submit() {
  localError.value = ''
  const endpointUrl = effectiveEndpoint.value
  if (!/^https?:\/\/[^/\s]+/i.test(endpointUrl)) {
    localError.value = '请填写合法的 API 地址（以 https:// 开头）'
    customOpen.value = true
    return
  }

  const prefix = props.providerKey === 'openai' ? 'openai-official' : props.providerKey
  const seen = new Set()
  const parsedModels = []

  for (const row of form.models) {
    const modelName = row.model.trim()
    if (!modelName) continue
    if (!/^[A-Za-z0-9][A-Za-z0-9._/\-]{0,127}$/.test(modelName)) {
      localError.value = `模型名「${modelName}」格式无效`
      return
    }
    const id = `${prefix}:${modelName}`
    if (seen.has(id)) {
      localError.value = `模型「${modelName}」重复`
      return
    }
    seen.add(id)

    let thinking = null
    if (row.thinkingMode === 'CUSTOM') {
      const pName = row.paramName.trim()
      const pVal = row.paramValue.trim()
      if (!pName || !pVal) {
        localError.value = `模型「${modelName}」自定义思考参数时，需填写参数名和参数值`
        return
      }
      if (!/^[A-Za-z][A-Za-z0-9_.-]{0,63}$/.test(pName)) {
        localError.value = `模型「${modelName}」的参数名「${pName}」格式无效`
        return
      }
      thinking = normalizeThinkingPolicy({
        mode: 'CUSTOM',
        includeThoughts: form.upstreamFormat === 'GEMINI_NATIVE' ? row.includeThoughts : undefined,
        paramName: pName,
        paramValue: pVal
      })
    } else if (row.thinkingMode !== 'AUTO' || (form.upstreamFormat === 'GEMINI_NATIVE' && row.includeThoughts)) {
      thinking = normalizeThinkingPolicy({
        mode: row.thinkingMode,
        includeThoughts: form.upstreamFormat === 'GEMINI_NATIVE' ? row.includeThoughts : undefined
      })
    }

    const entry = { id, enabled: row.enabled !== false }
    if (row.displayName.trim()) entry.displayName = row.displayName.trim()
    if (thinking) entry.thinking = thinking
    parsedModels.push(entry)
  }

  if (parsedModels.length > 16) {
    localError.value = '单个供应商最多保存 16 个模型，请精简后再保存'
    return
  }

  const profile = {
    key: props.providerKey,
    name: form.name.trim() || props.meta.label,
    notes: form.notes.trim() || undefined,
    websiteUrl: form.websiteUrl.trim() || undefined,
    endpointUrl,
    upstreamFormat: form.upstreamFormat,
    authField: form.authField,
    retryPolicy: form.retryPolicy && form.retryPolicy !== 'DEFAULT' ? form.retryPolicy : undefined,
    fullUrl: form.fullUrl || undefined,
    presetId: props.profile?.presetId || preset.value?.presetId || undefined
  }
  Object.keys(profile).forEach(k => profile[k] === undefined && delete profile[k])

  emit('save', {
    providerKey: props.providerKey,
    profile,
    apiKey: cleanApiKey(form.apiKey),
    models: parsedModels,
    defaultModel: form.defaultModel
  })
}
</script>

<style scoped>
.dsh-provider-card {
  background: #ffffff;
  border: 1px solid #e4e4e7;
  border-radius: 14px;
  padding: 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 12px;
  transition: border-color 140ms ease;
}
.dsh-provider-card.is-expanded {
  border-color: #d4d4d8;
}
.dsh-card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
}
.dsh-card-title-group {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  cursor: pointer;
  min-width: 0;
}
.dsh-card-name {
  font-size: 15px;
  font-weight: 650;
  color: #18181b;
}
.dsh-status-dot {
  width: 8px;
  height: 8px;
  border-radius: 999px;
  display: inline-block;
  flex-shrink: 0;
}
.dsh-status-dot.ok {
  background: #22c55e;
}
.dsh-status-dot.idle {
  background: #d4d4d8;
}
.dsh-card-summary {
  font-size: 12.5px;
  color: #71717a;
}
.dsh-card-head-actions {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  margin-left: auto;
}
.dsh-btn-ghost {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  height: 32px;
  padding: 0 13px;
  border: 1px solid #e4e4e7;
  border-radius: 8px;
  background: #ffffff;
  color: #27272a;
  font: inherit;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
}
.dsh-btn-ghost:hover:not(:disabled) {
  background: #f4f4f5;
  border-color: #d4d4d8;
}
.dsh-btn-danger-text {
  border: 0;
  background: transparent;
  color: #ef4444;
  font: inherit;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  padding: 4px 6px;
  border-radius: 6px;
}
.dsh-btn-danger-text:hover:not(:disabled) {
  background: #fef2f2;
}
.dsh-collapsed-models {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.dsh-model-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 3px 9px;
  border-radius: 7px;
  border: 1px solid #e4e4e7;
  background: #fafafa;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 12px;
  color: #27272a;
}
.dsh-model-chip.is-default {
  border-color: #fed7aa;
  background: #fff7ed;
  color: #c2410c;
}
.dsh-model-chip.is-disabled {
  opacity: 0.55;
  text-decoration: line-through;
}
.dsh-model-chip em {
  font-style: normal;
  font-family: inherit;
  font-size: 11px;
  font-weight: 600;
  color: #ea580c;
}
.dsh-panel {
  background: #f8f9fa;
  border: 1px solid #eceef0;
  border-radius: 12px;
  padding: 18px 20px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.dsh-panel-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}
.dsh-panel-title {
  margin: 0;
  font-size: 15px;
  font-weight: 650;
  color: #18181b;
}
.dsh-panel-links {
  display: inline-flex;
  align-items: center;
  gap: 14px;
}
.dsh-link,
.dsh-link-btn {
  border: 0;
  background: transparent;
  color: #52525b;
  font: inherit;
  font-size: 13px;
  font-weight: 500;
  text-decoration: none;
  cursor: pointer;
  padding: 2px 4px;
}
.dsh-link:hover,
.dsh-link-btn:hover:not(:disabled) {
  color: #18181b;
}
.dsh-link-btn.strong {
  color: #27272a;
  font-weight: 600;
}
.dsh-link-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
.dsh-alert {
  margin: 0;
}
.dsh-field {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.dsh-label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  font-weight: 550;
  color: #3f3f46;
}
.dsh-help-badge {
  display: inline-grid;
  place-items: center;
  width: 16px;
  height: 16px;
  border-radius: 999px;
  border: 1px solid #d4d4d8;
  font-size: 11px;
  color: #71717a;
  cursor: help;
}
.dsh-key-status {
  margin: 2px 0 0;
  font-size: 12.5px;
}
.dsh-key-status.ok {
  color: #16a34a;
}
.dsh-key-status.pending {
  color: #2563eb;
}
.dsh-key-status.muted {
  color: #71717a;
}
.dsh-probe-pill {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 7px 12px;
  border-radius: 8px;
  font-size: 12.5px;
  margin-top: 2px;
}
.dsh-probe-pill.ok {
  background: #f0fdf4;
  border: 1px solid #bbf7d0;
  color: #15803d;
}
.dsh-probe-pill.err {
  background: #fef2f2;
  border: 1px solid #fecaca;
  color: #b91c1c;
}
.dsh-divider {
  height: 1px;
  background: #e4e4e7;
}
.dsh-collapse-trigger {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  border: 0;
  background: transparent;
  padding: 2px 0;
  color: #3f3f46;
  font: inherit;
  font-size: 13.5px;
  font-weight: 550;
  cursor: pointer;
}
.dsh-collapse-trigger:hover {
  color: #18181b;
}
.dsh-collapse-hint {
  font-size: 12px;
  font-weight: 400;
  color: #a1a1aa;
  margin-left: 6px;
}
.dsh-custom-body {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding-top: 12px;
}
.dsh-regions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.dsh-sub-label {
  font-size: 12.5px;
  font-weight: 550;
  color: #52525b;
}
.dsh-region-pills {
  display: inline-flex;
  flex-wrap: wrap;
  gap: 6px;
}
.dsh-region-pill {
  border: 1px solid #d4d4d8;
  background: #ffffff;
  color: #3f3f46;
  border-radius: 7px;
  padding: 4px 10px;
  font-size: 12.5px;
  cursor: pointer;
}
.dsh-region-pill.active {
  background: #18181b;
  border-color: #18181b;
  color: #ffffff;
}
.dsh-two-col {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}
.dsh-inline-toggle {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.dsh-inline-toggle small {
  display: block;
  font-size: 12px;
  color: #71717a;
}
.dsh-catalog {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.dsh-catalog-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}
.dsh-catalog-sub {
  margin: 2px 0 0;
  font-size: 12.5px;
  color: #71717a;
}
.dsh-catalog-head-actions {
  display: inline-flex;
  align-items: center;
  gap: 12px;
}
.dsh-empty-catalog {
  border: 1px dashed #d4d4d8;
  border-radius: 10px;
  padding: 18px 14px;
  text-align: center;
  font-size: 13px;
  color: #71717a;
  background: rgba(255, 255, 255, 0.55);
}
.dsh-model-rows {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.dsh-model-row-box {
  background: #ffffff;
  border: 1px solid #e4e4e7;
  border-radius: 10px;
  padding: 8px 10px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.dsh-model-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.dsh-model-id-input {
  flex: 1 1 200px;
  min-width: 160px;
}
.dsh-model-id-input :deep(.el-input__inner) {
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
}
.dsh-retry-select {
  width: min(280px, 100%);
}
.dsh-memory-badge {
  border: 1px solid #bfdbfe;
  background: #eff6ff;
  color: #1d4ed8;
  border-radius: 6px;
  padding: 2px 7px;
  font-size: 11.5px;
  font-weight: 600;
  white-space: nowrap;
}
.dsh-thinking-select {
  width: 136px;
  flex-shrink: 0;
}
.dsh-thought-toggle {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 12px;
  color: #52525b;
  white-space: nowrap;
}
.dsh-default-badge {
  border: 1px solid #fed7aa;
  background: #fff7ed;
  color: #c2410c;
  border-radius: 6px;
  padding: 2px 8px;
  font-size: 12px;
  font-weight: 600;
}
.dsh-mini-btn {
  border: 1px solid #e4e4e7;
  background: #ffffff;
  color: #52525b;
  border-radius: 6px;
  padding: 3px 8px;
  font-size: 12px;
  cursor: pointer;
}
.dsh-mini-btn:hover:not(:disabled) {
  border-color: #a1a1aa;
  color: #18181b;
}
.dsh-row-del {
  display: inline-grid;
  place-items: center;
  width: 26px;
  height: 26px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: #71717a;
  cursor: pointer;
}
.dsh-row-del:hover:not(:disabled) {
  background: #fef2f2;
  color: #ef4444;
}
.dsh-custom-param {
  display: grid;
  grid-template-columns: auto minmax(120px, 1fr) auto minmax(120px, 1fr);
  gap: 8px;
  align-items: center;
  padding-top: 4px;
}
.dsh-param-tag {
  font-size: 11.5px;
  color: #c2410c;
  background: #fff7ed;
  border: 1px solid #fed7aa;
  padding: 2px 7px;
  border-radius: 999px;
  white-space: nowrap;
}
.dsh-eq {
  color: #71717a;
  font-weight: 600;
}
.dsh-add-model-btn {
  align-self: flex-start;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 34px;
  padding: 0 13px;
  border: 1px solid #d4d4d8;
  border-radius: 8px;
  background: #ffffff;
  color: #18181b;
  font: inherit;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
}
.dsh-add-model-btn:hover:not(:disabled) {
  background: #f4f4f5;
}
.dsh-panel-footer {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 10px;
  padding-top: 6px;
}
.dsh-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 36px;
  padding: 0 18px;
  border: 1px solid #d4d4d8;
  border-radius: 9px;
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
@media (max-width: 680px) {
  .dsh-two-col {
    grid-template-columns: 1fr;
  }
  .dsh-custom-param {
    grid-template-columns: 1fr;
  }
}
</style>
