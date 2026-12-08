<template>
  <el-dialog
    :model-value="modelValue"
    :title="isEdit ? `配置供应商 · ${form.name || form.key}` : '添加供应商'"
    width="860px"
    top="4vh"
    class="cc-provider-dialog"
    :close-on-click-modal="false"
    destroy-on-close
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div class="cc-dlg-body">
      <!-- Top CC-Switch Preset Card -->
      <div class="cc-preset-card">
        <div class="cc-preset-top">
          <div class="cc-preset-identity">
            <span
              class="cc-provider-badge lg"
              :style="{ color: activePreset.color, background: activePreset.bg, borderColor: activePreset.border }"
              aria-hidden="true"
            >{{ activePreset.code }}</span>
            <div class="cc-preset-meta">
              <strong>{{ activePreset.name }}</strong>
              <small>{{ activePreset.domain }}</small>
            </div>
          </div>
          <button
            v-if="!isBuiltInEdit"
            type="button"
            class="cc-text-btn"
            @click="showPresetPicker = !showPresetPicker"
          >
            {{ showPresetPicker ? '收起预设' : '更换' }}
          </button>
        </div>

        <div v-if="activePreset.regions?.length" class="cc-preset-row">
          <span class="cc-preset-row-label">地区</span>
          <div class="cc-region-pills" role="group" aria-label="接口地区">
            <button
              v-for="region in activePreset.regions"
              :key="region.id"
              type="button"
              class="cc-region-pill"
              :class="{ active: form.endpointUrl === region.endpointUrl }"
              @click="selectRegion(region)"
            >{{ region.label }}</button>
          </div>
        </div>

        <!-- Expandable Preset Grid -->
        <div v-if="showPresetPicker && !isBuiltInEdit" class="cc-preset-picker-wrap">
          <div class="cc-preset-group-title">国内常用模板</div>
          <div class="cc-preset-grid" role="list" aria-label="选择国内供应商模板">
            <button
              v-for="preset in domesticPresets"
              :key="preset.presetId"
              type="button"
              class="cc-preset-option"
              :class="{ active: form.presetId === preset.presetId }"
              @click="applyPreset(preset)"
            >
              <span
                class="cc-provider-badge"
                :style="{ color: preset.color, background: preset.bg, borderColor: preset.border }"
              >{{ preset.code }}</span>
              <span class="cc-preset-option-copy">
                <strong>{{ preset.shortLabel }}</strong>
                <small>{{ preset.domain }}</small>
              </span>
            </button>
          </div>
          <div class="cc-preset-group-title">国际与自定义</div>
          <div class="cc-preset-grid" role="list" aria-label="选择国际或自定义供应商模板">
            <button
              v-for="preset in otherPresets"
              :key="preset.presetId"
              type="button"
              class="cc-preset-option"
              :class="{ active: form.presetId === preset.presetId }"
              @click="applyPreset(preset)"
            >
              <span
                class="cc-provider-badge"
                :style="{ color: preset.color, background: preset.bg, borderColor: preset.border }"
              >{{ preset.code }}</span>
              <span class="cc-preset-option-copy">
                <strong>{{ preset.shortLabel }}</strong>
                <small>{{ preset.domain }}</small>
              </span>
            </button>
          </div>
        </div>
      </div>

      <el-alert v-if="formError" :title="formError" type="error" :closable="false" class="cc-dlg-alert" />

      <!-- Row 1: Name + Notes (matching CC-Switch layout) -->
      <div class="cc-field-grid">
        <div class="cc-field">
          <label class="cc-field-label" for="cc-provider-name">名称 <span class="cc-req">*</span></label>
          <el-input
            id="cc-provider-name"
            v-model="form.name"
            maxlength="64"
            placeholder="例如：Kimi、Gemini 付费、智谱生产"
          />
        </div>
        <div class="cc-field">
          <label class="cc-field-label" for="cc-provider-notes">备注</label>
          <el-input
            id="cc-provider-notes"
            v-model="form.notes"
            maxlength="200"
            placeholder="例如：公司专用账号"
          />
        </div>
      </div>

      <!-- Provider Key (editable only when adding a new custom provider) -->
      <div v-if="!isBuiltInEdit" class="cc-field">
        <div class="cc-field-head">
          <label class="cc-field-label" for="cc-provider-key">供应商标识（模型前缀） <span class="cc-req">*</span></label>
          <span class="cc-field-hint">小写字母开头，仅含字母/数字/-/_，模型编号将登记为 <code>{{ form.key || 'provider' }}:模型名</code></span>
        </div>
        <el-input
          id="cc-provider-key"
          v-model="form.key"
          :disabled="isEdit"
          maxlength="24"
          placeholder="例如：kimi、mimo、minimax、zhipu、my-relay"
        />
      </div>

      <!-- Website URL -->
      <div class="cc-field">
        <label class="cc-field-label" for="cc-provider-website">官网链接</label>
        <el-input
          id="cc-provider-website"
          v-model="form.websiteUrl"
          maxlength="512"
          placeholder="https://platform.kimi.com（可选）"
        />
      </div>

      <!-- API Key -->
      <div class="cc-field">
        <div class="cc-field-head">
          <label class="cc-field-label" for="cc-provider-apikey">
            API Key <span v-if="!hasExistingCredential" class="cc-req">*</span>
          </label>
          <a
            v-if="activePreset.apiKeyUrl"
            :href="activePreset.apiKeyUrl"
            target="_blank"
            rel="noopener noreferrer"
            class="cc-link-out"
          >获取 API Key ↗</a>
        </div>
        <el-input
          id="cc-provider-apikey"
          v-model="form.apiKey"
          type="password"
          show-password
          autocomplete="new-password"
          :placeholder="hasExistingCredential ? '已配置凭证，留空则保留现有 API Key' : '请输入供应商 API Key，服务器加密保存且不回传明文'"
        />
        <small class="cc-field-sub">
          {{ hasExistingCredential ? '留空保留现有加密凭证；填写新值将在保存并发布后替换生效。' : '凭证仅保存在服务端加密配置中，浏览器不会持久化缓存。' }}
        </small>
      </div>

      <!-- Endpoint URL + Speed/Connectivity Test -->
      <div class="cc-field">
        <div class="cc-field-head">
          <label class="cc-field-label" for="cc-provider-endpoint">请求地址 <span class="cc-req">*</span></label>
          <button
            type="button"
            class="cc-inline-action"
            :disabled="testing || !form.endpointUrl.trim()"
            @click="runSpeedTest"
          >
            <AppIcon name="Connection" :size="14" />
            <span>{{ testing ? '测速中…' : '连通与测速' }}</span>
          </button>
        </div>
        <el-input
          id="cc-provider-endpoint"
          v-model="form.endpointUrl"
          maxlength="512"
          placeholder="例如：https://api.moonshot.cn/v1"
        />
        <div v-if="testResult" class="cc-probe-pill" :class="testResult.ok ? 'ok' : 'err'">
          <span>{{ testResult.ok ? '✓' : '✕' }} {{ testResult.message }}</span>
          <strong v-if="testResult.latencyMs">{{ testResult.latencyMs }} ms</strong>
        </div>
      </div>

      <!-- Collapsible Advanced Options (Upstream Format, Full URL, Auth Field, Model & Thinking Table) -->
      <div class="cc-advanced-box">
        <button
          type="button"
          class="cc-advanced-toggle"
          :aria-expanded="advancedOpen"
          @click="advancedOpen = !advancedOpen"
        >
          <AppIcon :name="advancedOpen ? 'ArrowDown' : 'ArrowRight'" :size="14" />
          <span>高级选项</span>
          <small class="cc-advanced-summary">
            {{ formatLabel(form.upstreamFormat) }} · {{ form.models.length }} 个模型
          </small>
        </button>

        <div v-show="advancedOpen" class="cc-advanced-content">
          <div class="cc-field">
            <label class="cc-field-label">上游格式</label>
            <el-select v-model="form.upstreamFormat" class="cc-full-select" @change="onFormatChange">
              <el-option
                v-for="opt in UPSTREAM_FORMAT_OPTIONS"
                :key="opt.value"
                :value="opt.value"
                :label="opt.label"
              />
            </el-select>
          </div>

          <div class="cc-toggle-row">
            <div>
              <span class="cc-field-label">完整 URL</span>
              <small class="cc-field-sub">开启后直接按上方请求地址发请求，不再自动拼接 <code>/chat/completions</code></small>
            </div>
            <el-switch v-model="form.fullUrl" :disabled="form.upstreamFormat === 'GEMINI_NATIVE'" />
          </div>

          <div class="cc-field">
            <label class="cc-field-label">认证字段</label>
            <el-select v-model="form.authField" class="cc-full-select">
              <el-option
                v-for="opt in AUTH_FIELD_OPTIONS"
                :key="opt.value"
                :value="opt.value"
                :label="opt.label"
              />
            </el-select>
          </div>

          <!-- Per-Model Mapping & Thinking Parameters Table -->
          <div class="cc-models-section">
            <div class="cc-models-head">
              <div>
                <span class="cc-field-label">模型配置与思考参数</span>
                <small class="cc-field-sub">可针对每个具体模型单独设置显示名称、思考程度、思考流开关或厂商原生参数</small>
              </div>
              <div class="cc-models-actions">
                <button
                  v-if="activePreset.defaultModels?.length"
                  type="button"
                  class="cc-btn cc-btn-sm"
                  @click="fillPresetModels"
                >
                  <AppIcon name="MagicStick" :size="13" />
                  <span>一键设置</span>
                </button>
                <button
                  type="button"
                  class="cc-btn cc-btn-sm"
                  :disabled="fetchingModels || !form.endpointUrl.trim()"
                  @click="fetchRemoteModels"
                >
                  <AppIcon name="Download" :size="13" />
                  <span>{{ fetchingModels ? '获取中…' : '获取模型列表' }}</span>
                </button>
              </div>
            </div>

            <!-- Remote Model Picker Drawer (inline) -->
            <div v-if="remoteModelsOpen" class="cc-remote-picker">
              <div class="cc-remote-picker-head">
                <el-input
                  v-model="remoteSearch"
                  size="small"
                  placeholder="筛选已发现的模型（例如 gemini-4、kimi、qwen）"
                  clearable
                  class="cc-remote-search"
                />
                <div class="cc-remote-picker-btns">
                  <button
                    type="button"
                    class="cc-btn cc-btn-sm cc-btn-primary"
                    :disabled="!selectedRemoteModels.length"
                    @click="importSelectedRemoteModels"
                  >导入已选 ({{ selectedRemoteModels.length }})</button>
                  <button type="button" class="cc-btn cc-btn-sm" @click="remoteModelsOpen = false">收起</button>
                </div>
              </div>
              <div v-if="filteredRemoteModels.length" class="cc-remote-chips">
                <label
                  v-for="name in filteredRemoteModels"
                  :key="name"
                  class="cc-remote-chip"
                  :class="{ selected: selectedRemoteModels.includes(name) }"
                >
                  <input
                    v-model="selectedRemoteModels"
                    type="checkbox"
                    :value="name"
                  />
                  <span>{{ name }}</span>
                </label>
              </div>
              <p v-else class="cc-remote-empty">{{ remoteFetchMessage || '没有匹配的远端模型' }}</p>
            </div>

            <!-- Per-Model Rows -->
            <div class="cc-model-table">
              <div class="cc-model-table-head">
                <span>实际请求模型</span>
                <span>显示名称</span>
                <span>思考程度</span>
                <span>思考流</span>
                <span>启停</span>
                <span />
              </div>

              <div v-for="(row, idx) in form.models" :key="row._uid" class="cc-model-row-wrap">
                <div class="cc-model-row">
                  <el-input
                    v-model="row.model"
                    size="small"
                    placeholder="如 gemini-4-neon"
                    maxlength="128"
                  />
                  <el-input
                    v-model="row.displayName"
                    size="small"
                    placeholder="可选显示名"
                    maxlength="128"
                  />
                  <el-select v-model="row.thinkingMode" size="small" @change="onRowThinkingModeChange(row)">
                    <el-option
                      v-for="opt in THINKING_MODE_OPTIONS"
                      :key="opt.value"
                      :value="opt.value"
                      :label="opt.label"
                    />
                  </el-select>
                  <label class="cc-thought-check" title="开启后流式返回思考摘要（建议 Gemini 思考模型开启以降低首字超时风险）">
                    <el-checkbox
                      v-model="row.includeThoughts"
                      :disabled="form.upstreamFormat !== 'GEMINI_NATIVE'"
                    />
                  </label>
                  <el-switch v-model="row.enabled" size="small" />
                  <button
                    type="button"
                    class="cc-icon-btn"
                    title="删除此模型"
                    aria-label="删除此模型"
                    @click="removeModelRow(idx)"
                  >
                    <AppIcon name="Delete" :size="14" />
                  </button>
                </div>

                <!-- Custom per-model native parameter row -->
                <div v-if="row.thinkingMode === 'CUSTOM'" class="cc-custom-param-row">
                  <span class="cc-custom-param-tag">自定义参数</span>
                  <el-input
                    v-model="row.paramName"
                    size="small"
                    maxlength="64"
                    :placeholder="`参数名，如 ${customHint.name}`"
                  />
                  <span class="cc-eq">=</span>
                  <el-input
                    v-model="row.paramValue"
                    size="small"
                    maxlength="512"
                    :placeholder="`参数值，如 ${customHint.value}`"
                  />
                </div>
              </div>

              <button type="button" class="cc-add-row-btn" @click="appendBlankModelRow">
                <AppIcon name="Plus" :size="14" />
                <span>添加模型</span>
              </button>
            </div>
          </div>
        </div>
      </div>
    </div>

    <template #footer>
      <div class="cc-dlg-footer">
        <span class="cc-dlg-footer-tip">点击后写入编辑区，再点页面顶部「保存并发布」即可立即生效</span>
        <div class="cc-dlg-footer-actions">
          <button type="button" class="cc-btn" @click="emit('update:modelValue', false)">取消</button>
          <button type="button" class="cc-btn cc-btn-primary" @click="submit">
            {{ isEdit ? '应用到编辑区' : '添加并写入编辑区' }}
          </button>
        </div>
      </div>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import {
  AUTH_FIELD_OPTIONS,
  CC_PROVIDER_PRESETS,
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
  revision: { type: Number, default: null },
  requestClient: { type: Object, required: true }
})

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

