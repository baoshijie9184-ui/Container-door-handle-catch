<template>
  <section class="model-config-page cc-surface" aria-labelledby="model-config-title">
    <el-alert v-if="error && available" :title="error" type="error" :closable="false" role="alert" class="cc-top-alert" />
    <el-alert v-if="modelChanged" title="模型配置已被其他会话更新" type="warning" :closable="false" class="cc-top-alert">
      <el-button text @click="refreshModelLatest">刷新最新配置</el-button>
    </el-alert>
    <div v-if="notice" role="status" class="cc-banner success cc-top-alert">
      <span>{{ notice }}</span>
      <button type="button" class="cc-icon-btn" aria-label="关闭提示" @click="notice = ''"><AppIcon name="Close" :size="14" /></button>
    </div>

    <div
      v-if="available && editor"
      ref="hubShellEl"
      class="cc-hub-shell"
      :class="{ 'is-resizing-rail': isResizingRail }"
      :style="hubShellStyle"
    >
      <!-- Left Rail: Draggable Providers + Strategy -->
      <aside class="cc-hub-sidebar" aria-label="供应商与配置导航">
        <div class="cc-hub-brand">
          <div class="cc-hub-brand-title">
            <span class="cc-hub-brand-mark" aria-hidden="true">密钥</span>
            <span>模型供应商</span>
          </div>
          <span class="cc-tag">{{ configuredCredentialCount }}/{{ allProviderItems.length }}</span>
        </div>

        <div class="cc-hub-section-head">
          <div class="cc-hub-section-label">供应商</div>
          <button
            type="button"
            class="cc-rail-add-btn"
            :disabled="busy"
            title="添加新供应商"
            @click="openAddProviderDialog"
          >
            <AppIcon name="Plus" :size="13" />
            <span>添加</span>
          </button>
        </div>

        <nav class="cc-hub-nav" aria-label="供应商列表">
          <button
            type="button"
            class="cc-hub-nav-item"
            :class="{ active: activeView === 'provider:all' }"
            @click="activeView = 'provider:all'"
          >
            <AppIcon name="Cpu" :size="16" />
            <span>全部供应商</span>
            <span class="cc-hub-nav-meta">{{ activeModelList.filter(m => m.enabled).length }}/{{ activeModelList.length }}</span>
          </button>

          <button
            v-for="item in providerSummaries"
            :key="item.key"
            type="button"
            draggable="true"
            class="cc-hub-nav-item is-draggable"
            :class="{
              active: activeView === 'provider:' + item.key,
              'is-dragging': draggingProviderKey === item.key,
              'drop-before': dropTargetKey === item.key && dropPosition === 'before',
              'drop-after': dropTargetKey === item.key && dropPosition === 'after'
            }"
            title="点击配置供应商，拖拽或 Alt+↑/↓ 调整顺序"
            @click="selectProviderTab(item.key)"
            @dragstart="onProviderDragStart($event, item.key)"
            @dragover="onProviderDragOver($event, item.key)"
            @dragleave="onProviderDragLeave(item.key)"
            @drop="onProviderDrop($event, item.key)"
            @dragend="onProviderDragEnd"
            @keydown="onProviderItemKeydown($event, item.key)"
          >
            <span class="cc-drag-grip" aria-hidden="true">⋮⋮</span>
            <span
              class="cc-provider-badge"
              :style="{ color: item.color, background: item.bg, borderColor: item.border }"
              aria-hidden="true"
            >{{ item.code }}</span>
            <span class="cc-nav-ellipsis">{{ item.shortLabel }}</span>
            <span class="cc-hub-nav-meta">
              <i
                class="cc-status-dot"
                :class="item.openCircuits ? 'warn' : item.configured ? 'ok' : ''"
                :title="item.openCircuits ? '存在熔断等待中的模型' : item.configured ? '已保存 API key' : '未配置 API key'"
              />
              {{ item.enabled }}
            </span>
          </button>
        </nav>

        <div class="cc-hub-divider" aria-hidden="true" />
        <div class="cc-hub-section-label">策略</div>
        <nav class="cc-hub-nav" aria-label="策略分区">
          <button
            type="button"
            class="cc-hub-nav-item"
            :class="{ active: activeView === 'fallback' }"
            @click="activeView = 'fallback'"
          >
            <AppIcon name="Connection" :size="16" />
            <span>默认与备用策略</span>
            <span class="cc-hub-nav-meta">{{ editor.fallbackEnabled ? (editor.fallbackModels?.length || 0) : '关' }}</span>
          </button>
        </nav>

        <div class="cc-hub-sidebar-footer">
          <router-link to="/agent/model-quotas" class="cc-hub-footer-btn">
            <AppIcon name="DataAnalysis" :size="14" />
            <span>用量统计</span>
          </router-link>
          <router-link to="/agent/model-budgets" class="cc-hub-footer-btn">
            <AppIcon name="Tickets" :size="14" />
            <span>企业额度</span>
          </router-link>
        </div>
      </aside>

      <div
        class="cc-hub-resize-handle"
        :class="{ 'is-dragging': isResizingRail }"
        role="separator"
        aria-orientation="vertical"
        aria-label="拖拽调整供应商栏宽度"
        :aria-valuenow="effectiveRailWidth"
        :aria-valuemin="railBounds.min"
        :aria-valuemax="railBounds.max"
        tabindex="0"
        title="拖拽调整左侧栏宽度，双击恢复默认"
        @pointerdown="startRailResize"
        @dblclick="resetRailWidth"
        @keydown="handleRailResizeKeydown"
      >
        <span class="cc-hub-resize-grip" aria-hidden="true" />
      </div>

      <!-- Right Main Workspace -->
      <section class="cc-hub-main">
        <header class="cc-hub-topbar">
          <div class="cc-hub-topbar-left">
            <h2 id="model-config-title" class="cc-hub-title">
              <span
                v-if="currentProviderMeta"
                class="cc-provider-badge"
                :style="{ color: currentProviderMeta.color, background: currentProviderMeta.bg, borderColor: currentProviderMeta.border }"
              >{{ currentProviderMeta.code }}</span>
              <AppIcon v-else :name="sectionMeta.icon" :size="18" />
              <span>{{ sectionMeta.title }}</span>
            </h2>
            <span class="cc-hub-pill">
              <i class="cc-status-dot ok" />
              默认模型 · {{ shortModelName(editor.defaultModel) }}
            </span>
            <span v-if="active?.memoryState" class="cc-hub-pill">
              记忆配置
              <StatusBadge domain="memoryConfig" :code="active.memoryState" :label="memoryStates[active.memoryState]" />
            </span>
          </div>

          <div class="cc-hub-topbar-actions">
            <button type="button" class="cc-btn" :disabled="busy" @click="refresh">
              <AppIcon name="Refresh" :size="15" />
              <span>刷新</span>
            </button>
            <button type="button" class="dsh-btn-ink-sm" :disabled="busy" @click="openAddProviderDialog">
              <AppIcon name="Plus" :size="14" />
              <span>添加供应商</span>
            </button>
          </div>
        </header>

        <div class="cc-hub-body">
          <!-- VIEW 1: Providers Inline Cards (All or Single Provider) -->
          <template v-if="isProviderView">
            <div v-if="currentProviderKey === 'all'" class="cc-toolbar-row">
              <label class="cc-search-box" aria-label="搜索供应商或模型">
                <AppIcon name="Search" :size="15" />
                <input v-model="modelQuery" type="text" placeholder="搜索供应商或模型名称" />
                <button v-if="modelQuery" type="button" class="cc-icon-btn" aria-label="清除搜索" @click="modelQuery = ''">
                  <AppIcon name="Close" :size="13" />
                </button>
              </label>
              <span class="cc-muted">点击卡片右上角「编辑」或直接点左侧供应商即可配置密钥与模型目录</span>
            </div>

            <div v-if="visibleProviderItems.length" class="dsh-provider-stack">
              <ProviderInlinePanel
                v-for="item in visibleProviderItems"
                :key="item.key"
                :provider-key="item.key"
                :meta="resolveProviderMeta(item.key)"
                :profile="providerProfileOf(item.key)"
                :models="modelsOfProvider(item.key)"
                :has-credential="hasProviderCredential(item.key)"
                :built-in="isBuiltInProvider(item.key)"
                :default-model="editor.defaultModel"
                :memory-model="editor.memoryModel"
                :config-revision="activeRevision"
                :expanded="isProviderExpanded(item.key)"
                :saving="savingProviderKey === item.key"
                :busy="busy"
                :save-error="panelErrors[item.key] || ''"
                :request-client="request"
                @toggle="toggleProviderCard"
                @save="onInlineProviderSave"
                @cancel="onInlineProviderCancel"
                @remove="removeCustomProvider"
                @revoke="revoke"
              />
            </div>
            <div v-else class="cc-empty-box">
              <p>没有匹配的供应商或模型，请调整关键词。</p>
            </div>
          </template>

          <!-- VIEW 2: Default Model, Memory, Timeout & Fallback Policies -->
          <template v-else-if="activeView === 'fallback'">
            <section class="cc-settings-group" aria-labelledby="config-routing-heading">
              <h3 id="config-routing-heading" class="cc-settings-group-title">默认模型与记忆提炼</h3>
              <div class="cc-settings-card">
                <div class="cc-settings-row">
                  <div class="cc-settings-row-copy">
                    <strong>默认对话模型</strong>
                    <small>新发起的对话与任务默认调用此模型</small>
                  </div>
                  <div class="cc-settings-row-control">
                    <el-select v-model="editor.defaultModel" :disabled="busy" aria-label="默认模型" class="cc-select-wide">
                      <el-option v-for="m in enabled" :key="m.id" :value="m.id" :label="m.id" />
                    </el-select>
                  </div>
                </div>
                <div class="cc-settings-row">
                  <div class="cc-settings-row-copy">
                    <strong>记忆提炼模型</strong>
                    <small>用于后台提炼个人工作记忆；更换时保存将自动完成结构化格式检查</small>
                  </div>
                  <div class="cc-settings-row-control">
                    <el-select v-model="editor.memoryModel" :disabled="busy" aria-label="提炼候选模型" class="cc-select-wide">
                      <el-option v-for="m in memoryCandidates" :key="m.id" :value="m.id" :label="m.id" />
                    </el-select>
                  </div>
                </div>
              </div>
            </section>

            <section class="cc-settings-group">
              <h3 class="cc-settings-group-title">超时与输出上限</h3>
              <div class="cc-settings-card">
                <div class="cc-settings-row">
                  <div class="cc-settings-row-copy">
                    <strong>单次请求总超时（毫秒）</strong>
                    <small>范围 1,000 – 3,600,000 ms</small>
                  </div>
                  <div class="cc-settings-row-control">
                    <el-input-number v-model="editor.timeoutMs" :min="1000" :max="3600000" :step="1000" :disabled="busy" />
                  </div>
                </div>
                <div class="cc-settings-row">
                  <div class="cc-settings-row-copy">
                    <strong>首响应超时阈值（毫秒）</strong>
                    <small>超过该时长未返回首段内容将按备用策略处理</small>
                  </div>
                  <div class="cc-settings-row-control">
                    <el-input-number v-model="editor.firstTokenTimeoutMs" :min="1000" :max="editor.timeoutMs" :step="1000" :disabled="busy" />
                  </div>
                </div>
                <div class="cc-settings-row">
                  <div class="cc-settings-row-copy">
                    <strong>最大输出 Token（词元）</strong>
                    <small>单轮响应的最大生成 Token（词元）上限（16 – 65,536）</small>
                  </div>
                  <div class="cc-settings-row-control">
                    <el-input-number v-model="editor.maxOutputTokens" :min="16" :max="65536" :disabled="busy" />
                  </div>
                </div>
              </div>
            </section>

            <section class="cc-settings-group">
              <h3 class="cc-settings-group-title">自动备用降级</h3>
              <div class="cc-settings-card">
                <div class="cc-settings-row">
                  <div class="cc-settings-row-copy">
                    <strong>供应商备用切换</strong>
                    <small>{{ allowedFallbackModels ? '自动切换仅可使用共享免费层型号' : '主模型限流或熔断时按下方顺序自动切换' }}</small>
                  </div>
                  <div class="cc-settings-row-control">
                    <el-switch v-model="editor.fallbackEnabled" :disabled="busy" aria-label="启用备用模型" />
                  </div>
                </div>
                <div class="cc-settings-row cc-fallback-panel">
                  <div class="cc-fallback-inner">
                    <ol v-if="editor.fallbackModels?.length" class="cc-fallback-list">
                      <li v-for="(id, index) in editor.fallbackModels" :key="id">
                        <span class="cc-fallback-index">{{ index + 1 }}</span>
                        <span class="cc-provider-badge" :style="badgeStyle(id)">{{ resolveProviderMeta(id).code }}</span>
                        <span class="cc-fallback-id">{{ id }}</span>
                        <div class="cc-fallback-btns">
                          <button type="button" class="cc-icon-btn" :disabled="busy || index === 0" :aria-label="`上移 ${id}`" @click="moveFallback(index, -1)">
                            <AppIcon name="ArrowUp" :size="14" />
                          </button>
                          <button type="button" class="cc-icon-btn" :disabled="busy || index === editor.fallbackModels.length - 1" :aria-label="`下移 ${id}`" @click="moveFallback(index, 1)">
                            <AppIcon name="ArrowDown" :size="14" />
                          </button>
                          <button type="button" class="cc-icon-btn" :disabled="busy" :aria-label="`移出备用 ${id}`" @click="editor.fallbackModels.splice(index, 1)">
                            <AppIcon name="Close" :size="14" />
                          </button>
                        </div>
                      </li>
                    </ol>
                    <p v-else class="cc-muted">尚未设置备用模型</p>
                    <div class="cc-fallback-add">
                      <el-select
                        v-model="fallbackToAdd"
                        placeholder="选择要追加的备用模型"
                        aria-label="追加备用模型"
                        :disabled="busy || !availableFallbacks.length"
                        class="cc-select-wide"
                        @change="addFallback"
                      >
                        <el-option v-for="m in availableFallbacks" :key="m.id" :value="m.id" :label="m.id" />
                      </el-select>
                    </div>
                  </div>
                </div>
              </div>
            </section>

            <footer class="dsh-policy-footer">
              <button type="button" class="dsh-btn" :disabled="busy || !policyDirty" @click="resetPolicyEditor">取消</button>
              <button type="button" class="dsh-btn dsh-btn-ink" :disabled="busy || !policyDirty" @click="savePolicyChanges">
                {{ busy ? '保存中…' : '保存' }}
              </button>
            </footer>
          </template>
        </div>
      </section>
    </div>

    <CollectionEmptyState
      v-else
      :loading="busy"
      :error="error"
      empty-title="模型配置尚未读取"
      empty-description="请核对当前账号授权及服务状态，读取成功后再操作供应商与模型配置。"
      @retry="refresh"
    />

    <ProviderEditorDialog
      v-model="providerDialogOpen"
      :provider-key="providerDialogKey"
      :existing-profile="dialogExistingProfile"
      :existing-models="dialogExistingModels"
      :has-credential="providerDialogKey ? hasProviderCredential(providerDialogKey) : false"
      :existing-provider-keys="allProviderKeys"
      :saving="dialogSaving"
      :save-error="dialogError"
      :request-client="request"
      @save="onProviderDialogSave"
    />
  </section>
