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

test('pagination helpers default to 10 items per page, clamp bounds, format page count and persist default preference', async () => {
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

  assert.equal(DEFAULT_PAGE_SIZE, 10)
  assert.deepEqual([...DEFAULT_PAGE_SIZES], [10, 20, 50, 100])
  assert.equal(normalizePage('3'), 3)
  assert.equal(normalizePage(0), 1)
  assert.equal(normalizePage(-5), 1)
  assert.equal(normalizePage('abc', 2), 2)

  assert.equal(normalizePageSize('50'), 50)
  assert.equal(normalizePageSize(999), 10)
  assert.equal(normalizePageSize('10', [10, 20, 50], 10), 10)
  assert.equal(normalizePageSize('30', [10, 20, 50], 10), 10)

  const storage = createMemoryStorage()
  const events = []
  const unsubscribe = subscribeDefaultPageSize(size => events.push(size))
  try {
    assert.equal(readDefaultPageSize(storage), 10)
    assert.equal(writeDefaultPageSize(50, storage), 50)
    assert.equal(storage.getItem(DEFAULT_PAGE_SIZE_STORAGE_KEY), '50')
    assert.equal(readDefaultPageSize(storage), 50)

    storage.setItem(DEFAULT_PAGE_SIZE_STORAGE_KEY, 'invalid')
    assert.equal(readDefaultPageSize(storage), 10)

    assert.equal(resetDefaultPageSize(storage), 10)
    assert.equal(storage.getItem(DEFAULT_PAGE_SIZE_STORAGE_KEY), null)
    assert.equal(readDefaultPageSize(storage), 10)
    assert.deepEqual(events, [50, 10])
  } finally {
    unsubscribe()
  }

  assert.equal(totalPages(0, 10), 1)
  assert.equal(totalPages(1, 10), 1)
  assert.equal(totalPages(11, 10), 2)
  assert.equal(totalPages(309, 10), 31)

  assert.equal(clampPage(99, 80, 10), 8)
  assert.equal(clampPage(5, 0, 10), 1)
  assert.equal(clampPage(2, 309, 10), 2)

  assert.equal(pageRangeSummary(1, 10, 309, '项'), '第 1–10 项，共 309 项 · 第 1 / 31 页')
  assert.equal(pageRangeSummary(31, 10, 309, '项'), '第 301–309 项，共 309 项 · 第 31 / 31 页')
  assert.equal(pageRangeSummary(1, 10, 0, '条'), '共 0 条')
  assert.equal(pageRangeSummary(1, 10, null, '条'), '')
})

test('all core paginated views use unified AppPagination, default to 10 per page and wire default page-size setting', () => {
  const views = [
    'src/views/FolderTaskBoard.vue',
    'src/views/QualityReports.vue',
    'src/views/Organization.vue',
    'src/views/employee/PersonalProfile.vue',
    'src/views/inspection/DetectionApplicationHistory.vue',
    'src/views/inspection/HistoricalDetectionLedger.vue',
    'src/views/inspection/InspectionHistory.vue',
    'src/views/device/DeviceCaptureAlerts.vue',
    'src/views/operations/FieldDispatchBoard.vue',
    'src/views/device/DeviceList.vue',
    'src/views/employee/EmployeeList.vue',
    'src/views/ModelList.vue',
    'src/views/device/DeviceUsageRecordList.vue',
    'src/views/ImageDetection.vue'
  ]
  for (const rel of views) {
    const content = fs.readFileSync(path.join(__dirname, '..', rel), 'utf8')
    assert.match(content, /<AppPagination\b/, `${rel} should render AppPagination`)
    assert.doesNotMatch(content, /pagination\.size\s*=\s*20|pageSize\s*=\s*ref\(20\)/, `${rel} should not hardcode 20 items per page`)
  }
  const board = fs.readFileSync(path.join(__dirname, '../src/views/FolderTaskBoard.vue'), 'utf8')
  assert.match(board, /@size-change="changeSize"/)
  assert.match(board, /route\.query\.size/)
  assert.match(board, /useDefaultPageSize/)

  const history = fs.readFileSync(path.join(__dirname, '../src/views/inspection/InspectionHistory.vue'), 'utf8')
  assert.doesNotMatch(history, /page-size-options/)
  assert.match(history, /:page-sizes="\[10, 20, 50, 100\]"/)

  const appPagination = fs.readFileSync(path.join(__dirname, '../src/components/AppPagination.vue'), 'utf8')
  assert.match(appPagination, /设为默认/)
  assert.match(appPagination, /默认每页条数/)

  const accountMenu = fs.readFileSync(path.join(__dirname, '../src/components/AppAccountMenu.vue'), 'utf8')
  assert.match(accountMenu, /默认每页条数/)
  assert.match(accountMenu, /useDefaultPageSize/)
})