const emit = defineEmits(['update:modelValue', 'save'])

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
  fullUrl: false,
  models: []
})

const showPresetPicker = ref(false)
const advancedOpen = ref(true)
const formError = ref('')
const testing = ref(false)
const testResult = ref(null)
const fetchingModels = ref(false)
const remoteModelsOpen = ref(false)
const remoteModels = ref([])
const remoteFetchMessage = ref('')
const remoteSearch = ref('')
const selectedRemoteModels = ref([])

const isEdit = computed(() => Boolean(props.providerKey))
const isBuiltInEdit = computed(() => isEdit.value && BUILTIN_KEYS.includes(props.providerKey))
const hasExistingCredential = computed(() => isEdit.value && props.hasCredential)
const activePreset = computed(() => findPreset(form.presetId || form.key))
const customHint = computed(() => customThinkingPlaceholder(form.upstreamFormat))

const selectablePresets = computed(() => CC_PROVIDER_PRESETS)
const domesticPresets = computed(() => selectablePresets.value.filter(p => p.group === 'domestic'))
const otherPresets = computed(() => selectablePresets.value.filter(p => p.group !== 'domestic'))

const filteredRemoteModels = computed(() => {
  const q = remoteSearch.value.trim().toLowerCase()
  if (!q) return remoteModels.value
  return remoteModels.value.filter(name => name.toLowerCase().includes(q))
})