</template>

<script setup>
import { computed, onMounted, ref, watch, onBeforeUnmount } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import { captureAccountRequest } from '@/api/request'
import { readModelConfiguration } from '@/utils/modelConfigResponse'
import {
  MODEL_CONFIG_RAIL_DEFAULT_WIDTH,
  MODEL_CONFIG_RAIL_MAX_WIDTH,
  MODEL_CONFIG_RAIL_MIN_WIDTH,
  applyKeyOrder,
  clampModelConfigRailWidth,
  maxSidebarWidth,
  readModelConfigProviderOrder,
  readModelConfigRailWidth,
  reorderKeyList,
  saveModelConfigProviderOrder,
  saveModelConfigRailWidth
} from '@/utils/sidebarWidth.js'
import {
  providerMeta,
  providerKeyFromModelId,
  stripProviderPrefix,
  summarizeProviders
} from '@/utils/ccSwitchProviders'
import AppIcon from '@/components/AppIcon.vue'
import StatusBadge from '@/components/StatusBadge.vue'
import CollectionEmptyState from '@/components/CollectionEmptyState.vue'
import ProviderInlinePanel from '@/components/chat/ProviderInlinePanel.vue'
import ProviderEditorDialog from '@/components/chat/ProviderEditorDialog.vue'
import { useResourceChanges } from '@/composables/useResourceChanges'
import '@/assets/cc-switch-hub.css'

