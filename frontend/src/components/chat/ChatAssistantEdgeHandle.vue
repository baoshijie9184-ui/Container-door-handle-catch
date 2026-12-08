<template>
  <button
    v-show="!open"
    ref="handleRef"
    type="button"
    class="assistant-edge-handle"
    :class="{ 'is-dragging': dragMode !== 'idle', 'is-pulling': dragMode === 'pull' }"
    :style="handleStyle"
    aria-label="从右侧拉起智能助手"
    :aria-expanded="String(open)"
    title="点击或向左拖拽拉起智能助手（上下拖拽可调整位置）"
    @pointerdown="onPointerDown"
    @click="onClick"
    @keydown.left.prevent="emit('open')"
  >
    <span class="edge-chevron" aria-hidden="true">
      <AppIcon name="ArrowLeft" :size="13" />
    </span>
    <span class="edge-icon" aria-hidden="true">
      <AppIcon name="ChatDotRound" :size="16" />
    </span>
    <span class="edge-label">智能助手</span>
  </button>
</template>

<script setup>
import { computed, nextTick, onMounted, onUnmounted, ref } from 'vue'
import {
  EDGE_HANDLE_DEFAULT_HEIGHT,
  clampEdgeTop,
  readStoredEdgeTop,
  resolveEdgeDrag,
  saveStoredEdgeTop
} from '@/utils/assistantEdgeHandle.js'

defineProps({
  open: { type: Boolean, default: false }
})

const emit = defineEmits(['open'])

const handleRef = ref(null)
const topPos = ref(readStoredEdgeTop(window.localStorage, window.innerHeight))
const pullOffset = ref(0)
const dragMode = ref('idle')

let pointerId = null
let startX = 0
let startY = 0
let startTop = 0
let suppressClick = false

const handleHeight = () => handleRef.value?.getBoundingClientRect?.().height || EDGE_HANDLE_DEFAULT_HEIGHT

const handleStyle = computed(() => ({
  top: `${topPos.value}px`,
  transform: pullOffset.value > 0 ? `translateX(-${pullOffset.value}px)` : undefined
}))

const clampToViewport = () => {
  topPos.value = clampEdgeTop(topPos.value, window.innerHeight, handleHeight())
}

const cleanupListeners = () => {
  window.removeEventListener('pointermove', onPointerMove)
  window.removeEventListener('pointerup', onPointerUp)
  window.removeEventListener('pointercancel', onPointerUp)
}

const onPointerDown = (event) => {
  if (event.pointerType === 'mouse' && event.button !== 0) return
  pointerId = event.pointerId ?? null
  startX = event.clientX
  startY = event.clientY
  startTop = topPos.value
  dragMode.value = 'idle'
  pullOffset.value = 0
  suppressClick = false
  window.addEventListener('pointermove', onPointerMove)
  window.addEventListener('pointerup', onPointerUp)
  window.addEventListener('pointercancel', onPointerUp)
}

const onPointerMove = (event) => {
  if (pointerId !== null && event.pointerId !== pointerId) return
  const result = resolveEdgeDrag({
    startX,
    startY,
    currentX: event.clientX,
    currentY: event.clientY,
    startTop,
    viewportHeight: window.innerHeight,
    handleHeight: handleHeight(),
    lockedMode: dragMode.value
  })
  if (result.mode === 'idle') return
  suppressClick = true
  dragMode.value = result.mode
  if (result.mode === 'pull') {
    pullOffset.value = result.pullOffset
    if (result.shouldOpen) {
      cleanupListeners()
      pointerId = null
      dragMode.value = 'idle'
      pullOffset.value = 0
      emit('open')
    }
    return
  }
  topPos.value = result.top
}

const onPointerUp = (event) => {
  if (pointerId !== null && event.pointerId !== pointerId) return
  const finishedMode = dragMode.value
  cleanupListeners()
  pointerId = null
  dragMode.value = 'idle'
  pullOffset.value = 0
  if (finishedMode === 'move') {
    saveStoredEdgeTop(window.localStorage, topPos.value)
  }
}

const onClick = () => {
  if (suppressClick) {
    suppressClick = false
    return
  }
  emit('open')
}

onMounted(() => {
  window.addEventListener('resize', clampToViewport)
  nextTick(clampToViewport)
})

onUnmounted(() => {
  cleanupListeners()
  window.removeEventListener('resize', clampToViewport)
})
</script>

<style scoped>
.assistant-edge-handle {
  position: fixed;
  right: 0;
  z-index: 1200;
  display: inline-flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 6px;
  padding: 12px 7px 12px 9px;
  border: 1px solid var(--app-border-strong, #cbd5e1);
  border-right: 0;
  border-radius: 12px 0 0 12px;
  background: rgba(255, 255, 255, 0.96);
  color: var(--app-text-secondary, #334155);
  box-shadow: -4px 4px 18px rgba(15, 23, 42, 0.08);
  backdrop-filter: blur(8px);
  cursor: pointer;
  user-select: none;
  touch-action: none;
  transition: padding-right 160ms ease, background-color 160ms ease, border-color 160ms ease, color 160ms ease, box-shadow 160ms ease, transform 160ms ease;
}

.assistant-edge-handle:hover {
  padding-right: 11px;
  border-color: var(--app-primary, #2563eb);
  background: #ffffff;
  color: var(--app-primary, #2563eb);
  box-shadow: -6px 6px 22px rgba(37, 99, 235, 0.14);
}

.assistant-edge-handle:focus-visible {
  outline: 2px solid var(--app-primary, #2563eb);
  outline-offset: 2px;
}

.assistant-edge-handle.is-dragging {
  cursor: grabbing;
  transition: none;
}

.assistant-edge-handle.is-pulling {
  border-color: var(--app-primary, #2563eb);
  background: var(--app-primary-soft, #eff6ff);
  color: var(--app-primary, #2563eb);
}

.edge-chevron {
  display: grid;
  place-items: center;
  color: var(--app-text-muted, #94a3b8);
  transition: transform 160ms ease, color 160ms ease;
}

.assistant-edge-handle:hover .edge-chevron,
.assistant-edge-handle.is-pulling .edge-chevron {
  color: var(--app-primary, #2563eb);
  transform: translateX(-2px);
}

.edge-icon {
  display: grid;
  place-items: center;
  width: 26px;
  height: 26px;
  border-radius: 7px;
  background: var(--app-primary-soft, #eff6ff);
  color: var(--app-primary, #2563eb);
  flex-shrink: 0;
}

.edge-label {
  writing-mode: vertical-rl;
  text-orientation: upright;
  font-size: 12.5px;
  font-weight: 600;
  letter-spacing: 0.14em;
  line-height: 1;
}

@media (max-width: 640px) {
  .assistant-edge-handle {
    padding: 9px 5px 9px 7px;
    gap: 4px;
    border-radius: 10px 0 0 10px;
  }

  .edge-label {
    display: none;
  }
}

@media (prefers-reduced-motion: reduce) {
  .assistant-edge-handle,
  .edge-chevron {
    transition: none;
  }
}
</style>
