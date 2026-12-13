export const SIDEBAR_STORAGE_KEY = 'doorhandle.sidebar.width'
export const AGENT_RAIL_STORAGE_KEY = 'doorhandle.agentRail.width'
export const AGENT_RAIL_COLLAPSED_STORAGE_KEY = 'doorhandle.agentRail.collapsed'
export const MODEL_CONFIG_RAIL_STORAGE_KEY = 'doorhandle.modelConfigRail.width'
export const MODEL_CONFIG_PROVIDER_ORDER_KEY = 'doorhandle.modelConfig.providerOrder'
export const PLUGINS_SIDEBAR_STORAGE_KEY = 'doorhandle.pluginsSidebar.width'
export const TRACE_HISTORY_STORAGE_KEY = 'doorhandle.traceHistory.width'
export const CHAT_SIDEBAR_STORAGE_KEY = 'doorhandle.chatSidebar.width'

export const SIDEBAR_DEFAULT_WIDTH = 276
export const SIDEBAR_COLLAPSED_WIDTH = 68
export const SIDEBAR_MIN_WIDTH = 196
export const SIDEBAR_MAX_WIDTH = 440
export const SIDEBAR_COLLAPSE_THRESHOLD = 132

export const AGENT_RAIL_DEFAULT_WIDTH = 210
export const AGENT_RAIL_COLLAPSED_WIDTH = 60
export const AGENT_RAIL_MIN_WIDTH = 176
export const AGENT_RAIL_MAX_WIDTH = 340
export const AGENT_RAIL_COLLAPSE_THRESHOLD = 124

export const MODEL_CONFIG_RAIL_DEFAULT_WIDTH = 304
export const MODEL_CONFIG_RAIL_MIN_WIDTH = 240
export const MODEL_CONFIG_RAIL_MAX_WIDTH = 440

export const PLUGINS_SIDEBAR_DEFAULT_WIDTH = 210
export const PLUGINS_SIDEBAR_MIN_WIDTH = 168
export const PLUGINS_SIDEBAR_MAX_WIDTH = 360

export const TRACE_HISTORY_DEFAULT_WIDTH = 236
export const TRACE_HISTORY_MIN_WIDTH = 180
export const TRACE_HISTORY_MAX_WIDTH = 420

export const CHAT_SIDEBAR_DEFAULT_WIDTH = 260
export const CHAT_SIDEBAR_COLLAPSED_WIDTH = 40
export const CHAT_SIDEBAR_MIN_WIDTH = 200
export const CHAT_SIDEBAR_MAX_WIDTH = 420
export const CHAT_SIDEBAR_COLLAPSE_THRESHOLD = 128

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
    minMainWidth: 360
  })
}

export function resolveAgentRailDrag(clientX, viewportWidth) {
  if (typeof clientX !== 'number' || !Number.isFinite(clientX)) {
    return { collapsed: false, width: clampAgentRailWidth(AGENT_RAIL_DEFAULT_WIDTH, viewportWidth) }
  }
  if (clientX < AGENT_RAIL_COLLAPSE_THRESHOLD) {
    return { collapsed: true, width: AGENT_RAIL_COLLAPSED_WIDTH }
  }
  return {
    collapsed: false,
    width: clampAgentRailWidth(clientX, viewportWidth)
  }
}

export function clampModelConfigRailWidth(width, shellWidth) {
  return clampSidebarWidth(width, shellWidth, {
    defaultWidth: MODEL_CONFIG_RAIL_DEFAULT_WIDTH,
    minWidth: MODEL_CONFIG_RAIL_MIN_WIDTH,
    maxLimit: MODEL_CONFIG_RAIL_MAX_WIDTH,
    minMainWidth: 420
  })
}

export function clampPluginsSidebarWidth(width, shellWidth) {
  return clampSidebarWidth(width, shellWidth, {
    defaultWidth: PLUGINS_SIDEBAR_DEFAULT_WIDTH,
    minWidth: PLUGINS_SIDEBAR_MIN_WIDTH,
    maxLimit: PLUGINS_SIDEBAR_MAX_WIDTH,
    minMainWidth: 360
  })
}

export function clampTraceHistoryWidth(width, shellWidth) {
  return clampSidebarWidth(width, shellWidth, {
    defaultWidth: TRACE_HISTORY_DEFAULT_WIDTH,
    minWidth: TRACE_HISTORY_MIN_WIDTH,
    maxLimit: TRACE_HISTORY_MAX_WIDTH,
    minMainWidth: 360
  })
}