const request = captureAccountRequest()

const BUILTIN_PROVIDERS = ['dashscope', 'deepseek', 'openai', 'gemini']
const memoryStates = { ENVIRONMENT: '沿用部署配置', PENDING: '同步中', APPLIED: '已应用' }

function isBuiltInProvider(key) {
  return BUILTIN_PROVIDERS.includes(key)
}
function resolveProviderMeta(keyOrId) {
  return providerMeta(keyOrId, editor.value?.providers || [])
}
function shortModelName(id) {
  return stripProviderPrefix(id || '') || '未选择'
}
function badgeStyle(id) {
  const meta = resolveProviderMeta(id)
  return { color: meta.color, background: meta.bg, borderColor: meta.border }
}

const active = ref(null)
const activeRevision = ref(0)
const editor = ref(null)
const editorBaseline = ref('')
const available = ref(false)
const allowedFallbackModels = ref(null)
const liveCatalogModels = ref([])

const busy = ref(false)
const error = ref('')
const notice = ref('')
const fallbackToAdd = ref('')

// Inline provider card states
const expandedProviderKey = ref('')
const savingProviderKey = ref('')
const panelErrors = ref({})

// Add provider dialog state
const providerDialogOpen = ref(false)
const providerDialogKey = ref('')
const dialogSaving = ref(false)
const dialogError = ref('')

