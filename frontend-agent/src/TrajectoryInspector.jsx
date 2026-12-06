import React, { useEffect, useState } from 'react';
import { ChevronDown, ChevronRight, X } from 'lucide-react';
import { trajectoryTypeLabel as typeLabel } from '../../frontend/src/utils/sessionTrajectory';

function formatTimestamp(raw) {
  if (!raw || typeof raw !== 'string') return '未记录';
  const normalized = raw.includes('T') ? raw : raw.replace(' ', 'T');
  const d = new Date(normalized);
  if (!Number.isFinite(d.getTime())) return raw;
  const pad = (n, w = 2) => String(n).padStart(w, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}.${pad(d.getMilliseconds(), 3)}`;
}

function formatDurationLong(ms) {
  if (typeof ms !== 'number' || !Number.isFinite(ms) || ms < 0) return '—';
  if (ms >= 1000) return (ms / 1000).toFixed(2) + ' 秒';
  return Math.round(ms) + ' 毫秒';
}

function statusText(status) {
  return ({
    returned: '已完成',
    calling: '进行中',
    'awaiting-result': '等待返回',
    failed: '运行失败',
    cancelled: '已取消',
    unconfirmed: '未确认',
  })[status] || '已完成';
}

function tryParseJson(value) {
  if (value && typeof value === 'object') return { ok: true, data: value };
  if (typeof value !== 'string') return { ok: false, text: String(value ?? '') };
  const trimmed = value.trim();
  if (!trimmed || (!trimmed.startsWith('{') && !trimmed.startsWith('['))) {
    return { ok: false, text: trimmed };
  }
  try {
    return { ok: true, data: JSON.parse(trimmed) };
  } catch {
    return { ok: false, text: trimmed };
  }
}

function JsonNode({ name, value, depth = 0, defaultExpanded = 1 }) {
  const isArray = Array.isArray(value);
  const isObject = value !== null && typeof value === 'object';
  const [open, setOpen] = useState(depth < defaultExpanded);

  if (!isObject) {
    let cls = 'ti-json-prim';
    let display = String(value);
    if (typeof value === 'string') {
      cls = 'ti-json-str';
      display = JSON.stringify(value);
    } else if (typeof value === 'number') {
      cls = 'ti-json-num';
    } else if (typeof value === 'boolean' || value === null) {
      cls = 'ti-json-bool';
    }
    return (
      <div className="ti-json-line" style={{ paddingLeft: depth * 14 }}>
        {name !== undefined && <span className="ti-json-key">{name}: </span>}
        <span className={cls}>{display}</span>
      </div>
    );
  }

  const entries = isArray ? value.map((v, i) => [String(i), v]) : Object.entries(value);
  const openChar = isArray ? '[' : '{';
  const closeChar = isArray ? ']' : '}';

  if (!entries.length) {
    return (
      <div className="ti-json-line" style={{ paddingLeft: depth * 14 }}>
        {name !== undefined && <span className="ti-json-key">{name}: </span>}
        <span className="ti-json-brace">{openChar}{closeChar}</span>
      </div>
    );
  }

  if (!open) {
    const preview = isArray
      ? value.slice(0, 2).map(v => typeof v === 'string' ? JSON.stringify(v) : typeof v === 'object' && v ? '{…}' : String(v)).join(', ') + (value.length > 2 ? ', …' : '')
      : entries.slice(0, 2).map(([k, v]) => `${k}: ${typeof v === 'string' ? JSON.stringify(v) : typeof v === 'object' && v ? '{…}' : String(v)}`).join(', ') + (entries.length > 2 ? ', …' : '');
    return (
      <div className="ti-json-line" style={{ paddingLeft: depth * 14 }}>
        <button type="button" className="ti-json-toggle" onClick={() => setOpen(true)} aria-label="展开">
          <ChevronRight size={12} aria-hidden="true" />
        </button>
        {name !== undefined && <span className="ti-json-key">{name}: </span>}
        <span className="ti-json-brace">{openChar}</span>
        <span className="ti-json-collapsed">{preview}</span>
        <span className="ti-json-brace">{closeChar}</span>
      </div>
    );
  }

  return (
    <div className="ti-json-group">
      <div className="ti-json-line" style={{ paddingLeft: depth * 14 }}>
        {depth > 0 && (
          <button type="button" className="ti-json-toggle" onClick={() => setOpen(false)} aria-label="收起">
            <ChevronDown size={12} aria-hidden="true" />
          </button>
        )}
        {name !== undefined && <span className="ti-json-key">{name}: </span>}
        <span className="ti-json-brace">{openChar}</span>
      </div>
      {entries.map(([k, v]) => (
        <JsonNode key={k} name={isArray ? undefined : k} value={v} depth={depth + 1} defaultExpanded={defaultExpanded} />
      ))}
      <div className="ti-json-line" style={{ paddingLeft: depth * 14 }}>
        <span className="ti-json-brace">{closeChar}</span>
      </div>
    </div>
  );
}

function JsonViewer({ value, defaultExpanded = 1 }) {
  const parsed = tryParseJson(value);
  if (parsed.ok) {
    return (
      <div className="ti-json-box">
        <JsonNode value={parsed.data} defaultExpanded={defaultExpanded} />
      </div>
    );
  }
  return <pre className="ti-pre">{parsed.text || '—'}</pre>;
}

const TABS_BY_TYPE = {
  tool: [
    { key: 'overview', label: '概述' },
    { key: 'args', label: '参数' },
    { key: 'result', label: '结果' },
    { key: 'schema', label: 'Schema' },
    { key: 'timing', label: '计时' },
  ],
  assistant: [
    { key: 'overview', label: '概述' },
    { key: 'preview', label: '预览' },
    { key: 'raw', label: '原始内容' },
  ],
  context: [
    { key: 'overview', label: '概述' },
    { key: 'preview', label: '预览' },
    { key: 'raw', label: '原始内容' },
    { key: 'source', label: '来源' },
  ],
  compacted: [
    { key: 'overview', label: '概述' },
    { key: 'preview', label: '预览' },
    { key: 'raw', label: '原始内容' },
    { key: 'source', label: '来源' },
  ],
  user: [
    { key: 'overview', label: '概述' },
    { key: 'raw', label: '原始内容' },
  ],
  model: [
    { key: 'overview', label: '概述' },
    { key: 'raw', label: '原始内容' },
  ],
};

export function TrajectoryInspector({ row, toolSchemas = {}, onClose }) {
  const tabs = TABS_BY_TYPE[row?.type] || TABS_BY_TYPE.user;
  const [tab, setTab] = useState('overview');
  const [thinkingOpen, setThinkingOpen] = useState(true);

  useEffect(() => {
    setTab('overview');
    setThinkingOpen(true);
  }, [row?.key]);

  if (!row) return null;

  const badgeText = typeLabel[row.type] || row.type;
  const schema = row.type === 'tool' ? toolSchemas[row.toolName] : null;
  const metrics = row.metrics || {};

  return (
    <aside className="ti-inspector" aria-label="步骤详情检查器" data-type={row.type}>
      <header className="ti-header">
        <div className="ti-header-title">
          <span className="ti-badge" data-type={row.type}>{badgeText}</span>
          <span className="ti-step-pos">
            {row.betweenTurns ? '轮次之间' : `第 ${row.turn || 1} 轮 · 第 ${row.step || 1} 步`}
          </span>
        </div>
        <button type="button" className="ti-close" aria-label="关闭检查器" onClick={onClose}>
          <X size={16} aria-hidden="true" />
        </button>
      </header>

      <nav className="ti-tabs" role="tablist" aria-label="详情视图">
        {tabs.map(t => (
          <button
            key={t.key}
            type="button"
            role="tab"
            aria-selected={tab === t.key}
            className={tab === t.key ? 'is-active' : ''}
            onClick={() => setTab(t.key)}
          >
            {t.label}
          </button>
        ))}
      </nav>

      <div className="ti-body" role="tabpanel">
        {/* ── TOOL INSPECTOR ── */}
        {row.type === 'tool' && tab === 'overview' && (
          <div className="ti-section-stack">
            <dl className="ti-kv">
              <div><dt>层级</dt><dd>{row.sub ? `子助手 (${row.agent})` : '助手消息'} ›</dd></div>
              <div><dt>状态</dt><dd className={row.outcomeError ? 'is-error' : ''}>{statusText(row.status)}</dd></div>
            </dl>
            <div className="ti-block">
              <button type="button" className="ti-block-head" onClick={() => setTab('args')}>参数 <ChevronRight size={13} aria-hidden="true" /></button>
              <JsonViewer value={row.callArgs} defaultExpanded={1} />
            </div>
            <div className="ti-block">
              <button type="button" className="ti-block-head" onClick={() => setTab('result')}>结果 <ChevronRight size={13} aria-hidden="true" /></button>
              <div className={`ti-result-preview ${row.outcomeError ? 'is-error' : ''}`}>{row.outcomeText || '—'}</div>
            </div>
            <div className="ti-block">
              <button type="button" className="ti-block-head" onClick={() => setTab('schema')}>Schema <ChevronRight size={13} aria-hidden="true" /></button>
              <div className="ti-schema-brief">
                <strong className="ti-mono-name">{row.toolName}</strong>
                <p>{schema?.description || '已注册业务工具'}</p>
              </div>
            </div>
            <div className="ti-block">
              <button type="button" className="ti-block-head" onClick={() => setTab('timing')}>计时 <ChevronRight size={13} aria-hidden="true" /></button>
              <dl className="ti-kv">
                <div><dt>开始时间</dt><dd className="ti-mono">{formatTimestamp(row.at)}</dd></div>
                <div><dt>时长</dt><dd>{formatDurationLong(row.durationMs)}</dd></div>
              </dl>
            </div>
          </div>
        )}

        {row.type === 'tool' && tab === 'args' && (
          <div className="ti-section-stack">
            <div className="ti-subhead">调用参数</div>
            <JsonViewer value={row.callArgs} defaultExpanded={3} />
          </div>
        )}

        {row.type === 'tool' && tab === 'result' && (
          <div className="ti-section-stack">
            <div className="ti-subhead">返回结果</div>
            <JsonViewer value={row.outcomeText} defaultExpanded={2} />
          </div>
        )}

        {row.type === 'tool' && tab === 'schema' && (
          <div className="ti-section-stack">
            <strong className="ti-mono-name ti-schema-title">{row.toolName}</strong>
            <p className="ti-schema-desc">{schema?.description || '该工具由当前角色工具箱动态注册。'}</p>
            <div className="ti-subhead">参数</div>
            <JsonViewer value={schema?.parameters || { type: 'object', properties: {} }} defaultExpanded={1} />
          </div>
        )}

        {row.type === 'tool' && tab === 'timing' && (
          <dl className="ti-kv ti-kv-spacious">
            <div><dt>开始时间</dt><dd className="ti-mono">{formatTimestamp(row.at)}</dd></div>
            <div><dt>时长</dt><dd>{formatDurationLong(row.durationMs)}</dd></div>
            <div><dt>计时来源</dt><dd>会话时间戳</dd></div>
            {row.callId && <div><dt>调用编号</dt><dd className="ti-mono">{row.callId}</dd></div>}
          </dl>
        )}

        {/* ── ASSISTANT INSPECTOR ── */}
        {row.type === 'assistant' && tab === 'overview' && (
          <div className="ti-section-stack">
            <dl className="ti-kv">
              <div><dt>来源</dt><dd>请求 #{metrics.requestIndex || row.turn || 1} ›</dd></div>
              <div><dt>状态</dt><dd>{statusText(row.status)}</dd></div>
              <div><dt>Token</dt><dd>{metrics.outputTokens ? `${metrics.outputTokens.toLocaleString('zh-CN')} tok` : metrics.totalTokens ? `${metrics.totalTokens.toLocaleString('zh-CN')} tok` : '—'}</dd></div>
              {metrics.modelId && <div><dt>模型</dt><dd className="ti-mono">{metrics.modelId}</dd></div>}
            </dl>
            <div className="ti-block">
              <button type="button" className="ti-block-head" onClick={() => setTab('preview')}>预览 <ChevronRight size={13} aria-hidden="true" /></button>
              {metrics.thinkingSummary && (
                <div className="ti-thinking">
                  <button type="button" className="ti-thinking-toggle" onClick={() => setThinkingOpen(v => !v)}>
                    <span>思考</span>
                    {thinkingOpen ? <ChevronDown size={13} aria-hidden="true" /> : <ChevronRight size={13} aria-hidden="true" />}
                  </button>
                  {thinkingOpen && <p className="ti-thinking-body">{metrics.thinkingSummary}</p>}
                </div>
              )}
              <div className="ti-text-preview">{row.text}</div>
            </div>
            <div className="ti-block">
              <div className="ti-block-head is-static">请求计时 <ChevronRight size={13} aria-hidden="true" /></div>
              <dl className="ti-kv">
                <div><dt>开始时间</dt><dd className="ti-mono">{formatTimestamp(row.at)}</dd></div>
                <div><dt>总时长</dt><dd>{formatDurationLong(metrics.durationMs)}</dd></div>
                <div><dt>首 token 延迟</dt><dd>{metrics.firstContentMs != null ? formatDurationLong(metrics.firstContentMs) : '—'}</dd></div>
                <div><dt>生成</dt><dd>{metrics.generationMs != null ? formatDurationLong(metrics.generationMs) : '—'}</dd></div>
                <div><dt>吞吐量</dt><dd>{metrics.throughput != null ? `${metrics.throughput} tok/s` : '—'}</dd></div>
              </dl>
            </div>
          </div>
        )}

        {row.type === 'assistant' && tab === 'preview' && (
          <div className="ti-section-stack">
            {metrics.thinkingSummary && (
              <div className="ti-thinking">
                <div className="ti-thinking-toggle"><span>思考</span></div>
                <p className="ti-thinking-body">{metrics.thinkingSummary}</p>
              </div>
            )}
            <pre className="ti-pre ti-pre-wrap">{row.text}</pre>
          </div>
        )}

        {row.type === 'assistant' && tab === 'raw' && (
          <JsonViewer value={{ role: 'assistant', turn: row.turn, step: row.step, runId: row.runId, metrics, content: row.text }} defaultExpanded={2} />
        )}

        {/* ── CONTEXT / COMPACTED / SKILL INSPECTOR ── */}
        {(row.type === 'context' || row.type === 'compacted') && tab === 'overview' && (
          <div className="ti-section-stack">
            <dl className="ti-kv">
              <div><dt>来源</dt><dd><button type="button" className="ti-inline-link" onClick={() => setTab('source')}>{!row.sourceLabel || row.sourceLabel === 'Compact-checkpoint' ? '会话上下文摘要' : row.sourceLabel} ›</button></dd></div>
              <div><dt>状态</dt><dd>{statusText(row.status)}</dd></div>
              <div><dt>时长</dt><dd>{formatDurationLong(row.durationMs ?? 0)}</dd></div>
            </dl>
            <div className="ti-block">
              <button type="button" className="ti-block-head" onClick={() => setTab('preview')}>预览 <ChevronRight size={13} aria-hidden="true" /></button>
              <div className="ti-context-preview">{row.preview || row.text}</div>
            </div>
          </div>
        )}

        {(row.type === 'context' || row.type === 'compacted') && tab === 'preview' && (
          <pre className="ti-pre ti-pre-wrap">{row.preview || row.text}</pre>
        )}

        {(row.type === 'context' || row.type === 'compacted') && tab === 'raw' && (
          <JsonViewer value={row.rawPayload || { sourceLabel: row.sourceLabel, preview: row.preview || row.text }} defaultExpanded={2} />
        )}

        {(row.type === 'context' || row.type === 'compacted') && tab === 'source' && (
          <dl className="ti-kv ti-kv-spacious">
            <div><dt>来源标识</dt><dd className="ti-mono">{!row.sourceLabel || row.sourceLabel === 'Compact-checkpoint' ? '会话上下文摘要' : row.sourceLabel}</dd></div>
            <div><dt>类型</dt><dd>{row.contextKind === 'skill' ? '技能指令注入' : '上下文压缩摘要'}</dd></div>
            <div><dt>时间</dt><dd className="ti-mono">{formatTimestamp(row.at)}</dd></div>
            {row.contextKind === 'skill' ? (
              <>
                <div><dt>技能编号</dt><dd className="ti-mono">{row.skillId || '—'}</dd></div>
                <div><dt>技能名称</dt><dd>{row.skillName || '—'}</dd></div>
                <div><dt>版本</dt><dd>{row.skillVersion ? `v${row.skillVersion}` : '—'}</dd></div>
                {row.skillSha256 && <div><dt>SHA-256</dt><dd className="ti-mono">{row.skillSha256}</dd></div>}
              </>
            ) : (
              <>
                <div><dt>压缩前消息</dt><dd>{row.beforeMessages ?? '—'} 条</dd></div>
                <div><dt>压缩后消息</dt><dd>{row.afterMessages ?? 1} 条</dd></div>
                <div><dt>压缩前字符</dt><dd>{row.beforeChars != null ? row.beforeChars.toLocaleString('zh-CN') : '—'}</dd></div>
                <div><dt>压缩后字符</dt><dd>{row.afterChars != null ? row.afterChars.toLocaleString('zh-CN') : '—'}</dd></div>
              </>
            )}
          </dl>
        )}

        {/* ── USER / MODEL INSPECTOR ── */}
        {(row.type === 'user' || row.type === 'model') && tab === 'overview' && (
          <div className="ti-section-stack">
            <dl className="ti-kv">
              <div><dt>类型</dt><dd>{badgeText}</dd></div>
              <div><dt>时间</dt><dd className="ti-mono">{formatTimestamp(row.at)}</dd></div>
              {row.durationMs != null && <div><dt>时长</dt><dd>{formatDurationLong(row.durationMs)}</dd></div>}
            </dl>
            <div className="ti-block">
              <div className="ti-block-head is-static">内容</div>
              <pre className="ti-pre ti-pre-wrap">{row.text}</pre>
            </div>
          </div>
        )}

        {(row.type === 'user' || row.type === 'model') && tab === 'raw' && (
          <JsonViewer value={row} defaultExpanded={2} />
        )}
      </div>
    </aside>
  );
}
