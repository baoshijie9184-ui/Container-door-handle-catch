// Pure provider metadata, grouping, and filtering helpers shared by Vue & React CC-Switch-style surfaces.

export const CC_PROVIDER_ORDER = ['dashscope', 'deepseek', 'openai', 'gemini']

export const CC_PROVIDERS = {
  dashscope: {
    key: 'dashscope',
    label: '阿里云百炼',
    shortLabel: '百炼',
    code: 'BL',
    unit: 'TOKEN',
    protocolHint: 'DashScope 兼容协议',
    color: '#4f46e5',
    bg: '#eef2ff',
    border: '#c7d2fe'
  },
  deepseek: {
    key: 'deepseek',
    label: 'DeepSeek 直连',
    shortLabel: 'DeepSeek',
    code: 'DS',
    unit: 'CNY',
    protocolHint: 'DeepSeek OpenAI 兼容',
    color: '#2563eb',
    bg: '#eff6ff',
    border: '#bfdbfe'
  },
  openai: {
    key: 'openai',
    label: '灵算 Responses',
    shortLabel: 'OpenAI',
    code: 'OA',
    unit: 'USD',
    protocolHint: 'OpenAI Responses API',
    color: '#059669',
    bg: '#ecfdf5',
    border: '#a7f3d0'
  },
  gemini: {
    key: 'gemini',
    label: 'Google Gemini',
    shortLabel: 'Gemini',
    code: 'GM',
    unit: 'USD',
    protocolHint: 'Gemini 原生协议',
    color: '#0284c7',
    bg: '#f0f9ff',
    border: '#bae6fd'
  }
}

export function normalizeProviderKey(raw) {
  if (typeof raw !== 'string') return 'other'
  const lower = raw.trim().toLowerCase()
  if (!lower) return 'other'
  if (lower === 'openai-official' || lower === 'openai' || lower.includes('responses')) return 'openai'
  if (lower === 'dashscope' || lower.includes('百炼') || lower.includes('bailian')) return 'dashscope'
  if (lower === 'deepseek') return 'deepseek'
  if (lower === 'gemini' || lower.includes('google')) return 'gemini'
  return 'other'
}

export function providerKeyFromModelId(modelId) {
  if (typeof modelId !== 'string' || !modelId.trim()) return 'other'
  const idx = modelId.indexOf(':')
  const prefix = idx > 0 ? modelId.slice(0, idx) : modelId
  return normalizeProviderKey(prefix)
}

export function stripProviderPrefix(modelId) {
  if (typeof modelId !== 'string') return ''
  const idx = modelId.indexOf(':')
  return idx > 0 ? modelId.slice(idx + 1) : modelId
}

export function providerMeta(keyOrModelId) {
  const key = CC_PROVIDERS[keyOrModelId] ? keyOrModelId : providerKeyFromModelId(keyOrModelId)
  if (CC_PROVIDERS[key]) return CC_PROVIDERS[key]
  return {
    key: 'other',
    label: '其他接入',
    shortLabel: '其他',
    code: 'AI',
    unit: 'TOKEN',
    protocolHint: '自定义兼容协议',
    color: '#52525b',
    bg: '#f4f4f5',
    border: '#e4e4e7'
  }
}

export function summarizeProviders({ models = [], credentials = {}, fallbackModels = [], defaultModel = '' } = {}) {
  const list = Array.isArray(models) ? models : []
  const fallbacks = Array.isArray(fallbackModels) ? fallbackModels : []
  const byKey = new Map()
  for (const key of CC_PROVIDER_ORDER) {
    byKey.set(key, {
      ...CC_PROVIDERS[key],
      total: 0,
      enabled: 0,
      configured: credentials?.[key] === true,
      hasDefault: false,
      fallbackCount: 0,
      openCircuits: 0,
      models: []
    })
  }
  for (const item of list) {
    const id = typeof item === 'string' ? item : item?.id || item?.modelId || ''
    if (!id) continue
    const key = providerKeyFromModelId(id)
    if (!byKey.has(key)) {
      byKey.set(key, {
        ...providerMeta(key),
        total: 0,
        enabled: 0,
        configured: false,
        hasDefault: false,
        fallbackCount: 0,
        openCircuits: 0,
        models: []
      })
    }
    const bucket = byKey.get(key)
    bucket.total += 1
    const isEnabled = typeof item === 'object' ? (item.enabled !== false && item.configured !== false) : true
    if (isEnabled) bucket.enabled += 1
    if (typeof item === 'object' && item.configured === true) bucket.configured = true
    if (id === defaultModel || (typeof item === 'object' && item.selected === true)) bucket.hasDefault = true
    if (fallbacks.includes(id)) bucket.fallbackCount += 1
    if (typeof item === 'object' && ['OPEN', 'HALF_OPEN', 'PROBE_READY'].includes(item.healthState)) {
      bucket.openCircuits += 1
    }
    bucket.models.push(item)
  }
  return [...byKey.values()]
}

export function filterModelsByProviderAndQuery(models = [], { provider = 'all', query = '', mode = 'all', fallbackModels = [] } = {}) {
  const list = Array.isArray(models) ? models : []
  const needle = typeof query === 'string' ? query.trim().toLowerCase() : ''
  const fallbacks = Array.isArray(fallbackModels) ? fallbackModels : []
  return list.filter(item => {
    const id = typeof item === 'string' ? item : item?.id || item?.modelId || ''
    if (!id) return false
    const key = providerKeyFromModelId(id)
    if (provider && provider !== 'all' && key !== provider) return false
    if (mode === 'routing' && !fallbacks.includes(id)) return false
    if (mode === 'enabled' && typeof item === 'object' && item.enabled === false) return false
    if (!needle) return true
    const meta = providerMeta(key)
    const haystack = [
      id,
      typeof item === 'object' ? item.model : '',
      typeof item === 'object' ? item.provider : '',
      meta.label,
      meta.shortLabel
    ]
      .filter(Boolean)
      .join(' ')
      .toLowerCase()
    return haystack.includes(needle)
  })
}

export function fallbackIndexOf(modelId, fallbackModels = []) {
  if (!Array.isArray(fallbackModels) || !modelId) return -1
  return fallbackModels.indexOf(modelId)
}