// Navigation & search state
const activeView = ref('provider:all')
const modelQuery = ref('')

// Left rail width resize & provider drag-to-reorder state
const hubShellEl = ref(null)
const hubShellWidth = ref(1100)
const railWidth = ref(readModelConfigRailWidth())
const isResizingRail = ref(false)
let activeRailPointerId = null
let hubShellObserver = null

const providerOrder = ref(readModelConfigProviderOrder())
const draggingProviderKey = ref('')
const dropTargetKey = ref('')
const dropPosition = ref('before')

const effectiveRailWidth = computed(() => clampModelConfigRailWidth(railWidth.value, hubShellWidth.value))
const railBounds = computed(() => ({
  min: MODEL_CONFIG_RAIL_MIN_WIDTH,
  max: maxSidebarWidth(hubShellWidth.value, {
    minWidth: MODEL_CONFIG_RAIL_MIN_WIDTH,
    maxLimit: MODEL_CONFIG_RAIL_MAX_WIDTH,
    minMainWidth: 420
  })
}))
const hubShellStyle = computed(() => ({
  '--cc-hub-sidebar-width': `${effectiveRailWidth.value}px`
}))

function syncShellWidth() {
  const rect = hubShellEl.value?.getBoundingClientRect?.()
  if (rect && rect.width > 0) hubShellWidth.value = Math.round(rect.width)
}

watch(hubShellEl, (el) => {
  hubShellObserver?.disconnect()
  hubShellObserver = null
  if (!el) return
  syncShellWidth()
  if (typeof ResizeObserver !== 'undefined') {
    hubShellObserver = new ResizeObserver(() => syncShellWidth())
    hubShellObserver.observe(el)
  }
})

function onRailPointerMove(event) {
  if (!isResizingRail.value) return
  if (activeRailPointerId !== null && event.pointerId !== activeRailPointerId) return
  const left = hubShellEl.value?.getBoundingClientRect?.().left || 0
  railWidth.value = clampModelConfigRailWidth(event.clientX - left, hubShellWidth.value)
}

function stopRailResize() {
  if (!isResizingRail.value) return
  isResizingRail.value = false
  activeRailPointerId = null
  document.body.style.cursor = ''
  document.body.style.userSelect = ''
  window.removeEventListener('pointermove', onRailPointerMove)
  window.removeEventListener('pointerup', stopRailResize)
  window.removeEventListener('pointercancel', stopRailResize)
  saveModelConfigRailWidth(effectiveRailWidth.value)
}

function startRailResize(event) {
  if (event.pointerType === 'mouse' && event.button !== 0) return
  syncShellWidth()
  event.preventDefault()
  event.currentTarget?.focus?.({ preventScroll: true })
  isResizingRail.value = true
  activeRailPointerId = event.pointerId ?? null
  document.body.style.cursor = 'col-resize'
  document.body.style.userSelect = 'none'
  window.addEventListener('pointermove', onRailPointerMove)
  window.addEventListener('pointerup', stopRailResize)
  window.addEventListener('pointercancel', stopRailResize)
}

