import { formatStageNumber } from './taskDetailStages.js'

export const DETECTION_LIFECYCLE_PHASES = Object.freeze({
  '': '全部',
  READY: '待初次检测',
  DETECTING: '初次检测中',
  MODEL_DONE: '初次检测完成',
  VERIFYING: '复检中',
  DONE: '复检完成'
})

export const RECORD_STAGE_TABS = Object.freeze(
  Object.entries(DETECTION_LIFECYCLE_PHASES).map(([value, label]) => ({ value, label }))
)

const LEGACY_STAGE_ALIASES = {
  INITIAL_DONE: 'MODEL_DONE',
  REVIEWING: 'VERIFYING',
  REVIEWED: 'DONE'
}

const INITIAL_DONE_STATUSES = new Set(['COMPLETED', 'PARTIAL_FAILED'])
const FOLLOW_UP_FLOWS = new Set(['RECHECK_REQUIRED', 'REWORK_REQUIRED', 'HOLD'])

export function normalizeRecordStage(value) {
  if (typeof value !== 'string') return ''
  const key = value.trim().toUpperCase()
  const mapped = LEGACY_STAGE_ALIASES[key] || key
  return mapped && Object.hasOwn(DETECTION_LIFECYCLE_PHASES, mapped) ? mapped : ''
}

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
  const taskType = String(task?.taskType || '').toUpperCase()
  const status = String(task?.status || '').toUpperCase()
  const flow = String(task?.flowStatus || '').toUpperCase()
  const reviewStatus = String(task?.reviewStatus || '').toUpperCase()
  const reviewConclusion = String(task?.reviewConclusion || '').toUpperCase()
  const hasReviewedAt = Boolean(task?.reviewedAt)

  if (taskType === 'OSS_FOLDER' && ['READY', 'PENDING', 'UPLOADING'].includes(status)) {
    return { key: 'READY', label: DETECTION_LIFECYCLE_PHASES.READY, tone: 'info', initialDone: false, reviewDone: false, reviewConclusion: '' }
  }
  if (status === 'FAILED' && flow === 'RECHECK_REQUIRED') {
    return { key: 'MODEL_DONE', label: DETECTION_LIFECYCLE_PHASES.MODEL_DONE, tone: 'warning', initialDone: true, reviewDone: false, reviewConclusion: '' }
  }
  if (INITIAL_DONE_STATUSES.has(status)) {
    const isFollowUp = FOLLOW_UP_FLOWS.has(flow) || (flow === 'CONFIRMED' && reviewConclusion === 'NEEDS_RECHECK')
    if (isFollowUp) {
      return {
        key: 'MODEL_DONE',
        label: DETECTION_LIFECYCLE_PHASES.MODEL_DONE,
        tone: 'warning',
        initialDone: true,
        reviewDone: false,
        reviewConclusion: task?.reviewConclusion || ''
      }
    }
    if (reviewStatus === 'PENDING' && flow === 'REVIEWING') {
      return { key: 'VERIFYING', label: DETECTION_LIFECYCLE_PHASES.VERIFYING, tone: 'primary', initialDone: true, reviewDone: false, reviewConclusion: '' }
    }
    if (reviewStatus === 'PENDING' && flow === 'PENDING_REVIEW') {
      return { key: 'MODEL_DONE', label: DETECTION_LIFECYCLE_PHASES.MODEL_DONE, tone: 'warning', initialDone: true, reviewDone: false, reviewConclusion: '' }
    }
    if (reviewStatus === 'REVIEWED' || hasReviewedAt) {
      return {
        key: 'DONE',
        label: DETECTION_LIFECYCLE_PHASES.DONE,
        tone: 'success',
        initialDone: true,
        reviewDone: true,
        reviewConclusion: task?.reviewConclusion || ''
      }
    }
    if (flow === 'REVIEWING') {
      return { key: 'VERIFYING', label: DETECTION_LIFECYCLE_PHASES.VERIFYING, tone: 'primary', initialDone: true, reviewDone: false, reviewConclusion: '' }
    }
    return {
      key: 'MODEL_DONE',
      label: DETECTION_LIFECYCLE_PHASES.MODEL_DONE,
      tone: 'warning',
      initialDone: true,
      reviewDone: false,
      reviewConclusion: ''
    }
  }
  if (status === 'FAILED') {
    return { key: 'FAILED', label: '检测失败', tone: 'danger', initialDone: false, reviewDone: false, reviewConclusion: '' }
  }
  if (status === 'CANCELLED') {
    return { key: 'CANCELLED', label: '已取消', tone: 'info', initialDone: false, reviewDone: false, reviewConclusion: '' }
  }
  if (!status || ['UPLOADING', 'UPLOADED', 'READY', 'PENDING'].includes(status)) {
    return { key: 'READY', label: DETECTION_LIFECYCLE_PHASES.READY, tone: 'info', initialDone: false, reviewDone: false, reviewConclusion: '' }
  }
  return { key: 'DETECTING', label: DETECTION_LIFECYCLE_PHASES.DETECTING, tone: 'primary', initialDone: false, reviewDone: false, reviewConclusion: '' }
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

