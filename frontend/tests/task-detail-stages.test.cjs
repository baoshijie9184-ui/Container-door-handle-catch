const test = require('node:test')
const assert = require('node:assert/strict')
const { importFrontendModule, readFrontendFile } = require('./helpers/project-source.cjs')

test('详细数据仅展示当前状态及之前的业务链路与存储目录', async () => {
  const { filterStagesUpTo, filterStageFoldersUpTo } = await importFrontendModule('src', 'utils', 'taskDetailStages.js')
  const fullChain = ['CJ-343', 'SC-343', 'JC-R2-343', 'JY-343']
  assert.deepEqual(filterStagesUpTo(fullChain, 'SC-343'), ['CJ-343', 'SC-343'])
  assert.deepEqual(filterStagesUpTo(fullChain, 'JC-R2-343'), ['CJ-343', 'SC-343', 'JC-R2-343'])
  assert.deepEqual(filterStagesUpTo(fullChain, 'FJ-343'), ['CJ-343', 'SC-343', 'JC-R2-343', 'FJ-343'])

  const folders = [
    { number: 'SC-343', prefix: 'CDHC/主管/SUP-001/SC/SC-343/' },
    { number: 'JC-343', prefix: 'CDHC/员工/DET-001/JC/JC-343/' },
    { number: 'JY-343', prefix: 'CDHC/员工/DET-002/JY/JY-343/' }
  ]
  assert.deepEqual(filterStageFoldersUpTo(folders, 'SC-343').map(f => f.number), ['SC-343'])
  assert.deepEqual(filterStageFoldersUpTo(folders, 'JC-343').map(f => f.number), ['SC-343', 'JC-343'])
  assert.deepEqual(filterStageFoldersUpTo(folders, 'FJ-343').map(f => f.number), ['SC-343', 'JC-343', 'FJ-343'])
})

test('任务详情只展示当前状态及之前已经发生的流程模块', async () => {
  const { traceVisibleSections } = await importFrontendModule('src', 'utils', 'taskDetailStages.js')

  const pendingReview = traceVisibleSections({
    collectionNumber: 'CJ-343',
    uploadNumber: 'SC-343',
    detectionNumber: 'JC-R2-343',
    verificationNumber: null,
    status: 'COMPLETED',
    flowStatus: 'PENDING_REVIEW',
    reviewStatus: 'PENDING',
    dispositionStatus: 'PENDING'
  })
  assert.deepEqual(pendingReview.stageReferences.map(r => r.label), ['采集派单', '上传记录', '初次检测任务'])
  assert.equal(pendingReview.showAssignmentMeta, false)
  assert.equal(pendingReview.showDetection, true)
  assert.equal(pendingReview.showReview, false)
  assert.equal(pendingReview.showDisposition, false)
  assert.equal(pendingReview.showRework, false)

  const reviewing = traceVisibleSections({
    collectionNumber: 'CJ-343',
    uploadNumber: 'SC-343',
    detectionNumber: 'JC-343',
    verificationNumber: 'FJ-343',
    status: 'COMPLETED',
    flowStatus: 'REVIEWING',
    reviewStatus: 'PENDING',
    assignedAt: '2026-12-06T10:00:00'
  })
  assert.deepEqual(reviewing.stageReferences.map(r => r.label), ['采集派单', '上传记录', '初次检测任务', '复检任务'])
  assert.equal(reviewing.showAssignmentMeta, true)
  assert.equal(reviewing.showReview, true)
  assert.equal(reviewing.showReviewResult, false)
  assert.equal(reviewing.showDisposition, false)

  const reviewedNotDisposed = traceVisibleSections({
    status: 'COMPLETED',
    flowStatus: 'CONFIRMED',
    reviewStatus: 'REVIEWED',
    reviewConclusion: 'NORMAL_RELEASE',
    reviewedAt: '2026-12-06T11:00:00',
    dispositionStatus: 'PENDING'
  })
  assert.equal(reviewedNotDisposed.showReview, true)
  assert.equal(reviewedNotDisposed.showReviewResult, true)
  assert.equal(reviewedNotDisposed.showDisposition, false)

  const released = traceVisibleSections({
    status: 'COMPLETED',
    flowStatus: 'RELEASED',
    reviewStatus: 'REVIEWED',
    dispositionStatus: 'DISPOSED',
    dispositionAction: 'RELEASE'
  })
  assert.equal(released.showDisposition, true)
  assert.equal(released.showRework, false)

  const rework = traceVisibleSections({
    status: 'COMPLETED',
    flowStatus: 'REWORK_REQUIRED',
    reviewStatus: 'REVIEWED',
    dispositionStatus: 'DISPOSED',
    dispositionAction: 'REWORK'
  })
  assert.equal(rework.showDisposition, true)
  assert.equal(rework.showRework, true)
})

