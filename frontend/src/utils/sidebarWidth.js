export const SIDEBAR_STORAGE_KEY = 'doorhandle.sidebar.width'
export const AGENT_RAIL_STORAGE_KEY = 'doorhandle.agentRail.width'

export const SIDEBAR_DEFAULT_WIDTH = 276
export const SIDEBAR_COLLAPSED_WIDTH = 68
export const SIDEBAR_MIN_WIDTH = 196
export const SIDEBAR_MAX_WIDTH = 440
export const SIDEBAR_COLLAPSE_THRESHOLD = 132

export const AGENT_RAIL_DEFAULT_WIDTH = 210
export const AGENT_RAIL_MIN_WIDTH = 176
export const AGENT_RAIL_MAX_WIDTH = 340

export function maxSidebarWidth(viewportWidth, {
  minWidth = SIDEBAR_MIN_WIDTH,
  maxLimit = SIDEBAR_MAX_WIDTH,
  minMainWidth = 480
} = {}) {
  const viewport = Number.isFinite(viewportWidth) && viewportWidth > 0 ? viewportWidth : 1280
  return Math.max(minWidth, Math.min(maxLimit, Math.floor(viewport - minMainWidth)))
}

export function clampSidebarWidth(width, viewportWidth, {
  defaultWidth = SIDEBAR_DEFAULT_WIDTH,
  minWidth = SIDEBAR_MIN_WIDTH,
  maxLimit = SIDEBAR_MAX_WIDTH,
  minMainWidth = 480
} = {}) {
  const numeric = typeof width === 'string' && width.trim() !== '' ? Number(width) : width
  if (typeof numeric !== 'number' || !Number.isFinite(numeric)) {
    return clampSidebarWidth(defaultWidth, viewportWidth, {
      defaultWidth: minWidth,
      minWidth,
      maxLimit,
      minMainWidth
    })
  }
  const maxWidth = maxSidebarWidth(viewportWidth, { minWidth, maxLimit, minMainWidth })
  return Math.round(Math.min(maxWidth, Math.max(minWidth, numeric)))
}

export function resolveSidebarDrag(clientX, viewportWidth) {
  if (typeof clientX !== 'number' || !Number.isFinite(clientX)) {
    return { collapsed: false, width: clampSidebarWidth(SIDEBAR_DEFAULT_WIDTH, viewportWidth) }
  }
  if (clientX < SIDEBAR_COLLAPSE_THRESHOLD) {
    return { collapsed: true, width: SIDEBAR_COLLAPSED_WIDTH }
  }
  return {
    collapsed: false,
    width: clampSidebarWidth(clientX, viewportWidth)
  }
}

export function clampAgentRailWidth(width, viewportWidth) {
  return clampSidebarWidth(width, viewportWidth, {
    defaultWidth: AGENT_RAIL_DEFAULT_WIDTH,
    minWidth: AGENT_RAIL_MIN_WIDTH,
    maxLimit: AGENT_RAIL_MAX_WIDTH,
    minMainWidth: 640
  })
}

export function readStoredSidebarWidth(storage, key, fallback) {
  try {
    const raw = storage?.getItem?.(key)
    if (raw == null || raw === '') return fallback
    const parsed = Number.parseInt(raw, 10)
    return Number.isFinite(parsed) ? parsed : fallback
  } catch {
    return fallback
  }
}

export function saveStoredSidebarWidth(storage, key, width) {
  try {
    if (Number.isFinite(width)) storage?.setItem?.(key, String(Math.round(width)))
  } catch {
    // ignore storage quota/privacy failures
  }
}
