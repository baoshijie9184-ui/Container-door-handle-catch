const test = require('node:test')
const assert = require('node:assert/strict')
const { importFrontendModule, readFrontendFile, readProjectFile } = require('./helpers/project-source.cjs')

test('assistantEdgeHandle clamps vertical bounds and distinguishes pull-open from vertical reposition', async () => {
  const {
    EDGE_HANDLE_STORAGE_KEY,
    EDGE_HANDLE_TOP_SAFE,
    EDGE_PULL_OPEN_THRESHOLD,
    clampEdgeTop,
    defaultEdgeTop,
    readStoredEdgeTop,
    saveStoredEdgeTop,
    resolveEdgeDrag
  } = await importFrontendModule('src', 'utils', 'assistantEdgeHandle.js')

  assert.equal(clampEdgeTop(10, 900, 112), EDGE_HANDLE_TOP_SAFE)
  assert.equal(clampEdgeTop(999, 900, 112), 692)
  assert.equal(defaultEdgeTop(900, 112), 394)

  const bag = new Map()
  const storage = {
    getItem: key => (bag.has(key) ? bag.get(key) : null),
    setItem: (key, value) => bag.set(key, value)
  }
  saveStoredEdgeTop(storage, 260.4)
  assert.equal(bag.get(EDGE_HANDLE_STORAGE_KEY), '260')
  assert.equal(readStoredEdgeTop(storage, 900, 112), 260)
  storage.setItem(EDGE_HANDLE_STORAGE_KEY, 'not-a-number')
  assert.equal(readStoredEdgeTop(storage, 900, 112), 394)

  // Small jitter stays idle
  assert.deepEqual(
    resolveEdgeDrag({ startX: 1200, startY: 400, currentX: 1198, currentY: 401, startTop: 394, viewportHeight: 900 }),
    { mode: 'idle', pullOffset: 0, shouldOpen: false, top: 394 }
  )

  // Leftward pull below threshold gives live feedback without opening yet
  const partialPull = resolveEdgeDrag({
    startX: 1200,
    startY: 400,
    currentX: 1200 - (EDGE_PULL_OPEN_THRESHOLD - 8),
    currentY: 402,
    startTop: 394,
    viewportHeight: 900
  })
  assert.equal(partialPull.mode, 'pull')
  assert.equal(partialPull.shouldOpen, false)
  assert.equal(partialPull.pullOffset, EDGE_PULL_OPEN_THRESHOLD - 8)

  // Leftward pull reaching threshold opens the assistant drawer
  const openPull = resolveEdgeDrag({
    startX: 1200,
    startY: 400,
    currentX: 1200 - EDGE_PULL_OPEN_THRESHOLD,
    currentY: 403,
    startTop: 394,
    viewportHeight: 900
  })
  assert.equal(openPull.mode, 'pull')
  assert.equal(openPull.shouldOpen, true)

  // Vertical drag repositions within safe viewport bounds
  const moved = resolveEdgeDrag({
    startX: 1200,
    startY: 400,
    currentX: 1198,
    currentY: 540,
    startTop: 394,
    viewportHeight: 900
  })
  assert.equal(moved.mode, 'move')
  assert.equal(moved.shouldOpen, false)
  assert.equal(moved.top, 534)
})

test('layout mounts the right-edge pull-up handle on all non-chat routes and drawer exposes topbar actions', () => {
  const layout = readFrontendFile('src', 'layout', 'index.vue')
  const edgeHandle = readFrontendFile('src', 'components', 'chat', 'ChatAssistantEdgeHandle.vue')
  const drawer = readFrontendFile('src', 'components', 'chat', 'ChatAssistantDrawer.vue')

  assert.match(layout, /import ChatAssistantEdgeHandle from '@\/components\/chat\/ChatAssistantEdgeHandle\.vue'/)
  assert.match(layout, /<ChatAssistantEdgeHandle v-if="!isAgentChatRoute" :open="chatAssistantStore\.visible" @open="handleOpenAssistant" \/>/)
  assert.match(edgeHandle, /class="assistant-edge-handle"/)
  assert.match(edgeHandle, /aria-label="从右侧拉起智能助手"/)
  assert.match(edgeHandle, /@keydown\.left\.prevent="emit\('open'\)"/)
  assert.match(edgeHandle, /resolveEdgeDrag/)
  assert.match(drawer, /class="drawer-topbar"/)
  assert.match(drawer, /openFullScreenChat/)
  assert.match(drawer, /scrollbar-gutter:\s*stable/)
})

