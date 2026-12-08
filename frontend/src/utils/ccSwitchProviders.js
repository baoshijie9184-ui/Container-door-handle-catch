// Pure provider metadata, grouping, and filtering helpers shared by Vue & React CC-Switch-style surfaces.

export const CC_PROVIDER_ORDER = ['dashscope', 'deepseek', 'openai', 'gemini']

export const CC_PROVIDERS = {
  dashscope: {
    key: 'dashscope',
    label: '阿里云百炼（DashScope）',
    shortLabel: '百炼',
    code: '百炼',
    unit: 'TOKEN',
    protocolHint: 'DashScope（百炼兼容协议）',
    color: '#4f46e5',
    bg: '#eef2ff',
    border: '#c7d2fe'
  },
  deepseek: {
    key: 'deepseek',
    label: 'DeepSeek（深度求索直连）',
    shortLabel: 'DeepSeek（深度求索）',
    code: '深度',
    unit: 'CNY',
    protocolHint: 'DeepSeek（深度求索兼容协议）',
    color: '#2563eb',
    bg: '#eff6ff',
    border: '#bfdbfe'
  },
  openai: {
    key: 'openai',
    label: 'OpenAI（灵算响应接口）',
    shortLabel: 'OpenAI（灵算）',
    code: '灵算',
    unit: 'USD',
    protocolHint: 'OpenAI Responses（响应接口协议）',
    color: '#059669',
    bg: '#ecfdf5',
    border: '#a7f3d0'
  },
  gemini: {
    key: 'gemini',
    label: 'Google Gemini（谷歌双子座）',
    shortLabel: 'Gemini（谷歌）',
    code: '谷歌',
    unit: 'USD',
    protocolHint: 'Gemini（谷歌原生协议）',
    color: '#0284c7',
    bg: '#f0f9ff',
    border: '#bae6fd'
  }
}

export const CC_PROTOCOL_LABELS = {
  CHAT_COMPLETIONS: 'CHAT_COMPLETIONS（对话补全接口）',
  RESPONSES: 'RESPONSES（响应接口）',
  GENERATE_CONTENT: 'GENERATE_CONTENT（内容生成接口）',
  STREAMABLE_HTTP: 'STREAMABLE_HTTP（流式 HTTP 传输）',
  STDIO: 'STDIO（标准输入输出传输）'
}

export function protocolLabel(raw) {
  if (typeof raw !== 'string' || !raw.trim()) return ''
  const key = raw.trim().toUpperCase()
  return CC_PROTOCOL_LABELS[key] || raw.trim()
}

