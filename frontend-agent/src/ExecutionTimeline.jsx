import React, { useEffect, useId, useRef, useState } from 'react';
import { Markdown } from '@agentscope-ai/chat';
import {
  Check,
  ChevronDown,
  Copy,
  FileCheck,
  FileText,
  FolderOpen,
  Globe,
  ListChecks,
  LoaderCircle,
  MessageCircleQuestion,
  Network,
  PenLine,
  Search,
  Sparkles,
  Wrench
} from 'lucide-react';
import {
  INITIAL_VISIBLE_SUBCALLS,
  ToolExecutionReader,
  toolRows,
  mergeModelEvents,
  modelRouteRows,
  toolStatus,
  executionClockHint,
  processHeading,
  processDuration,
  buildHarnessProcessTree,
  buildHarnessTurnMeta,
  deriveTurnUsageStats
} from '../../frontend/src/utils/toolExecution';
import '../../frontend/src/assets/tool-execution.css';

const kindIcons = {
  think: Sparkles,
  read: FileText,
  list: FolderOpen,
  write: PenLine,
  web: Globe,
  plan: ListChecks,
  ask: MessageCircleQuestion,
  delegate: Network,
  report: FileCheck,
  query: Search,
  tool: Wrench
};

const running = status => ['calling', 'awaiting-result'].includes(status);