test('详情页移除统计口径解释、复检站点和责任人展示项', () => {
  const noDetection = readFrontendFile('src', 'components', 'NoDetectionSummary.vue')
  const tracePanel = readFrontendFile('src', 'components', 'TaskTracePanel.vue')
  const traceDetails = readFrontendFile('src', 'components', 'TaskTraceDetails.vue')
  const resultSnapshot = readFrontendFile('src', 'components', 'TaskResultSnapshot.vue')
  assert.doesNotMatch(noDetection, /统计口径|实测漏检率与 AP 需另行评估/)
  assert.doesNotMatch(tracePanel, /记录责任人|QualityStageGuidance|已读资料版本|已读分派版本|检测失败图片/)
  assert.match(tracePanel, /初次检测存储前缀/)
  assert.match(tracePanel, /复检存储前缀/)
  assert.match(tracePanel, /复检结果 JSON/)
  assert.doesNotMatch(tracePanel, /原图与标注文件清单/)
  assert.doesNotMatch(traceDetails, /复检站点|尚未登记|检测设置|检测模型编号|置信度阈值|严重等级/)
  assert.doesNotMatch(readFrontendFile('src', 'views', 'ImageDetection.vue'), /严重等级/)
  assert.doesNotMatch(readFrontendFile('src', 'views', 'inspection', 'InspectionWorkbench.vue'), /严重等级/)
  assert.doesNotMatch(readFrontendFile('src', 'views', 'inspection', 'InspectionHistory.vue'), /严重等级/)
  const reportBasis = readFrontendFile('src', 'components', 'ReportBasis.vue')
  assert.match(reportBasis, /检测模型编号/)
  assert.match(reportBasis, /模型名称/)
  assert.match(reportBasis, /置信度阈值/)
  assert.doesNotMatch(reportBasis, /检测失败图片/)
  assert.doesNotMatch(resultSnapshot, /<dt>责任人<\/dt>|检测失败图片|统计失败图片数/)
  assert.doesNotMatch(readFrontendFile('src', 'components', 'TaskBoardStage.vue'), /张失败/)
  assert.doesNotMatch(readFrontendFile('src', 'components', 'DetectionHistoryCard.vue'), /失败 \{\{/)
  for (const file of [
    ['src', 'components', 'QualityStageGuidance.vue'],
    ['src', 'components', 'TaskBoardActions.vue'],
    ['src', 'views', 'ImageDetection.vue'],
    ['src', 'composables', 'useQualityTaskActions.js'],
    ['src', 'utils', 'qualityWorkflow.js']
  ]) {
    assert.doesNotMatch(readFrontendFile(...file), /暂挂|报废/)
  }
  assert.doesNotMatch(readFrontendFile('src', 'views', 'Home.vue'), /统计口径/)
  assert.doesNotMatch(readFrontendFile('src', 'views', 'ImageDetection.vue'), /复检站点/)
  assert.doesNotMatch(readFrontendFile('src', 'views', 'AgentPlugins.vue'), /质检报告专家/)
  assert.doesNotMatch(readFrontendFile('src', 'views', 'inspection', 'HistoricalDetectionLedger.vue'), /我的历史台账|全部历史台账/)
  assert.doesNotMatch(readFrontendFile('src', 'utils', 'agentCatalogPresentation.js'), /部门业务分析/)
  assert.doesNotMatch(readFrontendFile('src', 'utils', 'assignmentReviewPresentation.js'), /复检站点|责任人/)
  assert.doesNotMatch(readFrontendFile('src', 'views', 'AgentPlugins.vue'), /Compact-checkpoint|检查点/)
  assert.doesNotMatch(readFrontendFile('src', 'utils', 'skillCommands.js'), /Compact-checkpoint|检查点/)
  assert.doesNotMatch(readFrontendFile('src', 'components', 'chat', 'AgentRecoveryPanel.vue'), /检查点/)
})

test('界面不暴露数据库人员 ID 与“快照”等开发术语', () => {
  const fs = require('node:fs')
  const path = require('node:path')
  const picker = readFrontendFile('src', 'components', 'QualityAssigneePicker.vue')
  assert.doesNotMatch(picker, /已固定快照|ID \$\{props\.userId\}/)
  assert.doesNotMatch(readFrontendFile('src', 'components', 'TaskClaimCandidatesButton.vue'), /ID \{\{ option\.userId \}\}|' · ID ' \+/)
  assert.doesNotMatch(readFrontendFile('src', 'components', 'EmployeeDeviceAssignment.vue'), /人员 ID|ID \{\{ proposal\.employeeId \}\}/)
  assert.doesNotMatch(readFrontendFile('src', 'components', 'ManagedFormFeedback.vue'), /ID \{\{ resourceId \}\}/)

  const roots = [
    path.resolve(__dirname, '..', 'src'),
    path.resolve(__dirname, '..', '..', 'frontend-agent', 'src')
  ]
  const matches = []
  const archiveMatches = []
  function walk(dir) {
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      const full = path.join(dir, entry.name)
      if (entry.isDirectory()) walk(full)
      else if (/\.(vue|js|jsx|ts|tsx)$/.test(entry.name) && !/\.test\.[a-z]+$/.test(entry.name)) {
        const text = fs.readFileSync(full, 'utf8')
        const rel = path.relative(path.resolve(__dirname, '..', '..'), full)
        if (text.includes('快照')) matches.push(rel)
        if (text.includes('归档')) archiveMatches.push(rel)
      }
    }
  }
  roots.forEach(walk)
  assert.deepEqual(matches, [], `前端界面源码不应包含“快照”一词: ${matches.join(', ')}`)
  assert.deepEqual(archiveMatches, [], `前端界面源码不应包含“归档”一词: ${archiveMatches.join(', ')}`)
})

test('流程节点与文件清单统一中文化结论、移除严重等级并包含复检标注图', async () => {
  const { normalizeTimelineDescription, taskTimelineGroups } = await importFrontendModule('src', 'utils', 'taskTimelinePresentation.js')
  const { buildTraceEvidenceRows } = await importFrontendModule('src', 'utils', 'qualityRecords.js')

  assert.equal(normalizeTimelineDescription('结论 CONFIRMED_DEFECT，严重等级 MAJOR'), '结论 确认缺陷')
  assert.equal(normalizeTimelineDescription('动作 RELEASE，备注 复核通过'), '动作 正常放行，备注 复核通过')
  assert.equal(normalizeTimelineDescription('结果 FIXED，重新检测 不需要'), '结果 已修复，重新检测 不需要')

  const groups = taskTimelineGroups([
    { eventType: 'DISPATCHED', eventName: '开始检测', occurredAt: '2026-12-06 10:00:00', operator: '检测服务', description: '模型版本 v1 开始推理' },
    { eventType: 'REVIEWED', eventName: '复检', occurredAt: '2026-12-06 11:00:00', operator: 'sup01', description: '结论 CONFIRMED_DEFECT，严重等级 MAJOR' }
  ])
  assert.equal(groups[0].rows[0].name, '开始初次检测')
  assert.equal(groups[0].rows[1].description, '结论 确认缺陷')

  const files = buildTraceEvidenceRows({
    originalImages: [{ imageName: '0001.jpg', objectKey: 'CDHC/SC/images/0001.jpg' }],
    previewImages: [{ imageName: '0001.jpg', objectKey: 'CDHC/JC/images/0001.jpg' }],
    reviewImages: [{ imageName: '0001.jpg', objectKey: 'CDHC/FJ/images/0001.jpg' }]
  })
  assert.deepEqual(files.map(item => item.type), ['原图', '初次检测标注图', '复检标注图'])
})