export function clampChatSidebarWidth(width, containerWidth) {
  return clampSidebarWidth(width, containerWidth, {
    defaultWidth: CHAT_SIDEBAR_DEFAULT_WIDTH,
    minWidth: CHAT_SIDEBAR_MIN_WIDTH,
    maxLimit: CHAT_SIDEBAR_MAX_WIDTH,
    minMainWidth: 260
  })
}

export function resolveChatSidebarDrag(offsetX, containerWidth) {
  if (typeof offsetX !== 'number' || !Number.isFinite(offsetX)) {
    return { collapsed: false, width: clampChatSidebarWidth(CHAT_SIDEBAR_DEFAULT_WIDTH, containerWidth) }
  }
  if (offsetX < CHAT_SIDEBAR_COLLAPSE_THRESHOLD) {
    return { collapsed: true, width: CHAT_SIDEBAR_COLLAPSED_WIDTH }
  }
  return {
    collapsed: false,
    width: clampChatSidebarWidth(offsetX, containerWidth)
  }
}

export function readStoredBoolean(storage, key, fallback) {
  try {
    const raw = storage?.getItem?.(key)
    if (raw === '1' || raw === 'true') return true
    if (raw === '0' || raw === 'false') return false
    return fallback
  } catch {
    return fallback
  }
}

export function saveStoredBoolean(storage, key, value) {
  try {
    storage?.setItem?.(key, value ? '1' : '0')
  } catch {
    // ignore storage quota/privacy failures
  }
}

export function reorderKeyList(keys, sourceKey, targetKey, position = 'before') {
  if (!Array.isArray(keys) || !sourceKey || !targetKey || sourceKey === targetKey) {
    return Array.isArray(keys) ? [...keys] : []
  }
  const unique = []
  for (const key of keys) {
    if (typeof key === 'string' && key && !unique.includes(key)) unique.push(key)
  }
  const fromIdx = unique.indexOf(sourceKey)
  const toIdx = unique.indexOf(targetKey)
  if (fromIdx < 0 || toIdx < 0) return unique
  const next = unique.filter(k => k !== sourceKey)
  const targetIdx = next.indexOf(targetKey)
  const insertIdx = position === 'after' ? targetIdx + 1 : targetIdx
  next.splice(insertIdx, 0, sourceKey)
  return next
}

export function applyKeyOrder(items, order, keyOf = item => item?.key) {
  if (!Array.isArray(items)) return []
  if (!Array.isArray(order) || !order.length) return [...items]
  const rank = new Map(order.map((key, idx) => [key, idx]))
  return [...items].sort((a, b) => {
    const ka = keyOf(a)
    const kb = keyOf(b)
    const ra = rank.has(ka) ? rank.get(ka) : Number.MAX_SAFE_INTEGER
    const rb = rank.has(kb) ? rank.get(kb) : Number.MAX_SAFE_INTEGER
    return ra - rb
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

function browserPreferenceStore() {
  try {
    return typeof window !== 'undefined' ? window.localStorage : null
  } catch {
    return null
  }
}

export function readModelConfigRailWidth() {
  return readStoredSidebarWidth(
    browserPreferenceStore(),
    MODEL_CONFIG_RAIL_STORAGE_KEY,
    MODEL_CONFIG_RAIL_DEFAULT_WIDTH
  )
}

export function saveModelConfigRailWidth(width) {
  saveStoredSidebarWidth(browserPreferenceStore(), MODEL_CONFIG_RAIL_STORAGE_KEY, width)
}

export function readStoredKeyOrder(storage, key) {
  try {
    const raw = storage?.getItem?.(key)
    if (!raw) return []
    const parsed = JSON.parse(raw)
    return Array.isArray(parsed) ? parsed.filter(item => typeof item === 'string' && item.trim()) : []
  } catch {
    return []
  }
}

export function saveStoredKeyOrder(storage, key, order) {
  try {
    if (Array.isArray(order)) storage?.setItem?.(key, JSON.stringify(order))
  } catch {
    // ignore storage quota/privacy failures
  }
}

export function readModelConfigProviderOrder() {
  return readStoredKeyOrder(browserPreferenceStore(), MODEL_CONFIG_PROVIDER_ORDER_KEY)
}

export function saveModelConfigProviderOrder(order) {
  saveStoredKeyOrder(browserPreferenceStore(), MODEL_CONFIG_PROVIDER_ORDER_KEY, order)
}