function HarnessNode({ node, traceHref }) {
  const [expanded, setExpanded] = useState(Boolean(node.nodeType === 'reasoning' && node.running && node.hasThinking));
  const [showAllChildren, setShowAllChildren] = useState(false);
  const [copied, setCopied] = useState(false);
  const prevRunning = useRef(node.running);

  useEffect(() => {
    if (node.nodeType === 'reasoning') {
      if (node.running && node.hasThinking) setExpanded(true);
      else if (prevRunning.current && !node.running) setExpanded(false);
    }
    prevRunning.current = node.running;
  }, [node.nodeType, node.running, node.hasThinking]);

  const expandable = node.nodeType === 'reasoning'
    ? Boolean(node.hasThinking || node.modelText)
    : true;

  const collapsedText = node.nodeType === 'reasoning'
    ? (expanded && node.hasThinking ? '' : (node.preview || (node.running ? '正在分析请求…' : '')))
    : (node.errorPreview || node.target || '');

  const children = node.children || [];
  const visibleChildren = showAllChildren || children.length <= INITIAL_VISIBLE_SUBCALLS
    ? children
    : children.slice(0, INITIAL_VISIBLE_SUBCALLS);
  const hiddenCount = showAllChildren ? 0 : Math.max(0, children.length - INITIAL_VISIBLE_SUBCALLS);

  const Icon = kindIcons[node.kind] || Wrench;

  async function copyTool() {
    const content = [
      `${node.title} (${node.name})`,
      `状态: ${toolStatus(node.status)}`,
      node.id ? `调用编号: ${node.id}` : '',
      node.agent ? `执行助手: ${node.agent}` : '',
      node.durationText ? `耗时: ${node.durationText}` : '',
      node.inputText ? `输入:\n${node.inputText}` : '',
      node.outputText ? `输出:\n${node.outputText}` : ''
    ].filter(Boolean).join('\n');
    try {
      await navigator.clipboard.writeText(content);
      setCopied(true);
      setTimeout(() => setCopied(false), 1800);
    } catch {
      setCopied(false);
    }
  }

  return (
    <div
      className={`dsh-node ${expanded ? 'is-open' : ''} ${node.nodeType === 'reasoning' ? 'dsh-reasoning-node' : 'dsh-tool-node'}`}
      data-kind={node.kind}
      data-status={node.status}
    >
      <div className="dsh-row-header">
        <button
          type="button"
          className={`dsh-row ${node.running ? 'is-running' : ''}`}
          data-expandable={expandable ? 'true' : undefined}
          data-status={node.status}
          aria-expanded={expandable ? expanded : undefined}
          onClick={() => { if (expandable) setExpanded(v => !v); }}
        >
          <span className="dsh-leading" aria-hidden="true">
            {node.running ? (
              <LoaderCircle size={14} className="reply-process-spin" />
            ) : (
              <>
                <span className="dsh-icon-idle"><Icon size={14} /></span>
                {expandable && <span className="dsh-chevron-hover"><ChevronDown size={13} /></span>}
              </>
            )}
          </span>
          <span className="dsh-row-content">
            <span className="dsh-title">{node.title}</span>
            {collapsedText && (
              <>
                <span className="dsh-sep" aria-hidden="true" />
                <span
                  className={`dsh-summary process-step-desc ${node.nodeType === 'reasoning' && node.running ? 'is-streaming' : ''} ${node.nodeType === 'tool' && node.underlineTarget && !node.errorPreview ? 'is-underline' : ''} ${node.errorPreview || node.status === 'failed' ? 'is-error' : ''}`}
                  title={collapsedText}
                >
                  {collapsedText}
                </span>
              </>
            )}
          </span>
        </button>
        <span className="dsh-accessory">
          {node.recovered && <span className="dsh-badge is-recovered">备用已响应</span>}
          {node.status === 'failed' ? (
            <span className="dsh-badge is-error">失败</span>
          ) : node.status === 'unconfirmed' ? (
            <span className="dsh-badge">未确认</span>
          ) : null}
          {children.length > 0 && <span className="dsh-subcall-count">×{children.length}</span>}
          {node.durationText && <span className="dsh-duration">{node.durationText}</span>}
        </span>
      </div>

      {expanded && node.nodeType === 'reasoning' && (
        <div className="dsh-think-body">
          {node.hasThinking && (
            <div className="dsh-think-prose">
              <Markdown content={node.thinking} />
            </div>
          )}
          <div className="dsh-think-meta">
            {node.agent && <span>助手 {node.agent}</span>}
            {node.modelText && <span>模型 {node.modelText}</span>}
            {typeof node.firstContentMs === 'number' && <span>首字 {node.firstContentMs} ms</span>}
            {node.durationText && <span>耗时 {node.durationText}</span>}
          </div>
        </div>
      )}

      {expanded && node.nodeType === 'tool' && (
        <div className="dsh-io-card">
          <header className="dsh-io-head">
            <div className="dsh-io-meta">
              <span className="dsh-io-tool-id">{node.name}</span>
              {node.agent && <span>· {node.agent}</span>}
              <span>· {toolStatus(node.status)}</span>
              {node.durationText && <span>· {node.durationText}</span>}
            </div>
            <div className="dsh-io-actions">
              {traceHref && <a className="dsh-io-btn" href={traceHref}>轨迹</a>}
              <button type="button" className="dsh-io-btn" aria-label={copied ? '已复制调用记录' : '复制工具调用记录'} onClick={copyTool}>
                {copied ? <Check size={12} /> : <Copy size={12} />}
                <span>{copied ? '已复制' : '复制'}</span>
              </button>
            </div>
          </header>
          <div className="dsh-io-grid">
            <span className="dsh-io-label">输入</span>
            <pre className="dsh-io-value">{node.inputText || '无参数'}</pre>
            <div className="dsh-io-divider" />
            <span className="dsh-io-label">输出</span>
            <pre className="dsh-io-value" data-error={node.status === 'failed' ? 'true' : undefined}>
              {node.outputText || (node.running ? '等待返回…' : toolStatus(node.status))}
            </pre>
          </div>
        </div>
      )}

      {children.length > 0 && (
        <ol className="dsh-subcall-list">
          {visibleChildren.map(child => (
            <li key={child.key}><HarnessNode node={child} traceHref={traceHref} /></li>
          ))}
          {hiddenCount > 0 && (
            <li>
              <button type="button" className="dsh-subcall-more" onClick={() => setShowAllChildren(true)}>
                展开其余 {hiddenCount} 项子调用
              </button>
            </li>
          )}
        </ol>
      )}
    </div>
  );
}

