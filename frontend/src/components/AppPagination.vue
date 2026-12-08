<template>
  <div class="app-pagination" :class="{ 'is-compact': compact, 'is-flush': flush }">
    <span class="app-pagination-summary" aria-live="polite">{{ summaryText }}</span>
    <div v-if="showPager" class="app-pagination-controls">
      <el-pagination
        background
        :small="compact"
        :current-page="safePage"
        :page-size="safeSize"
        :page-sizes="resolvedSizes"
        :pager-count="compact || isNarrow ? 5 : 7"
        :total="safeTotal"
        :disabled="disabled || loading"
        :layout="resolvedLayout"
        @current-change="handleCurrentChange"
        @size-change="handleSizeChange"
      />
      <template v-if="showDefaultControls">
        <button
          v-if="canSetCurrentAsDefault"
          type="button"
          class="app-pagination-default-btn is-promote"
          :disabled="disabled || loading"
          :title="`将当前 ${safeSize} ${unit}/页 设为全站默认（当前默认 ${defaultPageSize} ${unit}/页）`"
          @click="promoteCurrentSize"
        >
          设为默认
        </button>
        <el-popover
          v-model:visible="defaultPopoverOpen"
          trigger="click"
          placement="top-end"
          :width="248"
          popper-class="app-pagination-default-popover"
        >
          <template #reference>
            <button
              type="button"
              class="app-pagination-default-btn"
              :class="{ 'is-custom': isCustomDefault }"
              :disabled="disabled || loading"
              :title="`设置全站默认每页条数（当前默认 ${defaultPageSize} ${unit}/页）`"
              :aria-label="`默认每页 ${defaultPageSize} ${unit}，点击修改默认条数`"
            >
              <AppIcon name="Setting" :size="13" />
              <span>默认 {{ defaultPageSize }} {{ unit }}</span>
            </button>
          </template>
          <div class="default-size-panel">
            <div class="default-size-head">
              <strong>默认每页条数</strong>
              <button
                v-if="isCustomDefault"
                type="button"
                class="default-size-reset"
                @click="chooseDefaultSize(systemDefaultPageSize)"
              >
                恢复默认 ({{ systemDefaultPageSize }})
              </button>
              <span v-else class="default-size-badge">系统默认</span>
            </div>
            <div class="default-size-grid" role="radiogroup" aria-label="默认每页条数选项">
              <button
                v-for="option in pageSizeOptions"
                :key="option"
                type="button"
                role="radio"
                class="default-size-option"
                :class="{ 'is-active': defaultPageSize === option, 'is-system-default': option === systemDefaultPageSize }"
                :aria-checked="defaultPageSize === option"
                @click="chooseDefaultSize(option)"
              >
                <span>{{ option }} {{ unit }}/页</span>
                <small v-if="option === systemDefaultPageSize">系统默认</small>
              </button>
            </div>
            <p class="default-size-tip">保存后自动应用于所有新打开的列表页，并立即更新当前列表。</p>
          </div>
        </el-popover>
      </template>
    </div>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import AppIcon from '@/components/AppIcon.vue'
import { useDefaultPageSize } from '@/composables/useDefaultPageSize'
import { DEFAULT_PAGE_SIZES, normalizePage, pageRangeSummary, scrollListToTop } from '@/utils/pagination'

const props = defineProps({
  currentPage: { type: Number, default: 1 },
  pageSize: { type: Number, default: undefined },
  total: { type: Number, default: null },
  pageSizes: { type: Array, default: () => [...DEFAULT_PAGE_SIZES] },
  disabled: { type: Boolean, default: false },
  loading: { type: Boolean, default: false },
  error: { type: [String, Boolean], default: '' },
  unit: { type: String, default: '条' },
  compact: { type: Boolean, default: false },
  flush: { type: Boolean, default: false },
  showSizes: { type: Boolean, default: true },
  showJumper: { type: Boolean, default: true },
  showDefaultSetting: { type: Boolean, default: true },
  scrollToTop: { type: Boolean, default: true },
  scrollTarget: { type: [String, Object], default: '#main-content' }
})

