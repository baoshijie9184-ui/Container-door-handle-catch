const fs = require('node:fs')
const path = require('node:path')
const test = require('node:test')
const assert = require('node:assert/strict')
const { importFrontendModule } = require('./helpers/project-source.cjs')

test('pagination helpers normalize bounds, clamp out-of-range pages to lastPage and format range summary', async () => {
  const {
    DEFAULT_PAGE_SIZES,
    normalizePage,
    normalizePageSize,
    totalPages,
    clampPage,
    pageRangeSummary
  } = await importFrontendModule('src', 'utils', 'pagination.js')

  assert.deepEqual([...DEFAULT_PAGE_SIZES], [10, 20, 50, 100])
  assert.equal(normalizePage('3'), 3)
  assert.equal(normalizePage(0), 1)
  assert.equal(normalizePage(-5), 1)
  assert.equal(normalizePage('abc', 2), 2)

  assert.equal(normalizePageSize('50'), 50)
  assert.equal(normalizePageSize(999), 20)
  assert.equal(normalizePageSize('10', [10, 20, 50], 20), 10)
  assert.equal(normalizePageSize('30', [10, 20, 50], 20), 20)

  assert.equal(totalPages(0, 20), 1)
  assert.equal(totalPages(1, 20), 1)
  assert.equal(totalPages(21, 20), 2)
  assert.equal(totalPages(309, 20), 16)

  assert.equal(clampPage(99, 80, 20), 4)
  assert.equal(clampPage(5, 0, 20), 1)
  assert.equal(clampPage(2, 309, 20), 2)

  assert.equal(pageRangeSummary(1, 20, 309, '项'), '第 1–20 项，共 309 项')
  assert.equal(pageRangeSummary(16, 20, 309, '项'), '第 301–309 项，共 309 项')
  assert.equal(pageRangeSummary(1, 20, 0, '条'), '共 0 条')
  assert.equal(pageRangeSummary(1, 20, null, '条'), '')
})

test('all core paginated views use unified AppPagination and InspectionHistory fixes page-sizes prop', () => {
  const views = [
    'src/views/FolderTaskBoard.vue',
    'src/views/QualityReports.vue',
    'src/views/Organization.vue',
    'src/views/employee/PersonalProfile.vue',
    'src/views/inspection/DetectionApplicationHistory.vue',
    'src/views/inspection/HistoricalDetectionLedger.vue',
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
  }
  const board = fs.readFileSync(path.join(__dirname, '../src/views/FolderTaskBoard.vue'), 'utf8')
  assert.match(board, /@size-change="changeSize"/)
  assert.match(board, /route\.query\.size/)

  const history = fs.readFileSync(path.join(__dirname, '../src/views/inspection/InspectionHistory.vue'), 'utf8')
  assert.doesNotMatch(history, /page-size-options/)
  assert.match(history, /:page-sizes="\[10, 20, 50, 100\]"/)
})
