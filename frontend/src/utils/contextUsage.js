export const DEFAULT_CONTEXT_WINDOW = 128000

export function formatCompactTokens(value) {
  if (!Number.isFinite(value) || value < 0) return '0'
  if (value >= 1000000) return `${(value / 1000000).toFixed(1)}M`
  if (value >= 1000) return `${(value / 1000).toFixed(value >= 10000 ? 0 : 1)}k`
  return String(Math.round(value))
}

function messageChars(msg) {
  if (!msg) return 0
  if (typeof msg.content === 'string') return msg.content.length
  if (typeof msg.text === 'string') return msg.text.length
  if (typeof msg.data?.text === 'string') return msg.data.text.length
  return 0
}

export function computeContextUsage({ workbenchItems = [], messages = [], contextWindow = DEFAULT_CONTEXT_WINDOW } = {}) {
  const windowLimit = Number.isFinite(contextWindow) && contextWindow > 0 ? contextWindow : DEFAULT_CONTEXT_WINDOW
  const usageItems = Array.isArray(workbenchItems)
    ? workbenchItems.filter(item => item && item.kind === 'USAGE' && item.data)
    : []
  const latestUsage = usageItems.find(item => item.data.purpose !== 'SESSION_TOTAL') || usageItems[0] || null
  const sessionTotal = usageItems.find(item => item.data.purpose === 'SESSION_TOTAL') || null

  const recordedInput = Number(latestUsage?.data?.inputTokens)
  const recordedOutput = Number(latestUsage?.data?.outputTokens)
  const estSum = ['systemTokens', 'toolsTokens', 'messageTokens']
    .map(k => Number(latestUsage?.data?.[k]))
    .filter(n => Number.isFinite(n) && n > 0)
    .reduce((a, b) => a + b, 0)

  let usedTokens = 0
  let source = 'empty'

  if (Number.isFinite(recordedInput) && recordedInput > 0) {
    usedTokens = recordedInput + (Number.isFinite(recordedOutput) && recordedOutput > 0 ? recordedOutput : 0)
    source = 'reported'
  } else if (estSum > 0) {
    usedTokens = estSum
    source = 'estimated'
  } else if (Array.isArray(messages) && messages.length > 0) {
    const chars = messages.reduce((sum, m) => sum + messageChars(m), 0)
    usedTokens = Math.round(chars * 0.75)
    source = 'estimated'
  }

  const ratio = Math.max(0, Math.min(1, usedTokens / windowLimit))
  const percent = Math.round(ratio * 100)
  const tone = percent >= 90 ? 'danger' : percent >= 70 ? 'warning' : 'normal'
  const msgCount = Array.isArray(messages) ? messages.length : 0

  const parts = [`上下文 ${formatCompactTokens(usedTokens)} / ${formatCompactTokens(windowLimit)} (${percent}%)`]
  if (source === 'reported') {
    parts.push(`本轮输入 ${Number(recordedInput).toLocaleString('zh-CN')} · 输出 ${(Number.isFinite(recordedOutput) ? recordedOutput : 0).toLocaleString('zh-CN')} tok`)
  } else if (source === 'estimated' && usedTokens > 0) {
    parts.push('按当前会话文本估算')
  }
  if (sessionTotal?.data?.inputTokens > 0) {
    const tot = Number(sessionTotal.data.inputTokens) + (Number(sessionTotal.data.outputTokens) || 0)
    parts.push(`会话累计 ${formatCompactTokens(tot)} tok`)
  }
  if (msgCount > 0) parts.push(`共 ${msgCount} 条消息`)

  return {
    usedTokens,
    contextWindow: windowLimit,
    ratio,
    percent,
    tone,
    source,
    shortLabel: `${formatCompactTokens(usedTokens)} / ${formatCompactTokens(windowLimit)}`,
    percentLabel: `${percent}%`,
    tooltip: parts.join(' · ')
  }
}
