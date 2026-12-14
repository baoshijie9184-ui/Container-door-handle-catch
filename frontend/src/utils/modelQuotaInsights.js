function dateValue(value) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value)) throw new Error('统计日期格式错误')
  const time = Date.parse(value)
  if (!Number.isFinite(time) || new Date(time).toISOString().slice(0, 10) !== value) throw new Error('统计日期无效')
  return time
}

function count(value) {
  if (typeof value === 'string' && /^(0|[1-9]\d*)$/.test(value)) value = Number(value)
  if (!Number.isSafeInteger(value) || value < 0) throw new Error('用量数据不完整')
  return value
}

export function readModelInsights(data, scope, days) {
  if (!['mine', 'team'].includes(scope) || data?.scope !== scope || ![7, 30].includes(days) ||
      dateValue(data.endDate) - dateValue(data.startDate) !== (days - 1) * 86400000) {
    throw new Error('统计范围不符')
  }
  return { startDate: data.startDate, endDate: data.endDate, calls: count(data.calls), tokens: count(data.tokens) }
}
