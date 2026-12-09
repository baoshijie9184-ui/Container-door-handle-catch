import React, { Suspense, lazy, useState } from 'react';
import { Markdown } from '@agentscope-ai/chat';
import { Tooltip } from 'antd';
import { Activity, Check, Copy } from 'lucide-react';
import { businessDate } from '../../frontend/src/utils/beijingTime';
import { ChatFileReferences } from './ChatFileReferences';
import { ExecutionTimeline } from './ExecutionTimeline';

const DynamicResults = lazy(() => import('./DynamicResults').then(module => ({ default: module.DynamicResults })));

export function WorkbenchMessage({
  text = '',
  fileRefs = null,
  role = 'assistant',
  createdAt,
  status,
  references = [],
  sessionId,
  onFollowUp,
  surfaces,
  businessBase = '',
  execution,
  runId,
  controlRun,
  executionClockStatus,
  executionSourceWallTimes
}) {
  const [copied, setCopied] = useState(false), [copyError, setCopyError] = useState('');
  const time = businessDate(createdAt);
  const timeLabel = time && !Number.isNaN(time.valueOf())
    ? time.toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit', timeZone: 'Asia/Shanghai' })
    : '';
  const effectiveRunId = runId || controlRun?.runId || '';
  const traceHref = effectiveRunId ? `${businessBase || '/'}#/agent/trace?runId=${encodeURIComponent(effectiveRunId)}` : '';
  const generating = status === 'generating';

  async function copy() {
    try {
      await navigator.clipboard.writeText(text);
      setCopied(true);
      setCopyError('');
      setTimeout(() => setCopied(false), 1800);
    } catch {
      setCopyError('复制失败，请选择正文后复制');
    }
  }

  if (role === 'user') {
    return (
      <article className="workbench-message user">
        {text && (
          <div className="message-body">
            <Markdown content={text} />
          </div>
        )}
        {fileRefs?.ids?.length > 0 && <ChatFileReferences data={fileRefs} />}
        {(text || timeLabel || copyError) && (
          <footer className="dsh-turn-tail dsh-user-actions">
            {timeLabel && <time className="dsh-turn-time" dateTime={createdAt}>{timeLabel}</time>}
            {text && (
              <Tooltip title={copied ? '已复制' : '复制'}>
                <button
                  type="button"
                  className="dsh-action-btn"
                  aria-label={copied ? '已复制消息' : '复制消息'}
                  onClick={copy}
                >
                  {copied ? <Check size={14} /> : <Copy size={14} />}
                </button>
              </Tooltip>
            )}
            {copyError && <small role="status">{copyError}</small>}
          </footer>
        )}
      </article>
    );
  }

  return (
    <article className="workbench-message assistant">
      {(execution || effectiveRunId || generating) && (
        <ExecutionTimeline
          key={JSON.stringify([sessionId, effectiveRunId || 'live'])}
          state={execution}
          sessionId={sessionId}
          runId={runId}
          controlRun={controlRun}
          executionClockStatus={executionClockStatus}
          executionSourceWallTimes={executionSourceWallTimes}
          businessBase={businessBase}
        />
      )}
      {text && (
        <div className="message-body">
          <Markdown content={text} cursor={generating} />
        </div>
      )}
      {fileRefs?.ids?.length > 0 && <ChatFileReferences data={fileRefs} />}
      {(references.length > 0 || Object.keys(surfaces || {}).length > 0) && (
        <Suspense fallback={<p className="a2ui-placeholder" role="status">正在加载分析结果</p>}>
          <DynamicResults
            businessBase={businessBase}
            references={references}
            sessionId={sessionId}
            onFollowUp={onFollowUp}
            initialSurfaces={surfaces}
          />
        </Suspense>
      )}
      {generating ? (
        <div className="dsh-running-tail" role="status" aria-live="polite">
          <span className="dsh-running-dot" aria-hidden="true" />
          <span>{text ? '正在输出回答…' : '深度处理中…'}</span>
        </div>
      ) : (
        (text || traceHref || timeLabel || status || copyError) && (
          <footer className="dsh-turn-tail">
            {text && (
              <Tooltip title={copied ? '已复制' : '复制正文'}>
                <button
                  type="button"
                  className="dsh-action-btn"
                  aria-label={copied ? '已复制正文' : '复制正文'}
                  onClick={copy}
                >
                  {copied ? <Check size={14} /> : <Copy size={14} />}
                </button>
              </Tooltip>
            )}
            {traceHref && (
              <a className="dsh-action-btn" href={traceHref} title="查看本轮执行轨迹">
                <Activity size={13} aria-hidden="true" />
                <span>轨迹</span>
              </a>
            )}
            {status === 'error' && <span className="dsh-badge is-error">未完成</span>}
            {status === 'interrupted' && <span className="dsh-badge">已停止</span>}
            {timeLabel && <time className="dsh-turn-time" dateTime={createdAt}>{timeLabel}</time>}
            {copyError && <small role="status">{copyError}</small>}
          </footer>
        )
      )}
    </article>
  );
}
