const test = require('node:test')
const assert = require('node:assert/strict')
const { importFrontendModule, readFrontendFile } = require('./helpers/project-source.cjs')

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
