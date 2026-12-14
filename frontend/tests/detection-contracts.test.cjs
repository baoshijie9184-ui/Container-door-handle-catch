const assert = require('node:assert/strict')
const test = require('node:test')
const { importFrontendModule, readFrontendFile, readProjectFile } = require('./helpers/project-source.cjs')

test('current inspection routes keep task history and the historical ledger separate', () => {
  const router = readFrontendFile('src', 'router', 'index.js')
  for (const [route, view] of [['workbench', 'ImageDetection'], ['history', 'FolderTaskBoard'], ['historical-ledger', 'inspection/HistoricalDetectionLedger']]) {
    const block = router.split("path: 'inspection/" + route + "'")[1]?.split('},')[0]
    assert.ok(block?.includes("import('../views/" + view + ".vue')"), route)
    assert.match(block, /requiresAuth: true/)
  }
  assert.doesNotMatch(router, /test-upload|TestUpload|InspectionWorkbench\.vue|InspectionHistory\.vue/)
})

test('tests\\detection-category-contract.test.cjs', () => {
  const imageDetectionSource = readFrontendFile('src', 'views', 'ImageDetection.vue')
  const homeSource = readFrontendFile('src', 'views', 'Home.vue')
  const detectionTaskStoreSource = readFrontendFile('src', 'stores', 'taskStore.js')

  for (const pair of [
    ['Normal', '正常'],
    ['Bent', '弯曲'],
    ['Deformed', '形变'],
    ['Rusty', '锈蚀'],
    ['Missing', '缺失'],
    ['Compromised', '结构损伤']
  ]) {
    const [code, label] = pair
    assert.match(detectionTaskStoreSource, new RegExp(code))
    assert.match(detectionTaskStoreSource, new RegExp(label))
  }

  assert.match(imageDetectionSource, /CATEGORY_LABELS/)
  assert.match(imageDetectionSource, /CATEGORY_ALIASES/)
  assert.match(imageDetectionSource, /CATEGORY_COLORS/)

  assert.doesNotMatch(imageDetectionSource, /BSGXX:\s*'正常'/)
  assert.doesNotMatch(imageDetectionSource, /BSGZX:\s*'维修'/)
  assert.doesNotMatch(imageDetectionSource, /BSGGH:\s*'更换'/)

  assert.match(homeSource, /结构损伤/)
  assert.doesNotMatch(homeSource, /快速查看正常、维修、更换三类结果占比/)

  console.log('detection category contract assertions passed')
})

