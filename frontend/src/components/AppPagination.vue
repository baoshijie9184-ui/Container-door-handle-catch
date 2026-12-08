<template>
  <div class="app-pagination" :class="{ 'is-compact': compact, 'is-flush': flush }">
    <span class="app-pagination-summary" aria-live="polite">{{ summaryText }}</span>
    <el-pagination
      v-if="showPager"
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
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { DEFAULT_PAGE_SIZES, normalizePage, pageRangeSummary, scrollListToTop } from '@/utils/pagination'

const props = defineProps({
  currentPage: { type: Number, default: 1 },
  pageSize: { type: Number, default: 20 },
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
  scrollToTop: { type: Boolean, default: true },
  scrollTarget: { type: [String, Object], default: '#main-content' }
})

const emit = defineEmits(['update:currentPage', 'update:pageSize', 'current-change', 'size-change'])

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
const safeSize = computed(() => normalizePage(props.pageSize, 20))
const safeTotal = computed(() => (props.total !== null && props.total !== undefined && Number.isFinite(Number(props.total)) && Number(props.total) >= 0) ? Math.trunc(Number(props.total)) : 0)
const resolvedSizes = computed(() => {
  const base = Array.isArray(props.pageSizes) && props.pageSizes.length ? props.pageSizes : [...DEFAULT_PAGE_SIZES]
  return base.includes(safeSize.value) ? base : [...base, safeSize.value].sort((a, b) => a - b)
})
const showPager = computed(() => props.total !== null && (safeTotal.value > 0 || safePage.value > 1))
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
  font-size: 15px;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.app-pagination :deep(.el-pagination) {
  margin-left: auto;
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
@media (max-width: 640px) {
  .app-pagination {
    justify-content: center;
    padding: 10px 12px;
  }
  .app-pagination-summary {
    width: 100%;
    text-align: center;
    font-size: 14px;
  }
  .app-pagination :deep(.el-pagination) {
    margin-left: 0;
    justify-content: center;
  }
}
</style>