function resetRailWidth() {
  railWidth.value = MODEL_CONFIG_RAIL_DEFAULT_WIDTH
  saveModelConfigRailWidth(MODEL_CONFIG_RAIL_DEFAULT_WIDTH)
}

function handleRailResizeKeydown(event) {
  if (event.altKey || event.ctrlKey || event.metaKey) return
  if (event.key === 'Enter' || event.key === '0') {
    event.preventDefault()
    resetRailWidth()
    return
  }
  if (!['ArrowLeft', 'ArrowRight', 'Home', 'End'].includes(event.key)) return
  event.preventDefault()
  const step = event.shiftKey ? 48 : 16
  const { min, max } = railBounds.value
  const next =
    event.key === 'Home'
      ? min
      : event.key === 'End'
        ? max
        : clampModelConfigRailWidth(effectiveRailWidth.value + (event.key === 'ArrowRight' ? step : -step), hubShellWidth.value)
  railWidth.value = next
  saveModelConfigRailWidth(next)
}

function commitProviderOrder(nextKeys) {
  providerOrder.value = nextKeys
  saveModelConfigProviderOrder(nextKeys)
}

function onProviderDragStart(event, key) {
  draggingProviderKey.value = key
  dropTargetKey.value = ''
  if (event.dataTransfer) {
    event.dataTransfer.effectAllowed = 'move'
    event.dataTransfer.setData('text/plain', key)
  }
}

function onProviderDragOver(event, key) {
  if (!draggingProviderKey.value || draggingProviderKey.value === key) return
  event.preventDefault()
  if (event.dataTransfer) event.dataTransfer.dropEffect = 'move'
  const rect = event.currentTarget?.getBoundingClientRect?.()
  const midpoint = rect ? rect.top + rect.height / 2 : event.clientY
  dropTargetKey.value = key
  dropPosition.value = event.clientY >= midpoint ? 'after' : 'before'
}

function onProviderDragLeave(key) {
  if (dropTargetKey.value === key) dropTargetKey.value = ''
}

function onProviderDrop(event, targetKey) {
  event.preventDefault()
  const sourceKey = draggingProviderKey.value || event.dataTransfer?.getData('text/plain') || ''
  const position = dropPosition.value
  onProviderDragEnd()
  if (!sourceKey || sourceKey === targetKey) return
  const currentKeys = providerSummaries.value.map(item => item.key)
  commitProviderOrder(reorderKeyList(currentKeys, sourceKey, targetKey, position))
}

function onProviderDragEnd() {
  draggingProviderKey.value = ''
  dropTargetKey.value = ''
  dropPosition.value = 'before'
}

function onProviderItemKeydown(event, key) {
  if (!event.altKey || !['ArrowUp', 'ArrowDown'].includes(event.key)) return
  event.preventDefault()
  const currentKeys = providerSummaries.value.map(item => item.key)
  const idx = currentKeys.indexOf(key)
  if (idx < 0) return
  const targetIdx = event.key === 'ArrowUp' ? idx - 1 : idx + 1
  if (targetIdx < 0 || targetIdx >= currentKeys.length) return
  const position = event.key === 'ArrowUp' ? 'before' : 'after'
  commitProviderOrder(reorderKeyList(currentKeys, key, currentKeys[targetIdx], position))
}

const activeModelList = computed(() => editor.value?.models || [])
const enabled = computed(() => editor.value?.models.filter(m => m.enabled) || [])
const liveModelMap = computed(() => new Map(liveCatalogModels.value.map(item => [item.id, item])))

function hasProviderCredential(key) {
  return Boolean(active.value?.credentials?.[key])
}

const providerSummaries = computed(() => {
  const merged = activeModelList.value.map(m => ({
    ...m,
    healthState: liveModelMap.value.get(m.id)?.healthState
  }))
  const rawSummaries = summarizeProviders({
    models: merged,
    credentials: active.value?.credentials || {},
    fallbackModels: editor.value?.fallbackModels || [],
    defaultModel: editor.value?.defaultModel || '',
    providers: editor.value?.providers || []
  })
  return applyKeyOrder(rawSummaries, providerOrder.value)
})

const allProviderItems = computed(() => providerSummaries.value)
const allProviderKeys = computed(() => allProviderItems.value.map(item => item.key))
const configuredCredentialCount = computed(() =>
  allProviderItems.value.filter(item => hasProviderCredential(item.key)).length
)

const isProviderView = computed(() => activeView.value.startsWith('provider:'))
const currentProviderKey = computed(() => (isProviderView.value ? activeView.value.slice('provider:'.length) : 'all'))
const currentProviderMeta = computed(() => (currentProviderKey.value !== 'all' ? resolveProviderMeta(currentProviderKey.value) : null))

const sectionMeta = computed(() => {
  if (currentProviderMeta.value) return { title: currentProviderMeta.value.label, icon: 'Cpu' }
  if (activeView.value === 'fallback') return { title: '默认与备用策略', icon: 'Connection' }
  return { title: '全部供应商', icon: 'Cpu' }
})