function formatLabel(value) {
  return UPSTREAM_FORMAT_OPTIONS.find(o => o.value === value)?.label || value
}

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
    if (!form.models.length) form.models = [makeRow()]
  }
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
  if (form.upstreamFormat === 'GEMINI_NATIVE'
      && ['MINIMAL', 'LOW', 'MEDIUM', 'HIGH', 'XHIGH'].includes(row.thinkingMode)
      && !row.includeThoughtsTouched) {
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
  if (!form.models.length) form.models = [makeRow()]
}

function appendBlankModelRow() {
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
        fullUrl: form.fullUrl,
        revision: props.revision || null
      },
      { headers: { 'X-Model-Action': 'update' }, timeout: 20000 }
    )
    testResult.value = res.data
  } catch (e) {
    testResult.value = {
      ok: false,
      latencyMs: 0,
      message: e.response?.data?.message || '测速请求失败，请核对请求地址与凭证'
    }
  } finally {
    testing.value = false
  }
}

async function fetchRemoteModels() {
  if (fetchingModels.value) return
  fetchingModels.value = true
  remoteFetchMessage.value = ''
  formError.value = ''
  try {
    const res = await props.requestClient.post(
      '/api/agent/model-config/provider-models',
      {
        providerKey: form.key.trim(),
        endpointUrl: form.endpointUrl.trim(),
        apiKey: cleanApiKey(form.apiKey) || null,
        upstreamFormat: form.upstreamFormat,
        authField: form.authField,
        fullUrl: form.fullUrl,
        revision: props.revision || null
      },
      { headers: { 'X-Model-Action': 'update' }, timeout: 20000 }
    )
    const data = res.data || {}
    remoteModels.value = Array.isArray(data.models) ? data.models : []
    remoteFetchMessage.value = data.message || ''
    selectedRemoteModels.value = []
    remoteSearch.value = ''
    remoteModelsOpen.value = true
    testResult.value = {
      ok: Boolean(data.ok),
      latencyMs: data.latencyMs || 0,
      message: data.message || ''
    }
  } catch (e) {
    remoteModels.value = []
    remoteFetchMessage.value = e.response?.data?.message || '获取模型列表失败，请核对地址与凭证'
    remoteModelsOpen.value = true
  } finally {
    fetchingModels.value = false
  }
}

