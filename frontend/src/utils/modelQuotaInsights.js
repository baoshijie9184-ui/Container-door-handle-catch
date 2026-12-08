const dayMs = 86_400_000
const failure = () => { throw new Error('用量统计未完整读取，请重新读取') }
const whole = value => Number.isSafeInteger(value) && value >= 0
const named = value => typeof value === 'string' && value.trim().length > 0
const plus = (a, b) => whole(a + b) ? a + b : failure()
const VALID_CUSTOM_PROVIDER = /^[a-z][a-z0-9_-]{1,23}$/

export const USD_TO_CNY_RATE = 7.2

export function inferProviderKey(modelId) {
  if (typeof modelId !== 'string' || !modelId.trim()) return 'other'
  const idx = modelId.indexOf(':')
  const prefix = (idx > 0 ? modelId.slice(0, idx) : modelId).trim().toLowerCase()
  if (prefix === 'openai-official' || prefix === 'openai' || prefix.includes('responses')) return 'openai'
  if (prefix === 'dashscope' || prefix.includes('百炼') || prefix.includes('bailian')) return 'dashscope'
  if (prefix === 'deepseek') return 'deepseek'
  if (prefix === 'gemini' || prefix.includes('google')) return 'gemini'
  if (idx > 0 && VALID_CUSTOM_PROVIDER.test(prefix)) return prefix
  return 'other'
}

function finiteCost(value) {
  if (value === null || value === undefined) return null
  return typeof value === 'number' && Number.isFinite(value) && value >= 0 ? value : failure()
}

