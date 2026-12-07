const test = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const { pathToFileURL } = require('node:url')

const helperUrl = pathToFileURL(path.resolve(__dirname, '../src/utils/reviewModelPreview.js')).href

test('normalizeTrialTargets filters invalid entries and clamps coordinates to image bounds', async () => {
  const { normalizeTrialTargets } = await import(helperUrl)
  const targets = normalizeTrialTargets([
    { label: 'Bent', box: [-5, 10, 120, 80], score: 0.91 },
    { label: 'Rusty', box: [50, 40, 20, 15], score: 0.72 },
    { label: 'UnknownClass', box: [1, 1, 10, 10] },
    { label: 'Normal', box: [10, 10, 10, 20] },
    { label: 'Missing', box: [0, 0, Number.NaN, 10] }
  ], 100, 60)

  assert.deepEqual(targets, [
    { label: 'Bent', box: [0, 10, 100, 60] },
    { label: 'Rusty', box: [20, 15, 50, 40] }
  ])
})

test('buildTrialMaintenanceRows and formatTrialCaption summarize trial output cleanly', async () => {
  const { buildTrialMaintenanceRows, formatTrialCaption } = await import(helperUrl)
  const preview = {
    modelId: 107,
    modelName: 'DEIMv2-S 门把手',
    threshold: 0.45,
    detections: [
      { label: 'Bent', box: [1, 2, 30, 40], score: 0.85 },
      { label: 'Bent', box: [40, 20, 70, 50], score: 0.76 },
      { label: 'Normal', box: [5, 5, 15, 15], score: 0.92 }
    ]
  }
  assert.equal(formatTrialCaption(preview), '试跑：DEIMv2-S 门把手（阈值 0.45）')
  assert.deepEqual(buildTrialMaintenanceRows(preview), [
    { code: 'Bent', label: '弯曲', count: 2, action: '待核对' },
    { code: 'Normal', label: '正常', count: 1, action: '正常' }
  ])
})

test('review comparison wires model trial bar and annotation import cleanly', () => {
  const evidence = fs.readFileSync(path.resolve(__dirname, '../src/components/EvidenceComparison.vue'), 'utf8')
  const trialBar = fs.readFileSync(path.resolve(__dirname, '../src/components/ReviewModelTrialBar.vue'), 'utf8')
  const annotation = fs.readFileSync(path.resolve(__dirname, '../src/components/ImageAnnotationReview.vue'), 'utf8')

  assert.match(evidence, /<ReviewModelTrialBar/)
  assert.match(evidence, /has-trial/)
  assert.match(evidence, /openWithTargets/)
  assert.match(trialBar, /\/annotations\/model-preview/)
  assert.match(trialBar, /导入 .* 个框到人工标注|导入空结果到人工标注/)
  assert.match(annotation, /openWithTargets/)
  assert.match(annotation, /删除当前框/)
  assert.match(annotation, /恢复初检模型框/)
})
