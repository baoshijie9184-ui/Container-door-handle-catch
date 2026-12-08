const assert = require('node:assert/strict')
const test = require('node:test')
const path = require('node:path')
const { pathToFileURL } = require('node:url')
const { readFrontendFile, readProjectFile } = require('./helpers/project-source.cjs')

const helperUrl = pathToFileURL(path.resolve(__dirname, '..', 'src', 'utils', 'ccSwitchProviders.js')).href

test('ccSwitchProviders normalizes providers, groups summaries, and filters cleanly', async () => {
  const {
    normalizeProviderKey,
    providerKeyFromModelId,
    protocolLabel,
    stripProviderPrefix,
    summarizeProviders,
    filterModelsByProviderAndQuery,
    fallbackIndexOf
  } = await import(helperUrl)

  assert.equal(normalizeProviderKey('openai-official'), 'openai')
  assert.equal(providerKeyFromModelId('dashscope:qwen3.5-plus'), 'dashscope')
  assert.equal(providerKeyFromModelId('openai-official:gpt-5.4'), 'openai')
  assert.equal(providerKeyFromModelId('gemini:gemini-2.5-flash'), 'gemini')
  assert.equal(stripProviderPrefix('deepseek:deepseek-chat'), 'deepseek-chat')
  assert.equal(protocolLabel('CHAT_COMPLETIONS'), 'CHAT_COMPLETIONS（对话补全接口）')
  assert.equal(protocolLabel('RESPONSES'), 'RESPONSES（响应接口）')
  assert.equal(protocolLabel('GENERATE_CONTENT'), 'GENERATE_CONTENT（内容生成接口）')

  const models = [
    { id: 'dashscope:qwen3.5-plus', enabled: true, healthState: 'CLOSED' },
    { id: 'dashscope:qwen-turbo', enabled: false, healthState: 'CLOSED' },
    { id: 'deepseek:deepseek-chat', enabled: true, healthState: 'OPEN' },
    { id: 'gemini:gemini-2.5-flash', enabled: true, healthState: 'CLOSED' }
  ]
  const summaries = summarizeProviders({
    models,
    credentials: { dashscope: true, deepseek: true, openai: false, gemini: true },
    fallbackModels: ['gemini:gemini-2.5-flash'],
    defaultModel: 'dashscope:qwen3.5-plus'
  })

  const ds = summaries.find(s => s.key === 'deepseek')
  assert.equal(ds.total, 1)
  assert.equal(ds.enabled, 1)
  assert.equal(ds.openCircuits, 1)
  assert.equal(ds.configured, true)

  const bl = summaries.find(s => s.key === 'dashscope')
  assert.equal(bl.total, 2)
  assert.equal(bl.enabled, 1)
  assert.equal(bl.hasDefault, true)

  assert.equal(filterModelsByProviderAndQuery(models, { provider: 'dashscope', mode: 'enabled' }).length, 1)
  assert.equal(filterModelsByProviderAndQuery(models, { provider: 'all', query: '百炼' }).length, 2)
  assert.equal(fallbackIndexOf('gemini:gemini-2.5-flash', ['gemini:gemini-2.5-flash']), 0)
  assert.equal(fallbackIndexOf('deepseek:deepseek-chat', ['gemini:gemini-2.5-flash']), -1)
})