export function readModelInsights(data, scope, days) {
  if (data?.scope !== scope || ![7, 30].includes(days) || ![data.usage, data.requests, data.allocations].every(Array.isArray)) failure()
  const time = value => {
    if (!/^\d{4}-\d{2}-\d{2}$/.test(value)) failure()
    const stamp = Date.parse(value + 'T00:00:00Z')
    if (!Number.isFinite(stamp) || new Date(stamp).toISOString().slice(0, 10) !== value) failure()
    return stamp
  }
  const start = time(data.startDate)
  if (time(data.endDate) - start !== (days - 1) * dayMs) failure()
  const daily = Array.from({ length: days }, (_, i) => ({
    day: new Date(start + i * dayMs).toISOString().slice(0, 10),
    calls: 0,
    inputTokens: 0,
    outputTokens: 0,
    cachedTokens: 0,
    totalDurationMs: 0,
    totalFirstContentMs: 0,
    firstContentCount: 0,
    totalDecodeMs: 0,
    speedOutputTokens: 0,
    costUsd: 0,
    hasCost: false,
    tokens: 0
  }))
  const byModel = new Map(), seen = new Set(), rawUsage = []
  let tokens = 0, calls = 0, inputTokens = 0, outputTokens = 0, cachedTokens = 0, totalDurationMs = 0
  let totalFirstContentMs = 0, firstContentCount = 0, totalDecodeMs = 0, speedOutputTokens = 0
  let costUsd = 0, hasCost = false

  for (const entry of data.usage) {
    if (!entry || !named(entry.modelId) || !whole(entry.calls) || !entry.calls || !whole(entry.inputTokens) || !whole(entry.outputTokens)) failure()
    const cached = entry.cachedTokens == null ? 0 : entry.cachedTokens
    const dur = entry.totalDurationMs == null ? 0 : entry.totalDurationMs
    const ttftSum = entry.totalFirstContentMs == null ? 0 : entry.totalFirstContentMs
    const ttftCnt = entry.firstContentCount == null ? 0 : entry.firstContentCount
    const decodeSum = entry.totalDecodeMs == null ? 0 : entry.totalDecodeMs
    const speedOut = entry.speedOutputTokens == null ? 0 : entry.speedOutputTokens
    const entryCost = finiteCost(entry.estimatedCostUsd)
    if (![cached, dur, ttftSum, ttftCnt, decodeSum, speedOut].every(whole)) failure()
    const day = daily[(time(entry.day) - start) / dayMs], key = JSON.stringify([entry.day, entry.modelId])
    if (!day || seen.has(key)) failure()
    seen.add(key)
    const volume = plus(entry.inputTokens, entry.outputTokens)
    day.inputTokens = plus(day.inputTokens, entry.inputTokens)
    day.outputTokens = plus(day.outputTokens, entry.outputTokens)
    day.cachedTokens = plus(day.cachedTokens, cached)
    day.totalDurationMs = plus(day.totalDurationMs, dur)
    day.totalFirstContentMs = plus(day.totalFirstContentMs, ttftSum)
    day.firstContentCount = plus(day.firstContentCount, ttftCnt)
    day.totalDecodeMs = plus(day.totalDecodeMs, decodeSum)
    day.speedOutputTokens = plus(day.speedOutputTokens, speedOut)
    day.calls = plus(day.calls, entry.calls)
    day.tokens = plus(day.tokens, volume)
    if (entryCost !== null) {
      day.costUsd += entryCost
      day.hasCost = true
      costUsd += entryCost
      hasCost = true
    }
    inputTokens = plus(inputTokens, entry.inputTokens)
    outputTokens = plus(outputTokens, entry.outputTokens)
    cachedTokens = plus(cachedTokens, cached)
    totalDurationMs = plus(totalDurationMs, dur)
    totalFirstContentMs = plus(totalFirstContentMs, ttftSum)
    firstContentCount = plus(firstContentCount, ttftCnt)
    totalDecodeMs = plus(totalDecodeMs, decodeSum)
    speedOutputTokens = plus(speedOutputTokens, speedOut)
    tokens = plus(tokens, volume)
    calls = plus(calls, entry.calls)
    byModel.set(entry.modelId, plus(byModel.get(entry.modelId) || 0, volume))
    rawUsage.push({
      day: entry.day,
      modelId: entry.modelId,
      providerKey: inferProviderKey(entry.modelId),
      calls: entry.calls,
      inputTokens: entry.inputTokens,
      outputTokens: entry.outputTokens,
      cachedTokens: cached,
      totalDurationMs: dur,
      totalFirstContentMs: ttftSum,
      firstContentCount: ttftCnt,
      totalDecodeMs: decodeSum,
      speedOutputTokens: speedOut,
      costUsd: entryCost,
      tokens: volume
    })
  }
  if (data.allocations.some(a => !a || !named(a.account) || !named(a.modelId) || !(a.limit === null || whole(a.limit)) || !whole(a.spent) || !whole(a.reserved))
      || data.requests.some(r => !r || !named(r.modelId) || ![r.pendingCount, r.pendingTokens, r.approvedCount, r.approvedTokens].every(whole))) failure()
  const ranking = Array.from(byModel, ([modelId, tokens]) => ({ modelId, tokens }))
    .sort((a, b) => b.tokens - a.tokens || a.modelId.localeCompare(b.modelId))
  return {
    startDate: data.startDate,
    endDate: data.endDate,
    days,
    daily,
    ranking,
    rawUsage,
    tokens,
    calls,
    inputTokens,
    outputTokens,
    cachedTokens,
    totalDurationMs,
    totalFirstContentMs,
    firstContentCount,
    totalDecodeMs,
    speedOutputTokens,
    costUsd: hasCost ? costUsd : null,
    allocations: data.allocations,
    requests: data.requests
  }
}

function calcAvgSpeed(speedOutputTokens, totalDecodeMs) {
  return speedOutputTokens >= 10 && totalDecodeMs >= 100
    ? Math.round((speedOutputTokens * 1000) / totalDecodeMs)
    : null
}

function calcAvgTtft(totalFirstContentMs, firstContentCount) {
  return firstContentCount > 0 ? Math.round(totalFirstContentMs / firstContentCount) : null
}

