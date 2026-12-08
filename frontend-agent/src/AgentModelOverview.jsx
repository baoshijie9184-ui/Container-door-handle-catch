import React, { useMemo, useState } from 'react';
import {
  Blocks,
  BookText,
  ChartColumn,
  Check,
  Cpu,
  KeyRound,
  Plug,
  RefreshCw,
  Search,
  ShieldCheck,
  Sparkles,
  TriangleAlert,
  Workflow,
  X
} from 'lucide-react';
import StatusBadge from './StatusBadge';
import {
  agentConfigText,
  agentConfigFlag,
  agentConfigNumber,
  agentConfigDuration,
  agentFallbackOrder,
  agentModelCircuit,
  agentCapabilityLabel
} from '../../frontend/src/utils/agentCatalogPresentation';
import {
  filterModelsByProviderAndQuery,
  protocolLabel,
  providerMeta,
  stripProviderPrefix,
  summarizeProviders
} from '../../frontend/src/utils/ccSwitchProviders';
import '../../frontend/src/assets/agent-service-overview.css';

export default function AgentModelOverview({
  catalog,
  modelCatalog,
  catalogLoading,
  modelLoading,
  catalogError,
  modelError,
  authRequired,
  onRefresh,
  activeSessionModel = '',
  canSwitchModel = false,
  onSelectModel,
  loginHref,
  traceHref,
  actionsHref,
  reportsHref,
  modelQuotasHref,
  modelConfigHref,
  mcpHref,
  skillsHref,
  pluginsHref,
  memoryHref
}) {
  const [tab, setTab] = useState('providers');
  const [providerFilter, setProviderFilter] = useState('all');
  const [query, setQuery] = useState('');

  const models = Array.isArray(modelCatalog?.models) ? modelCatalog.models : [];
  const agents = Array.isArray(catalog?.agents) ? catalog.agents : [];
  const order = agentFallbackOrder(modelCatalog?.fallbackModels);
  const version = agentConfigNumber(modelCatalog?.configVersion);

  const providerTabs = useMemo(
    () =>
      summarizeProviders({
        models,
        fallbackModels: order || [],
        defaultModel: modelCatalog?.selectedModel || ''
      }).filter(item => item.total > 0),
    [models, order, modelCatalog?.selectedModel]
  );

  const matching = useMemo(
    () =>
      filterModelsByProviderAndQuery(models, {
        provider: providerFilter,
        query
      }),
    [models, providerFilter, query]
  );

  const quickLinks = [
    modelConfigHref && { label: '供应商', href: modelConfigHref, icon: KeyRound },
    mcpHref && { label: 'MCP（工具协议）', href: mcpHref, icon: Plug },
    skillsHref && { label: 'Skills（技能）', href: skillsHref, icon: Sparkles },
    pluginsHref && { label: '插件', href: pluginsHref, icon: Blocks },
    memoryHref && { label: '提示词', href: memoryHref, icon: BookText },
    modelQuotasHref && { label: '用量统计', href: modelQuotasHref, icon: ChartColumn },
    traceHref && { label: '执行记录', href: traceHref, icon: Workflow },
    actionsHref && { label: '操作确认', href: actionsHref, icon: ShieldCheck }
  ].filter(Boolean);

  return (
    <div className="agent-service-overview cc-drawer">
      <header className="agent-service-heading">
        <div className="cc-drawer-tabs" role="tablist" aria-label="供应商与能力分类">
          <button
            type="button"
            role="tab"
            aria-selected={tab === 'providers'}
            className={tab === 'providers' ? 'active' : ''}
            onClick={() => setTab('providers')}
          >
            <Cpu size={14} aria-hidden="true" />
            <span>供应商与模型</span>
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={tab === 'capabilities'}
            className={tab === 'capabilities' ? 'active' : ''}
            onClick={() => setTab('capabilities')}
          >
            <Workflow size={14} aria-hidden="true" />
            <span>能力与入口</span>
          </button>
        </div>
        <button
          type="button"
          className="cc-drawer-refresh"
          disabled={catalogLoading || modelLoading}
          onClick={onRefresh}
        >
          <RefreshCw size={13} aria-hidden="true" />
          <span>刷新</span>
        </button>
      </header>

      {authRequired && (
        <p className="agent-service-error" role="alert">
          <TriangleAlert size={14} aria-hidden="true" />
          <span>
            当前目录需要重新验证账号。<a href={loginHref}>前往登录</a>
          </span>
        </p>
      )}

      {tab === 'providers' ? (
        <section className="agent-service-config" aria-label="API-Key 供应商与模型" aria-busy={modelLoading}>
          {modelLoading && (
            <p className="agent-service-note" role="status">
              {modelCatalog ? '正在重新读取，下方为上次读取的目录' : '正在读取模型目录与备用设置'}
            </p>
          )}
          {modelError && (
            <p className="agent-service-error" role="alert">
              {modelError}
              {modelCatalog ? '；下方保留上次读取的配置，请重新核对。' : ''}
            </p>
          )}

          {modelCatalog ? (
            <>
              <div className="cc-drawer-summary">
                <div className="cc-drawer-summary-row">
                  <span>服务默认</span>
                  <strong>{stripProviderPrefix(agentConfigText(modelCatalog.selectedModel))}</strong>
                </div>
                <div className="cc-drawer-summary-row">
                  <span>当前会话</span>
                  <strong>
                    {activeSessionModel ? stripProviderPrefix(activeSessionModel) : '跟随服务默认'}
                  </strong>
                  {activeSessionModel && canSwitchModel && (
                    <button
                      type="button"
                      className="cc-mini-link"
                      onClick={() => onSelectModel?.('')}
                    >
                      恢复默认
                    </button>
                  )}
                </div>
                <div className="cc-drawer-meta-pills">
                  <span className="cc-drawer-pill">版本 {version === null ? '未记录' : `V${version}`}</span>
                  <span className="cc-drawer-pill">
                    自动备用 {agentConfigFlag(modelCatalog.fallbackEnabled)}
                    {modelCatalog.fallbackEnabled && modelCatalog.freeTierFallbackOnly ? ' · 免费层' : ''}
                  </span>
                  <span className="cc-drawer-pill">
                    首响应 {agentConfigDuration(modelCatalog.firstTokenTimeoutMs)}
                  </span>
                </div>
              </div>

              {providerTabs.length > 0 && (
                <div className="cc-drawer-provider-pills" role="group" aria-label="按供应商筛选">
                  <button
                    type="button"
                    className={providerFilter === 'all' ? 'active' : ''}
                    onClick={() => setProviderFilter('all')}
                  >
                    全部 {models.length}
                  </button>
                  {providerTabs.map(item => (
                    <button
                      key={item.key}
                      type="button"
                      className={providerFilter === item.key ? 'active' : ''}
                      onClick={() => setProviderFilter(item.key)}
                    >
                      <span
                        className="cc-drawer-badge-xs"
                        style={{ color: item.color, background: item.bg, borderColor: item.border }}
                        aria-hidden="true"
                      >
                        {item.code}
                      </span>
                      <span>{item.shortLabel}</span>
                      <small>{item.total}</small>
                    </button>
                  ))}
                </div>
              )}

              <label className="agent-model-search" htmlFor="agent-service-model-search">
                <span>
                  <Search size={14} aria-hidden="true" />
                  <input
                    id="agent-service-model-search"
                    value={query}
                    placeholder="搜索模型名或供应商"
                    onChange={event => setQuery(event.target.value)}
                    onKeyDown={event => {
                      if (event.key === 'Escape' && query) {
                        event.preventDefault();
                        event.stopPropagation();
                        setQuery('');
                      }
                    }}
                  />
                  {query && (
                    <button type="button" aria-label="清除模型搜索" onClick={() => setQuery('')}>
                      <X size={14} aria-hidden="true" />
                    </button>
                  )}
                </span>
              </label>

              <p className="agent-service-count">
                显示 {matching.length} / {models.length} 个模型
              </p>

              <ul className="cc-drawer-model-list">
                {matching.map(model => {
                  const meta = providerMeta(model.id);
                  const circuit = agentModelCircuit(model);
                  const isCurrentSession = activeSessionModel === model.id;
                  const isDefault = model.selected === true;
                  const switchable = canSwitchModel && model.configured !== false && !isCurrentSession;
                  return (
                    <li
                      key={model.id}
                      className={`cc-drawer-model-card${isCurrentSession ? ' is-current' : ''}${
                        model.configured === false ? ' is-unconfigured' : ''
                      }`}
                    >
                      <div className="cc-drawer-model-top">
                        <span
                          className="cc-drawer-badge"
                          style={{ color: meta.color, background: meta.bg, borderColor: meta.border }}
                          aria-hidden="true"
                        >
                          {meta.code}
                        </span>
                        <div className="cc-drawer-model-copy">
                          <strong>{agentConfigText(model.model, stripProviderPrefix(model.id))}</strong>
                          <small>
                            {meta.label}
                            {model.protocol ? ` · ${protocolLabel(model.protocol)}` : ''}
                          </small>
                        </div>
                        {onSelectModel &&
                          (isCurrentSession ? (
                            <span className="cc-drawer-active-tag">
                              <Check size={12} aria-hidden="true" />
                              当前
                            </span>
                          ) : (
                            <button
                              type="button"
                              className="cc-drawer-use-btn"
                              disabled={!switchable}
                              title={
                                model.configured === false
                                  ? '该模型尚未配置 API Key（接口密钥）'
                                  : !canSwitchModel
                                  ? '当前会话正在运行或未就绪'
                                  : '将当前会话切换到此模型'
                              }
                              onClick={() => onSelectModel(model.id)}
                            >
                              使用
                            </button>
                          ))}
                      </div>
                      <div className="cc-drawer-model-flags">
                        {isDefault && (
                          <span className="agent-service-label" data-tone="primary">
                            服务默认
                          </span>
                        )}
                        <span className="agent-service-label" data-tone="info">
                          {model.configured === true
                            ? '已配置'
                            : model.configured === false
                            ? '未配置'
                            : '状态未记录'}
                        </span>
                        <span className="agent-service-label" data-tone={circuit.tone}>
                          {circuit.label}
                        </span>
                      </div>
                      {circuit.note && <p className="agent-service-note">{circuit.note}</p>}
                    </li>
                  );
                })}
              </ul>

              {!matching.length && (
                <p className="agent-service-empty">
                  <Search size={16} aria-hidden="true" />
                  <span>
                    {query.trim() || providerFilter !== 'all'
                      ? '没有匹配的模型，可清除筛选条件后再查看。'
                      : '本次目录没有返回模型条目。'}
                  </span>
                </p>
              )}

              {modelCatalog.fallbackEnabled === true && (
                <details className="cc-drawer-fallback">
                  <summary>自动备用顺序（{order?.length || 0}）</summary>
                  {order?.length ? (
                    <ol>
                      {order.map(id => (
                        <li key={id}>{id}</li>
                      ))}
                    </ol>
                  ) : (
                    <p className="agent-service-note">
                      {order === null ? '备用顺序未完整读取' : '本次目录未返回备用候选，请到供应商配置核对'}
                    </p>
                  )}
                </details>
              )}
            </>
          ) : (
            !modelLoading && !modelError && <p className="agent-service-note">模型目录尚未读取</p>
          )}
        </section>
      ) : (
        <section className="agent-service-config" aria-label="能力与功能入口" aria-busy={catalogLoading}>
          {quickLinks.length > 0 && (
            <div className="cc-drawer-links" aria-label="智能体中心快捷入口">
              {quickLinks.map(link => {
                const Icon = link.icon;
                return (
                  <a key={link.label} href={link.href} className="cc-drawer-link-card">
                    <Icon size={15} aria-hidden="true" />
                    <span>{link.label}</span>
                  </a>
                );
              })}
            </div>
          )}

          <h4 className="cc-drawer-subhead">
            <Workflow size={15} aria-hidden="true" />
            <span>当前账号授权能力</span>
          </h4>
          {catalogLoading && (
            <p className="agent-service-note" role="status">
              正在读取当前账号能力目录
            </p>
          )}
          {catalogError && (
            <p className="agent-service-error" role="alert">
              {catalogError}
            </p>
          )}
          {catalog ? (
            <>
              <div className="agent-service-mode">
                <StatusBadge domain="agentMode" code={catalog.mode} />
                <span>已授权 {agents.length} 项专业能力</span>
              </div>
              <ul className="cc-drawer-cap-list">
                {agents.map(agent => (
                  <li key={agent.id}>
                    <strong>{agentCapabilityLabel(agent)}</strong>
                    <p>{agentConfigText(agent.description, '能力说明未记录')}</p>
                  </li>
                ))}
              </ul>
              {catalog.reportsEnabled === true && reportsHref && (
                <p className="agent-service-note">
                  可查询授权报告{catalog.reportDraftsEnabled === true ? '并保存本人草稿' : ''}，提交与审批在
                  <a href={reportsHref}>报告与审批</a>进行。
                </p>
              )}
            </>
          ) : (
            !catalogLoading && !catalogError && <p className="agent-service-note">能力目录尚未读取</p>
          )}
        </section>
      )}
    </div>
  );
}