test('CC Switch API-Key scope excludes direct/local-routing proxy modes and keeps required hubs', () => {
  const layoutSrc = readFrontendFile('src', 'layout', 'index.vue')
  const configSrc = readFrontendFile('src', 'views', 'AgentModelConfig.vue')
  const quotaSrc = readFrontendFile('src', 'views', 'AgentLlmManagement.vue')
  const overviewSrc = readProjectFile('frontend-agent', 'src', 'AgentModelOverview.jsx')

  // Required CC Switch hubs in Agent rail
  for (const label of ['供应商', 'MCP 工具', '技能管理', '插件', '个人记忆', '会话', '用量统计']) {
    assert.ok(layoutSrc.includes(label), `layout rail missing ${label}`)
  }

  // Strictly API-Key mode: no Direct/Routing/Aggregation mode tabs or Local Routing proxy settings
  for (const forbidden of ['本地路由', '开始路由', '监听端口', '月之暗面']) {
    assert.ok(!configSrc.includes(forbidden), `AgentModelConfig must not include ${forbidden}`)
    assert.ok(!overviewSrc.includes(forbidden), `AgentModelOverview must not include ${forbidden}`)
  }

  // Credentials remain never persisted in browser storage
  assert.doesNotMatch(configSrc, /localStorage|sessionStorage/)
  assert.ok(quotaSrc.includes('cc-usage-header'))
  assert.ok(quotaSrc.includes(':provider="providerFilter"'))
  assert.ok(quotaSrc.includes('showUnconfigured = ref(supervisor.value)'), 'supervisor 已登记模型 should show registered unconfigured providers such as DeepSeek by default')
  assert.doesNotMatch(quotaSrc, /ProviderBudgetPanel|provider-budgets/)
  assert.ok(overviewSrc.includes('onSelectModel'))

  // Remaining Agent Hub pages adopt the unified CC Switch topbar / tabs
  for (const file of ['AgentMcp.vue', 'AgentSkills.vue', 'AgentMemory.vue', 'AgentModelBudgets.vue', 'AgentActions.vue', 'AgentMarkets.vue']) {
    const src = readFrontendFile('src', 'views', file)
    assert.ok(src.includes('cc-page-header'), `${file} should use unified cc-page-header`)
  }

  // Quick prompts removed & composer control host aligns with composer width
  const composerSrc = readFrontendFile('src', 'components', 'chat', 'ChatComposer.vue')
  const msgListSrc = readFrontendFile('src', 'components', 'chat', 'ChatMessageList.vue')
  const controlCss = readFrontendFile('src', 'assets', 'conversation-control.css')
  assert.ok(!composerSrc.includes('快捷提问'), 'ChatComposer must not render 快捷提问')
  assert.ok(!msgListSrc.includes('welcome-prompts'), 'ChatMessageList must not render welcome-prompts')
  assert.ok(!controlCss.includes('.conversation-control-host{display:contents}'), 'conversation-control-host must not break composer centering with display:contents')
})