test('tests\\single-image-preview-contract.test.cjs', () => {
  const composableSource = readFrontendFile('src', 'composables', 'useSingleImageUploadPreview.js')

  assert.match(composableSource, /URL\.createObjectURL\(file\)/)
  assert.match(composableSource, /URL\.revokeObjectURL/)
  assert.match(composableSource, /handleUploadChange/)
  assert.match(composableSource, /uploadFile\.raw/)
  assert.match(composableSource, /onBeforeUnmount/)
  assert.match(composableSource, /onReset/)

  const activeDetectionPage = readFrontendFile('src', 'views', 'ImageDetection.vue')
  assert.match(activeDetectionPage, /useSingleImageUploadPreview/)
  assert.doesNotMatch(activeDetectionPage, /const beforeUpload = \(file\) =>/)
  assert.doesNotMatch(activeDetectionPage, /originFileObj:\s*file/)
  assert.match(activeDetectionPage, /:auto-upload="false"/)
  assert.match(activeDetectionPage, /:on-change="handleUploadChange"/)
  assert.match(activeDetectionPage, /:limit="1"/)
  assert.match(activeDetectionPage, /:on-remove="handleRemove"/)
  assert.doesNotMatch(activeDetectionPage, /:remove="handleRemove"/)
  assert.doesNotMatch(activeDetectionPage, /:before-upload=/)
  assert.doesNotMatch(activeDetectionPage, /:max-count=/)
  const previewService = readFrontendFile('src', 'services', 'singleImagePreview.js')
  const comparison = readFrontendFile('src', 'components', 'SingleModelComparison.vue')
  assert.match(previewService, /post\('\/api\/image-detection\/preview', file,/)
  assert.match(previewService, /data:image\/jpeg;base64,/)
  assert.doesNotMatch(previewService, /\/api\/detection\/tasks|\/uploaded|\/oss-upload|localStorage/)
  assert.match(activeDetectionPage, /await previewSingleImage\(/)
  assert.match(activeDetectionPage, /singleDetectionStage\.value = 'FAILED'/)
  assert.match(activeDetectionPage, /singleDetectionStage\.value = 'COMPLETED'/)
  assert.match(comparison, /await previewSingleImage\(/)
  assert.doesNotMatch(comparison, /taskId|查看检测记录/)
  assert.match(activeDetectionPage, /class="single-detection-workspace"/)
  assert.match(activeDetectionPage, /class="single-detection-result"/)
  assert.match(activeDetectionPage, /class="single-upload-file-name"/)
  assert.match(activeDetectionPage, /:aria-busy="loadingSingle"/)
  const singlePane = activeDetectionPage.split('<el-tab-pane name="workspace"')[1].split('</el-tab-pane>')[0]
  assert.doesNotMatch(singlePane, /上传任务列表|刷新任务列表|报告与审批|核对本次任务|single-result-task-id/)
  assert.doesNotMatch(readFrontendFile('src', 'components', 'SingleModelComparison.vue'), /查看任务记录/)
  assert.match(activeDetectionPage, /alt="待检测图片预览"/)
  assert.match(activeDetectionPage, /请先选择图片并开始检测/)
  assert.doesNotMatch(activeDetectionPage, /class="detection-card result-card"/)
  assert.doesNotMatch(activeDetectionPage, /singleResultCard/)
  assert.doesNotMatch(activeDetectionPage, /scrollIntoView/)

  console.log('single image upload preview contract assertions passed')
})

test('quality navigation and detection API expose task review and trace without the removed library', () => {
  const router = readFrontendFile('src', 'router', 'index.js')
  const api = readFrontendFile('src', 'api', 'detection.js')
  assert.doesNotMatch(router, /quality\/evidence|defect-gallery/)
  assert.doesNotMatch(api, /defect-gallery/)
  assert.doesNotMatch(router, /quality\/queue/)
  assert.match(router, /inspection\/tasks\/verification/)
  assert.match(api, /fetchDetectionTaskTrace/)
})

test('tests\\use-detection-history-contract.test.cjs', () => {
  const composableSource = readFrontendFile('src', 'composables', 'useDetectionHistory.js')
  const imageDetectionSource = readFrontendFile('src', 'views', 'ImageDetection.vue')

  for (const name of [
    'historySearchKeyword',
    'historyFilterCollector',
    'historyFilterDevice',
    'historyFilterRegion',
    'historyPage',
    'historyPageSize',
    'historyTotal',
    'historyRecords',
    'historyLoading',
    'fetchHistoryWithFilters',
    'onHistorySearch',
    'onHistoryPageChange',
    'onHistorySizeChange'
  ]) {
    assert.match(composableSource, new RegExp(name))
    assert.match(imageDetectionSource, new RegExp(name))
  }

  assert.match(composableSource, /buildHistoryFilters/)
  assert.match(composableSource, /normalizeHistoryRecord/)
  assert.match(composableSource, /pollingStore\.fetchTaskList/)
  assert.match(composableSource, /pollingStore\.fetchTaskResults/)
  assert.match(imageDetectionSource, /useDetectionHistory\(taskStore, pollingStore\)/)

  assert.doesNotMatch(imageDetectionSource, /const historySearchKeyword = ref/)
  assert.doesNotMatch(imageDetectionSource, /const historyPage = ref/)
  assert.doesNotMatch(imageDetectionSource, /const historyRecords = ref/)
  assert.doesNotMatch(imageDetectionSource, /const fetchHistoryWithFilters = async/)
  assert.doesNotMatch(imageDetectionSource, /const onHistoryPageChange = /)
  assert.doesNotMatch(imageDetectionSource, /const completedTasks = computed/)

  console.log('use detection history contract assertions passed')
})

test('linked detection history follows the current number and preserves manual filters', async t => {
  const key = '__historyRouteTest'
  globalThis[key] = {
    ref: value => ({ value }), computed: read => ({ get value() { return read() } }),
    onBeforeUnmount: () => {}, knownCount: value => value
  }
  try {
    const source = readFrontendFile('src', 'composables', 'useDetectionHistory.js')
      .replace("import { computed, ref, onBeforeUnmount } from 'vue'", `const {computed,ref,onBeforeUnmount}=globalThis[${JSON.stringify(key)}]`)
      .replace("import { knownCount } from '../utils/countPresentation'", `const {knownCount}=globalThis[${JSON.stringify(key)}]`)
    const { useDetectionHistory } = await import('data:text/javascript;base64,' + Buffer.from(source).toString('base64'))
    const requests = []
    const history = useDetectionHistory({}, {
      async fetchTaskList(page, size, keyword, status, filters) {
        requests.push({ page, filters })
        return { ok: true, records: [], total: keyword === 'missing' ? 0 : 23 }
      }
    })

    await history.readHistoryFromRoute('missing', false, true)
    assert.equal(history.historyTotal.value, 0)
    await history.readHistoryFromRoute(undefined, false)
    assert.equal(history.historySearchKeyword.value, '')
    assert.equal(history.historyTotal.value, 23)
    assert.deepEqual(requests.at(-1), { page: 1, filters: {} })

    history.historyFilterRegion.value = '已提交地区'
    await history.readHistoryFromRoute('missing', true)
    await history.readHistoryFromRoute('missing', true)
    const linked = { page: 1, filters: { keyword: 'missing', region: '已提交地区', completedResults: true } }
    assert.deepEqual(requests.slice(-2), [linked, linked])
    history.historyFilterRegion.value = '地区草稿'
    history.historySearchKeyword.value = '关键词草稿'
    await history.readHistoryFromRoute(undefined, true)
    assert.deepEqual(requests.at(-1), { page: 1, filters: { region: '已提交地区', completedResults: true } })
    assert.equal(history.historySearchKeyword.value, '关键词草稿')
    assert.equal(history.historyFilterRegion.value, '地区草稿')
    assert.equal(history.historyFiltersDirty.value, true)

    await history.readHistoryFromRoute('missing', false)
    history.historySearchKeyword.value = '手工关键词'
    await history.onHistorySearch()
    await history.readHistoryFromRoute(undefined, false)
    await history.onHistorySearch()
    const manual = { page: 1, filters: { keyword: '手工关键词', region: '地区草稿' } }
    assert.deepEqual(requests.slice(-3), [manual, manual, manual])

    await t.test('a background refresh during a new search cannot restore the previous work order', async () => {
      const reads = []
      let finishBatch
      const pendingBatch = new Promise(resolve => { finishBatch = resolve })
      const state = useDetectionHistory({}, {
        fetchTaskList(page, size, keyword) {
          reads.push(keyword)
          return keyword === 'SC-161' ? pendingBatch : { ok: true, records: [], total: 1 }
        }
      })
      await state.readHistoryFromRoute('WO-1', false)
      const next = state.readHistoryFromRoute('SC-161', false)
      const refresh = state.refreshHistory()
      finishBatch({ ok: true, records: [], total: 0 })
      await Promise.all([next, refresh])
      assert.deepEqual(reads, ['WO-1', 'SC-161'])
      assert.deepEqual(state.historyAppliedFilters.value, { keyword: 'SC-161' })
      assert.equal(state.historyTotal.value, 0)
    })
  } finally {
    delete globalThis[key]
  }
})

test('unfinished detection keeps remaining images pending and completed totals still reconcile', async () => {
  const { noDetectionSummary } = await importFrontendModule('src','utils','noDetectionPresentation.js')
  const batch = { totalImages:24, successfulImages:0, failedImages:0, statistics:{} }
  assert.equal(noDetectionSummary({ ...batch, status:'READY' }).value, '待完成')
  assert.equal(noDetectionSummary({ ...batch, status:'RUNNING', successfulImages:3 }).value, '待完成')
  assert.equal(noDetectionSummary({ ...batch, status:'RUNNING', failedImages:25 }).value, '待核对')
  assert.equal(noDetectionSummary({ ...batch, status:'COMPLETED' }).value, '待核对')
  assert.equal(noDetectionSummary({ ...batch, status:'COMPLETED', successfulImages:24, statistics:{noDetectionImages:6} }).value, '25.00%')
})