export function aggregateInsights(report, { provider = 'all', modelId = '' } = {}) {
  if (!report) return null
  const dayMap = new Map(report.daily.map(d => [d.day, {
    day: d.day,
    calls: 0,
    inputTokens: 0,
    outputTokens: 0,
    cachedTokens: 0,
    freshInputTokens: 0,
    tokens: 0,
    totalDurationMs: 0,
    totalFirstContentMs: 0,
    firstContentCount: 0,
    totalDecodeMs: 0,
    speedOutputTokens: 0,
    costUsd: 0,
    hasCost: false,
    cacheHitRate: 0
  }]))
  const byModel = new Map()
  const byProvider = new Map()
  let calls = 0, tokens = 0, inputTokens = 0, outputTokens = 0, cachedTokens = 0, totalDurationMs = 0
  let totalFirstContentMs = 0, firstContentCount = 0, totalDecodeMs = 0, speedOutputTokens = 0
  let costUsd = 0, hasCost = false

  for (const row of report.rawUsage || []) {
    if (modelId && row.modelId !== modelId) continue
    if (!modelId && provider && provider !== 'all' && row.providerKey !== provider) continue
    const bucket = dayMap.get(row.day)
    if (bucket) {
      bucket.calls += row.calls
      bucket.inputTokens += row.inputTokens
      bucket.outputTokens += row.outputTokens
      bucket.cachedTokens += row.cachedTokens
      bucket.tokens += row.tokens
      bucket.totalDurationMs += row.totalDurationMs
      bucket.totalFirstContentMs += row.totalFirstContentMs || 0
      bucket.firstContentCount += row.firstContentCount || 0
      bucket.totalDecodeMs += row.totalDecodeMs || 0
      bucket.speedOutputTokens += row.speedOutputTokens || 0
      if (row.costUsd !== null && row.costUsd !== undefined) {
        bucket.costUsd += row.costUsd
        bucket.hasCost = true
      }
    }
    calls += row.calls
    tokens += row.tokens
    inputTokens += row.inputTokens
    outputTokens += row.outputTokens
    cachedTokens += row.cachedTokens
    totalDurationMs += row.totalDurationMs
    totalFirstContentMs += row.totalFirstContentMs || 0
    firstContentCount += row.firstContentCount || 0
    totalDecodeMs += row.totalDecodeMs || 0
    speedOutputTokens += row.speedOutputTokens || 0
    if (row.costUsd !== null && row.costUsd !== undefined) {
      costUsd += row.costUsd
      hasCost = true
    }

    const m = byModel.get(row.modelId) || {
      modelId: row.modelId,
      providerKey: row.providerKey,
      calls: 0,
      inputTokens: 0,
      outputTokens: 0,
      cachedTokens: 0,
      tokens: 0,
      totalDurationMs: 0,
      totalFirstContentMs: 0,
      firstContentCount: 0,
      totalDecodeMs: 0,
      speedOutputTokens: 0,
      costUsd: 0,
      hasCost: false
    }
    m.calls += row.calls
    m.inputTokens += row.inputTokens
    m.outputTokens += row.outputTokens
    m.cachedTokens += row.cachedTokens
    m.tokens += row.tokens
    m.totalDurationMs += row.totalDurationMs
    m.totalFirstContentMs += row.totalFirstContentMs || 0
    m.firstContentCount += row.firstContentCount || 0
    m.totalDecodeMs += row.totalDecodeMs || 0
    m.speedOutputTokens += row.speedOutputTokens || 0
    if (row.costUsd !== null && row.costUsd !== undefined) {
      m.costUsd += row.costUsd
      m.hasCost = true
    }
    byModel.set(row.modelId, m)

    const p = byProvider.get(row.providerKey) || {
      providerKey: row.providerKey,
      models: new Set(),
      calls: 0,
      inputTokens: 0,
      outputTokens: 0,
      cachedTokens: 0,
      tokens: 0,
      totalDurationMs: 0,
      totalFirstContentMs: 0,
      firstContentCount: 0,
      totalDecodeMs: 0,
      speedOutputTokens: 0,
      costUsd: 0,
      hasCost: false
    }
    p.models.add(row.modelId)
    p.calls += row.calls
    p.inputTokens += row.inputTokens
    p.outputTokens += row.outputTokens
    p.cachedTokens += row.cachedTokens
    p.tokens += row.tokens
    p.totalDurationMs += row.totalDurationMs
    p.totalFirstContentMs += row.totalFirstContentMs || 0
    p.firstContentCount += row.firstContentCount || 0
    p.totalDecodeMs += row.totalDecodeMs || 0
    p.speedOutputTokens += row.speedOutputTokens || 0
    if (row.costUsd !== null && row.costUsd !== undefined) {
      p.costUsd += row.costUsd
      p.hasCost = true
    }
    byProvider.set(row.providerKey, p)
  }

  const daily = [...dayMap.values()].map(d => ({
    ...d,
    costUsd: d.hasCost ? d.costUsd : 0,
    freshInputTokens: Math.max(0, d.inputTokens - d.cachedTokens),
    cacheHitRate: d.inputTokens > 0 ? Number(((Math.min(d.cachedTokens, d.inputTokens) * 100) / d.inputTokens).toFixed(1)) : 0
  }))
  const models = [...byModel.values()]
    .map(m => ({
      ...m,
      costUsd: m.hasCost ? m.costUsd : null,
      freshInputTokens: Math.max(0, m.inputTokens - m.cachedTokens),
      cacheHitRate: m.inputTokens > 0 ? Number(((Math.min(m.cachedTokens, m.inputTokens) * 100) / m.inputTokens).toFixed(1)) : 0,
      avgDurationMs: m.calls > 0 && m.totalDurationMs > 0 ? Math.round(m.totalDurationMs / m.calls) : null,
      avgFirstContentMs: calcAvgTtft(m.totalFirstContentMs, m.firstContentCount),
      avgTokPerSec: calcAvgSpeed(m.speedOutputTokens, m.totalDecodeMs)
    }))
    .sort((a, b) => b.tokens - a.tokens || b.calls - a.calls || a.modelId.localeCompare(b.modelId))
  const providers = [...byProvider.values()]
    .map(p => ({
      providerKey: p.providerKey,
      modelCount: p.models.size,
      calls: p.calls,
      inputTokens: p.inputTokens,
      outputTokens: p.outputTokens,
      cachedTokens: p.cachedTokens,
      freshInputTokens: Math.max(0, p.inputTokens - p.cachedTokens),
      tokens: p.tokens,
      totalDurationMs: p.totalDurationMs,
      costUsd: p.hasCost ? p.costUsd : null,
      cacheHitRate: p.inputTokens > 0 ? Number(((Math.min(p.cachedTokens, p.inputTokens) * 100) / p.inputTokens).toFixed(1)) : 0,
      avgDurationMs: p.calls > 0 && p.totalDurationMs > 0 ? Math.round(p.totalDurationMs / p.calls) : null,
      avgFirstContentMs: calcAvgTtft(p.totalFirstContentMs, p.firstContentCount),
      avgTokPerSec: calcAvgSpeed(p.speedOutputTokens, p.totalDecodeMs)
    }))
    .sort((a, b) => b.tokens - a.tokens || b.calls - a.calls || a.providerKey.localeCompare(b.providerKey))

  const cacheHitRate = inputTokens > 0 ? Number(((Math.min(cachedTokens, inputTokens) * 100) / inputTokens).toFixed(1)) : 0
  const avgDurationMs = calls > 0 && totalDurationMs > 0 ? Math.round(totalDurationMs / calls) : null

  return {
    daily,
    models,
    providers,
    calls,
    tokens,
    inputTokens,
    outputTokens,
    cachedTokens,
    freshInputTokens: Math.max(0, inputTokens - cachedTokens),
    cacheHitRate,
    costUsd: hasCost ? costUsd : null,
    avgDurationMs,
    avgFirstContentMs: calcAvgTtft(totalFirstContentMs, firstContentCount),
    avgTokPerSec: calcAvgSpeed(speedOutputTokens, totalDecodeMs)
  }
}

