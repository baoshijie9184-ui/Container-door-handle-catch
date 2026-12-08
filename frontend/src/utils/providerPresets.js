// CC-Switch inspired provider preset templates & per-model thinking configuration helpers.

export const UPSTREAM_FORMAT_OPTIONS = [
  { value: 'OPENAI_CHAT_COMPLETIONS', label: 'OpenAI Chat Completions（兼容接口）' },
  { value: 'OPENAI_RESPONSES', label: 'OpenAI Responses（原生响应接口）' },
  { value: 'GEMINI_NATIVE', label: 'Google Gemini（原生 GenerateContent）' },
  { value: 'DASHSCOPE_COMPATIBLE', label: '阿里云百炼（DashScope 兼容接口）' }
]

export const AUTH_FIELD_OPTIONS = [
  { value: 'BEARER', label: 'Authorization: Bearer（默认）' },
  { value: 'X_GOOG_API_KEY', label: 'x-goog-api-key（Gemini 原生）' },
  { value: 'X_API_KEY', label: 'x-api-key（自定义网关常用）' }
]

export const THINKING_MODE_OPTIONS = [
  { value: 'AUTO', label: '默认（按模型策略）' },
  { value: 'OFF', label: '关闭思考' },
  { value: 'MINIMAL', label: '极低 (minimal)' },
  { value: 'LOW', label: '低 (low)' },
  { value: 'MEDIUM', label: '中 (medium)' },
  { value: 'HIGH', label: '高 (high)' },
  { value: 'XHIGH', label: '极高 (xhigh)' },
  { value: 'CUSTOM', label: '自定义参数' }
]

export const THINKING_MODE_LABELS = {
  AUTO: '默认',
  OFF: '关闭',
  MINIMAL: '极低',
  LOW: '低',
  MEDIUM: '中',
  HIGH: '高',
  XHIGH: '极高',
  CUSTOM: '自定义'
}