function importSelectedRemoteModels() {
  const existing = new Set(form.models.map(m => m.model.trim()).filter(Boolean))
  const additions = selectedRemoteModels.value
    .filter(name => !existing.has(name))
    .map(name => makeRow({
      model: name,
      enabled: true,
      thinking: form.upstreamFormat === 'GEMINI_NATIVE' && name.startsWith('gemini-4-')
        ? { mode: 'LOW', includeThoughts: true }
        : null
    }))
  const nonEmpty = form.models.filter(m => m.model.trim())
  form.models = [...nonEmpty, ...additions]
  selectedRemoteModels.value = []
  remoteModelsOpen.value = false
}

function hydrate() {
  formError.value = ''
  testResult.value = null
  remoteModelsOpen.value = false
  remoteModels.value = []
  showPresetPicker.value = false
  advancedOpen.value = true

  if (!isEdit.value) {
    const defaultPreset = selectablePresets.value.find(p => p.presetId === 'kimi')
      || selectablePresets.value[0]
      || CC_PROVIDER_PRESETS[0]
    form.apiKey = ''
    form.notes = ''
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
  form.fullUrl = Boolean(profile.fullUrl)
  form.models = (props.existingModels || []).map(item => makeRow({
    model: stripProviderPrefix(item.id),
    displayName: item.displayName || '',
    enabled: item.enabled !== false,
    thinking: item.thinking
  }))
  if (!form.models.length) form.models = [makeRow()]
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
      return
    }
    if (!isEdit.value && (props.existingProviderKeys || []).includes(key)) {
      formError.value = `供应商标识「${key}」已存在，请换一个标识`
      return
    }
  }
  const name = form.name.trim()
  if (!name) {
    formError.value = '请填写供应商名称'
    return
  }
  const endpointUrl = form.endpointUrl.trim()
  if (!/^https?:\/\/[^/\s]+/i.test(endpointUrl)) {
    formError.value = '请填写合法的请求地址（以 https:// 开头）'
    return
  }
  const cleanedKey = cleanApiKey(form.apiKey)
  if (!hasExistingCredential.value && !cleanedKey) {
    formError.value = '新供应商请填写 API Key'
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
        formError.value = `模型「${modelName}」选择自定义思考参数时，需同时填写参数名和参数值`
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
    formError.value = '请至少填写一个模型（可点击「一键设置」或「获取模型列表」快速导入）'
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
    fullUrl: form.fullUrl || undefined,
    presetId: form.presetId || undefined
  }
  // Remove undefined properties for crisp JSON diffing
  Object.keys(profile).forEach(k => profile[k] === undefined && delete profile[k])

  emit('save', {
    isEdit: isEdit.value,
    providerKey: key,
    profile,
    apiKey: cleanedKey,
    models: parsedModels
  })
  emit('update:modelValue', false)
}
</script>