const emit = defineEmits(['update:currentPage', 'update:pageSize', 'current-change', 'size-change'])

const {
  defaultPageSize,
  systemDefaultPageSize,
  pageSizeOptions,
  isCustomDefault,
  setDefaultPageSize
} = useDefaultPageSize()

const defaultPopoverOpen = ref(false)
const isNarrow = ref(typeof window !== 'undefined' ? window.innerWidth <= 640 : false)
function updateViewport() {
  if (typeof window !== 'undefined') isNarrow.value = window.innerWidth <= 640
}
onMounted(() => {
  updateViewport()
  window.addEventListener('resize', updateViewport)
})
onBeforeUnmount(() => {
  window.removeEventListener('resize', updateViewport)
})

const safePage = computed(() => normalizePage(props.currentPage, 1))
const safeSize = computed(() => normalizePage(props.pageSize, defaultPageSize.value))
const safeTotal = computed(() => (props.total !== null && props.total !== undefined && Number.isFinite(Number(props.total)) && Number(props.total) >= 0) ? Math.trunc(Number(props.total)) : 0)
const resolvedSizes = computed(() => {
  const base = Array.isArray(props.pageSizes) && props.pageSizes.length ? props.pageSizes : [...DEFAULT_PAGE_SIZES]
  return base.includes(safeSize.value) ? base : [...base, safeSize.value].sort((a, b) => a - b)
})
const showPager = computed(() => props.total !== null && (safeTotal.value > 0 || safePage.value > 1))
const showDefaultControls = computed(() => props.showDefaultSetting && props.showSizes && !props.compact && !isNarrow.value)
const canSetCurrentAsDefault = computed(() => safeSize.value !== defaultPageSize.value && pageSizeOptions.includes(safeSize.value))
const summaryText = computed(() => {
  if (props.loading && props.total === null) return '正在读取…'
  if (props.error && props.total === null) return '条数待核对'
  return pageRangeSummary(safePage.value, safeSize.value, props.total, props.unit) || '正在读取…'
})
const resolvedLayout = computed(() => {
  const parts = []
  if (props.showSizes && !isNarrow.value) parts.push('sizes')
  parts.push('prev', 'pager', 'next')
  if (props.showJumper && !props.compact && !isNarrow.value) parts.push('jumper')
  return parts.join(', ')
})

function maybeScroll() {
  if (props.scrollToTop) scrollListToTop(props.scrollTarget)
}

function handleCurrentChange(nextPage) {
  const page = normalizePage(nextPage, safePage.value)
  if (page === safePage.value) return
  emit('update:currentPage', page)
  emit('current-change', page)
  maybeScroll()
}

function handleSizeChange(nextSize) {
  const size = normalizePage(nextSize, safeSize.value)
  if (size === safeSize.value) return
  emit('update:pageSize', size)
  emit('size-change', size)
  maybeScroll()
}

function promoteCurrentSize() {
  const saved = setDefaultPageSize(safeSize.value)
  ElMessage.success(`已将默认每页条数设为 ${saved} ${props.unit}/页`)
}

function chooseDefaultSize(option) {
  const prevDefault = defaultPageSize.value
  const prevSize = safeSize.value
  const saved = setDefaultPageSize(option)
  defaultPopoverOpen.value = false
  ElMessage.success(
    saved === systemDefaultPageSize
      ? `已恢复默认每页 ${saved} ${props.unit}/页`
      : `已将默认每页条数设为 ${saved} ${props.unit}/页`
  )
  if (prevSize !== saved && prevSize !== prevDefault) {
    emit('update:pageSize', saved)
    emit('size-change', saved)
    maybeScroll()
  }
}
</script>

