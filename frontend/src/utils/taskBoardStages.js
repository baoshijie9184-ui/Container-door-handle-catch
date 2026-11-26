import { statusPresentation } from './statusPresentation.js'
import { QUALITY_READY_STATUSES } from './qualityWorkflow.js'

export function modelStep(row) {
  if (QUALITY_READY_STATUSES.includes(row.modelStatus) && Number(row.totalImages) > 0 && Number(row.failedImages) === Number(row.totalImages)) {
    return '全部图片检测失败'
  }
  if (['READY', 'UPLOADED', 'PENDING', 'QUEUED', 'UPLOADING'].includes(row.modelStatus)) return '未检测'
  if (['DETECTING', 'RUNNING'].includes(row.modelStatus)) return '检测中'
  if (row.modelStatus === 'COMPLETED') return '检测完成'
  return statusPresentation('detection', row.modelStatus || 'UNKNOWN').label
}

const humanStages = {
  WAITING_CHECK: '检测完成',
  VERIFYING: '校验核对中',
  CHECKED: '完成校验核对',
  FOLLOW_UP: '校验核对中',
  MODEL_DONE: '检测完成'
}

export function humanStep(row) {
  if (!QUALITY_READY_STATUSES.includes(row.modelStatus)) return '未检测'
  if (row.reviewStatus === 'SKIPPED') return '完成校验核对'
  return humanStages[row.listPhase] || '检测完成'
}

export function canReview(row) {
  return QUALITY_READY_STATUSES.includes(row.modelStatus)
    && ['WAITING_CHECK', 'VERIFYING'].includes(row.listPhase)
    && ['PENDING_REVIEW', 'REVIEWING'].includes(row.flow)
    && row.reviewStatus === 'PENDING'
}
