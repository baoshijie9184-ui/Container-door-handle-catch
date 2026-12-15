const test = require('node:test')
const assert = require('node:assert/strict')
const { importFrontendModule, readFrontendFile, readProjectFile } = require('./helpers/project-source.cjs')

test('sidebar width clamping and drag collapse/expand stay within viewport-safe bounds', async () => {
  const {
    SIDEBAR_DEFAULT_WIDTH,
    SIDEBAR_COLLAPSED_WIDTH,
    SIDEBAR_MIN_WIDTH,
    SIDEBAR_MAX_WIDTH,
    AGENT_RAIL_DEFAULT_WIDTH,
    AGENT_RAIL_MIN_WIDTH,
    clampSidebarWidth,
    resolveSidebarDrag,
    clampAgentRailWidth,
    readStoredSidebarWidth,
    saveStoredSidebarWidth
  } = await importFrontendModule('src', 'utils', 'sidebarWidth.js')

  assert.equal(clampSidebarWidth(NaN, 1440), SIDEBAR_DEFAULT_WIDTH)
  assert.equal(clampSidebarWidth(120, 1440), SIDEBAR_MIN_WIDTH)
  assert.equal(clampSidebarWidth(600, 1440), SIDEBAR_MAX_WIDTH)
  assert.equal(clampSidebarWidth(600, 800), 320)

  assert.deepEqual(resolveSidebarDrag(90, 1440), { collapsed: true, width: SIDEBAR_COLLAPSED_WIDTH })
  assert.deepEqual(resolveSidebarDrag(240, 1440), { collapsed: false, width: 240 })
  assert.deepEqual(resolveSidebarDrag(500, 1440), { collapsed: false, width: SIDEBAR_MAX_WIDTH })

  assert.equal(clampAgentRailWidth(100, 1440), AGENT_RAIL_MIN_WIDTH)
  assert.equal(clampAgentRailWidth(260, 1440), 260)
  assert.equal(clampAgentRailWidth(null, 1440), AGENT_RAIL_DEFAULT_WIDTH)

  const bag = new Map()
  const storage = {
    getItem: key => (bag.has(key) ? bag.get(key) : null),
    setItem: (key, value) => bag.set(key, value)
  }
  saveStoredSidebarWidth(storage, 'doorhandle.sidebar.width', 312.6)
  assert.equal(readStoredSidebarWidth(storage, 'doorhandle.sidebar.width', SIDEBAR_DEFAULT_WIDTH), 313)
  storage.setItem('doorhandle.sidebar.width', 'invalid')
  assert.equal(readStoredSidebarWidth(storage, 'doorhandle.sidebar.width', SIDEBAR_DEFAULT_WIDTH), SIDEBAR_DEFAULT_WIDTH)
})