const visibleProviderItems = computed(() => {
  if (currentProviderKey.value !== 'all') {
    return allProviderItems.value.filter(item => item.key === currentProviderKey.value)
  }
  const q = modelQuery.value.trim().toLowerCase()
  if (!q) return allProviderItems.value
  return allProviderItems.value.filter(item => {
    const models = modelsOfProvider(item.key)
    const haystack = [
      item.key,
      item.label,
      item.shortLabel,
      ...models.map(m => `${m.id} ${m.displayName || ''}`)
    ].join(' ').toLowerCase()
    return haystack.includes(q)
  })
})

const EMPTY_MODEL_LIST = Object.freeze([])

const profilesByProvider = computed(() => {
  const map = new Map()
  for (const p of editor.value?.providers || []) {
    if (p?.key) map.set(p.key, p)
  }
  return map
})

const modelsByProvider = computed(() => {
  const map = new Map()
  for (const m of activeModelList.value) {
    const key = providerKeyFromModelId(m.id)
    if (!map.has(key)) map.set(key, [])
    map.get(key).push(m)
  }
  return map
})

function providerProfileOf(key) {
  return profilesByProvider.value.get(key) || null
}

function modelsOfProvider(key) {
  return modelsByProvider.value.get(key) || EMPTY_MODEL_LIST
}

function isProviderExpanded(key) {
  if (currentProviderKey.value !== 'all') return true
  return expandedProviderKey.value === key
}

function toggleProviderCard(key) {
  panelErrors.value = { ...panelErrors.value, [key]: '' }
  if (currentProviderKey.value !== 'all') {
    activeView.value = 'provider:all'
    expandedProviderKey.value = ''
    return
  }
  expandedProviderKey.value = expandedProviderKey.value === key ? '' : key
}

function selectProviderTab(key) {
  activeView.value = 'provider:' + key
  expandedProviderKey.value = key
  panelErrors.value = { ...panelErrors.value, [key]: '' }
}

const dialogExistingProfile = computed(() => (providerDialogKey.value ? providerProfileOf(providerDialogKey.value) : null))
const dialogExistingModels = computed(() => (providerDialogKey.value ? modelsOfProvider(providerDialogKey.value) : []))

function openAddProviderDialog() {
  if (busy.value) return
  dialogError.value = ''
  providerDialogKey.value = ''
  providerDialogOpen.value = true
}

function syncEditorFromActive() {
  if (!active.value?.document) {
    editor.value = null
    editorBaseline.value = ''
    return
  }
  editor.value = JSON.parse(JSON.stringify(active.value.document))
  editorBaseline.value = JSON.stringify(editor.value)
  fallbackToAdd.value = ''
}

const policyDirty = computed(() => !!editor.value && JSON.stringify(editor.value) !== editorBaseline.value)

const { changed: modelChanged } = useResourceChanges({
  resourceType: 'LLM_CONFIGURATION',
  domains: ['MODEL_CONFIG'],
  isEditing: () => busy.value || policyDirty.value,
  refresh
})

async function refreshModelLatest() {
  if (busy.value) return
  await refresh()
  if (available.value) modelChanged.value = false
}

// Only in-memory request receipts; never store credentials in browser storage.
const pending = new Map()

async function command(path, payload) {
  if (!available.value) throw Error('模型配置尚未核对')
  const bytes = new TextEncoder().encode(JSON.stringify([path, payload]))
  const hash = Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256', bytes)), n => n.toString(16).padStart(2, '0')).join('')
  if (!pending.has(hash)) pending.set(hash, crypto.randomUUID())
  return (
    await request.post('/api/agent/model-config' + path, { ...payload, requestId: pending.get(hash) }, {
      headers: { 'X-Model-Action': 'update' },
      timeout: 25000
    })
  ).data
}

async function readLiveCatalog() {
  try {
    const res = await request.get('/agui/models')
    if (Array.isArray(res.data?.models)) liveCatalogModels.value = res.data.models
  } catch {
    // Live catalog health is supplementary; never blocks configuration view.
  }
}

async function readActiveConfig() {
  try {
    const data = readModelConfiguration((await request.get('/api/agent/model-config')).data)
    allowedFallbackModels.value = data.allowedFallbackModels ?? null
    activeRevision.value = data.activeRevision
    active.value = data.versions.find(v => v.revision === data.activeRevision) || data.versions[0] || null
    available.value = Boolean(active.value)
    syncEditorFromActive()
  } catch (err) {
    available.value = false
    throw err
  }
}

async function refresh() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    await Promise.all([readActiveConfig(), readLiveCatalog()])
  } catch (e) {
    error.value = e.response?.data?.message || '模型管理暂不可用，请核对主管权限与服务状态'
  } finally {
    busy.value = false
  }
}

async function persistConfiguration(nextDoc, apiKeys, successMessage) {
  const saved = await command('/drafts', {
    baseRevision: activeRevision.value,
    document: nextDoc,
    apiKeys
  })
  const rev = saved.revision
  try {
    await command(`/${rev}/validate`, {})
  } catch (valErr) {
    const msg = valErr.response?.data?.message || ''
    if (valErr.response?.status === 409 && msg.includes('JSON')) {
      const probeRes = await command(`/${rev}/json-probe`, { modelId: nextDoc.memoryModel })
      if (probeRes?.status !== 'PASSED') {
        throw new Error('记忆提炼模型的结构化格式检查未通过，请核对对应 API 密钥或更换记忆提炼模型')
      }
      await command(`/${rev}/validate`, {})
    } else {
      throw valErr
    }
  }
  await command(`/${rev}/publish`, {})
  pending.clear()
  await Promise.all([readActiveConfig(), readLiveCatalog()])
  notice.value = successMessage
}