export function normalizeProviderKey(raw) {
  if (typeof raw !== 'string') return 'other'
  const lower = raw.trim().toLowerCase()
  if (!lower) return 'other'
  if (lower === 'openai-official' || lower === 'openai' || lower.includes('responses')) return 'openai'
  if (lower === 'dashscope' || lower.includes('百炼') || lower.includes('bailian')) return 'dashscope'
  if (lower === 'deepseek') return 'deepseek'
  if (lower === 'gemini' || lower.includes('google')) return 'gemini'
  if (/^[a-z][a-z0-9_-]{1,23}$/.test(lower)) return lower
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

const CUSTOM_PALETTES = [
  { color: '#2563eb', bg: '#eff6ff', border: '#bfdbfe' },
  { color: '#7c3aed', bg: '#f5f3ff', border: '#ddd6fe' },
  { color: '#0891b2', bg: '#ecfeff', border: '#a5f3fc' },
  { color: '#ea580c', bg: '#fff7ed', border: '#fed7aa' },
  { color: '#059669', bg: '#ecfdf5', border: '#a7f3d0' }
]

const KNOWN_EXTRA_PROVIDERS = {
  kimi: { label: 'Kimi', shortLabel: 'Kimi', code: 'K', color: '#2563eb', bg: '#eff6ff', border: '#bfdbfe' },
  mimo: { label: '小米 MiMo', shortLabel: '小米 MiMo', code: 'Mi', color: '#ea580c', bg: '#fff7ed', border: '#fed7aa' },
  minimax: { label: 'MiniMax（稀宇科技）', shortLabel: 'MiniMax', code: 'MM', color: '#db2777', bg: '#fdf2f8', border: '#fbcfe8' },
  zhipu: { label: '智谱 GLM（BigModel）', shortLabel: '智谱 GLM', code: '智谱', color: '#7c3aed', bg: '#f5f3ff', border: '#ddd6fe' },
  volcengine: { label: '火山方舟（豆包）', shortLabel: '火山豆包', code: '豆包', color: '#0284c7', bg: '#f0f9ff', border: '#bae6fd' },
  siliconflow: { label: '硅基流动（SiliconFlow）', shortLabel: '硅基流动', code: '硅基', color: '#0891b2', bg: '#ecfeff', border: '#a5f3fc' },
  openrouter: { label: 'OpenRouter（聚合网关）', shortLabel: 'OpenRouter', code: 'OR', color: '#ea580c', bg: '#fff7ed', border: '#fed7aa' }
}

function customProviderPalette(key) {
  let hash = 0
  for (let i = 0; i < key.length; i += 1) hash = (hash * 31 + key.charCodeAt(i)) >>> 0
  return CUSTOM_PALETTES[hash % CUSTOM_PALETTES.length]
}

export function providerMeta(keyOrModelId, customProfiles = []) {
  const key = CC_PROVIDERS[keyOrModelId] ? keyOrModelId : providerKeyFromModelId(keyOrModelId)
  const profile = Array.isArray(customProfiles)
    ? customProfiles.find(item => item && item.key === key)
    : null
  if (CC_PROVIDERS[key]) {
    if (!profile) return CC_PROVIDERS[key]
    return {
      ...CC_PROVIDERS[key],
      label: profile.name || CC_PROVIDERS[key].label,
      shortLabel: profile.name ? profile.name.slice(0, 12) : CC_PROVIDERS[key].shortLabel,
      notes: profile.notes || '',
      endpointUrl: profile.endpointUrl || '',
      upstreamFormat: profile.upstreamFormat || ''
    }
  }
  if (profile || (key && key !== 'other')) {
    const basePresetKey = profile?.presetId || key.replace(/-\d+$/, '')
    const known = KNOWN_EXTRA_PROVIDERS[key] || KNOWN_EXTRA_PROVIDERS[basePresetKey] || CC_PROVIDERS[basePresetKey] || null
    const label = profile?.name || known?.label || key
    const palette = known ? { color: known.color, bg: known.bg, border: known.border } : customProviderPalette(key)
    return {
      key,
      label,
      shortLabel: profile?.name ? profile.name.slice(0, 12) : (known?.shortLabel || label.slice(0, 12)),
      code: known?.code || label.slice(0, 2).toUpperCase(),
      unit: 'TOKEN',
      protocolHint: profile?.upstreamFormat || 'OpenAI 兼容协议',
      notes: profile?.notes || '',
      endpointUrl: profile?.endpointUrl || '',
      upstreamFormat: profile?.upstreamFormat || 'OPENAI_CHAT_COMPLETIONS',
      custom: true,
      ...palette
    }
  }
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

export function summarizeProviders({ models = [], credentials = {}, fallbackModels = [], defaultModel = '', providers = [] } = {}) {
  const list = Array.isArray(models) ? models : []
  const fallbacks = Array.isArray(fallbackModels) ? fallbackModels : []
  const profiles = Array.isArray(providers) ? providers : []
  const byKey = new Map()
  for (const key of CC_PROVIDER_ORDER) {
    byKey.set(key, {
      ...providerMeta(key, profiles),
      total: 0,
      enabled: 0,
      configured: credentials?.[key] === true,
      hasDefault: false,
      fallbackCount: 0,
      openCircuits: 0,
      models: []
    })
  }
  for (const profile of profiles) {
    if (!profile?.key || byKey.has(profile.key)) continue
    byKey.set(profile.key, {
      ...providerMeta(profile.key, profiles),
      total: 0,
      enabled: 0,
      configured: credentials?.[profile.key] === true,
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
        ...providerMeta(key, profiles),
        total: 0,
        enabled: 0,
        configured: credentials?.[key] === true,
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

export function filterModelsByProviderAndQuery(models = [], { provider = 'all', query = '', mode = 'all', fallbackModels = [], providers = [] } = {}) {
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
    const meta = providerMeta(key, providers)
    const haystack = [
      id,
      typeof item === 'object' ? item.displayName : '',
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