export function readUsageLogs(data) {
  if (!data || !Array.isArray(data.items) || !whole(data.total) || !whole(data.page) || !whole(data.size)) {
    throw new Error('请求日志格式异常，请刷新重试')
  }
  return {
    items: data.items.map(row => {
      const input = Number.isSafeInteger(row.inputTokens) && row.inputTokens >= 0 ? row.inputTokens : null
      const output = Number.isSafeInteger(row.outputTokens) && row.outputTokens >= 0 ? row.outputTokens : null
      const cached = Number.isSafeInteger(row.cachedTokens) && row.cachedTokens >= 0 ? row.cachedTokens : null
      const durationMs = Number.isSafeInteger(row.durationMs) && row.durationMs >= 0 ? row.durationMs : null
      const firstContentMs = Number.isSafeInteger(row.firstContentMs) && row.firstContentMs >= 0 ? row.firstContentMs : null
      const freshInput = input === null ? null : Math.max(0, input - (cached || 0))
      const decodeMs = firstContentMs !== null && durationMs !== null ? durationMs - firstContentMs : null
      const tokPerSec = output !== null && output >= 10 && decodeMs !== null && decodeMs >= 100
        ? Math.round((output * 1000) / decodeMs)
        : null
      const costUsd = typeof row.costUsd === 'number' && Number.isFinite(row.costUsd) && row.costUsd >= 0 ? row.costUsd : null
      return {
        id: row.id,
        time: typeof row.time === 'string' ? row.time : '',
        account: typeof row.account === 'string' ? row.account : '未知账号',
        app: typeof row.app === 'string' && row.app.trim() ? row.app.trim() : '智能体会话',
        modelId: typeof row.modelId === 'string' ? row.modelId : '',
        providerKey: typeof row.provider === 'string' && row.provider.trim() ? row.provider.trim() : inferProviderKey(row.modelId),
        status: typeof row.status === 'string' ? row.status : 'UNKNOWN',
        inputTokens: input,
        freshInputTokens: freshInput,
        outputTokens: output,
        cachedTokens: cached,
        durationMs,
        firstContentMs,
        tokPerSec,
        costUsd,
        cost: typeof row.cost === 'string' && row.cost.trim() ? row.cost.trim() : null,
        currency: typeof row.currency === 'string' && row.currency.trim() ? row.currency.trim() : null
      }
    }),
    total: data.total,
    page: data.page,
    size: data.size
  }
}

