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

function summarizeCompactedHeader(preview) {
  if (!preview) return '已压缩早期会话上下文'
  const idx = preview.indexOf('<compacted-summary>')
  const body = idx >= 0 ? preview.slice(idx + '<compacted-summary>'.length).replace(/<\/compacted-summary>/g, '').trim() : preview
  return lines(body.replace(/^#+\s*/gm, '').replace(/\n+/g, ' '))
}

function extractRunMetrics(state, requestIndex) {
  if (!state || state.denied) return null
  const completions = (state.modelCompletions || []).filter(e => e?.type === 'MODEL_COMPLETED')
  const attempts = (state.models || []).filter(e => e?.type === 'MODEL_ATTEMPT_COMPLETED')
  const startedEvents = (state.modelCompletions || []).filter(e => e?.type === 'MODEL_STARTED')
  let inputTokens = 0, outputTokens = 0, durationMs = 0, firstContentMs = null
  const thinkingParts = []
  for (const e of completions) {
    const p = e.payload || e
    if (typeof p.inputTokens === 'number') inputTokens += p.inputTokens
    if (typeof p.outputTokens === 'number') outputTokens += p.outputTokens
    if (typeof p.durationMs === 'number') durationMs += p.durationMs
    if (typeof p.thinkingSummary === 'string' && p.thinkingSummary.trim()) thinkingParts.push(p.thinkingSummary.trim())
  }
  let modelId = ''
  for (const a of attempts) {
    const p = a.payload || a
    if (typeof p.firstContentMs === 'number' && (firstContentMs === null || p.firstContentMs < firstContentMs)) {
      firstContentMs = p.firstContentMs
    }
    if (!durationMs && typeof p.durationMs === 'number') durationMs += p.durationMs
    if (typeof p.modelId === 'string' && p.modelId) modelId = p.modelId
    if (typeof p.thinkingSummary === 'string' && p.thinkingSummary.trim() && !thinkingParts.includes(p.thinkingSummary.trim())) {
      thinkingParts.push(p.thinkingSummary.trim())
    }
  }
  const startedAt = startedEvents[0]?.occurredAt || state.startedAt || ''
  const totalTokens = inputTokens + outputTokens
  const generationMs = durationMs > 0 && firstContentMs !== null ? Math.max(0, durationMs - firstContentMs) : durationMs
  const throughput = outputTokens > 0 && generationMs > 0 ? Number((outputTokens / (generationMs / 1000)).toFixed(1)) : null
  return {
    requestIndex,
    modelId,
    inputTokens,
    outputTokens,
    totalTokens,
    durationMs: durationMs || undefined,
    firstContentMs,
    generationMs: generationMs || undefined,
    throughput,
    thinkingSummary: thinkingParts.join('\n\n'),
    startedAt,
    phase: state.phase,
  }
}

function contextRows(state, runId, turn) {
  const rows = []
  const events = Array.isArray(state?.contextEvents) ? state.contextEvents : []
  for (const event of events) {
    const p = event?.payload || event
    const seq = Number.isSafeInteger(event?.sequence) ? event.sequence : Number.MAX_SAFE_INTEGER
    if (event?.type === 'SKILL_COMMAND_LOADED') {
      const skillId = typeof p.skillId === 'string' ? p.skillId : 'skill'
      const skillName = typeof p.skillName === 'string' && p.skillName ? p.skillName : skillId
      const preview = typeof p.skillPreview === 'string' && p.skillPreview
        ? p.skillPreview
        : `<skill_content name="${skillId}">\n已加载技能 ${skillName}${p.version ? ' · v' + p.version : ''}\n</skill_content>`
      rows.push({
        key: runId + ':skill:' + seq,
        type: 'context',
        contextKind: 'skill',
        lane: 'context',
        turn,
        seq,
        sourceLabel: typeof p.sourceLabel === 'string' && p.sourceLabel ? p.sourceLabel : 'Skill:' + skillId,
        skillId,
        skillName,
        skillVersion: p.version,
        skillSha256: p.sha256,
        preview,
        text: lines(preview.replace(/\n+/g, ' ')),
        status: 'returned',
        durationMs: 0,
        at: event?.occurredAt || state?.startedAt || '',
        rawPayload: p,
        runId,
      })
    } else if (event?.type === 'CONTEXT_COMPLETED') {
      const preview = typeof p.summaryPreview === 'string' && p.summaryPreview
        ? p.summaryPreview
        : `已压缩早期上下文（${p.beforeMessages ?? '—'} 条消息，${p.beforeChars ?? '—'} → ${p.afterChars ?? '—'} 字符）`
      const rawLabel = typeof p.sourceLabel === 'string' && p.sourceLabel ? p.sourceLabel : '会话上下文摘要'
      const sourceLabel = rawLabel === 'Compact-checkpoint' ? '会话上下文摘要' : rawLabel
      rows.push({
        key: runId + ':compacted:' + seq,
        type: 'compacted',
        contextKind: 'compaction',
        lane: 'context',
        betweenTurns: true,
        turn,
        seq: seq - 0.5,
        sourceLabel,
        preview,
        text: summarizeCompactedHeader(preview),
        status: 'returned',
        durationMs: typeof p.durationMs === 'number' ? p.durationMs : 0,
        beforeMessages: p.beforeMessages,
        afterMessages: p.afterMessages,
        beforeChars: p.beforeChars,
        afterChars: p.afterChars,
        at: event?.occurredAt || state?.startedAt || '',
        rawPayload: p,
        runId,
      })
      rows.push({
        key: runId + ':ctx:' + seq,
        type: 'context',
        contextKind: 'compaction',
        lane: 'context',
        turn,
        seq,
        sourceLabel,
        preview,
        text: lines(preview.replace(/\n+/g, ' ')),
        status: 'returned',
        durationMs: typeof p.durationMs === 'number' ? p.durationMs : 0,
        beforeMessages: p.beforeMessages,
        afterMessages: p.afterMessages,
        beforeChars: p.beforeChars,
        afterChars: p.afterChars,
        at: event?.occurredAt || state?.startedAt || '',
        rawPayload: p,
        runId,
      })
    }
  }
  return rows
}

function runRows(state, runId, turn, liveEvents = []) {
  if (!state || state.denied) return []
  const main = state.mainAgent || ''
  const rows = [...contextRows(state, runId, turn)]
  for (const route of modelRouteRows(state.models || [], state.phase)) {
    if (route.compaction && rows.some(r => r.contextKind === 'compaction')) continue
    rows.push({
      key: runId + ':m:' + route.key,
      type: route.compaction ? 'context' : 'model',
      contextKind: route.compaction ? 'compaction' : undefined,
      lane: route.compaction ? 'context' : 'model',
      turn,
      seq: route.seq ?? Number.MAX_SAFE_INTEGER,
      agent: route.agent,
      sub: !!(main && route.agent && route.agent !== main),
      sourceLabel: route.compaction ? '会话上下文摘要' : route.agent || 'model',
      text: (route.agent ? route.agent + ' · ' : '') + route.text + (route.thinkingSummary ? ' · 思考' : ''),
      preview: route.thinkingSummary ? route.text + '\n\n' + route.thinkingSummary : route.text,
      thinkingSummary: route.thinkingSummary || '',
      status: route.status,
      durationMs: route.durationMs,
      at: state.startedAt || '',
      runId,
    })
  }
  for (const tool of toolRows([...(state.events || []), ...liveEvents])) {
    const status = !['calling', 'awaiting-result'].includes(tool.status) || state.phase === 'RUNNING' ? tool.status : 'unconfirmed'
    const callArgs = tool.args || (tool.agent ? '{"agent":"' + tool.agent + '"}' : '{}')
    const outcomeText = toolOutcome(tool, status)
    const outcomeError = status === 'failed' || status === 'cancelled'
    rows.push({
      key: runId + ':t:' + tool.id,
      type: 'tool',
      lane: 'tool',
      turn,
      seq: tool.seq ?? Number.MAX_SAFE_INTEGER,
      agent: tool.agent,
      sub: !!(main && tool.agent && tool.agent !== main),
      mono: true,
      toolName: tool.name,
      callArgs,
      callArgsShort: shorten(callArgs, 72),
      outcomeText,
      outcomeError,
      text: tool.name + ' ' + callArgs + ' → ' + outcomeText,
      status,
      durationMs: tool.durationMs,
      at: tool.at || state.startedAt || '',
      callId: tool.id,
      runId,
    })
  }
  return rows.sort((a, b) => a.seq - b.seq)
}

export function buildTrajectory(messages = [], runs = {}) {
  const rows = []
  let turn = 0
  let requestCounter = 0
  for (const [index, message] of (Array.isArray(messages) ? messages : []).entries()) {
    const key = message?.id ?? 'i' + index
    if (message?.role === 'user') {
      turn += 1
      rows.push({
        key: 'u:' + key,
        type: 'user',
        lane: 'input',
        turn,
        text: messageText(message) || '（空消息）',
        at: message.createdAt,
      })
      continue
    }
    if (message?.role !== 'assistant') continue
    const runId = messageRunId(message)
    if (runId) {
      rows.push(...runRows(runs[runId], runId, turn, message.executionEvents || []))
    }
    const text = messageText(message)
    requestCounter += 1
    const metrics = runId ? extractRunMetrics(runs[runId], requestCounter) : null
    rows.push({
      key: 'a:' + key,
      type: 'assistant',
      lane: 'model',
      turn,
      text: text || '（仅工具调用）',
      muted: !text,
      at: metrics?.startedAt || message.createdAt,
      streaming: !!message.streaming,
      status: message.streaming ? 'calling' : (metrics?.phase === 'ERROR' ? 'failed' : 'returned'),
      durationMs: metrics?.durationMs,
      runId,
      metrics,
    })
  }
  // Assign 1-based step numbers per turn for the inspector header ("第 X 轮 · 第 Y 步").
  const stepByTurn = new Map()
  for (const row of rows) {
    if (row.betweenTurns) {
      row.step = 1
      continue
    }
    const next = (stepByTurn.get(row.turn) || 0) + 1
    stepByTurn.set(row.turn, next)
    row.step = next
  }
  return rows
}

export const trajectoryTypeLabel = {
  user: '用户',
  assistant: '助手',
  model: '模型',
  tool: '工具',
  context: '上下文',
  compacted: '已压缩',
}

export const trajectoryDuration = row => toolTime(row.durationMs)

export function filterTrajectory(rows, { calls = true, subCalls = true, keyword = '' } = {}) {
  const needle = keyword.trim().toLowerCase()
  return rows.filter(row => (calls || !['tool', 'model', 'context', 'compacted'].includes(row.type))
    && (subCalls || !row.sub)
    && (!needle || row.text.toLowerCase().includes(needle) || (trajectoryTypeLabel[row.type] || '').includes(needle)))
}

export function trajectoryRunIds(messages = [], limit = 40) {
  return [...new Set((Array.isArray(messages) ? messages : []).map(messageRunId).filter(Boolean))].slice(-limit)
}
