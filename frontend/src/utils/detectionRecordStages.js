import { formatStageNumber } from './taskDetailStages.js'

export const RECORD_STAGE_TABS = [
  { value: '', label: '全部记录' },
  { value: 'INITIAL_DONE', label: '初检完成（待复检）' },
  { value: 'REVIEWING', label: '复检中' },
  { value: 'REVIEWED', label: '已完成复检' }
]

const INITIAL_DONE_STATUSES = new Set(['COMPLETED', 'PARTIAL_FAILED'])

export function isInitialDetectionDone(task) {
  const status = String(task?.status || '').toUpperCase()
  return INITIAL_DONE_STATUSES.has(status)
}

export function isReviewDone(task) {
  return String(task?.reviewStatus || '').toUpperCase() === 'REVIEWED'
}

export function stageNumberChain(task) {
  if (!task || typeof task !== 'object') return []
  const items = []
  const jc = formatStageNumber(task.detectionNumber || (String(task.taskNumber || '').toUpperCase().startsWith('JC-') ? task.taskNumber : ''))
  const fj = formatStageNumber(task.verificationNumber || (String(task.taskNumber || '').toUpperCase().startsWith('FJ-') ? task.taskNumber : ''))
  if (jc) items.push({ key: 'initial', stage: '初检', number: jc })
  if (fj) items.push({ key: 'review', stage: '复检', number: fj })
  if (!items.length && task.taskNumber) {
    items.push({ key: 'task', stage: '任务', number: formatStageNumber(task.taskNumber) })
  }
  return items
}

export function summarizeRecordStage(task) {
  const status = String(task?.status || '').toUpperCase()
  const flow = String(task?.flowStatus || '').toUpperCase()
  const reviewStatus = String(task?.reviewStatus || '').toUpperCase()
  const initialDone = INITIAL_DONE_STATUSES.has(status)
  const reviewDone = reviewStatus === 'REVIEWED'

  if (reviewDone) {
    return {
      key: 'REVIEWED',
      label: '已完成复检',
      tone: 'success',
      initialDone: true,
      reviewDone: true,
      reviewConclusion: task?.reviewConclusion || ''
    }
  }
  if (flow === 'REVIEWING') {
    return {
      key: 'REVIEWING',
      label: '复检中',
      tone: 'primary',
      initialDone,
      reviewDone: false,
      reviewConclusion: ''
    }
  }
  if (initialDone) {
    return {
      key: 'INITIAL_DONE',
      label: status === 'PARTIAL_FAILED' ? '初检部分完成 · 待复检' : '初检完成 · 待复检',
      tone: 'warning',
      initialDone: true,
      reviewDone: false,
      reviewConclusion: ''
    }
  }
  if (status === 'FAILED') {
    return { key: 'FAILED', label: '初检失败', tone: 'danger', initialDone: false, reviewDone: false, reviewConclusion: '' }
  }
  if (status === 'CANCELLED') {
    return { key: 'CANCELLED', label: '已取消', tone: 'info', initialDone: false, reviewDone: false, reviewConclusion: '' }
  }
  if (['DETECTING', 'RUNNING', 'QUEUED', 'PENDING'].includes(status)) {
    return { key: 'DETECTING', label: '初检进行中', tone: 'primary', initialDone: false, reviewDone: false, reviewConclusion: '' }
  }
  return { key: 'PREPARING', label: '待初检', tone: 'info', initialDone: false, reviewDone: false, reviewConclusion: '' }
}

export function classifyReportStage(report) {
  const title = String(report?.title || '').trim()
  if (title.startsWith('【初检报告】') || title.startsWith('[初检报告]') || title.startsWith('初次检测报告') || title.includes('初检报告')) {
    return 'INITIAL'
  }
  if (title.startsWith('【复检报告】') || title.startsWith('[复检报告]') || title.includes('复检报告')) {
    return 'REVIEW'
  }
  const sourceReview = String(report?.source?.reviewStatus || '').toUpperCase()
  return sourceReview === 'REVIEWED' ? 'REVIEW' : 'INITIAL'
}

const REVIEW_CONCLUSION_LABELS = {
  CONFIRMED_DEFECT: '确认缺陷',
  FALSE_POSITIVE: '误报',
  NORMAL_RELEASE: '正常放行',
  NEEDS_RECHECK: '需二次复查',
  DEFECT: '确认缺陷',
  PASS: '正常放行'
}

export function buildStageReportTemplate(detail, stage) {
  const row = detail || {}
  const folder = row.imageFolderName || row.folderName || row.taskNumber || row.taskId || '检测任务'
  const jc = formatStageNumber(row.detectionNumber || row.taskNumber || row.taskId || '')
  const fj = formatStageNumber(row.verificationNumber || row.taskNumber || row.taskId || '')
  const total = row.totalImages ?? '—'
  const success = row.successfulImages ?? '—'
  const failed = row.failedImages ?? 0
  const defects = row.defectCount ?? 0

  if (stage === 'REVIEW') {
    const title = `【复检报告】${folder}${fj ? `（${fj}）` : ''}`.slice(0, 120)
    const conclusion = REVIEW_CONCLUSION_LABELS[row.reviewConclusion] || row.reviewConclusion || '待补充'
    const lines = [
      `## 复检任务概览`,
      `- 关联编号：${jc || '—'}${fj ? ` → ${fj}` : ''}`,
      `- 图片文件夹：${folder}`,
      `- 复检结论：${conclusion}`,
      `- 人工确认缺陷数：${row.confirmedDefectCount ?? 0}，误报数：${row.falsePositiveCount ?? 0}`,
      row.reviewer ? `- 复检人员：${row.reviewer}` : null,
      row.reviewRemark ? `\n## 复检核对说明\n${row.reviewRemark}` : `\n## 复检核对说明\n已完成人工复检核对，结论及缺陷数量已确认。`
    ].filter(Boolean)
    return { title, narrative: lines.join('\n') }
  }

  const title = `【初检报告】${folder}${jc ? `（${jc}）` : ''}`.slice(0, 120)
  const lines = [
    `## 初次检测概览`,
    `- 初检编号：${jc || '—'}`,
    `- 图片文件夹：${folder}`,
    row.modelVersion ? `- 检测模型：${row.modelVersion}` : null,
    `- 图片统计：共 ${total} 张（成功 ${success} 张，失败 ${failed} 张）`,
    `- 模型初检缺陷总数：${defects}`,
    `\n## 初检说明\n已完成初次模型检测，待安排人工复检校核。`
  ].filter(Boolean)
  return { title, narrative: lines.join('\n') }
}
