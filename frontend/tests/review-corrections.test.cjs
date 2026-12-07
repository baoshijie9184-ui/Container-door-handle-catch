const test = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const { pathToFileURL } = require('node:url')

const helperUrl = pathToFileURL(path.resolve(__dirname, '../src/utils/reviewCorrections.js')).href

test('formatReviewCorrectionItems formats label transitions, removals, and additions in Chinese', async () => {
  const { formatReviewCorrectionItems, hasReviewCorrections } = await import(helperUrl)
  assert.equal(hasReviewCorrections(null), false)
  assert.equal(hasReviewCorrections({ editedImageCount: 0, totalCorrectionCount: 0 }), false)

  const summary = {
    editedImageCount: 2,
    totalCorrectionCount: 4,
    labelChangedCount: 2,
    removedCount: 1,
    addedCount: 1,
    boxAdjustedCount: 0,
    transitions: [{ fromLabel: 'Bent', toLabel: 'Deformed', count: 2 }],
    removed: [{ label: 'Rusty', count: 1 }],
    added: [{ label: 'Missing', count: 1 }]
  }
  assert.equal(hasReviewCorrections(summary), true)
  const items = formatReviewCorrectionItems(summary)
  assert.deepEqual(
    items.map(i => [i.kind, i.text, i.count]),
    [
      ['transition', '弯曲 → 形变', 2],
      ['removed', '移除 锈蚀', 1],
      ['added', '新增 缺失', 1]
    ]
  )
})

test('review correction summary is wired into home dashboard, task trace panel, review dialog, and annotation controls', () => {
  const home = fs.readFileSync(path.resolve(__dirname, '../src/views/Home.vue'), 'utf8')
  const trace = fs.readFileSync(path.resolve(__dirname, '../src/components/TaskTracePanel.vue'), 'utf8')
  const detection = fs.readFileSync(path.resolve(__dirname, '../src/views/ImageDetection.vue'), 'utf8')
  const annotation = fs.readFileSync(path.resolve(__dirname, '../src/components/ImageAnnotationReview.vue'), 'utf8')
  const evidence = fs.readFileSync(path.resolve(__dirname, '../src/components/EvidenceComparison.vue'), 'utf8')

  assert.match(home, /\/api\/dashboard\/review-correction-stats/)
  assert.match(home, /chart-card-narrow review-correction-dashboard-card/)
  assert.match(home, /复检修正统计/)
  assert.match(trace, /<ReviewCorrectionSummary/)
  assert.match(detection, /<ReviewCorrectionSummary/)
  assert.match(detection, /onReviewCorrectionsUpdated/)
  assert.match(annotation, /corrections-updated/)
  assert.match(annotation, /imageCorrectionChips/)
  assert.match(evidence, /corrections-updated/)
})
