const test = require('node:test')
const assert = require('node:assert/strict')
const { importFrontendModule, readFrontendFile } = require('./helpers/project-source.cjs')

test('检测记录复用全站五阶段摘要、双单号链与初检/复检报告归类契约', async () => {
  const {
    DETECTION_LIFECYCLE_PHASES,
    RECORD_STAGE_TABS,
    normalizeRecordStage,
    stageNumberChain,
    summarizeRecordStage,
    classifyReportStage,
    buildStageReportTemplate
  } = await importFrontendModule('src', 'utils', 'detectionRecordStages.js')

  assert.deepEqual(
    RECORD_STAGE_TABS.map(t => t.value),
    ['', 'READY', 'DETECTING', 'MODEL_DONE', 'VERIFYING', 'DONE']
  )
  assert.deepEqual(
    RECORD_STAGE_TABS.map(t => t.label),
    ['全部', '待初次检测', '初次检测中', '初次检测完成', '复检中', '复检完成']
  )
  assert.equal(DETECTION_LIFECYCLE_PHASES.MODEL_DONE, '初次检测完成')

  assert.equal(normalizeRecordStage('READY'), 'READY')
  assert.equal(normalizeRecordStage('INITIAL_DONE'), 'MODEL_DONE')
  assert.equal(normalizeRecordStage('REVIEWING'), 'VERIFYING')
  assert.equal(normalizeRecordStage('REVIEWED'), 'DONE')
  assert.equal(normalizeRecordStage('UNKNOWN'), '')

  const readyUpload = { taskId: 'up-1', taskType: 'BATCH', status: 'UPLOADED' }
  assert.equal(summarizeRecordStage(readyUpload).key, 'READY')
  assert.equal(summarizeRecordStage(readyUpload).label, '待初次检测')

  const dispatchedReady = { taskId: 'det-99', taskType: 'OSS_FOLDER', status: 'READY' }
  assert.equal(summarizeRecordStage(dispatchedReady).key, 'READY')
  assert.equal(summarizeRecordStage(dispatchedReady).label, '待初次检测')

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
  assert.equal(summarizeRecordStage(initialOnly).key, 'MODEL_DONE')
  assert.equal(summarizeRecordStage(initialOnly).label, '初次检测完成')
  assert.equal(summarizeRecordStage(initialOnly).initialDone, true)
  assert.equal(summarizeRecordStage(initialOnly).reviewDone, false)

  const reviewing = { ...initialOnly, flowStatus: 'REVIEWING', verificationNumber: 'FJ-012' }
  assert.deepEqual(stageNumberChain(reviewing).map(i => `${i.stage}:${i.number}`), ['初检:JC-100', '复检:FJ-012'])
  assert.equal(summarizeRecordStage(reviewing).key, 'VERIFYING')
  assert.equal(summarizeRecordStage(reviewing).label, '复检中')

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
  assert.equal(reviewedSummary.key, 'DONE')
  assert.equal(reviewedSummary.label, '复检完成')
  assert.equal(reviewedSummary.reviewDone, true)
  assert.equal(reviewedSummary.reviewConclusion, 'CONFIRMED_DEFECT')

  const followUpNeedsRecheck = { ...reviewed, flowStatus: 'CONFIRMED', reviewConclusion: 'NEEDS_RECHECK' }
  assert.equal(summarizeRecordStage(followUpNeedsRecheck).key, 'MODEL_DONE')
  assert.equal(summarizeRecordStage(followUpNeedsRecheck).reviewDone, false)

  const initTemplate = buildStageReportTemplate(initialOnly, 'INITIAL')
  assert.match(initTemplate.title, /^【初检报告】/)
  assert.match(initTemplate.narrative, /模型初检缺陷总数：6/)
  assert.equal(classifyReportStage({ title: initTemplate.title, source: { reviewStatus: 'PENDING' } }), 'INITIAL')

  const revTemplate = buildStageReportTemplate(reviewed, 'REVIEW')
  assert.match(revTemplate.title, /^【复检报告】/)
  assert.match(revTemplate.narrative, /人工确认缺陷数：5，误报数：1/)
  assert.match(revTemplate.narrative, /初次检测报告（一并提交）/)
  assert.equal(classifyReportStage({ title: revTemplate.title, source: { reviewStatus: 'REVIEWED' } }), 'REVIEW')

  const revWithInitial = buildStageReportTemplate(reviewed, 'REVIEW', {
    title: initTemplate.title,
    narrative: '初检记录正文内容'
  })
  assert.match(revWithInitial.narrative, /初检记录正文内容/)
  assert.match(revWithInitial.narrative, /原初检报告：/)
})

test('任务详情集成双阶段报告上传与查阅组件，检测记录与上传记录共用五阶段筛选定义', () => {
  const tracePanel = readFrontendFile('src', 'components', 'TaskTracePanel.vue')
  const stageReports = readFrontendFile('src', 'components', 'TaskStageReports.vue')
  const historyCard = readFrontendFile('src', 'components', 'DetectionHistoryCard.vue')
  const detectionPage = readFrontendFile('src', 'views', 'ImageDetection.vue')
  const folderBoard = readFrontendFile('src', 'views', 'FolderTaskBoard.vue')
  const homePage = readFrontendFile('src', 'views', 'Home.vue')
  const routerSource = readFrontendFile('src', 'router', 'index.js')

  assert.ok(tracePanel.includes('<TaskStageReports'))
  assert.ok(tracePanel.includes("label: '检测报告'"))
  assert.ok(stageReports.includes("title: '初次检测报告'"))
  assert.ok(stageReports.includes("title: '复检报告'"))
  assert.ok(stageReports.includes('填写初检报告'))
  assert.ok(stageReports.includes('填写复检报告'))
  assert.ok(stageReports.includes('主管审核'))
  assert.ok(!stageReports.includes('导入本地报告文件'))
  assert.ok(historyCard.includes('初次检测（模型）'))
  assert.ok(historyCard.includes('人工复检校核'))
  assert.ok(historyCard.includes('主管审核'))
  assert.ok(historyCard.includes("stageSummary.key === 'VERIFYING'"))
  assert.ok(detectionPage.includes('RECORD_STAGE_TABS'))
  assert.ok(detectionPage.includes('onHistoryStageChange'))
  assert.ok(folderBoard.includes('DETECTION_LIFECYCLE_PHASES'))
  assert.ok(folderBoard.includes('historyLedger'))
  assert.ok(folderBoard.includes('主管审核'))
  assert.ok(homePage.includes("path: '/inspection/history', query: { reviewStage: 'DONE' }"))
  assert.match(routerSource, /path:\s*'inspection\/history'[\s\S]*?FolderTaskBoard\.vue[\s\S]*?uploadScope:\s*'team',\s*historyLedger:\s*true/)
})
