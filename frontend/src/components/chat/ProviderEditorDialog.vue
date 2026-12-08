<template>
  <el-dialog
    :model-value="modelValue"
    :title="isEdit ? `配置供应商 · ${form.name || form.key}` : '添加供应商'"
    width="680px"
    top="5vh"
    class="dsh-add-provider-dialog"
    :close-on-click-modal="false"
    destroy-on-close
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div class="dsh-dlg-body">
      <!-- Template Picker -->
      <div class="dsh-preset-box">
        <div class="dsh-preset-head">
          <div class="dsh-preset-id">
            <span
              class="cc-provider-badge"
              :style="{ color: activePreset.color, background: activePreset.bg, borderColor: activePreset.border }"
              aria-hidden="true"
            >{{ activePreset.code }}</span>
            <div>
              <strong>{{ activePreset.name }}</strong>
              <small>{{ activePreset.domain }}</small>
            </div>
          </div>
          <button
            v-if="!isBuiltInEdit"
            type="button"
            class="dsh-text-btn"
            @click="showPresetPicker = !showPresetPicker"
          >
            {{ showPresetPicker ? '收起模板' : '更换模板' }}
          </button>
        </div>

        <div v-if="showPresetPicker && !isBuiltInEdit" class="dsh-preset-picker">
          <div class="dsh-preset-group-label">国内常用</div>
          <div class="dsh-preset-grid" role="list" aria-label="选择国内供应商模板">
            <button
              v-for="preset in domesticPresets"
              :key="preset.presetId"
              type="button"
              class="dsh-preset-opt"
              :class="{ active: form.presetId === preset.presetId }"
              @click="applyPreset(preset)"
            >
              <span
                class="cc-provider-badge"
                :style="{ color: preset.color, background: preset.bg, borderColor: preset.border }"
              >{{ preset.code }}</span>
              <span>{{ preset.shortLabel }}</span>
            </button>
          </div>
          <div class="dsh-preset-group-label">国际与自定义</div>
          <div class="dsh-preset-grid" role="list" aria-label="选择国际或自定义供应商模板">
            <button
              v-for="preset in otherPresets"
              :key="preset.presetId"
              type="button"
              class="dsh-preset-opt"
              :class="{ active: form.presetId === preset.presetId }"
              @click="applyPreset(preset)"
            >
              <span
                class="cc-provider-badge"
                :style="{ color: preset.color, background: preset.bg, borderColor: preset.border }"
              >{{ preset.code }}</span>
              <span>{{ preset.shortLabel }}</span>
            </button>
          </div>
        </div>
      </div>

      <el-alert v-if="formError || saveError" :title="formError || saveError" type="error" :closable="false" />

      <!-- 1. API Key (front and center) -->
      <div class="dsh-field">
        <div class="dsh-field-head">
          <label class="dsh-label" for="cc-provider-apikey">
            API 密钥 <span v-if="!hasExistingCredential" class="dsh-req">*</span>
          </label>
          <div class="dsh-head-links">
            <a
              v-if="activePreset.apiKeyUrl"
              :href="activePreset.apiKeyUrl"
              target="_blank"
              rel="noopener noreferrer"
              class="dsh-link"
            >获取 API Key ↗</a>
            <button
              type="button"
              class="dsh-link-btn"
              :disabled="testing || !form.endpointUrl.trim()"
              @click="runSpeedTest"
            >
              {{ testing ? '测试中…' : '测试连接' }}
            </button>
          </div>
        </div>
        <el-input
          id="cc-provider-apikey"
          v-model="form.apiKey"
          type="password"
          show-password
          autocomplete="new-password"
          :placeholder="hasExistingCredential ? '••••••••••••••••••••••••••••••' : '请输入 API 密钥'"
        />
        <p v-if="hasExistingCredential && !cleanApiKey(form.apiKey)" class="dsh-key-status ok">使用已保存的 API key。</p>
        <p v-else class="dsh-key-status muted">密钥仅保存在服务端加密存储中，浏览器不会缓存。</p>

        <div v-if="testResult" class="dsh-probe-pill" :class="testResult.ok ? 'ok' : 'err'">
          <span>{{ testResult.ok ? '✓' : '✕' }} {{ testResult.message }}</span>
          <strong v-if="testResult.latencyMs">{{ testResult.latencyMs }} ms</strong>
        </div>
      </div>

      <!-- 2. Collapsible Custom Settings -->
      <div class="dsh-divider" />
      <div>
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
          <div v-if="activePreset.regions?.length" class="dsh-regions">
            <span class="dsh-sub-label">接口节点</span>
            <div class="dsh-region-pills">
              <button
                v-for="region in activePreset.regions"
                :key="region.id"
                type="button"
                class="dsh-region-pill"
                :class="{ active: form.endpointUrl === region.endpointUrl }"
                @click="selectRegion(region)"
              >{{ region.label }}</button>
            </div>
          </div>

          <div class="dsh-field">
            <label class="dsh-label" for="cc-provider-endpoint">API 地址 <span class="dsh-req">*</span></label>
            <el-input
              id="cc-provider-endpoint"
              v-model="form.endpointUrl"
              maxlength="512"
              placeholder="https://api.deepseek.com"
            />
          </div>

          <div class="dsh-field">
            <label class="dsh-label" for="cc-provider-retry">重试策略</label>
            <el-select id="cc-provider-retry" v-model="form.retryPolicy" class="dsh-retry-select">
              <el-option v-for="opt in RETRY_POLICY_OPTIONS" :key="opt.value" :value="opt.value" :label="opt.label" />
            </el-select>
          </div>

          <div class="dsh-two-col">
            <div class="dsh-field">
              <label class="dsh-label" for="cc-provider-name">显示名称 <span class="dsh-req">*</span></label>
              <el-input id="cc-provider-name" v-model="form.name" maxlength="64" placeholder="例如：Kimi、智谱 GLM" />
            </div>
            <div v-if="!isBuiltInEdit" class="dsh-field">
              <label class="dsh-label" for="cc-provider-key">供应商标识 <span class="dsh-req">*</span></label>
              <el-input id="cc-provider-key" v-model="form.key" :disabled="isEdit" maxlength="24" placeholder="例如：kimi、mimo" />
            </div>
          </div>

          <div class="dsh-two-col">
            <div class="dsh-field">
              <label class="dsh-label">上游协议</label>
              <el-select v-model="form.upstreamFormat" @change="onFormatChange">
                <el-option v-for="opt in UPSTREAM_FORMAT_OPTIONS" :key="opt.value" :value="opt.value" :label="opt.label" />
              </el-select>
            </div>
            <div class="dsh-field">
              <label class="dsh-label">认证字段</label>
              <el-select v-model="form.authField">
                <el-option v-for="opt in AUTH_FIELD_OPTIONS" :key="opt.value" :value="opt.value" :label="opt.label" />
              </el-select>
            </div>
          </div>

          <div class="dsh-two-col">
            <div class="dsh-field">
              <label class="dsh-label" for="cc-provider-website">官网链接</label>
              <el-input id="cc-provider-website" v-model="form.websiteUrl" maxlength="512" placeholder="可选" />
            </div>
            <div class="dsh-field">
              <label class="dsh-label" for="cc-provider-notes">备注</label>
              <el-input id="cc-provider-notes" v-model="form.notes" maxlength="200" placeholder="可选" />
            </div>
          </div>

          <div class="dsh-inline-toggle">
            <div>
              <span class="dsh-sub-label">完整 URL</span>
              <small>开启后直接使用上方地址发请求，不再自动拼接 <code>/chat/completions</code></small>
            </div>
            <el-switch v-model="form.fullUrl" :disabled="form.upstreamFormat === 'GEMINI_NATIVE'" />
          </div>
        </div>
      </div>

      <!-- 3. Model Catalog -->
      <div class="dsh-divider" />
      <div class="dsh-catalog">
        <div class="dsh-catalog-head">
          <div>
            <div class="dsh-label">模型目录</div>
            <p class="dsh-catalog-sub">可点击右侧「获取可用模型」勾选，或手动添加并设置思考程度</p>
          </div>
          <div class="dsh-head-links">
            <button
              v-if="activePreset.defaultModels?.length"
              type="button"
              class="dsh-link-btn"
              @click="fillPresetModels"
            >一键预置</button>
            <button
              type="button"
              class="dsh-link-btn strong"
              :disabled="fetchingModels || !form.endpointUrl.trim()"
              @click="openModelPicker"
            >
              {{ fetchingModels ? '获取中…' : '获取可用模型' }}
            </button>
          </div>
        </div>

        <div v-if="!form.models.length" class="dsh-empty-catalog">
          暂未添加模型，点击右上角「获取可用模型」或下方「+ 添加模型」。
        </div>

        <div v-else class="dsh-model-rows">
          <div v-for="(row, idx) in form.models" :key="row._uid" class="dsh-model-row-box">
            <div class="dsh-model-row">
              <el-input v-model="row.model" size="small" placeholder="模型 ID（如 kimi-k2）" maxlength="128" class="dsh-model-id" />
              <el-select v-model="row.thinkingMode" size="small" class="dsh-thinking-select" aria-label="思考程度" @change="onRowThinkingModeChange(row)">
                <el-option v-for="opt in THINKING_MODE_OPTIONS" :key="opt.value" :value="opt.value" :label="opt.label" />
              </el-select>
              <label v-if="form.upstreamFormat === 'GEMINI_NATIVE'" class="dsh-thought-toggle">
                <el-checkbox v-model="row.includeThoughts" />
                <span>思考流</span>
              </label>
              <el-switch v-model="row.enabled" size="small" />
              <button type="button" class="dsh-row-del" title="删除此模型" aria-label="删除此模型" @click="removeModelRow(idx)">
                <AppIcon name="Close" :size="14" />
              </button>
            </div>
            <div v-if="row.thinkingMode === 'CUSTOM'" class="dsh-custom-param">
              <span class="dsh-param-tag">自定义参数</span>
              <el-input v-model="row.paramName" size="small" maxlength="64" :placeholder="`参数名，如 ${customHint.name}`" />
              <span class="dsh-eq">=</span>
              <el-input v-model="row.paramValue" size="small" maxlength="512" :placeholder="`参数值，如 ${customHint.value}`" />
            </div>
          </div>
        </div>

        <button type="button" class="dsh-add-model-btn" @click="appendBlankModelRow">
          <AppIcon name="Plus" :size="14" />
          <span>添加模型</span>
        </button>
      </div>
    </div>

    <template #footer>
      <div class="dsh-dlg-footer">
        <button type="button" class="dsh-btn" :disabled="saving" @click="emit('update:modelValue', false)">取消</button>
        <button type="button" class="dsh-btn dsh-btn-ink" :disabled="saving" @click="submit">
          {{ saving ? '保存中…' : '保存' }}
        </button>
      </div>
    </template>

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
  </el-dialog>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import ModelPickerDialog from '@/components/chat/ModelPickerDialog.vue'