export const modelName = key => key.slice(key.indexOf(':') + 1)
export const numberText = value => value.toLocaleString('zh-CN')

export function formatCompactTokens(value) {
  if (typeof value !== 'number' || !Number.isFinite(value)) return '—'
  if (value >= 1_000_000_000) return (value / 1_000_000_000).toFixed(2).replace(/\.00$/, '') + 'B'
  if (value >= 1_000_000) return (value / 1_000_000).toFixed(2).replace(/\.?0+$/, '') + 'M'
  if (value >= 10_000) return Math.round(value / 1_000) + 'K'
  if (value >= 1_000) return (value / 1_000).toFixed(1).replace(/\.0$/, '') + 'K'
  return numberText(Math.round(value))
}

export function formatCost(costUsd, currency = 'USD', { precise = false } = {}) {
  if (typeof costUsd !== 'number' || !Number.isFinite(costUsd) || costUsd < 0) return '—'
  const isCny = currency === 'CNY'
  const val = isCny ? costUsd * USD_TO_CNY_RATE : costUsd
  const symbol = isCny ? '¥' : '$'
  if (precise) return symbol + val.toFixed(4)
  if (val >= 1000) {
    return symbol + val.toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
  }
  if (val > 0 && val < 0.01) return symbol + val.toFixed(4)
  return symbol + val.toFixed(2)
}

export function formatLatency(ms) {
  if (typeof ms !== 'number' || !Number.isFinite(ms) || ms < 0) return '—'
  if (ms >= 1000) return '≈' + (ms / 1000).toFixed(1) + 's'
  return Math.round(ms) + 'ms'
}

export function formatSpeed(tokPerSec) {
  if (typeof tokPerSec !== 'number' || !Number.isFinite(tokPerSec) || tokPerSec <= 0) return '—'
  return '≈' + numberText(Math.round(tokPerSec)) + ' tok/s'
}

export function formatLogTime(iso, includeDate = false) {
  if (typeof iso !== 'string' || !iso) return '—'
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  const bj = new Date(d.getTime() + 8 * 3_600_000)
  const pad = n => String(n).padStart(2, '0')
  const hhmmss = `${pad(bj.getUTCHours())}:${pad(bj.getUTCMinutes())}:${pad(bj.getUTCSeconds())}`
  if (!includeDate) return hhmmss
  return `${pad(bj.getUTCMonth() + 1)}/${pad(bj.getUTCDate())} ${hhmmss}`
}

export function formatLogFullTime(iso) {
  if (typeof iso !== 'string' || !iso) return ''
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  const bj = new Date(d.getTime() + 8 * 3_600_000)
  const pad = n => String(n).padStart(2, '0')
  return `${bj.getUTCFullYear()}/${pad(bj.getUTCMonth() + 1)}/${pad(bj.getUTCDate())} ${pad(bj.getUTCHours())}:${pad(bj.getUTCMinutes())}:${pad(bj.getUTCSeconds())}`
}

export function formatChineseAxis(value) {
  if (typeof value !== 'number' || !Number.isFinite(value)) return ''
  if (value === 0) return '0'
  if (value >= 100_000_000) return Number((value / 100_000_000).toFixed(1)) + '亿'
  if (value >= 10_000) return Number((value / 10_000).toFixed(1)) + '万'
  return numberText(Math.round(value))
}

export function chartCeiling(value) {
  if (!value) return 1
  const power = 10 ** Math.floor(Math.log10(value))
  return [1, 2, 4, 5, 8, 10].find(step => step * power >= value) * power
}
