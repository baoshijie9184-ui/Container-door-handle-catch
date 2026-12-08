import { computed, ref, toValue, watch } from 'vue'
import { useDefaultPageSize } from '@/composables/useDefaultPageSize'
import { DEFAULT_PAGE_SIZES, clampPage, normalizePage, normalizePageSize } from '@/utils/pagination'

export function useClientPagination(source, options = {}) {
  const { defaultPageSize } = useDefaultPageSize()
  const allowedSizes = Array.isArray(options.pageSizes) && options.pageSizes.length
    ? options.pageSizes
    : DEFAULT_PAGE_SIZES

  const resolveInitialSize = () => normalizePageSize(
    options.initialSize ?? defaultPageSize.value,
    allowedSizes,
    normalizePageSize(defaultPageSize.value, allowedSizes)
  )

  const page = ref(1)
  const pageSize = ref(resolveInitialSize())
  const userOverrodeSize = ref(false)

  const list = computed(() => {
    const value = toValue(source)
    return Array.isArray(value) ? value : []
  })

  const total = computed(() => list.value.length)

  const items = computed(() => {
    const safePage = clampPage(page.value, total.value, pageSize.value)
    const start = (safePage - 1) * pageSize.value
    return list.value.slice(start, start + pageSize.value)
  })

  watch([total, pageSize], ([nextTotal, nextSize]) => {
    const clamped = clampPage(page.value, nextTotal, nextSize)
    if (clamped !== page.value) page.value = clamped
  })

  watch(defaultPageSize, nextDefault => {
    if (userOverrodeSize.value || options.initialSize != null) return
    const nextSize = normalizePageSize(nextDefault, allowedSizes, pageSize.value)
    if (nextSize !== pageSize.value) {
      pageSize.value = nextSize
      page.value = 1
    }
  })

  function setPage(nextPage) {
    page.value = clampPage(normalizePage(nextPage, 1), total.value, pageSize.value)
  }

  function setPageSize(nextSize) {
    const normalized = normalizePageSize(nextSize, allowedSizes, pageSize.value)
    userOverrodeSize.value = true
    pageSize.value = normalized
    page.value = 1
  }

  function resetPage() {
    page.value = 1
  }

  return {
    page,
    pageSize,
    total,
    items,
    setPage,
    setPageSize,
    resetPage
  }
}