import {
  AUTH_FIELD_OPTIONS,
  CC_PROVIDER_PRESETS,
  RETRY_POLICY_OPTIONS,
  THINKING_MODE_OPTIONS,
  UPSTREAM_FORMAT_OPTIONS,
  customThinkingPlaceholder,
  findPreset,
  normalizeThinkingPolicy
} from '@/utils/providerPresets'
import { stripProviderPrefix } from '@/utils/ccSwitchProviders'

const BUILTIN_KEYS = ['dashscope', 'deepseek', 'openai', 'gemini']
const DEFAULT_ENDPOINTS = {
  dashscope: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
  deepseek: 'https://api.deepseek.com',
  openai: 'https://api.openai.com/v1',
  gemini: 'https://generativelanguage.googleapis.com'
}

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  providerKey: { type: String, default: '' },
  existingProfile: { type: Object, default: null },
  existingModels: { type: Array, default: () => [] },
  hasCredential: { type: Boolean, default: false },
  existingProviderKeys: { type: Array, default: () => [] },
  saving: { type: Boolean, default: false },
  saveError: { type: String, default: '' },
  requestClient: { type: Object, required: true }
})

const emit = defineEmits(['update:modelValue', 'save'])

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

let rowSeq = 1
const makeRow = (src = {}) => {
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

const form = reactive({
  presetId: 'kimi',
  key: 'kimi',
  name: 'Kimi',
  notes: '',
  websiteUrl: 'https://platform.kimi.com',
  apiKey: '',
  endpointUrl: 'https://api.moonshot.cn/v1',
  upstreamFormat: 'OPENAI_CHAT_COMPLETIONS',
  authField: 'BEARER',
  retryPolicy: 'DEFAULT',
  fullUrl: false,
  models: []
})

const showPresetPicker = ref(false)
const customOpen = ref(false)
const formError = ref('')
const testing = ref(false)
const testResult = ref(null)
const fetchingModels = ref(false)
const pickerOpen = ref(false)
const remoteModels = ref([])
const pickerError = ref('')
const pickerLatencyMs = ref(0)

const isEdit = computed(() => Boolean(props.providerKey))
const isBuiltInEdit = computed(() => isEdit.value && BUILTIN_KEYS.includes(props.providerKey))
const hasExistingCredential = computed(() => isEdit.value && props.hasCredential)
const activePreset = computed(() => findPreset(form.presetId || form.key))
const customHint = computed(() => customThinkingPlaceholder(form.upstreamFormat))
const currentModelNames = computed(() => form.models.map(m => m.model.trim()).filter(Boolean))

const domesticPresets = computed(() => CC_PROVIDER_PRESETS.filter(p => p.group === 'domestic'))
const otherPresets = computed(() => CC_PROVIDER_PRESETS.filter(p => p.group !== 'domestic'))

function suggestUniqueKey(baseKey) {
  const taken = new Set([...BUILTIN_KEYS, ...(props.existingProviderKeys || [])])
  if (!taken.has(baseKey)) return baseKey
  for (let i = 2; i < 50; i += 1) {
    const candidate = `${baseKey}-${i}`
    if (!taken.has(candidate)) return candidate
  }
  return baseKey
}

function applyPreset(preset) {
  form.presetId = preset.presetId
  if (!isEdit.value) {
    form.key = suggestUniqueKey(preset.key)
  }
  form.name = preset.name
  form.websiteUrl = preset.websiteUrl || ''
  form.endpointUrl = preset.endpointUrl || ''
  form.upstreamFormat = preset.upstreamFormat || 'OPENAI_CHAT_COMPLETIONS'
  form.authField = preset.authField || 'BEARER'
  form.fullUrl = Boolean(preset.fullUrl)
  if (!isEdit.value) {
    form.models = (preset.defaultModels || []).map(item => makeRow({
      model: item.model,
      displayName: item.displayName,
      enabled: true,
      thinking: item.thinking
    }))
  }
  customOpen.value = preset.presetId === 'custom'
  showPresetPicker.value = false
  testResult.value = null
  formError.value = ''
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

function fillPresetModels() {
  const existing = new Set(form.models.map(m => m.model.trim()).filter(Boolean))
  const additions = (activePreset.value.defaultModels || [])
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

function appendBlankModelRow() {
  if (form.models.length >= 16) {
    formError.value = '单个供应商最多配置 16 个模型'
    return
  }
  formError.value = ''
  form.models.push(makeRow({
    thinking: form.upstreamFormat === 'GEMINI_NATIVE' ? { mode: 'AUTO', includeThoughts: undefined } : null
  }))
}

function removeModelRow(index) {
  form.models.splice(index, 1)
}

async function runSpeedTest() {
  if (testing.value) return
  testing.value = true
  testResult.value = null
  formError.value = ''
  try {
    const res = await props.requestClient.post(
      '/api/agent/model-config/provider-test',
      {
        providerKey: form.key.trim(),
        endpointUrl: form.endpointUrl.trim(),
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
      message: e.response?.data?.message || '测试失败，请核对 API 地址与密钥'
    }
  } finally {
    testing.value = false
  }
}

async function openModelPicker() {
  if (fetchingModels.value || !form.endpointUrl.trim()) return
  fetchingModels.value = true
  pickerError.value = ''
  pickerLatencyMs.value = 0
  remoteModels.value = []
  pickerOpen.value = true
  try {
    const res = await props.requestClient.post(
      '/api/agent/model-config/provider-models',
      {
        providerKey: form.key.trim(),
        endpointUrl: form.endpointUrl.trim(),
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
      pickerError.value = data.message || '获取模型列表失败，请核对 API 密钥与地址'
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

function hydrate() {
  formError.value = ''
  testResult.value = null
  pickerOpen.value = false
  remoteModels.value = []
  showPresetPicker.value = false
  customOpen.value = false

  if (!isEdit.value) {
    const defaultPreset = CC_PROVIDER_PRESETS.find(p => p.presetId === 'kimi') || CC_PROVIDER_PRESETS[0]
    form.apiKey = ''
    form.notes = ''
    form.retryPolicy = 'DEFAULT'
    applyPreset(defaultPreset)
    showPresetPicker.value = true
    return
  }

  const key = props.providerKey
  const profile = props.existingProfile || {}
  const preset = findPreset(profile.presetId || key)
  form.presetId = profile.presetId || preset.presetId
  form.key = key
  form.name = profile.name || preset.name
  form.notes = profile.notes || ''
  form.websiteUrl = profile.websiteUrl || preset.websiteUrl || ''
  form.apiKey = ''
  form.endpointUrl = profile.endpointUrl || DEFAULT_ENDPOINTS[key] || preset.endpointUrl || ''
  form.upstreamFormat = profile.upstreamFormat || preset.upstreamFormat || 'OPENAI_CHAT_COMPLETIONS'
  form.authField = profile.authField || preset.authField || 'BEARER'
  form.retryPolicy = profile.retryPolicy || 'DEFAULT'
  form.fullUrl = Boolean(profile.fullUrl)
  form.models = (props.existingModels || []).map(item => makeRow({
    model: stripProviderPrefix(item.id),
    displayName: item.displayName || '',
    enabled: item.enabled !== false,
    thinking: item.thinking
  }))
}

watch(
  () => [props.modelValue, props.providerKey],
  ([open]) => {
    if (open) hydrate()
  },
  { immediate: true }
)

function submit() {
  formError.value = ''
  const key = form.key.trim().toLowerCase()
  if (!BUILTIN_KEYS.includes(key)) {
    if (!/^[a-z][a-z0-9_-]{1,23}$/.test(key) || ['openai-official', 'all', 'other'].includes(key)) {
      formError.value = '供应商标识需以小写字母开头，长度 2–24 位，仅含小写字母、数字、连字符或下划线'
      customOpen.value = true
      return
    }
    if (!isEdit.value && (props.existingProviderKeys || []).includes(key)) {
      formError.value = `供应商标识「${key}」已存在，请换一个标识`
      customOpen.value = true
      return
    }
  }
  const name = form.name.trim()
  if (!name) {
    formError.value = '请填写供应商名称'
    customOpen.value = true
    return
  }
  const endpointUrl = form.endpointUrl.trim()
  if (!/^https?:\/\/[^/\s]+/i.test(endpointUrl)) {
    formError.value = '请填写合法的 API 地址（以 https:// 开头）'
    customOpen.value = true
    return
  }
  const cleanedKey = cleanApiKey(form.apiKey)
  if (!hasExistingCredential.value && !cleanedKey) {
    formError.value = '请填写 API 密钥'
    return
  }

  const prefix = key === 'openai' ? 'openai-official' : key
  const seenModels = new Set()
  const parsedModels = []
  for (const row of form.models) {
    const modelName = row.model.trim()
    if (!modelName) continue
    if (!/^[A-Za-z0-9][A-Za-z0-9._/\-]{0,127}$/.test(modelName)) {
      formError.value = `模型名「${modelName}」格式无效`
      return
    }
    const id = `${prefix}:${modelName}`
    if (seenModels.has(id)) {
      formError.value = `模型「${modelName}」重复`
      return
    }
    seenModels.add(id)

    let thinking = null
    if (row.thinkingMode === 'CUSTOM') {
      const pName = row.paramName.trim()
      const pVal = row.paramValue.trim()
      if (!pName || !pVal) {
        formError.value = `模型「${modelName}」自定义思考参数时，需填写参数名和参数值`
        return
      }
      if (!/^[A-Za-z][A-Za-z0-9_.-]{0,63}$/.test(pName)) {
        formError.value = `模型「${modelName}」的参数名「${pName}」格式无效`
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

  if (!parsedModels.length) {
    formError.value = '请至少勾选或添加一个模型'
    return
  }
  if (parsedModels.length > 16) {
    formError.value = '单个供应商最多保存 16 个模型，请精简后再保存'
    return
  }

  const profile = {
    key,
    name,
    notes: form.notes.trim() || undefined,
    websiteUrl: form.websiteUrl.trim() || undefined,
    endpointUrl,
    upstreamFormat: form.upstreamFormat,
    authField: form.authField,
    retryPolicy: form.retryPolicy && form.retryPolicy !== 'DEFAULT' ? form.retryPolicy : undefined,
    fullUrl: form.fullUrl || undefined,
    presetId: form.presetId || undefined
  }
  Object.keys(profile).forEach(k => profile[k] === undefined && delete profile[k])

  emit('save', {
    isEdit: isEdit.value,
    providerKey: key,
    profile,
    apiKey: cleanedKey,
    models: parsedModels
  })
}
</script>

<style scoped>
.dsh-dlg-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
  max-height: 70vh;
  overflow-y: auto;
  padding-right: 4px;
}
.dsh-preset-box {
  background: #f8f9fa;
  border: 1px solid #e4e4e7;
  border-radius: 12px;
  padding: 12px 14px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.dsh-preset-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.dsh-preset-id {
  display: flex;
  align-items: center;
  gap: 10px;
}
.dsh-preset-id strong {
  display: block;
  font-size: 14px;
  color: #18181b;
}
.dsh-preset-id small {
  display: block;
  font-size: 12px;
  color: #71717a;
}
.dsh-text-btn {
  border: 0;
  background: transparent;
  color: #3f3f46;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
}
.dsh-text-btn:hover {
  color: #18181b;
  text-decoration: underline;
}
.dsh-preset-picker {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.dsh-preset-group-label {
  font-size: 11.5px;
  font-weight: 600;
  color: #71717a;
}
.dsh-preset-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(132px, 1fr));
  gap: 8px;
}
.dsh-preset-opt {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 10px;
  border: 1px solid #e4e4e7;
  border-radius: 9px;
  background: #ffffff;
  color: #18181b;
  font: inherit;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
}
.dsh-preset-opt:hover {
  border-color: #a1a1aa;
}
.dsh-preset-opt.active {
  border-color: #18181b;
  background: #f4f4f5;
}
.dsh-field {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.dsh-field-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.dsh-label {
  font-size: 13px;
  font-weight: 550;
  color: #3f3f46;
}
.dsh-req {
  color: #ef4444;
}
.dsh-head-links {
  display: inline-flex;
  align-items: center;
  gap: 12px;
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
  padding: 0;
}
.dsh-link:hover,
.dsh-link-btn:hover:not(:disabled) {
  color: #18181b;
}
.dsh-link-btn.strong {
  color: #18181b;
  font-weight: 600;
}
.dsh-link-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
.dsh-key-status {
  margin: 0;
  font-size: 12.5px;
}
.dsh-key-status.ok {
  color: #16a34a;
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
  padding-top: 10px;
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
.dsh-empty-catalog {
  border: 1px dashed #d4d4d8;
  border-radius: 10px;
  padding: 16px 14px;
  text-align: center;
  font-size: 13px;
  color: #71717a;
}
.dsh-model-rows {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.dsh-model-row-box {
  background: #f8f9fa;
  border: 1px solid #e4e4e7;
  border-radius: 9px;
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
.dsh-model-id {
  flex: 1 1 180px;
  min-width: 140px;
}
.dsh-model-id :deep(.el-input__inner) {
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
}
.dsh-retry-select {
  width: min(280px, 100%);
}
.dsh-thinking-select {
  width: 132px;
  flex-shrink: 0;
}
.dsh-thought-toggle {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 12px;
  color: #52525b;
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
.dsh-row-del:hover {
  background: #fef2f2;
  color: #ef4444;
}
.dsh-custom-param {
  display: grid;
  grid-template-columns: auto minmax(110px, 1fr) auto minmax(110px, 1fr);
  gap: 8px;
  align-items: center;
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
.dsh-add-model-btn:hover {
  background: #f4f4f5;
}
.dsh-dlg-footer {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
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
@media (max-width: 640px) {
  .dsh-two-col,
  .dsh-custom-param {
    grid-template-columns: 1fr;
  }
}
</style>