function buildUpdatedDocForProvider(providerKey, profile, models, requestedDefaultModel = '') {
  const nextDoc = JSON.parse(JSON.stringify(editor.value))
  if (!Array.isArray(nextDoc.providers)) nextDoc.providers = []
  const pIdx = nextDoc.providers.findIndex(item => item.key === providerKey)
  if (pIdx >= 0) nextDoc.providers.splice(pIdx, 1, profile)
  else nextDoc.providers.push(profile)

  const otherModels = nextDoc.models.filter(m => providerKeyFromModelId(m.id) !== providerKey)
  nextDoc.models = [...otherModels, ...models]
  if (!nextDoc.models.length) {
    throw new Error('请至少保留一个模型')
  }
  const validEnabledIds = new Set(nextDoc.models.filter(m => m.enabled).map(m => m.id))
  if (!validEnabledIds.size) {
    throw new Error('请至少保持一个模型处于启用状态')
  }
  nextDoc.fallbackModels = (nextDoc.fallbackModels || []).filter(id => validEnabledIds.has(id))
  if (requestedDefaultModel && validEnabledIds.has(requestedDefaultModel)) {
    nextDoc.defaultModel = requestedDefaultModel
  } else if (!validEnabledIds.has(nextDoc.defaultModel)) {
    nextDoc.defaultModel = nextDoc.models.find(m => m.enabled).id
  }
  return nextDoc
}

async function onInlineProviderSave({ providerKey, profile, apiKey, models, defaultModel }) {
  if (busy.value || savingProviderKey.value || !editor.value) return
  savingProviderKey.value = providerKey
  busy.value = true
  panelErrors.value = { ...panelErrors.value, [providerKey]: '' }
  error.value = ''
  notice.value = ''
  try {
    const nextDoc = buildUpdatedDocForProvider(providerKey, profile, models, defaultModel)
    const apiKeys = apiKey ? { [providerKey]: apiKey } : {}
    await persistConfiguration(nextDoc, apiKeys, `「${profile.name}」配置已保存并立即生效`)
    if (currentProviderKey.value === 'all') {
      expandedProviderKey.value = ''
    }
  } catch (e) {
    panelErrors.value = {
      ...panelErrors.value,
      [providerKey]: e.response?.data?.message || e.message || '保存失败，请核对配置后重试'
    }
  } finally {
    savingProviderKey.value = ''
    busy.value = false
  }
}

function onInlineProviderCancel(providerKey) {
  panelErrors.value = { ...panelErrors.value, [providerKey]: '' }
  if (currentProviderKey.value === 'all') {
    expandedProviderKey.value = ''
  }
}

async function onProviderDialogSave({ providerKey, profile, apiKey, models }) {
  if (busy.value || dialogSaving.value || !editor.value) return
  dialogSaving.value = true
  busy.value = true
  dialogError.value = ''
  error.value = ''
  notice.value = ''
  try {
    const nextDoc = buildUpdatedDocForProvider(providerKey, profile, models)
    const apiKeys = apiKey ? { [providerKey]: apiKey } : {}
    await persistConfiguration(nextDoc, apiKeys, `「${profile.name}」已添加并保存生效`)
    providerDialogOpen.value = false
    activeView.value = 'provider:' + providerKey
    expandedProviderKey.value = providerKey
  } catch (e) {
    dialogError.value = e.response?.data?.message || e.message || '保存失败，请核对配置后重试'
  } finally {
    dialogSaving.value = false
    busy.value = false
  }
}

