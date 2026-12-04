// Session trajectory: messages plus durable run receipts in reading order. Never derives receipts from prose.
import { toolRows, modelRouteRows, toolStatus, toolTime, messageRunId } from './toolExecution.js'

const cardLabel = { PENDING_ACTION: '（待确认操作）', AGENT_CARDS: '（结果卡片）', BUSINESS_CARD: '（业务卡片）' }
const lines = text => typeof text === 'string' ? text.replace(/\r\n/g, '\n').trim() : ''
const shorten = (text, max = 72) => text.length > max ? text.slice(0, max) + '...' : text

function messageText(message) {
  if (cardLabel[message?.messageType]) return cardLabel[message.messageType]
  return lines(message?.content)
}

function toolOutcome(tool, status) {
  const raw = lines(tool.result)
  if (raw && raw !== '工具已返回；业务结论以结果为准') {
    if ((status === 'failed' || status === 'cancelled') && !/^Error:/i.test(raw)) return 'Error: ' + raw
    return raw
  }
  if (status === 'failed') return 'Error: 工具执行失败'
  if (status === 'cancelled') return 'Error: 工具调用已取消'
  return toolStatus(status)
}

function runRows(state, runId, turn, liveEvents = []) {
  if (!state || state.denied) return []
  const main = state.mainAgent || ''
  const rows = []
  for (const route of modelRouteRows(state.models || [], state.phase)) {
    rows.push({ key: runId + ':m:' + route.key, type: route.compaction ? 'context' : 'model', lane: route.compaction ? 'context' : 'model', turn,
      seq: route.seq ?? Number.MAX_SAFE_INTEGER, agent: route.agent, sub: !!(main && route.agent && route.agent !== main),
      text: (route.agent ? route.agent + ' · ' : '') + route.text, status: route.status, durationMs: route.durationMs })
  }
  for (const tool of toolRows([...(state.events || []), ...liveEvents])) {
    const status = !['calling', 'awaiting-result'].includes(tool.status) || state.phase === 'RUNNING' ? tool.status : 'unconfirmed'
    const callArgs = tool.args || (tool.agent ? '{agent: ' + tool.agent + '}' : '{}')
    const outcomeText = toolOutcome(tool, status)
    const outcomeError = status === 'failed' || status === 'cancelled'
    rows.push({ key: runId + ':t:' + tool.id, type: 'tool', lane: 'tool', turn, seq: tool.seq ?? Number.MAX_SAFE_INTEGER,
      agent: tool.agent, sub: !!(main && tool.agent && tool.agent !== main), mono: true,
      toolName: tool.name, callArgs, callArgsShort: shorten(callArgs, 72), outcomeText, outcomeError,
      text: tool.name + ' ' + callArgs + ' → ' + outcomeText,
      status, durationMs: tool.durationMs, callId: tool.id })
  }
  return rows.sort((a, b) => a.seq - b.seq)
}

export function buildTrajectory(messages = [], runs = {}) {
  const rows = []
  let turn = 0
  for (const [index, message] of (Array.isArray(messages) ? messages : []).entries()) {
    const key = message?.id ?? 'i' + index
    if (message?.role === 'user') {
      turn += 1
      rows.push({ key: 'u:' + key, type: 'user', lane: 'input', turn, text: messageText(message) || '（空消息）', at: message.createdAt })
      continue
    }
    if (message?.role !== 'assistant') continue
    const runId = messageRunId(message)
    if (runId) rows.push(...runRows(runs[runId], runId, turn, message.executionEvents || []))
    const text = messageText(message)
    rows.push({ key: 'a:' + key, type: 'assistant', lane: 'model', turn, text: text || '（仅工具调用）', muted: !text, at: message.createdAt, streaming: !!message.streaming })
  }
  return rows
}

export const trajectoryTypeLabel = { user: '用户', assistant: '助手', model: '模型', tool: '工具', context: '上下文' }
export const trajectoryDuration = row => toolTime(row.durationMs)

export function filterTrajectory(rows, { calls = true, subCalls = true, keyword = '' } = {}) {
  const needle = keyword.trim().toLowerCase()
  return rows.filter(row => (calls || !['tool', 'model', 'context'].includes(row.type))
    && (subCalls || !row.sub)
    && (!needle || row.text.toLowerCase().includes(needle) || (trajectoryTypeLabel[row.type] || '').includes(needle)))
}

export function trajectoryRunIds(messages = [], limit = 40) {
  return [...new Set((Array.isArray(messages) ? messages : []).map(messageRunId).filter(Boolean))].slice(-limit)
}