<style scoped>
.app-pagination {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 16px;
  padding: 12px 16px;
  border-top: 1px solid var(--app-border);
  background: var(--app-surface);
}
.app-pagination.is-flush {
  padding: 0;
  border-top: 0;
  background: transparent;
}
.app-pagination.is-compact {
  padding: 10px 0 0;
  gap: 8px 12px;
}
.app-pagination-summary {
  color: var(--app-text-secondary);
  font-size: 14.5px;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.app-pagination-controls {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 10px;
  margin-left: auto;
}
.app-pagination :deep(.el-pagination) {
  flex-wrap: wrap;
  gap: 6px;
}
.app-pagination :deep(.el-pagination__sizes) {
  margin: 0 4px 0 0;
}
.app-pagination :deep(.el-pagination__jump) {
  margin-left: 4px;
  color: var(--app-text-secondary);
  font-size: 14.5px;
}
.app-pagination :deep(.el-pagination__editor.el-input) {
  width: 58px;
}
.app-pagination-default-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 30px;
  padding: 0 10px;
  border: 1px solid var(--app-border);
  border-radius: 7px;
  background: var(--app-surface);
  color: var(--app-text-secondary);
  font: inherit;
  font-size: 13px;
  line-height: 1;
  white-space: nowrap;
  cursor: pointer;
  transition: border-color 150ms ease, background-color 150ms ease, color 150ms ease;
}
.app-pagination-default-btn:hover:not(:disabled) {
  border-color: var(--app-primary);
  color: var(--app-primary);
  background: var(--app-primary-soft, #eff6ff);
}
.app-pagination-default-btn.is-promote {
  border-color: var(--app-primary);
  color: var(--app-primary);
  background: var(--app-primary-soft, #eff6ff);
  font-weight: 500;
}
.app-pagination-default-btn.is-custom {
  border-color: #bfdbfe;
  color: var(--app-primary);
}
.app-pagination-default-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
.app-pagination-default-btn:focus-visible {
  outline: 2px solid var(--app-primary);
  outline-offset: 2px;
}
.default-size-panel {
  display: grid;
  gap: 10px;
}
.default-size-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.default-size-head strong {
  font-size: 14px;
  font-weight: 600;
  color: var(--app-text);
}
.default-size-badge {
  font-size: 12px;
  color: var(--app-text-muted);
}
.default-size-reset {
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--app-primary);
  font: inherit;
  font-size: 12.5px;
  cursor: pointer;
}
.default-size-reset:hover {
  text-decoration: underline;
}
.default-size-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 6px;
}
.default-size-option {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 4px;
  padding: 7px 10px;
  border: 1px solid var(--app-border);
  border-radius: 7px;
  background: var(--app-surface);
  color: var(--app-text);
  font: inherit;
  font-size: 13px;
  font-variant-numeric: tabular-nums;
  cursor: pointer;
  transition: border-color 140ms ease, background-color 140ms ease, color 140ms ease;
}
.default-size-option.is-system-default {
  grid-column: 1 / -1;
}
.default-size-option small {
  font-size: 11px;
  color: var(--app-text-muted);
}
.default-size-option:hover {
  border-color: var(--app-primary);
  color: var(--app-primary);
}
.default-size-option.is-active {
  border-color: var(--app-primary);
  background: var(--app-primary-soft, #eff6ff);
  color: var(--app-primary);
  font-weight: 600;
}
.default-size-option.is-active small {
  color: var(--app-primary);
}
.default-size-tip {
  margin: 0;
  font-size: 12px;
  line-height: 1.5;
  color: var(--app-text-secondary);
}
@media (max-width: 640px) {
  .app-pagination {
    justify-content: center;
    padding: 10px 12px;
  }
  .app-pagination-summary {
    width: 100%;
    text-align: center;
    font-size: 13.5px;
  }
  .app-pagination-controls {
    margin-left: 0;
    justify-content: center;
  }
  .app-pagination :deep(.el-pagination) {
    justify-content: center;
  }
}
</style>
