import { computed, readonly, ref } from 'vue'
import {
  DEFAULT_PAGE_SIZE,
  DEFAULT_PAGE_SIZES,
  readDefaultPageSize,
  resetDefaultPageSize as clearStoredDefaultPageSize,
  subscribeDefaultPageSize,
  writeDefaultPageSize
} from '@/utils/pagination'

const sharedDefaultPageSize = ref(readDefaultPageSize())

subscribeDefaultPageSize(nextSize => {
  sharedDefaultPageSize.value = nextSize
})

export function useDefaultPageSize() {
  const defaultPageSize = readonly(sharedDefaultPageSize)
  const isCustomDefault = computed(() => sharedDefaultPageSize.value !== DEFAULT_PAGE_SIZE)

  function setDefaultPageSize(size) {
    const saved = writeDefaultPageSize(size)
    sharedDefaultPageSize.value = saved
    return saved
  }

  function resetDefaultPageSize() {
    const saved = clearStoredDefaultPageSize()
    sharedDefaultPageSize.value = saved
    return saved
  }

  return {
    defaultPageSize,
    systemDefaultPageSize: DEFAULT_PAGE_SIZE,
    pageSizeOptions: DEFAULT_PAGE_SIZES,
    isCustomDefault,
    setDefaultPageSize,
    resetDefaultPageSize
  }
}
