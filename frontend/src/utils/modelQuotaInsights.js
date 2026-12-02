const dayMs = 86_400_000
const failure = () => { throw new Error('额度统计未完整读取，请重新读取') }
const whole = value => Number.isSafeInteger(value) && value >= 0
const named = value => typeof value === 'string' && value.trim().length > 0
const plus = (a, b) => whole(a + b) ? a + b : failure()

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
    day: new Date(start + i * dayMs).toISOString().slice(0, 10), calls: 0, inputTokens: 0, outputTokens: 0, tokens: 0
  }))
  const byModel = new Map(), seen = new Set()
  let tokens = 0, calls = 0
  for (const entry of data.usage) {
    if (!entry || !named(entry.modelId) || !whole(entry.calls) || !entry.calls || !whole(entry.inputTokens) || !whole(entry.outputTokens)) failure()
    const day = daily[(time(entry.day) - start) / dayMs], key = JSON.stringify([entry.day, entry.modelId])
    if (!day || seen.has(key)) failure()
    seen.add(key)
    const volume = plus(entry.inputTokens, entry.outputTokens)
    day.inputTokens = plus(day.inputTokens, entry.inputTokens)
    day.outputTokens = plus(day.outputTokens, entry.outputTokens)
    day.calls = plus(day.calls, entry.calls)
    day.tokens = plus(day.tokens, volume)
    tokens = plus(tokens, volume)
    calls = plus(calls, entry.calls)
    byModel.set(entry.modelId, plus(byModel.get(entry.modelId) || 0, volume))
  }
  if (data.allocations.some(a => !a || !named(a.account) || !named(a.modelId) || !(a.limit === null || whole(a.limit)) || !whole(a.spent) || !whole(a.reserved))
      || data.requests.some(r => !r || !named(r.modelId) || ![r.pendingCount, r.pendingTokens, r.approvedCount, r.approvedTokens].every(whole))) failure()
  const ranking = Array.from(byModel, ([modelId, tokens]) => ({ modelId, tokens }))
    .sort((a,b) => b.tokens - a.tokens || a.modelId.localeCompare(b.modelId))
  return { daily, ranking, tokens, calls, allocations: data.allocations, requests: data.requests }
}

export const modelName = key => key.slice(key.indexOf(':') + 1)
export const numberText = value => value.toLocaleString('zh-CN')
export function chartCeiling(value) {
  if (!value) return 1
  const power = 10 ** Math.floor(Math.log10(value))
  return [1, 2, 4, 5, 8, 10].find(step => step * power >= value) * power
}