async function removeCustomProvider(providerKey) {
  if (busy.value || isBuiltInProvider(providerKey) || !editor.value) return
  const label = resolveProviderMeta(providerKey).label
  try {
    await ElMessageBox.confirm(
      `确认删除供应商「${label}」及其全部模型？删除后将立即生效。`,
      '删除供应商',
      { type: 'warning', confirmButtonText: '确认删除', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  const nextDoc = JSON.parse(JSON.stringify(editor.value))
  const remaining = nextDoc.models.filter(m => providerKeyFromModelId(m.id) !== providerKey)
  if (!remaining.length) {
    error.value = '不能删除最后一个可用模型，请先保留其他供应商模型'
    return
  }
  nextDoc.models = remaining
  nextDoc.providers = (nextDoc.providers || []).filter(p => p.key !== providerKey)
  const remainingIds = new Set(remaining.map(m => m.id))
  nextDoc.fallbackModels = (nextDoc.fallbackModels || []).filter(id => remainingIds.has(id))
  if (!remainingIds.has(nextDoc.defaultModel)) {
    const firstEnabled = remaining.find(m => m.enabled) || remaining[0]
    nextDoc.defaultModel = firstEnabled.id
  }

  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    await persistConfiguration(nextDoc, {}, `已删除供应商「${label}」`)
    activeView.value = 'provider:all'
    expandedProviderKey.value = ''
  } catch (e) {
    error.value = e.response?.data?.message || e.message || '删除供应商失败，请重试'
  } finally {
    busy.value = false
  }
}

async function revoke(provider) {
  const revision = activeRevision.value
  if (busy.value) return
  try {
    await ElMessageBox.confirm(
      `撤销${resolveProviderMeta(provider).label}当前 API 密钥？撤销后该供应商模型将不可调用，可随时重新填入恢复。`,
      '撤销 API 密钥',
      { type: 'warning', confirmButtonText: '确认撤销', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    await command(`/credentials/${provider}/revoke`, { revision })
    pending.clear()
    await Promise.all([readActiveConfig(), readLiveCatalog()])
    notice.value = `${resolveProviderMeta(provider).label} 的 API 密钥已撤销`
  } catch (e) {
    error.value = e.response?.data?.message || '撤销密钥失败，请刷新后重试'
  } finally {
    busy.value = false
  }
}

const memoryCandidates = computed(() => {
  const candidates = enabled.value.filter(m => /^(dashscope|deepseek|gemini):/.test(m.id))
  const inherited = active.value?.document.memoryModel
  if (inherited && !editor.value?.models.some(m => m.id === inherited)) return [{ id: inherited }, ...candidates]
  return candidates
})

const availableFallbacks = computed(() =>
  enabled.value.filter(
    m =>
      !editor.value.fallbackModels.includes(m.id) &&
      (!allowedFallbackModels.value || allowedFallbackModels.value.includes(m.id))
  )
)

function addFallback(id) {
  if (availableFallbacks.value.some(model => model.id === id)) editor.value.fallbackModels.push(id)
  fallbackToAdd.value = ''
}

function moveFallback(index, offset) {
  const list = editor.value.fallbackModels
  ;[list[index], list[index + offset]] = [list[index + offset], list[index]]
}

function resetPolicyEditor() {
  syncEditorFromActive()
  error.value = ''
}

async function savePolicyChanges() {
  if (busy.value || !editor.value || !policyDirty.value) return
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    const nextDoc = JSON.parse(JSON.stringify(editor.value))
    await persistConfiguration(nextDoc, {}, '默认与备用策略已保存并生效')
  } catch (e) {
    error.value = e.response?.data?.message || e.message || '保存策略失败，请核对后重试'
  } finally {
    busy.value = false
  }
}

onBeforeRouteLeave(async () => {
  if (busy.value) {
    notice.value = '正在保存配置，请稍候片刻再离开本页'
    return false
  }
  if (!policyDirty.value) return true
  try {
    await ElMessageBox.confirm('当前策略修改尚未保存，离开将放弃修改。', '离开未保存的配置', {
      type: 'warning',
      confirmButtonText: '放弃修改',
      cancelButtonText: '继续编辑'
    })
    return true
  } catch {
    return false
  }
})

onMounted(refresh)
onBeforeUnmount(() => {
  stopRailResize()
  hubShellObserver?.disconnect()
  hubShellObserver = null
  onProviderDragEnd()
  pending.clear()
})
</script>

<style scoped>
.model-config-page {
  width: 100%;
  max-width: 1240px;
  margin: 0 auto;
}
.cc-top-alert {
  margin-bottom: 14px;
}
.cc-nav-ellipsis {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.cc-muted {
  color: var(--cc-ink-muted);
  font-size: 12.5px;
  margin: 0;
}
.cc-toolbar-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 16px;
}
.cc-hub-section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  padding-right: 4px;
}
.cc-rail-add-btn {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  border: 1px solid var(--cc-border-strong);
  background: #ffffff;
  color: var(--cc-ink-secondary);
  font-size: 11.5px;
  font-weight: 600;
  padding: 2px 7px;
  border-radius: 6px;
  cursor: pointer;
}
.cc-rail-add-btn:hover:not(:disabled) {
  border-color: #18181b;
  color: #18181b;
}
.dsh-btn-ink-sm {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  min-height: 34px;
  padding: 0 14px;
  border: 1px solid #18181b;
  border-radius: 8px;
  background: #18181b;
  color: #ffffff;
  font: inherit;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
}
.dsh-btn-ink-sm:hover:not(:disabled) {
  background: #27272a;
}
.dsh-btn-ink-sm:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
.dsh-provider-stack {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.cc-select-wide {
  width: min(320px, 70vw);
}
.cc-fallback-panel {
  align-items: stretch;
}
.cc-fallback-inner {
  width: 100%;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.cc-fallback-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.cc-fallback-list li {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 12px;
  border: 1px solid var(--cc-border);
  border-radius: var(--cc-radius-sm);
  background: var(--cc-subtle-bg);
}
.cc-fallback-index {
  display: inline-grid;
  place-items: center;
  width: 22px;
  height: 22px;
  border-radius: 6px;
  background: var(--cc-orange-soft);
  color: #c2410c;
  font-size: 12px;
  font-weight: 700;
  flex-shrink: 0;
}
.cc-fallback-id {
  flex: 1;
  min-width: 0;
  font-size: 13px;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  overflow-wrap: anywhere;
}
.cc-fallback-btns {
  display: inline-flex;
  align-items: center;
  gap: 2px;
}
.cc-fallback-add {
  padding-top: 4px;
}
.cc-empty-box {
  padding: 36px 20px;
  text-align: center;
  border: 1px dashed var(--cc-border);
  border-radius: var(--cc-radius-md);
  color: var(--cc-ink-muted);
}
.cc-empty-box p {
  margin: 0;
}
.dsh-policy-footer {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 10px;
  padding-top: 4px;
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
}
</style>