export function ExecutionTimeline({ state, sessionId, runId, controlRun, executionClockStatus, executionSourceWallTimes, businessBase = '' }) {
  const [saved, setSaved] = useState({ events: [], models: [], modelCompletions: [], known: false, complete: true });
  const reader = useRef(null), root = useRef(null), mountedAt = useRef(Date.now()), bodyId = useId();
  const source = runId || controlRun?.runId || '', phase = state?.phase || controlRun?.phase || saved.phase || 'finished';
  const active = ['connecting', 'running', 'RUNNING', 'REMOTE_RUNNING', 'WAITING_CHILD', 'PAUSE_REQUESTED'].includes(phase);
  const [open, setOpen] = useState(active), [now, setNow] = useState(Date.now());

  useEffect(() => {
    const client = new ToolExecutionReader({ onChange: setSaved });
    reader.current = client;
    setSaved(client.open(sessionId, source, active));
    return () => client.close();
  }, [sessionId, source]);

  useEffect(() => {
    reader.current?.setActive(active);
    setOpen(active);
    setNow(Date.now());
    if (!active) return;
    const timer = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(timer);
  }, [active]);

  useEffect(() => {
    if (active || !source || typeof IntersectionObserver === 'undefined' || !root.current) return;
    const observer = new IntersectionObserver(entries => {
      if (entries.some(entry => entry.isIntersecting)) {
        observer.disconnect();
        reader.current?.read();
      }
    }, { rootMargin: '200px' });
    observer.observe(root.current);
    return () => observer.disconnect();
  }, [source, active]);

  const rows = (saved.denied ? [] : toolRows(saved.events, state?.tools))
    .map(tool => !active && running(tool.status) ? { ...tool, status: 'unconfirmed' } : tool);
  const mergedModels = saved.denied ? [] : mergeModelEvents(saved.models, state?.modelEvents);
  const routes = saved.denied ? [] : modelRouteRows(mergedModels, active ? 'RUNNING' : saved.phase);
  const known = !!state || saved.known;

  if (!rows.length && !routes.length && !source && !active) return null;

  const treeNodes = buildHarnessProcessTree(routes, rows, { active });
  const turnMeta = buildHarnessTurnMeta(treeNodes, rows, routes);
  const recorded = processDuration(saved.startedAt, active ? '' : saved.endedAt, now);
  const elapsedMs = recorded ?? (active ? now - mountedAt.current : null);
  const heading = processHeading(phase, active, elapsedMs);
  const usageStats = deriveTurnUsageStats(saved, routes, rows, elapsedMs);
  const hasUsagePills = Boolean(usageStats.modelId || usageStats.totalTokens !== null || typeof usageStats.firstContentMs === 'number');
  const traceHref = source ? `${businessBase || '/'}#/agent/trace?runId=${encodeURIComponent(source)}` : '';

  function toggle() {
    const value = !open;
    setOpen(value);
    if (value && source && !saved.denied && (!saved.known || !saved.complete || saved.phase === 'RUNNING')) {
      reader.current?.read();
    }
  }

  return (
    <section ref={root} className={`reply-process execution-timeline ${open ? 'is-open' : ''} ${active ? 'is-active' : ''}`}>
      <button type="button" className="reply-process-heading" aria-expanded={open} aria-controls={bodyId} onClick={toggle}>
        {active && <LoaderCircle size={13} className="reply-process-spin" aria-hidden="true" />}
        <span className="reply-process-title">{heading}</span>
        {!open && turnMeta.summaryText && <span className="reply-process-meta">{turnMeta.summaryText}</span>}
        <ChevronDown size={13} className="reply-process-chevron" aria-hidden="true" />
        {executionClockStatus === 'UNRESOLVED' ? (
          <small title={executionClockHint(executionClockStatus, executionSourceWallTimes)}>历史关联时区未确认</small>
        ) : (
          traceHref && !active && <a className="reply-process-trace-link" href={traceHref} onClick={e => e.stopPropagation()}>查看轨迹</a>
        )}
      </button>
      <div id={bodyId} className="reply-process-body" hidden={!open}>
        {treeNodes.length > 0 && (
          <ol className="reply-process-steps">
            {treeNodes.map(node => (
              <li key={node.key}><HarnessNode node={node} traceHref={traceHref} /></li>
            ))}
          </ol>
        )}
        {!active && hasUsagePills && (
          <div className="dsh-stats-strip" aria-label="本轮调用统计">
            {usageStats.modelId && <span className="dsh-stat-pill">{usageStats.modelId}</span>}
            {usageStats.totalTokens !== null && (
              <span className="dsh-stat-pill">
                用量 {usageStats.totalTokens.toLocaleString('zh-CN')} tok（输入 {usageStats.inputTokens} / 输出 {usageStats.outputTokens}）
              </span>
            )}
            {typeof usageStats.firstContentMs === 'number' && <span className="dsh-stat-pill">首字 {usageStats.firstContentMs} ms</span>}
          </div>
        )}
        {!treeNodes.length && !saved.error && (
          <p className="tool-execution-notice">{!known || active ? '正在分析请求…' : '本轮未记录模型或工具调用'}</p>
        )}
        {saved.known && !saved.complete && !saved.error && (
          <button type="button" className="tool-execution-reload" onClick={() => reader.current?.read()}>继续读取记录</button>
        )}
        {saved.truncated && <p className="tool-execution-notice">当前仅展示近期记录</p>}
        {saved.error && (
          <p className="tool-execution-notice" role="status">
            {saved.error}
            {!saved.denied && <button type="button" className="tool-execution-reload" onClick={() => reader.current?.read()}>重新读取</button>}
          </p>
        )}
      </div>
    </section>
  );
}
