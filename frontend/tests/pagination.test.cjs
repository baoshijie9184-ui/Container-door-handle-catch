const fs = require('node:fs')
const path = require('node:path')
const test = require('node:test')
const assert = require('node:assert/strict')
const { importFrontendModule } = require('./helpers/project-source.cjs')

function createMemoryStorage() {
  const store = new Map()
  return {
    store,
    getItem(key) {
      return store.has(key) ? store.get(key) : null
    },
    setItem(key, value) {
      store.set(key, String(value))
    },
    removeItem(key) {
      store.delete(key)
    }
  }
}

test('pagination helpers default to 5 items per page, clamp bounds, format page count and persist default preference', async () => {
  const {
    DEFAULT_PAGE_SIZE,
    DEFAULT_PAGE_SIZES,
    DEFAULT_PAGE_SIZE_STORAGE_KEY,
    normalizePage,
    normalizePageSize,
    readDefaultPageSize,
    writeDefaultPageSize,
    resetDefaultPageSize,
    subscribeDefaultPageSize,
    totalPages,
    clampPage,
    pageRangeSummary
  } = await importFrontendModule('src', 'utils', 'pagination.js')

  assert.equal(DEFAULT_PAGE_SIZE, 5)
  assert.deepEqual([...DEFAULT_PAGE_SIZES], [5, 10, 20, 50, 100])
  assert.equal(normalizePage('3'), 3)
  assert.equal(normalizePage(0), 1)
  assert.equal(normalizePage(-5), 1)
  assert.equal(normalizePage('abc', 2), 2)

  assert.equal(normalizePageSize('50'), 50)
  assert.equal(normalizePageSize(999), 5)
  assert.equal(normalizePageSize('10', [5, 10, 20, 50], 5), 10)
  assert.equal(normalizePageSize('30', [5, 10, 20, 50], 5), 5)

  const storage = createMemoryStorage()
  const events = []
  const unsubscribe = subscribeDefaultPageSize(size => events.push(size))
  try {
    assert.equal(readDefaultPageSize(storage), 5)
    assert.equal(writeDefaultPageSize(50, storage), 50)
    assert.equal(storage.getItem(DEFAULT_PAGE_SIZE_STORAGE_KEY), '50')
    assert.equal(readDefaultPageSize(storage), 50)

    storage.setItem(DEFAULT_PAGE_SIZE_STORAGE_KEY, 'invalid')
    assert.equal(readDefaultPageSize(storage), 5)

    assert.equal(resetDefaultPageSize(storage), 5)
    assert.equal(storage.getItem(DEFAULT_PAGE_SIZE_STORAGE_KEY), null)
    assert.equal(readDefaultPageSize(storage), 5)
    assert.deepEqual(events, [50, 5])
  } finally {
    unsubscribe()
  }

  assert.equal(totalPages(0, 5), 1)
  assert.equal(totalPages(1, 5), 1)
  assert.equal(totalPages(6, 5), 2)
  assert.equal(totalPages(309, 5), 62)

  assert.equal(clampPage(99, 80, 5), 16)
  assert.equal(clampPage(5, 0, 5), 1)
  assert.equal(clampPage(2, 309, 5), 2)

  assert.equal(pageRangeSummary(1, 5, 309, '项'), '第 1–5 项，共 309 项 · 第 1 / 62 页')
  assert.equal(pageRangeSummary(62, 5, 309, '项'), '第 306–309 项，共 309 项 · 第 62 / 62 页')
  assert.equal(pageRangeSummary(1, 5, 0, '条'), '共 0 条')
  assert.equal(pageRangeSummary(1, 5, null, '条'), '')
})

test('all paginated views and list components use unified AppPagination, default to 5 per page and wire default page-size setting', () => {
  const views = [
    'src/views/FolderTaskBoard.vue',
    'src/views/QualityReports.vue',
    'src/views/Organization.vue',
    'src/views/employee/PersonalProfile.vue',
    'src/views/inspection/HistoricalDetectionLedger.vue',
    'src/views/inspection/InspectionHistory.vue',
    'src/views/inspection/InspectionWorkbench.vue',
    'src/views/device/DeviceCaptureAlerts.vue',
    'src/views/operations/FieldDispatchBoard.vue',
    'src/views/device/DeviceList.vue',
    'src/views/employee/EmployeeList.vue',
    'src/views/employee/EmployeeDetail.vue',
    'src/views/ModelList.vue',
    'src/views/device/DeviceUsageRecordList.vue',
    'src/views/ImageDetection.vue',
    'src/views/OperationsAudit.vue',
    'src/views/DetectionIdentity.vue',
    'src/views/AgentSkills.vue',
    'src/views/AgentMemory.vue',
    'src/views/AgentMcp.vue',
    'src/views/AgentMarkets.vue',
    'src/views/AgentPlugins.vue',
    'src/views/AgentTrace.vue',
    'src/components/ResourceChangeHistory.vue',
    'src/components/CollectionTaskRecords.vue',
    'src/components/EmployeeDeviceAssignment.vue',
    'src/components/ModelCallCatalog.vue',
    'src/components/ModelFileJournal.vue',
    'src/components/RecentUploadRecords.vue',
    'src/components/CollaborationTodos.vue',
    'src/components/TaskTraceDetails.vue',
    'src/components/TaskTracePanel.vue',
    'src/components/ModelQuotaInsights.vue',
    'src/components/IdentityReconciliationPanel.vue',
    'src/components/SharedFetchImages.vue',
    'src/components/chat/AgentActionList.vue',
    'src/components/chat/AgentOperationHistory.vue'
  ]
  for (const rel of views) {
    const content = fs.readFileSync(path.join(__dirname, '..', rel), 'utf8')
    assert.match(content, /<AppPagination\b/, `${rel} should render AppPagination`)
    assert.doesNotMatch(content, /pagination\.size\s*=\s*20|pageSize\s*=\s*ref\(20\)/, `${rel} should not hardcode 20 items per page`)
  }
  const audit = fs.readFileSync(path.join(__dirname, '../src/views/OperationsAudit.vue'), 'utf8')
  assert.match(audit, /useDefaultPageSize/)
  assert.match(audit, /changeBusinessPage/)
  assert.doesNotMatch(audit, /文件交付记录|审计范围与文件响应说明|changeDeliveryPage|\/api\/operations\/audit\/deliveries/)

  const clientComposable = fs.readFileSync(path.join(__dirname, '../src/composables/useClientPagination.js'), 'utf8')
  assert.match(clientComposable, /useDefaultPageSize/)
  assert.match(clientComposable, /clampPage/)
  const board = fs.readFileSync(path.join(__dirname, '../src/views/FolderTaskBoard.vue'), 'utf8')
  assert.match(board, /@size-change="changeSize"/)
  assert.match(board, /route\.query\.size/)
  assert.match(board, /useDefaultPageSize/)

  const history = fs.readFileSync(path.join(__dirname, '../src/views/inspection/InspectionHistory.vue'), 'utf8')
  assert.doesNotMatch(history, /page-size-options/)
  assert.match(history, /:page-sizes="\[5, 10, 20, 50, 100\]"/)

  const appPagination = fs.readFileSync(path.join(__dirname, '../src/components/AppPagination.vue'), 'utf8')
  assert.match(appPagination, /设为默认/)
  assert.match(appPagination, /默认每页条数/)

  const accountMenu = fs.readFileSync(path.join(__dirname, '../src/components/AppAccountMenu.vue'), 'utf8')
  assert.match(accountMenu, /默认每页条数/)
  assert.match(accountMenu, /useDefaultPageSize/)
})
