import { statusPresentation, reviewDisplayCode } from './statusPresentation.js'
import { QUALITY_READY_STATUSES } from './qualityWorkflow.js'

export function modelStep(row) {
  if (QUALITY_READY_STATUSES.includes(row.modelStatus) && Number(row.totalImages) > 0 && Number(row.failedImages) === Number(row.totalImages)) {
    return '全部图片检测失败'
  }
  if (row.taskType === 'OSS_FOLDER' && row.modelStatus === 'READY') return '检测中'
  if (['BATCH', 'BATCH_DIRECT'].includes(row.taskType) && ['UPLOADED', 'UPLOADING', 'READY', 'PENDING'].includes(row.modelStatus)) return '待初次检测'
  if (row.modelStatus === 'QUEUED') return '已排队'
  if (['READY', 'UPLOADED', 'PENDING', 'UPLOADING'].includes(row.modelStatus)) return '未检测'
  if (['DETECTING', 'RUNNING'].includes(row.modelStatus)) return '检测中'
  if (row.modelStatus === 'COMPLETED') return '检测完成'
  return statusPresentation('detection', row.modelStatus || 'UNKNOWN').label
}

export function humanStep(row) {
  if (['REVIEWED', 'SKIPPED'].includes(row.reviewStatus)) return statusPresentation('review', reviewDisplayCode(row.reviewStatus, row.historicalSelfReview)).label
  if (!QUALITY_READY_STATUSES.includes(row.modelStatus)) return '未开始复检'
  return statusPresentation('boardVerification', row.listPhase || 'MODEL_DONE').label
}

export function canReview(row) {
  return QUALITY_READY_STATUSES.includes(row.modelStatus)
    && ['WAITING_CHECK', 'VERIFYING'].includes(row.listPhase)
    && ['PENDING_REVIEW', 'REVIEWING'].includes(row.flow)
    && row.reviewStatus === 'PENDING'
}

export function ownsQualityWork(row, username) {
  return row.qualityMine == null ? Boolean(username && row.qualityAssignee === username) : Boolean(Number(row.qualityMine))
}

export function showImageProgress(row) {
  if (!row || row.totalImages == null) return false
  const inInitialDetection = row.phase === 'DETECTING'
    || row.listPhase === 'DETECTING'
    || ['QUEUED', 'DETECTING', 'RUNNING'].includes(row.modelStatus)
    || (row.taskType === 'OSS_FOLDER' && row.modelStatus === 'READY')
  const inVerification = row.phase === 'VERIFYING'
    || row.listPhase === 'VERIFYING'
    || row.flow === 'REVIEWING'
  return !inInitialDetection && !inVerification
}

export function missedImageCount(row) {
  if (!row || !QUALITY_READY_STATUSES.includes(row.modelStatus)) return null
  if (row.noDetectionImages == null || row.noDetectionImages === '') return null
  const value = Number(row.noDetectionImages)
  return Number.isInteger(value) && value >= 0 ? value : null
}

export function showVerificationProgress(row) {
  if (!row || row.totalImages == null) return false
  return row.reviewStatus === 'REVIEWED'
}

export function verificationMissedImageCount(row) {
  if (!showVerificationProgress(row)) return null
  if (row.verificationNoDetectionImages != null && row.verificationNoDetectionImages !== '') {
    const value = Number(row.verificationNoDetectionImages)
    if (Number.isInteger(value) && value >= 0) return value
  }
  return 0
}
