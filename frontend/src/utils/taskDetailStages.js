import { normalizedTaskNumber } from './taskNumbers.js'

const STAGE_ORDER = { CJ: 0, SC: 1, JC: 2, FJ: 3, JY: 3 }
const REVIEW_STARTED_FLOWS = new Set([
  'REVIEWING', 'CONFIRMED', 'REWORK_REQUIRED', 'RECHECK_REQUIRED', 'HOLD', 'RELEASED', 'SCRAPPED', 'ARCHIVED'
])
const DISPOSITION_STARTED_FLOWS = new Set([
  'REWORK_REQUIRED', 'RECHECK_REQUIRED', 'HOLD', 'RELEASED', 'SCRAPPED', 'ARCHIVED'
])
const PRE_DETECTION_STATUSES = new Set(['UPLOADING', 'UPLOADED', 'PENDING'])

export function stageRank(number) {
  if (typeof number !== 'string') return null
  const trimmed = number.trim().toUpperCase()
  const prefix = trimmed.slice(0, 2)
  return Object.hasOwn(STAGE_ORDER, prefix) ? STAGE_ORDER[prefix] : null
}

export function formatStageNumber(value) {
  return normalizedTaskNumber(value) || value
}

export function filterStagesUpTo(numbers, currentNumber) {
  if (!Array.isArray(numbers)) return []
  const maxRank = stageRank(currentNumber)
  return numbers
    .filter(Boolean)
    .map(formatStageNumber)
    .filter(number => {
      if (maxRank == null) return true
      const rank = stageRank(number)
      return rank == null || rank <= maxRank
    })
}

export function filterStageFoldersUpTo(folders, currentNumber) {
  if (!Array.isArray(folders)) return []
  const maxRank = stageRank(currentNumber)
  return folders
    .filter(folder => folder && typeof folder === 'object')
    .map(folder => ({ ...folder, number: formatStageNumber(folder.number) }))
    .filter(folder => {
      if (maxRank == null) return true
      const rank = stageRank(folder.number)
      return rank == null || rank <= maxRank
    })
}

export function traceVisibleSections(detail) {
  const row = detail || {}
  const flow = row.flowStatus || ''
  const status = row.status || ''

  const stageReferences = [
    { label: '采集派单', number: row.collectionNumber, upload: true },
    { label: '上传记录', number: formatStageNumber(row.uploadNumber), upload: true },
    { label: '初次检测任务', number: formatStageNumber(row.detectionNumber) },
    { label: '复检任务', number: formatStageNumber(row.verificationNumber) }
  ].filter(item => Boolean(item.number))

  const showAssignmentMeta = Boolean(row.assignedAt || row.dueAt)

  const showDetection = Boolean(
    row.detectionNumber ||
    row.modelId != null ||
    row.modelVersion ||
    row.threshold != null ||
    (status && !PRE_DETECTION_STATUSES.has(status))
  )

  const showReviewResult = row.reviewStatus === 'REVIEWED' || Boolean(
    row.reviewedAt || row.reviewConclusion || row.reviewer || row.reviewRemark
  )

  const showReview = showReviewResult ||
    Boolean(row.verificationNumber) ||
    REVIEW_STARTED_FLOWS.has(flow)

  const showRework = row.dispositionAction === 'REWORK' ||
    flow === 'REWORK_REQUIRED' ||
    Boolean(row.reworkCompletedAt || row.reworkOperator || row.reworkResult || row.reworkRemark)

  const showDisposition = showRework ||
    row.dispositionStatus === 'DISPOSED' ||
    Boolean(row.dispositionAction || row.disposedAt || row.dispositionOperator || row.dispositionRemark) ||
    DISPOSITION_STARTED_FLOWS.has(flow)

  return {
    stageReferences,
    showAssignmentMeta,
    showDetection,
    showReview,
    showReviewResult,
    showDisposition,
    showRework
  }
}