export const CC_PROVIDER_PRESETS = [
  {
    presetId: 'deepseek',
    key: 'deepseek',
    group: 'domestic',
    name: 'DeepSeek（深度求索）',
    shortLabel: 'DeepSeek',
    code: '深度',
    domain: 'platform.deepseek.com',
    websiteUrl: 'https://platform.deepseek.com',
    apiKeyUrl: 'https://platform.deepseek.com/api_keys',
    color: '#2563eb',
    bg: '#eff6ff',
    border: '#bfdbfe',
    upstreamFormat: 'OPENAI_CHAT_COMPLETIONS',
    authField: 'BEARER',
    fullUrl: false,
    regions: [
      { id: 'cn', label: '标准接口', endpointUrl: 'https://api.deepseek.com' },
      { id: 'v1', label: '兼容 v1', endpointUrl: 'https://api.deepseek.com/v1' }
    ],
    endpointUrl: 'https://api.deepseek.com',
    defaultModels: [
      { model: 'deepseek-chat', displayName: 'DeepSeek Chat', thinking: { mode: 'OFF' } },
      { model: 'deepseek-reasoner', displayName: 'DeepSeek Reasoner', thinking: { mode: 'LOW' } }
    ]
  },
  {
    presetId: 'dashscope',
    key: 'dashscope',
    group: 'domestic',
    name: '阿里云百炼（DashScope）',
    shortLabel: '阿里百炼',
    code: '百炼',
    domain: 'bailian.console.aliyun.com',
    websiteUrl: 'https://bailian.console.aliyun.com',
    apiKeyUrl: 'https://bailian.console.aliyun.com/?apiKey=1#/api-key',
    color: '#4f46e5',
    bg: '#eef2ff',
    border: '#c7d2fe',
    upstreamFormat: 'DASHSCOPE_COMPATIBLE',
    authField: 'BEARER',
    fullUrl: false,
    regions: [
      { id: 'cn', label: '国内', endpointUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1' },
      { id: 'intl', label: '国际', endpointUrl: 'https://dashscope-intl.aliyuncs.com/compatible-mode/v1' }
    ],
    endpointUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
    defaultModels: [
      { model: 'qwen-plus', displayName: 'Qwen Plus', thinking: { mode: 'AUTO' } },
      { model: 'qwen3.5-plus', displayName: 'Qwen 3.5 Plus', thinking: { mode: 'OFF' } },
      { model: 'qwen3.8-flash', displayName: 'Qwen 3.8 Flash', thinking: { mode: 'OFF' } }
    ]
  },
  {
    presetId: 'kimi',
    key: 'kimi',
    group: 'domestic',
    name: 'Kimi',
    shortLabel: 'Kimi',
    code: 'K',
    domain: 'platform.kimi.com',
    websiteUrl: 'https://platform.kimi.com',
    apiKeyUrl: 'https://platform.kimi.com/console/api-keys',
    color: '#2563eb',
    bg: '#eff6ff',
    border: '#bfdbfe',
    upstreamFormat: 'OPENAI_CHAT_COMPLETIONS',
    authField: 'BEARER',
    fullUrl: false,
    regions: [
      { id: 'cn', label: '国内', endpointUrl: 'https://api.moonshot.cn/v1' },
      { id: 'global', label: '海外', endpointUrl: 'https://api.moonshot.ai/v1' }
    ],
    endpointUrl: 'https://api.moonshot.cn/v1',
    defaultModels: [
      { model: 'kimi-k2-0905-preview', displayName: 'Kimi K2', thinking: { mode: 'AUTO' } },
      { model: 'kimi-k2-thinking', displayName: 'Kimi K2 Thinking', thinking: { mode: 'LOW' } }
    ]
  },
  {
    presetId: 'mimo',
    key: 'mimo',
    group: 'domestic',
    name: '小米 MiMo',
    shortLabel: '小米 MiMo',
    code: 'Mi',
    domain: 'platform.xiaomimimo.com',
    websiteUrl: 'https://platform.xiaomimimo.com',
    apiKeyUrl: 'https://platform.xiaomimimo.com',
    color: '#ea580c',
    bg: '#fff7ed',
    border: '#fed7aa',
    upstreamFormat: 'OPENAI_CHAT_COMPLETIONS',
    authField: 'BEARER',
    fullUrl: false,
    regions: [
      { id: 'cn', label: '标准接口', endpointUrl: 'https://api.xiaomimimo.com/v1' },
      { id: 'plan-cn', label: '国内 Token Plan', endpointUrl: 'https://token-plan-cn.xiaomimimo.com/v1' },
      { id: 'plan-sgp', label: '海外新加坡', endpointUrl: 'https://token-plan-sgp.xiaomimimo.com/v1' }
    ],
    endpointUrl: 'https://api.xiaomimimo.com/v1',
    defaultModels: [
      { model: 'mimo-v2.6-flash', displayName: 'MiMo V2.6 Flash', thinking: { mode: 'AUTO' } },
      { model: 'mimo-v2.6-pro', displayName: 'MiMo V2.6 Pro', thinking: { mode: 'LOW' } }
    ]
  },
  {
    presetId: 'minimax',
    key: 'minimax',
    group: 'domestic',
    name: 'MiniMax（稀宇科技）',
    shortLabel: 'MiniMax',
    code: 'MM',
    domain: 'platform.minimaxi.com',
    websiteUrl: 'https://platform.minimaxi.com',
    apiKeyUrl: 'https://platform.minimaxi.com/user-center/basic-information/interface-key',
    color: '#db2777',
    bg: '#fdf2f8',
    border: '#fbcfe8',
    upstreamFormat: 'OPENAI_CHAT_COMPLETIONS',
    authField: 'BEARER',
    fullUrl: false,
    regions: [
      { id: 'cn', label: '国内', endpointUrl: 'https://api.minimaxi.com/v1' },
      { id: 'global', label: '海外', endpointUrl: 'https://api.minimax.io/v1' }
    ],
    endpointUrl: 'https://api.minimaxi.com/v1',
    defaultModels: [
      { model: 'MiniMax-M4', displayName: 'MiniMax M4', thinking: { mode: 'LOW' } },
      { model: 'MiniMax-M3.1-Flash', displayName: 'MiniMax M3.1 Flash', thinking: { mode: 'AUTO' } }
    ]
  },
  {
    presetId: 'zhipu',
    key: 'zhipu',
    group: 'domestic',
    name: '智谱 GLM（BigModel）',
    shortLabel: '智谱 GLM',
    code: '智谱',
    domain: 'open.bigmodel.cn',
    websiteUrl: 'https://open.bigmodel.cn',
    apiKeyUrl: 'https://open.bigmodel.cn/usercenter/apikeys',
    color: '#7c3aed',
    bg: '#f5f3ff',
    border: '#ddd6fe',
    upstreamFormat: 'OPENAI_CHAT_COMPLETIONS',
    authField: 'BEARER',
    fullUrl: false,
    regions: [
      { id: 'cn', label: '国内', endpointUrl: 'https://open.bigmodel.cn/api/paas/v4' },
      { id: 'global', label: '海外', endpointUrl: 'https://api.z.ai/api/paas/v4' }
    ],
    endpointUrl: 'https://open.bigmodel.cn/api/paas/v4',
    defaultModels: [
      { model: 'glm-4.5', displayName: 'GLM-4.5', thinking: { mode: 'CUSTOM', paramName: 'thinking.type', paramValue: 'disabled' } },
      { model: 'glm-4.5-air', displayName: 'GLM-4.5 Air', thinking: { mode: 'CUSTOM', paramName: 'thinking.type', paramValue: 'disabled' } }
    ]
  },
  {
    presetId: 'volcengine',
    key: 'volcengine',
    group: 'domestic',
    name: '火山方舟（豆包）',
    shortLabel: '火山豆包',
    code: '豆包',
    domain: 'console.volcengine.com/ark',
    websiteUrl: 'https://console.volcengine.com/ark',
    apiKeyUrl: 'https://console.volcengine.com/ark/region:ark+cn-beijing/apiKey',
    color: '#0284c7',
    bg: '#f0f9ff',
    border: '#bae6fd',
    upstreamFormat: 'OPENAI_CHAT_COMPLETIONS',
    authField: 'BEARER',
    fullUrl: false,
    regions: [
      { id: 'cn', label: '标准接口', endpointUrl: 'https://ark.cn-beijing.volces.com/api/v3' },
      { id: 'coding', label: 'Coding Plan', endpointUrl: 'https://ark.cn-beijing.volces.com/api/coding/v3' }
    ],
    endpointUrl: 'https://ark.cn-beijing.volces.com/api/v3',
    defaultModels: [
      { model: 'doubao-seed-1-6-251015', displayName: '豆包 Seed 1.6', thinking: { mode: 'AUTO' } }
    ]
  },
  {
    presetId: 'siliconflow',
    key: 'siliconflow',
    group: 'domestic',
    name: '硅基流动（SiliconFlow）',
    shortLabel: '硅基流动',
    code: '硅基',
    domain: 'cloud.siliconflow.cn',
    websiteUrl: 'https://cloud.siliconflow.cn',
    apiKeyUrl: 'https://cloud.siliconflow.cn/account/ak',
    color: '#0891b2',
    bg: '#ecfeff',
    border: '#a5f3fc',
    upstreamFormat: 'OPENAI_CHAT_COMPLETIONS',
    authField: 'BEARER',
    fullUrl: false,
    endpointUrl: 'https://api.siliconflow.cn/v1',
    defaultModels: [
      { model: 'deepseek-ai/DeepSeek-V3', displayName: 'DeepSeek-V3', thinking: { mode: 'AUTO' } },
      { model: 'Qwen/Qwen3-32B', displayName: 'Qwen3-32B', thinking: { mode: 'OFF' } }
    ]
  },
  {
    presetId: 'gemini',
    key: 'gemini',
    group: 'global',
    name: 'Google Gemini（谷歌双子座）',
    shortLabel: 'Gemini',
    code: '谷歌',
    domain: 'aistudio.google.com',
    websiteUrl: 'https://aistudio.google.com',
    apiKeyUrl: 'https://aistudio.google.com/apikey',
    color: '#0284c7',
    bg: '#f0f9ff',
    border: '#bae6fd',
    upstreamFormat: 'GEMINI_NATIVE',
    authField: 'X_GOOG_API_KEY',
    fullUrl: false,
    endpointUrl: 'https://generativelanguage.googleapis.com',
    defaultModels: [
      { model: 'gemini-4-neon', displayName: 'Gemini 4 Neon', thinking: { mode: 'LOW', includeThoughts: true } },
      { model: 'gemini-4-hydrogen', displayName: 'Gemini 4 Hydrogen', thinking: { mode: 'LOW', includeThoughts: true } },
      { model: 'gemini-3.5-flash-lite', displayName: 'Gemini 3.5 Flash-Lite', thinking: { mode: 'AUTO' } },
      { model: 'gemini-3.1-flash-lite', displayName: 'Gemini 3.1 Flash-Lite', thinking: { mode: 'AUTO' } }
    ]
  },
  {
    presetId: 'openai',
    key: 'openai',
    group: 'global',
    name: 'OpenAI（灵算响应接口）',
    shortLabel: 'OpenAI',
    code: '灵算',
    domain: 'platform.openai.com',
    websiteUrl: 'https://platform.openai.com',
    apiKeyUrl: 'https://platform.openai.com/api-keys',
    color: '#059669',
    bg: '#ecfdf5',
    border: '#a7f3d0',
    upstreamFormat: 'OPENAI_RESPONSES',
    authField: 'BEARER',
    fullUrl: false,
    endpointUrl: 'https://api.openai.com/v1',
    defaultModels: [
      { model: 'gpt-4o-mini', displayName: 'GPT-4o mini', thinking: { mode: 'AUTO' } },
      { model: 'gpt-6.2-sol', displayName: 'GPT-6.2 Sol', thinking: { mode: 'LOW' } }
    ]
  },
  {
    presetId: 'openrouter',
    key: 'openrouter',
    group: 'global',
    name: 'OpenRouter（聚合网关）',
    shortLabel: 'OpenRouter',
    code: 'OR',
    domain: 'openrouter.ai',
    websiteUrl: 'https://openrouter.ai',
    apiKeyUrl: 'https://openrouter.ai/keys',
    color: '#ea580c',
    bg: '#fff7ed',
    border: '#fed7aa',
    upstreamFormat: 'OPENAI_CHAT_COMPLETIONS',
    authField: 'BEARER',
    fullUrl: false,
    endpointUrl: 'https://openrouter.ai/api/v1',
    defaultModels: [
      { model: 'google/gemini-2.5-pro', displayName: 'Gemini 2.5 Pro', thinking: { mode: 'LOW' } },
      { model: 'anthropic/claude-sonnet-4', displayName: 'Claude Sonnet 4', thinking: { mode: 'LOW' } }
    ]
  },
  {
    presetId: 'custom',
    key: 'custom-provider',
    group: 'custom',
    name: '自定义供应商',
    shortLabel: '自定义',
    code: '自定',
    domain: '自定义 OpenAI / Gemini 兼容端点',
    websiteUrl: '',
    apiKeyUrl: '',
    color: '#52525b',
    bg: '#f4f4f5',
    border: '#e4e4e7',
    upstreamFormat: 'OPENAI_CHAT_COMPLETIONS',
    authField: 'BEARER',
    fullUrl: false,
    endpointUrl: '',
    defaultModels: []
  }
]

export function findPreset(presetIdOrKey) {
  if (!presetIdOrKey) return CC_PROVIDER_PRESETS[CC_PROVIDER_PRESETS.length - 1]
  return CC_PROVIDER_PRESETS.find(p => p.presetId === presetIdOrKey || p.key === presetIdOrKey)
    || CC_PROVIDER_PRESETS[CC_PROVIDER_PRESETS.length - 1]
}

export function customThinkingPlaceholder(upstreamFormat) {
  switch ((upstreamFormat || '').toUpperCase()) {
    case 'GEMINI_NATIVE':
      return { name: 'thinkingLevel 或 thinkingBudget', value: 'LOW / MEDIUM / 1024' }
    case 'OPENAI_RESPONSES':
      return { name: 'reasoning.effort', value: 'low / medium / high' }
    case 'DASHSCOPE_COMPATIBLE':
      return { name: 'enable_thinking 或 thinking_budget', value: 'false / 1024' }
    default:
      return { name: 'enable_thinking / thinking.type / reasoning_effort', value: 'false / disabled / low' }
  }
}

export function normalizeThinkingPolicy(raw) {
  if (!raw || typeof raw !== 'object') return null
  const mode = typeof raw.mode === 'string' && raw.mode.trim() ? raw.mode.trim().toUpperCase() : 'AUTO'
  const includeThoughts = typeof raw.includeThoughts === 'boolean' ? raw.includeThoughts : undefined
  const paramName = mode === 'CUSTOM' && typeof raw.paramName === 'string' && raw.paramName.trim()
    ? raw.paramName.trim() : undefined
  const paramValue = mode === 'CUSTOM' && typeof raw.paramValue === 'string' && raw.paramValue.trim()
    ? raw.paramValue.trim() : undefined
  if (mode === 'AUTO' && includeThoughts === undefined && !paramName && !paramValue) return null
  const out = { mode }
  if (includeThoughts !== undefined) out.includeThoughts = includeThoughts
  if (paramName) out.paramName = paramName
  if (paramValue) out.paramValue = paramValue
  return out
}

export function formatThinkingBadge(thinking) {
  const norm = normalizeThinkingPolicy(thinking)
  if (!norm) return ''
  if (norm.mode === 'CUSTOM') {
    return norm.paramName ? `思考: ${norm.paramName}=${norm.paramValue ?? ''}` : '思考: 自定义'
  }
  const label = THINKING_MODE_LABELS[norm.mode] || norm.mode
  if (norm.mode === 'AUTO' && norm.includeThoughts !== undefined) {
    return norm.includeThoughts ? '思考流: 开' : '思考流: 关'
  }
  return `思考: ${label}`
}