test('CC Switch custom provider presets, per-model thinking config, validation and diffing work end-to-end', async () => {
  const presetsUrl = pathToFileURL(path.resolve(__dirname, '..', 'src', 'utils', 'providerPresets.js')).href
  const responseUrl = pathToFileURL(path.resolve(__dirname, '..', 'src', 'utils', 'modelConfigResponse.js')).href
  const presUrl = pathToFileURL(path.resolve(__dirname, '..', 'src', 'utils', 'modelConfigPresentation.js')).href

  const { summarizeProviders, filterModelsByProviderAndQuery, providerKeyFromModelId } = await import(helperUrl)
  const { CC_PROVIDER_PRESETS, RETRY_POLICY_OPTIONS, normalizeThinkingPolicy, formatThinkingBadge, customThinkingPlaceholder } = await import(presetsUrl)
  const { readModelConfiguration } = await import(responseUrl)
  const { modelConfigChanges } = await import(presUrl)

  assert.deepEqual(RETRY_POLICY_OPTIONS.map(o => o.value), ['DEFAULT', 'TRANSIENT_RETRY', 'NONE'])
  assert.equal(RETRY_POLICY_OPTIONS[0].label, '默认（仅临时错误）')

  for (const id of ['deepseek', 'dashscope', 'kimi', 'mimo', 'minimax', 'zhipu', 'gemini']) {
    assert.ok(CC_PROVIDER_PRESETS.some(p => p.presetId === id), `missing preset ${id}`)
  }
  assert.ok(!CC_PROVIDER_PRESETS.some(p => ['volcengine', 'siliconflow', 'openrouter', 'openai'].includes(p.presetId)))
  const { providerMeta } = await import(helperUrl)
  assert.equal(providerMeta('mimo:mimo-v2.6-flash').shortLabel, '小米 MiMo')
  assert.equal(providerMeta('minimax:MiniMax-M4').shortLabel, 'MiniMax')
  assert.equal(providerKeyFromModelId('kimi:kimi-k2'), 'kimi')
  assert.equal(normalizeThinkingPolicy({ mode: 'AUTO' }), null)
  assert.deepEqual(normalizeThinkingPolicy({ mode: 'low', includeThoughts: true }), { mode: 'LOW', includeThoughts: true })
  assert.equal(formatThinkingBadge({ mode: 'LOW', includeThoughts: true }), '思考: 低')
  assert.equal(formatThinkingBadge({ mode: 'CUSTOM', paramName: 'enable_thinking', paramValue: 'false' }), '思考: enable_thinking=false')
  assert.ok(customThinkingPlaceholder('GEMINI_NATIVE').name.includes('thinkingLevel'))

  const customProviders = [
    { key: 'kimi', name: 'Kimi', notes: '公司专用', endpointUrl: 'https://api.moonshot.cn/v1', upstreamFormat: 'OPENAI_CHAT_COMPLETIONS', authField: 'BEARER' }
  ]
  const models = [
    { id: 'gemini:gemini-4-neon', enabled: true, displayName: 'Gemini 4 Neon', thinking: { mode: 'LOW', includeThoughts: true } },
    { id: 'kimi:kimi-k2', enabled: true, displayName: 'Kimi K2', thinking: { mode: 'CUSTOM', paramName: 'enable_thinking', paramValue: 'false' } }
  ]
  const summaries = summarizeProviders({
    models,
    credentials: { dashscope: true, deepseek: false, openai: true, gemini: true, kimi: true },
    providers: customProviders
  })
  const kimiSummary = summaries.find(s => s.key === 'kimi')
  assert.ok(kimiSummary)
  assert.equal(kimiSummary.enabled, 1)
  assert.equal(kimiSummary.configured, true)
  assert.equal(filterModelsByProviderAndQuery(models, { provider: 'all', query: 'Kimi K2', providers: customProviders }).length, 1)

  const payload = {
    activeRevision: 5,
    versions: [{
      revision: 5,
      status: 'PUBLISHED',
      credentials: { dashscope: true, deepseek: false, openai: true, gemini: true, kimi: true },
      document: {
        providers: customProviders,
        models,
        defaultModel: 'gemini:gemini-4-neon',
        fallbackModels: ['kimi:kimi-k2'],
        fallbackEnabled: true,
        timeoutMs: 60000,
        firstTokenTimeoutMs: 15000,
        maxOutputTokens: 4096,
        memoryModel: 'gemini:gemini-4-neon'
      }
    }]
  }
  assert.equal(readModelConfiguration(payload).activeRevision, 5)

  const beforeDoc = {
    providers: [],
    models: [{ id: 'gemini:gemini-4-neon', enabled: true }],
    defaultModel: 'gemini:gemini-4-neon',
    fallbackModels: [],
    fallbackEnabled: false,
    timeoutMs: 60000,
    firstTokenTimeoutMs: 15000,
    maxOutputTokens: 2048,
    memoryModel: 'gemini:gemini-4-neon'
  }
  const diffFields = modelConfigChanges(beforeDoc, payload.versions[0].document).map(c => c.field)
  assert.ok(diffFields.includes('providers'))
  assert.ok(diffFields.includes('models'))

  const dialogSrc = readFrontendFile('src', 'components', 'chat', 'ProviderEditorDialog.vue')
  const panelSrc = readFrontendFile('src', 'components', 'chat', 'ProviderInlinePanel.vue')
  const pickerSrc = readFrontendFile('src', 'components', 'chat', 'ModelPickerDialog.vue')
  const configSrc = readFrontendFile('src', 'views', 'AgentModelConfig.vue')
  const presetsSrc = readFrontendFile('src', 'utils', 'providerPresets.js')
  const helperSrc = readFrontendFile('src', 'utils', 'ccSwitchProviders.js')
  assert.doesNotMatch(dialogSrc, /localStorage|sessionStorage/)
  assert.doesNotMatch(panelSrc, /localStorage|sessionStorage/)
  assert.doesNotMatch(pickerSrc, /localStorage|sessionStorage/)
  assert.ok(dialogSrc.includes('/api/agent/model-config/provider-test'))
  assert.ok(dialogSrc.includes('/api/agent/model-config/provider-models'))
  assert.ok(dialogSrc.includes('思考程度'))
  assert.ok(panelSrc.includes('使用已保存的 API key。'))
  assert.ok(panelSrc.includes('自定义设置'))
  assert.ok(panelSrc.includes('重试策略'))
  assert.ok(panelSrc.includes('获取可用模型'))
  assert.ok(panelSrc.includes('configRevision'), 'ProviderInlinePanel should track configRevision instead of re-hydrating on array identity')
  assert.ok(dialogSrc.includes('重试策略'))
  assert.ok(pickerSrc.includes('选择模型'))
  assert.ok(pickerSrc.includes('取消全选'))
  assert.ok(pickerSrc.includes('maxSelect'))
  assert.ok(configSrc.includes('ProviderInlinePanel'))
  assert.ok(configSrc.includes(':config-revision="activeRevision"'))
  assert.ok(configSrc.includes('ProviderEditorDialog'))
  const overviewSrc = readProjectFile('frontend-agent', 'src', 'AgentModelOverview.jsx')
  assert.ok(!overviewSrc.includes('版本 {version'), 'AgentModelOverview must not display version pill')
  for (const [label, src] of [
    ['AgentModelConfig.vue', configSrc],
    ['ProviderInlinePanel.vue', panelSrc],
    ['ModelPickerDialog.vue', pickerSrc],
    ['ProviderEditorDialog.vue', dialogSrc],
    ['providerPresets.js', presetsSrc],
    ['ccSwitchProviders.js', helperSrc]
  ]) {
    assert.ok(!src.includes('灵算'), `${label} must not include 灵算`)
    assert.doesNotMatch(src, /openrouter/i, `${label} must not include OpenRouter`)
  }
  for (const [label, src] of [
    ['AgentModelConfig.vue', configSrc],
    ['ProviderInlinePanel.vue', panelSrc],
    ['ModelPickerDialog.vue', pickerSrc],
    ['ProviderEditorDialog.vue', dialogSrc]
  ]) {
    const tplMatch = src.match(/<template>[\s\S]*<\/template>/)
    const tpl = (tplMatch ? tplMatch[0] : src).replace(/<!--[\s\S]*?-->/g, '')
    for (const forbidden of ['版本', '草稿', '校验', '发布']) {
      assert.ok(!tpl.includes(forbidden), `${label} template must not expose ${forbidden}`)
    }
  }

  // Never expose third-party reference brand name "CC-Switch" in user-facing templates
  for (const rel of [
    ['src', 'views', 'AgentModelConfig.vue'],
    ['src', 'components', 'chat', 'ProviderEditorDialog.vue'],
    ['src', 'views', 'AgentLlmManagement.vue'],
    ['src', 'components', 'ModelQuotaInsights.vue']
  ]) {
    const vueSrc = readFrontendFile(...rel)
    const tplMatch = vueSrc.match(/<template>[\s\S]*<\/template>/)
    const tpl = (tplMatch ? tplMatch[0] : vueSrc).replace(/<!--[\s\S]*?-->/g, '')
    assert.doesNotMatch(tpl, /CC[- ]?Switch/i, `${rel.join('/')} template must not display CC-Switch`)
  }
})