export function buildStageReportTemplate(detail, stage, initialReport = null) {
  const row = detail || {}
  const folder = row.imageFolderName || row.folderName || row.taskNumber || row.taskId || '初次检测任务'
  const jc = formatStageNumber(row.detectionNumber || row.taskNumber || row.taskId || '')
  const fj = formatStageNumber(row.verificationNumber || row.taskNumber || row.taskId || '')
  const total = row.totalImages ?? '—'
  const success = row.successfulImages ?? '—'
  const failed = row.failedImages ?? 0
  const defects = row.defectCount ?? 0

  if (stage === 'REVIEW') {
    const title = `【复检报告】${folder}${fj ? `（${fj}）` : ''}`.slice(0, 120)
    const conclusion = REVIEW_CONCLUSION_LABELS[row.reviewConclusion] || row.reviewConclusion || '待补充'
    const initialSection = initialReport?.narrative?.trim()
      ? [
          `\n## 初次检测报告（一并提交）`,
          initialReport.title ? `- 原初检报告：${initialReport.title}` : null,
          initialReport.narrative.trim()
        ].filter(Boolean)
      : [
          `\n## 初次检测报告（一并提交）`,
          `- 初检编号：${jc || '—'}`,
          row.modelVersion ? `- 检测模型：${row.modelVersion}` : null,
          `- 图片统计：共 ${total} 张（成功 ${success} 张，失败 ${failed} 张）`,
          `- 模型初检缺陷总数：${defects}`
        ].filter(Boolean)
    const lines = [
      `## 复检任务概览`,
      `- 关联编号：${jc || '—'}${fj ? ` → ${fj}` : ''}`,
      `- 图片文件夹：${folder}`,
      `- 复检结论：${conclusion}`,
      `- 人工确认缺陷数：${row.confirmedDefectCount ?? 0}，误报数：${row.falsePositiveCount ?? 0}`,
      row.reviewer ? `- 复检员工：${row.reviewer}` : null,
      row.reviewRemark ? `\n## 复检核对说明\n${row.reviewRemark}` : `\n## 复检核对说明\n已完成人工复检核对，结论及缺陷数量已确认。`,
      ...initialSection
    ].filter(Boolean)
    return { title, narrative: lines.join('\n').slice(0, 10000) }
  }

  const title = `【初检报告】${folder}${jc ? `（${jc}）` : ''}`.slice(0, 120)
  const lines = [
    `## 初次检测概览`,
    `- 初检编号：${jc || '—'}`,
    `- 图片文件夹：${folder}`,
    row.modelVersion ? `- 检测模型：${row.modelVersion}` : null,
    `- 图片统计：共 ${total} 张（成功 ${success} 张，失败 ${failed} 张）`,
    `- 模型初检缺陷总数：${defects}`,
    `\n## 初检说明\n已完成初次模型检测（本报告仅作留档，无需单独审批，待复检完成后连同复检报告一并提交审批）。`
  ].filter(Boolean)
  return { title, narrative: lines.join('\n') }
}