test('chat composer and conversation control banners avoid send-time layout shifts across Vue and React chat views', () => {
  const composer = readFrontendFile('src', 'components', 'chat', 'ChatComposer.vue')
  const controls = readFrontendFile('src', 'components', 'chat', 'ConversationControls.vue')
  const controlCss = readFrontendFile('src', 'assets', 'conversation-control.css')
  const presentationCss = readFrontendFile('src', 'assets', 'composer-presentation.css')
  const reactControls = readProjectFile('frontend-agent', 'src', 'ConversationControls.jsx')
  const reactToolbar = readProjectFile('frontend-agent', 'src', 'ComposerToolbar.jsx')
  const reactStyles = readProjectFile('frontend-agent', 'src', 'styles.css')

  // Fixed single-row footer + equal 34px send/stop slot + floating guidance only when user types while running
  assert.match(composer, /class="composer-footer-row"/)
  assert.match(composer, /class="composer-action-slot"/)
  assert.match(composer, /v-if="canGuide\(run\) && draft\.trim\(\)" class="composer-guidance composer-guidance-floating"/)
  assert.match(composer, /\.composer-stop\{[^}]*width:34px;height:34px/)
  assert.match(composer, /box-sizing:\s*border-box/)
  assert.match(composer, /if \(!draft\.value\)\s*\{\s*el\.style\.height = ''/)

  // Transient delivery/error notices float out of document flow without breaking conversation-control-host centering
  assert.match(controls, /class="conversation-control-banners"/)
  assert.match(controlCss, /\.conversation-control-host\{display:block;width:100%;position:relative\}/)
  assert.match(controlCss, /\.conversation-control-banners\{position:absolute;/)
  assert.match(presentationCss, /\.composer-guidance-floating\s*\{\s*position:absolute;/)

  // React agent UI uses the same non-displacing overlay and scrollbar gutter
  assert.match(reactControls, /className="conversation-control-overlay"/)
  assert.match(reactToolbar, /canGuide\(run\)&&draft\.trim\(\)&&<div className="composer-guidance composer-guidance-floating">/)
  assert.match(reactStyles, /\.bubble-list\s*\{[^}]*scrollbar-gutter:\s*stable/)
})

test('execution timeline and chat transcript constrain long step descriptions without horizontal overflow', () => {
  const timelineCss = readFrontendFile('src', 'assets', 'tool-execution.css')
  const messageList = readFrontendFile('src', 'components', 'chat', 'ChatMessageList.vue')
  const drawer = readFrontendFile('src', 'components', 'chat', 'ChatAssistantDrawer.vue')
  const reactStyles = readProjectFile('frontend-agent', 'src', 'styles.css')

  assert.match(timelineCss, /\.reply-process\s*\{[^}]*width:100%;\s*max-width:100%;\s*min-width:0;/)
  assert.match(timelineCss, /\.reply-process-steps\s*\{[^}]*grid-template-columns:minmax\(0,1fr\);/)
  assert.match(timelineCss, /\.process-step\s*>\s*summary\s*\{[^}]*overflow:hidden;/)
  assert.match(timelineCss, /\.process-step-desc\s*\{[^}]*flex:1 1 0%;\s*min-width:0;[^}]*text-overflow:ellipsis;/)
  assert.match(messageList, /\.msg-body\s*\{[\s\S]*?flex:\s*1 1 0%;[\s\S]*?min-width:\s*0;/)
  assert.match(drawer, /\.chat-body\s*\{[\s\S]*?overflow-x:\s*hidden;[\s\S]*?overflow-y:\s*auto;/)
  assert.match(reactStyles, /\.bubble-list\s*\{[^}]*overflow-x:\s*hidden;\s*overflow-y:\s*auto;/)
})