test('layout sidebar supports drag resizing and fullscreen viewport reflow across tables', () => {
  const layout = readFrontendFile('src', 'layout', 'index.vue')
  const systemCss = readFrontendFile('src', 'assets', 'system-ui.css')
  const board = readFrontendFile('src', 'views', 'FolderTaskBoard.vue')

  assert.match(layout, /class="sidebar-resize-handle"/)
  assert.match(layout, /@pointerdown="startSidebarResize"/)
  assert.match(layout, /@dblclick="resetSidebarWidth"/)
  assert.match(layout, /fullscreenchange/)
  assert.match(layout, /new ResizeObserver/)
  assert.match(systemCss, /\.task-board,\s*\.field-dispatch-page/)
  assert.match(systemCss, /\.el-table\s*:is\(\.el-table__header,\s*\.el-table__body\)\s*\{\s*min-width:\s*100%;/)
  assert.match(board, /ref="boardTable"/)
  assert.match(board, /doLayout/)
  assert.match(board, /label="操作"\s+:width="uploadsOnly \? 300 : 260"/)
})

test('model config left rail supports width resize dragging and provider drag-to-reorder', async () => {
  const {
    MODEL_CONFIG_RAIL_DEFAULT_WIDTH,
    MODEL_CONFIG_RAIL_MIN_WIDTH,
    MODEL_CONFIG_RAIL_MAX_WIDTH,
    clampModelConfigRailWidth,
    reorderKeyList,
    applyKeyOrder,
    readStoredKeyOrder,
    saveStoredKeyOrder
  } = await importFrontendModule('src', 'utils', 'sidebarWidth.js')

  assert.equal(clampModelConfigRailWidth(NaN, 1200), MODEL_CONFIG_RAIL_DEFAULT_WIDTH)
  assert.equal(clampModelConfigRailWidth(120, 1200), MODEL_CONFIG_RAIL_MIN_WIDTH)
  assert.equal(clampModelConfigRailWidth(600, 1200), MODEL_CONFIG_RAIL_MAX_WIDTH)
  assert.equal(clampModelConfigRailWidth(400, 760), 340)

  assert.deepEqual(
    reorderKeyList(['dashscope', 'deepseek', 'openai', 'gemini'], 'gemini', 'dashscope', 'before'),
    ['gemini', 'dashscope', 'deepseek', 'openai']
  )
  assert.deepEqual(
    reorderKeyList(['dashscope', 'deepseek', 'openai', 'gemini'], 'dashscope', 'openai', 'after'),
    ['deepseek', 'openai', 'dashscope', 'gemini']
  )
  assert.deepEqual(
    applyKeyOrder([{ key: 'dashscope' }, { key: 'gemini' }, { key: 'kimi' }], ['gemini', 'dashscope']).map(x => x.key),
    ['gemini', 'dashscope', 'kimi']
  )

  const bag = new Map()
  const storage = {
    getItem: key => (bag.has(key) ? bag.get(key) : null),
    setItem: (key, value) => bag.set(key, value)
  }
  saveStoredKeyOrder(storage, 'doorhandle.modelConfig.providerOrder', ['gemini', 'dashscope'])
  assert.deepEqual(readStoredKeyOrder(storage, 'doorhandle.modelConfig.providerOrder'), ['gemini', 'dashscope'])

  const configVue = readFrontendFile('src', 'views', 'AgentModelConfig.vue')
  const ccCss = readFrontendFile('src', 'assets', 'cc-switch-hub.css')
  assert.match(configVue, /class="cc-hub-resize-handle"/)
  assert.match(configVue, /@pointerdown="startRailResize"/)
  assert.match(configVue, /@dblclick="resetRailWidth"/)
  assert.match(configVue, /draggable="true"/)
  assert.match(configVue, /@drop="onProviderDrop\(\$event, item\.key\)"/)
  assert.doesNotMatch(configVue, /localStorage|sessionStorage/)
  assert.match(ccCss, /--cc-hub-sidebar-width/)
  assert.match(ccCss, /\.cc-hub-resize-handle/)
})

test('all navigation rails across business, agent hub, plugins, trace, chat and standalone agent-ui support dragging', async () => {
  const {
    AGENT_RAIL_COLLAPSED_WIDTH,
    AGENT_RAIL_MIN_WIDTH,
    CHAT_SIDEBAR_COLLAPSED_WIDTH,
    CHAT_SIDEBAR_MIN_WIDTH,
    PLUGINS_SIDEBAR_DEFAULT_WIDTH,
    PLUGINS_SIDEBAR_MIN_WIDTH,
    TRACE_HISTORY_DEFAULT_WIDTH,
    TRACE_HISTORY_MIN_WIDTH,
    resolveAgentRailDrag,
    clampSidebarWidth,
    resolveChatSidebarDrag,
    readStoredBoolean,
    saveStoredBoolean
  } = await importFrontendModule('src', 'utils', 'sidebarWidth.js')

  assert.deepEqual(resolveAgentRailDrag(80, 900), { collapsed: true, width: AGENT_RAIL_COLLAPSED_WIDTH })
  assert.deepEqual(resolveAgentRailDrag(150, 900), { collapsed: false, width: AGENT_RAIL_MIN_WIDTH })
  assert.deepEqual(resolveAgentRailDrag(240, 900), { collapsed: false, width: 240 })

  assert.equal(clampSidebarWidth(NaN, 1200, { defaultWidth: PLUGINS_SIDEBAR_DEFAULT_WIDTH, minWidth: PLUGINS_SIDEBAR_MIN_WIDTH }), PLUGINS_SIDEBAR_DEFAULT_WIDTH)
  assert.equal(clampSidebarWidth(100, 1200, { defaultWidth: PLUGINS_SIDEBAR_DEFAULT_WIDTH, minWidth: PLUGINS_SIDEBAR_MIN_WIDTH }), PLUGINS_SIDEBAR_MIN_WIDTH)
  assert.equal(clampSidebarWidth(NaN, 1200, { defaultWidth: TRACE_HISTORY_DEFAULT_WIDTH, minWidth: TRACE_HISTORY_MIN_WIDTH }), TRACE_HISTORY_DEFAULT_WIDTH)
  assert.equal(clampSidebarWidth(100, 1200, { defaultWidth: TRACE_HISTORY_DEFAULT_WIDTH, minWidth: TRACE_HISTORY_MIN_WIDTH }), TRACE_HISTORY_MIN_WIDTH)

  assert.deepEqual(resolveChatSidebarDrag(80, 900), { collapsed: true, width: CHAT_SIDEBAR_COLLAPSED_WIDTH })
  assert.deepEqual(resolveChatSidebarDrag(150, 900), { collapsed: false, width: CHAT_SIDEBAR_MIN_WIDTH })
  assert.deepEqual(resolveChatSidebarDrag(300, 900), { collapsed: false, width: 300 })

  const bag = new Map()
  const storage = { getItem: k => (bag.has(k) ? bag.get(k) : null), setItem: (k, v) => bag.set(k, v) }
  saveStoredBoolean(storage, 'doorhandle.agentRail.collapsed', true)
  assert.equal(readStoredBoolean(storage, 'doorhandle.agentRail.collapsed', false), true)
  saveStoredBoolean(storage, 'doorhandle.agentRail.collapsed', false)
  assert.equal(readStoredBoolean(storage, 'doorhandle.agentRail.collapsed', true), false)

  const layout = readFrontendFile('src', 'layout', 'index.vue')
  const agentSectionCss = readFrontendFile('src', 'assets', 'agent-section.css')
  const plugins = readFrontendFile('src', 'views', 'AgentPlugins.vue')
  const trace = readFrontendFile('src', 'views', 'AgentTrace.vue')
  const chatSidebar = readFrontendFile('src', 'components', 'chat', 'ChatSidebar.vue')
  const standaloneMain = readProjectFile('frontend-agent', 'src', 'main.jsx')

  assert.match(layout, /agent-rail-expanded/)
  assert.match(layout, /resolveAgentRailDrag/)
  assert.match(agentSectionCss, /--agent-rail-active-width/)
  assert.match(plugins, /class="plugins-resize-handle"/)
  assert.match(trace, /class="trace-resize-handle"/)
  assert.match(chatSidebar, /class="chat-sidebar-resize-handle"/)
  assert.match(standaloneMain, /agent-left-resize-handle/)
})

test('dispatch and inspection lists reflow with their content area, including status actions', () => {
  const dispatch = readFrontendFile('src', 'views', 'operations', 'FieldDispatchBoard.vue')
  const board = readFrontendFile('src', 'views', 'FolderTaskBoard.vue')
  assert.match(dispatch, /container:\s*dispatch\s*\/\s*inline-size/)
  assert.match(dispatch, /@container dispatch[^{}]+\{[\s\S]*?\.dispatch-table tbody tr\s*\{\s*display:\s*grid/)
  assert.match(dispatch, /\.row-actions\s*\{[^}]*flex-wrap:\s*wrap/)
  assert.match(dispatch, /v-for="row in visibleRecords" :key="row.dispatchId"/)
  assert.match(dispatch, /rowBusyId \|\| row.uploadStarted/)
  assert.match(board, /\.board-card-heading \.stage-chain\s*\{[^}]*grid-column:\s*1\s*\/\s*-1/)
  assert.match(board, /\.board-card-heading small\s*\{[^}]*white-space:\s*nowrap/)
})
