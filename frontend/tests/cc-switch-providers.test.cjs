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
  for (const label of ['供应商', 'MCP', 'Skills', '插件', '提示词', '会话', '用量统计']) {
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
  assert.ok(quotaSrc.includes('v-model:provider="providerFilter"'))
  const budgetPanelSrc = readFrontendFile('src', 'components', 'ProviderBudgetPanel.vue')
  assert.ok(budgetPanelSrc.includes('selectVendor('))
  assert.ok(budgetPanelSrc.includes('visibleSharedGroups'))
  assert.ok(budgetPanelSrc.includes('visibleUsage'))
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
