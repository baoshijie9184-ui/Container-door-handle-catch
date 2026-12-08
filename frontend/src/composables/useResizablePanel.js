import { computed, onBeforeUnmount, ref, watch } from 'vue'
import {
  clampSidebarWidth,
  maxSidebarWidth,
  readStoredSidebarWidth,
  saveStoredSidebarWidth
} from '@/utils/sidebarWidth.js'

/**
 * Shared pointer + keyboard + double-click horizontal resize controller for sidebar navigation rails.
 */
export function useResizablePanel({
  storageKey,
  defaultWidth = 240,
  minWidth = 180,
  maxLimit = 420,
  minMainWidth = 360,
  collapseThreshold = null,
  collapsedWidth = 40,
  collapsedRef = null,
  fallbackContainerWidth = 1080
}) {
  const containerEl = ref(null)
  const containerWidth = ref(fallbackContainerWidth)
  const rawWidth = ref(
    readStoredSidebarWidth(
      typeof window !== 'undefined' ? window.localStorage : null,
      storageKey,
      defaultWidth
    )
  )
  const isResizing = ref(false)
  let activePointerId = null
  let observer = null

  const clamp = width =>
    clampSidebarWidth(width, containerWidth.value, {
      defaultWidth,
      minWidth,
      maxLimit,
      minMainWidth
    })

  const effectiveWidth = computed(() => clamp(rawWidth.value))
  const activeWidth = computed(() =>
    collapsedRef?.value ? collapsedWidth : effectiveWidth.value
  )
  const bounds = computed(() => ({
    min: minWidth,
    max: maxSidebarWidth(containerWidth.value, { minWidth, maxLimit, minMainWidth })
  }))

  function syncContainerWidth() {
    const rect = containerEl.value?.getBoundingClientRect?.()
    if (rect && rect.width > 0) containerWidth.value = Math.round(rect.width)
  }

  watch(containerEl, el => {
    observer?.disconnect()
    observer = null
    if (!el) return
    syncContainerWidth()
    if (typeof ResizeObserver !== 'undefined') {
      observer = new ResizeObserver(() => syncContainerWidth())
      observer.observe(el)
    }
  })

  function onPointerMove(event) {
    if (!isResizing.value) return
    if (activePointerId !== null && event.pointerId !== activePointerId) return
    const left = containerEl.value?.getBoundingClientRect?.().left || 0
    const offset = event.clientX - left
    if (collapsedRef && typeof collapseThreshold === 'number' && offset < collapseThreshold) {
      collapsedRef.value = true
      return
    }
    if (collapsedRef) collapsedRef.value = false
    rawWidth.value = clamp(offset)
  }

  function stopResize() {
    if (!isResizing.value) return
    isResizing.value = false
    activePointerId = null
    document.body.style.cursor = ''
    document.body.style.userSelect = ''
    window.removeEventListener('pointermove', onPointerMove)
    window.removeEventListener('pointerup', stopResize)
    window.removeEventListener('pointercancel', stopResize)
    if (!collapsedRef?.value) {
      saveStoredSidebarWidth(
        typeof window !== 'undefined' ? window.localStorage : null,
        storageKey,
        effectiveWidth.value
      )
    }
  }

  function startResize(event) {
    if (event.pointerType === 'mouse' && event.button !== 0) return
    syncContainerWidth()
    event.preventDefault()
    event.currentTarget?.focus?.({ preventScroll: true })
    isResizing.value = true
    activePointerId = event.pointerId ?? null
    document.body.style.cursor = 'col-resize'
    document.body.style.userSelect = 'none'
    window.addEventListener('pointermove', onPointerMove)
    window.addEventListener('pointerup', stopResize)
    window.addEventListener('pointercancel', stopResize)
  }

  function resetWidth() {
    if (collapsedRef) collapsedRef.value = false
    rawWidth.value = defaultWidth
    saveStoredSidebarWidth(
      typeof window !== 'undefined' ? window.localStorage : null,
      storageKey,
      defaultWidth
    )
  }

  function handleKeydown(event) {
    if (event.altKey || event.ctrlKey || event.metaKey) return
    if (event.key === 'Enter' || event.key === '0') {
      event.preventDefault()
      resetWidth()
      return
    }
    if (!['ArrowLeft', 'ArrowRight', 'Home', 'End'].includes(event.key)) return
    event.preventDefault()
    const step = event.shiftKey ? 48 : 16
    const { min, max } = bounds.value
    if (collapsedRef?.value && event.key === 'ArrowRight') {
      collapsedRef.value = false
      rawWidth.value = min
    } else if (event.key === 'Home') {
      if (collapsedRef) collapsedRef.value = false
      rawWidth.value = min
    } else if (event.key === 'End') {
      if (collapsedRef) collapsedRef.value = false
      rawWidth.value = max
    } else {
      if (collapsedRef) collapsedRef.value = false
      rawWidth.value = clamp(effectiveWidth.value + (event.key === 'ArrowRight' ? step : -step))
    }
    saveStoredSidebarWidth(
      typeof window !== 'undefined' ? window.localStorage : null,
      storageKey,
      rawWidth.value
    )
  }

  onBeforeUnmount(() => {
    stopResize()
    observer?.disconnect()
    observer = null
  })

  return {
    containerEl,
    effectiveWidth,
    activeWidth,
    bounds,
    isResizing,
    startResize,
    stopResize,
    resetWidth,
    handleKeydown
  }
}
