export const EDGE_HANDLE_STORAGE_KEY = 'doorhandle.assistant.edgeTop'
export const EDGE_PULL_OPEN_THRESHOLD = 24
export const EDGE_DRAG_MOVE_THRESHOLD = 4
export const EDGE_HANDLE_TOP_SAFE = 84
export const EDGE_HANDLE_BOTTOM_SAFE = 96
export const EDGE_HANDLE_DEFAULT_HEIGHT = 112

export function clampEdgeTop(top, viewportHeight, handleHeight = EDGE_HANDLE_DEFAULT_HEIGHT) {
  const vh = Number.isFinite(viewportHeight) && viewportHeight > 0 ? viewportHeight : 800
  const hh = Number.isFinite(handleHeight) && handleHeight > 0 ? handleHeight : EDGE_HANDLE_DEFAULT_HEIGHT
  const minTop = EDGE_HANDLE_TOP_SAFE
  const maxTop = Math.max(minTop, Math.round(vh - hh - EDGE_HANDLE_BOTTOM_SAFE))
  if (!Number.isFinite(top)) {
    return Math.min(maxTop, Math.max(minTop, Math.round((vh - hh) / 2)))
  }
  return Math.min(maxTop, Math.max(minTop, Math.round(top)))
}

export function defaultEdgeTop(viewportHeight, handleHeight = EDGE_HANDLE_DEFAULT_HEIGHT) {
  return clampEdgeTop(NaN, viewportHeight, handleHeight)
}

export function readStoredEdgeTop(storage, viewportHeight, handleHeight = EDGE_HANDLE_DEFAULT_HEIGHT) {
  try {
    const raw = storage?.getItem?.(EDGE_HANDLE_STORAGE_KEY)
    if (raw !== null && raw !== undefined && raw !== '') {
      const parsed = Number(raw)
      if (Number.isFinite(parsed)) {
        return clampEdgeTop(parsed, viewportHeight, handleHeight)
      }
    }
  } catch { /* ignore storage restrictions */ }
  return defaultEdgeTop(viewportHeight, handleHeight)
}

export function saveStoredEdgeTop(storage, top) {
  if (!Number.isFinite(top)) return
  try {
    storage?.setItem?.(EDGE_HANDLE_STORAGE_KEY, String(Math.round(top)))
  } catch { /* ignore storage restrictions */ }
}

export function resolveEdgeDrag({
  startX,
  startY,
  currentX,
  currentY,
  startTop,
  viewportHeight,
  handleHeight = EDGE_HANDLE_DEFAULT_HEIGHT,
  lockedMode = 'idle'
}) {
  const dx = currentX - startX
  const dy = currentY - startY
  let mode = lockedMode
  if (mode === 'idle') {
    if (Math.abs(dx) < EDGE_DRAG_MOVE_THRESHOLD && Math.abs(dy) < EDGE_DRAG_MOVE_THRESHOLD) {
      return { mode: 'idle', pullOffset: 0, shouldOpen: false, top: startTop }
    }
    mode = dx < 0 && Math.abs(dx) >= Math.abs(dy) ? 'pull' : 'move'
  }
  if (mode === 'pull') {
    const pull = Math.max(0, -dx)
    return {
      mode: 'pull',
      pullOffset: Math.min(36, Math.round(pull)),
      shouldOpen: pull >= EDGE_PULL_OPEN_THRESHOLD,
      top: startTop
    }
  }
  return {
    mode: 'move',
    pullOffset: 0,
    shouldOpen: false,
    top: clampEdgeTop(startTop + dy, viewportHeight, handleHeight)
  }
}