<style scoped>
.cc-dlg-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
  max-height: 74vh;
  overflow-y: auto;
  padding-right: 4px;
}
.cc-preset-card {
  background: var(--cc-subtle-bg, #f8f9fb);
  border: 1px solid var(--cc-border, #e5e7eb);
  border-radius: 12px;
  padding: 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.cc-preset-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.cc-preset-identity {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}
.cc-preset-meta {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.cc-preset-meta strong {
  font-size: 14.5px;
  color: var(--cc-ink, #18181b);
}
.cc-preset-meta small {
  font-size: 12px;
  color: var(--cc-ink-muted, #71717a);
}
.cc-text-btn {
  border: 0;
  background: transparent;
  color: var(--cc-ink-secondary, #52525b);
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  padding: 4px 8px;
  border-radius: 6px;
}
.cc-text-btn:hover {
  background: var(--cc-hover-bg, #eff1f5);
  color: var(--cc-ink, #18181b);
}
.cc-preset-row {
  display: flex;
  align-items: center;
  gap: 12px;
}
.cc-preset-row-label {
  font-size: 12.5px;
  color: var(--cc-ink-muted, #71717a);
  width: 34px;
}
.cc-region-pills {
  display: inline-flex;
  gap: 4px;
  background: #eceff3;
  padding: 3px;
  border-radius: 8px;
}
.cc-region-pill {
  border: 0;
  background: transparent;
  color: var(--cc-ink-secondary, #52525b);
  font-size: 12.5px;
  padding: 4px 12px;
  border-radius: 6px;
  cursor: pointer;
}
.cc-region-pill.active {
  background: #ffffff;
  color: var(--cc-ink, #18181b);
  font-weight: 600;
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.06);
}
.cc-preset-picker-wrap {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding-top: 10px;
  border-top: 1px solid var(--cc-border, #e5e7eb);
}
.cc-preset-group-title {
  font-size: 11.5px;
  font-weight: 600;
  color: var(--cc-ink-muted, #71717a);
}
.cc-preset-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(175px, 1fr));
  gap: 8px;
}
.cc-preset-option {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 10px;
  border-radius: 9px;
  border: 1px solid var(--cc-border, #e5e7eb);
  background: #ffffff;
  text-align: left;
  cursor: pointer;
  transition: border-color 140ms ease, background-color 140ms ease;
}
.cc-preset-option:hover {
  border-color: var(--cc-orange, #f97316);
}
.cc-preset-option.active {
  border-color: var(--cc-orange, #f97316);
  background: var(--cc-orange-soft, #fff7ed);
}
.cc-preset-option-copy {
  display: flex;
  flex-direction: column;
  min-width: 0;
}
.cc-preset-option-copy strong {
  font-size: 13px;
  color: var(--cc-ink, #18181b);
}
.cc-preset-option-copy small {
  font-size: 11px;
  color: var(--cc-ink-muted, #71717a);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.cc-dlg-alert {
  margin: 0;
}
.cc-field-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14px;
}
.cc-field {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.cc-field-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}
.cc-field-label {
  font-size: 13px;
  font-weight: 600;
  color: var(--cc-ink, #18181b);
}
.cc-req {
  color: #ef4444;
}
.cc-field-hint,
.cc-field-sub {
  font-size: 12px;
  color: var(--cc-ink-muted, #71717a);
}
.cc-link-out {
  font-size: 12.5px;
  color: #2563eb;
  text-decoration: none;
}
.cc-link-out:hover {
  text-decoration: underline;
}
.cc-inline-action {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  border: 0;
  background: transparent;
  color: var(--cc-ink-secondary, #52525b);
  font-size: 12.5px;
  font-weight: 500;
  cursor: pointer;
  padding: 2px 6px;
  border-radius: 6px;
}
.cc-inline-action:hover:not(:disabled) {
  background: var(--cc-hover-bg, #eff1f5);
  color: var(--cc-orange, #f97316);
}
.cc-inline-action:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
.cc-probe-pill {
  display: inline-flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 6px 10px;
  border-radius: 8px;
  font-size: 12.5px;
}
.cc-probe-pill.ok {
  background: var(--cc-teal-soft, #f0fdfa);
  color: var(--cc-teal-dark, #0f766e);
  border: 1px solid var(--cc-teal-border, #99f6e4);
}
.cc-probe-pill.err {
  background: #fef2f2;
  color: #b91c1c;
  border: 1px solid #fecaca;
}
.cc-advanced-box {
  border: 1px solid var(--cc-border, #e5e7eb);
  border-radius: 12px;
  background: #ffffff;
  overflow: hidden;
}
.cc-advanced-toggle {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 12px 14px;
  border: 0;
  background: var(--cc-subtle-bg, #f8f9fb);
  color: var(--cc-ink, #18181b);
  font-size: 13.5px;
  font-weight: 600;
  cursor: pointer;
  text-align: left;
}
.cc-advanced-summary {
  margin-left: auto;
  font-weight: 400;
  font-size: 12px;
  color: var(--cc-ink-muted, #71717a);
}
.cc-advanced-content {
  padding: 14px 16px 16px;
  display: flex;
  flex-direction: column;
  gap: 14px;
  border-top: 1px solid var(--cc-border, #e5e7eb);
}
.cc-full-select {
  width: 100%;
}
.cc-toggle-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}
.cc-toggle-row > div {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.cc-models-section {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding-top: 6px;
  border-top: 1px dashed var(--cc-border, #e5e7eb);
}
.cc-models-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}
.cc-models-head > div {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.cc-models-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
.cc-btn-sm {
  padding: 5px 10px;
  font-size: 12.5px;
}
.cc-remote-picker {
  border: 1px solid var(--cc-border, #e5e7eb);
  border-radius: 10px;
  padding: 10px 12px;
  background: var(--cc-subtle-bg, #f8f9fb);
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.cc-remote-picker-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.cc-remote-search {
  flex: 1 1 220px;
}
.cc-remote-picker-btns {
  display: flex;
  gap: 6px;
}
.cc-remote-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  max-height: 150px;
  overflow-y: auto;
}
.cc-remote-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 4px 8px;
  border-radius: 7px;
  border: 1px solid var(--cc-border, #e5e7eb);
  background: #ffffff;
  font-size: 12px;
  cursor: pointer;
}
.cc-remote-chip.selected {
  border-color: var(--cc-orange, #f97316);
  background: var(--cc-orange-soft, #fff7ed);
  color: var(--cc-ink, #18181b);
}
.cc-remote-empty {
  margin: 0;
  font-size: 12.5px;
  color: var(--cc-ink-muted, #71717a);
}
.cc-model-table {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.cc-model-table-head {
  display: grid;
  grid-template-columns: minmax(155px, 1.35fr) minmax(115px, 1fr) minmax(135px, 1fr) 48px 48px 30px;
  gap: 8px;
  padding: 0 4px;
  font-size: 12px;
  color: var(--cc-ink-muted, #71717a);
}
.cc-model-row-wrap {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 6px 4px;
  border-radius: 8px;
  background: var(--cc-subtle-bg, #f8f9fb);
  border: 1px solid var(--cc-divider, #f0f2f5);
}
.cc-model-row {
  display: grid;
  grid-template-columns: minmax(155px, 1.35fr) minmax(115px, 1fr) minmax(135px, 1fr) 48px 48px 30px;
  gap: 8px;
  align-items: center;
}
.cc-thought-check {
  display: inline-flex;
  justify-content: center;
  align-items: center;
}
.cc-custom-param-row {
  display: grid;
  grid-template-columns: auto minmax(150px, 1fr) auto minmax(150px, 1fr);
  gap: 8px;
  align-items: center;
  padding: 4px 6px 2px;
}
.cc-custom-param-tag {
  font-size: 11.5px;
  color: var(--cc-orange-hover, #ea580c);
  background: var(--cc-orange-soft, #fff7ed);
  border: 1px solid var(--cc-orange-border, #fed7aa);
  padding: 2px 7px;
  border-radius: 999px;
  white-space: nowrap;
}
.cc-eq {
  font-weight: 600;
  color: var(--cc-ink-muted, #71717a);
}
.cc-add-row-btn {
  align-self: flex-start;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  border: 1px dashed var(--cc-border-strong, #d4d8e0);
  background: transparent;
  color: var(--cc-ink-secondary, #52525b);
  padding: 6px 12px;
  border-radius: 8px;
  font-size: 12.5px;
  cursor: pointer;
}
.cc-add-row-btn:hover {
  border-color: var(--cc-orange, #f97316);
  color: var(--cc-orange, #f97316);
}
.cc-dlg-footer {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}
.cc-dlg-footer-tip {
  font-size: 12px;
  color: var(--cc-ink-muted, #71717a);
}
.cc-dlg-footer-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-left: auto;
}
@media (max-width: 720px) {
  .cc-field-grid {
    grid-template-columns: 1fr;
  }
  .cc-model-table-head {
    display: none;
  }
  .cc-model-row {
    grid-template-columns: 1fr 1fr;
  }
  .cc-custom-param-row {
    grid-template-columns: 1fr;
  }
}
</style>
