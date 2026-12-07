const test = require('node:test')
const assert = require('node:assert/strict')
const { importFrontendModule, readFrontendFile } = require('./helpers/project-source.cjs')

test('检测记录阶段摘要、双单号链与初检/复检报告归类契约', async () => {
  const {
    RECORD_STAGE_TABS,
    stageNumberChain,
    summarizeRecordStage,
    classifyReportStage,
    buildStageReportTemplate
  } = await importFrontendModule('src', 'utils', 'detectionRecordStages.js')

  assert.deepEqual(
    RECORD_STAGE_TABS.map(t => t.value),
    ['', 'INITIAL_DONE', 'REVIEWING', 'REVIEWED']
  )

  const initialOnly = {
    taskId: 'det-100',
    detectionNumber: 'JC-100',
    status: 'COMPLETED',
    flowStatus: 'PENDING_REVIEW',
    reviewStatus: 'PENDING',
    imageFolderName: '钦州港4月原图',
    totalImages: 40,
    successfulImages: 40,
    failedImages: 0,
    defectCount: 6,
    modelVersion: 'yolo11n-v2'
  }
  assert.deepEqual(stageNumberChain(initialOnly), [{ key: 'initial', stage: '初检', number: 'JC-100' }])
  assert.equal(summarizeRecordStage(initialOnly).key, 'INITIAL_DONE')
  assert.equal(summarizeRecordStage(initialOnly).initialDone, true)
  assert.equal(summarizeRecordStage(initialOnly).reviewDone, false)

  const reviewing = { ...initialOnly, flowStatus: 'REVIEWING', verificationNumber: 'FJ-012' }
  assert.deepEqual(stageNumberChain(reviewing).map(i => `${i.stage}:${i.number}`), ['初检:JC-100', '复检:FJ-012'])
  assert.equal(summarizeRecordStage(reviewing).key, 'REVIEWING')

  const reviewed = {
    ...reviewing,
    reviewStatus: 'REVIEWED',
    reviewConclusion: 'CONFIRMED_DEFECT',
    confirmedDefectCount: 5,
    falsePositiveCount: 1,
    reviewer: 'DET-002',
    reviewRemark: '1 处阴影误报已剔除'
  }
  const reviewedSummary = summarizeRecordStage(reviewed)
  assert.equal(reviewedSummary.key, 'REVIEWED')
  assert.equal(reviewedSummary.reviewDone, true)
  assert.equal(reviewedSummary.reviewConclusion, 'CONFIRMED_DEFECT')

  const initTemplate = buildStageReportTemplate(initialOnly, 'INITIAL')
  assert.match(initTemplate.title, /^【初检报告】/)
  assert.match(initTemplate.narrative, /模型初检缺陷总数：6/)
  assert.equal(classifyReportStage({ title: initTemplate.title, source: { reviewStatus: 'PENDING' } }), 'INITIAL')

  const revTemplate = buildStageReportTemplate(reviewed, 'REVIEW')
  assert.match(revTemplate.title, /^【复检报告】/)
  assert.match(revTemplate.narrative, /人工确认缺陷数：5，误报数：1/)
  assert.equal(classifyReportStage({ title: revTemplate.title, source: { reviewStatus: 'REVIEWED' } }), 'REVIEW')
})

test('任务详情集成双阶段报告上传与查阅组件，检测记录页集成阶段筛选标签', () => {
  const tracePanel = readFrontendFile('src', 'components', 'TaskTracePanel.vue')
  const stageReports = readFrontendFile('src', 'components', 'TaskStageReports.vue')
  const historyCard = readFrontendFile('src', 'components', 'DetectionHistoryCard.vue')
  const detectionPage = readFrontendFile('src', 'views', 'ImageDetection.vue')

  assert.ok(tracePanel.includes('<TaskStageReports'))
  assert.ok(tracePanel.includes("label: '检测报告'"))
  assert.ok(stageReports.includes("title: '初次检测报告'"))
  assert.ok(stageReports.includes("title: '复检报告'"))
  assert.ok(stageReports.includes('上传初检报告'))
  assert.ok(stageReports.includes('上传复检报告'))
  assert.ok(historyCard.includes('初次检测（模型）'))
  assert.ok(historyCard.includes('人工复检校核'))
  assert.ok(detectionPage.includes('RECORD_STAGE_TABS'))
  assert.ok(detectionPage.includes('onHistoryStageChange'))
})
