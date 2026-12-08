function formatPersonParts(name, number) {
  return [name?.trim(), number?.trim()].filter(Boolean).join(' · ')
}

function formatOperator(name, number) {
  const text = formatPersonParts(name, number)
  return text ? `（${text}）` : ''
}

function hasCompletedInitialDetection(row) {
  if (!row) return false
  const listPhase = row.effectiveListPhase || row.listPhase
  const modelStatus = row.effectiveModelStatus || row.modelStatus
  const reviewStatus = row.effectiveReviewStatus || row.reviewStatus
  return listPhase === 'CHECKED'
    || reviewStatus === 'REVIEWED'
    || listPhase === 'VERIFYING'
    || ['WAITING_CHECK', 'MODEL_DONE', 'FOLLOW_UP'].includes(listPhase)
    || ['COMPLETED', 'PARTIAL_FAILED'].includes(modelStatus)
}

export function initialDetectorLabel(row) {
  if (!hasCompletedInitialDetection(row)) return ''
  const person = formatPersonParts(row.detectorName, row.detectorEmployeeNumber)
  return person ? `初次检测：${person}` : ''
}

export function availabilityLabel(row) {
  if (!row) return '—'
  const listPhase = row.effectiveListPhase || row.listPhase
  const modelStatus = row.effectiveModelStatus || row.modelStatus
  const reviewStatus = row.effectiveReviewStatus || row.reviewStatus
  const dispatched = row.dispatched === true || row.availabilityReason === 'DISPATCHED'

  if (listPhase === 'CHECKED' || reviewStatus === 'REVIEWED') {
    return `复检完成${formatOperator(row.verifierName, row.verifierEmployeeNumber)}`
  }
  if (listPhase === 'VERIFYING') {
    return `复检中${formatOperator(row.verifierName, row.verifierEmployeeNumber)}`
  }
  if (['WAITING_CHECK', 'MODEL_DONE', 'FOLLOW_UP'].includes(listPhase) || ['COMPLETED', 'PARTIAL_FAILED'].includes(modelStatus)) {
    return '初次检测完成'
  }
  if (listPhase === 'DETECTING' || ['DETECTING', 'RUNNING', 'QUEUED'].includes(modelStatus) || (dispatched && (!modelStatus || ['READY', 'UPLOADED', 'PENDING'].includes(modelStatus)))) {
    return `初次检测中${formatOperator(row.detectorName, row.detectorEmployeeNumber)}`
  }
  if (listPhase === 'FAILED' || modelStatus === 'FAILED') return '检测失败'
  if (listPhase === 'CANCELLED' || modelStatus === 'CANCELLED') return '已取消'
  if (row.usable === true) return '待初次检测'
  if (row.availabilityReason === 'UPLOAD_INCOMPLETE' || modelStatus === 'UPLOADING') return '上传未完成'
  if (row.availabilityReason === 'DRAFT') return '待提交申请'
  if (row.availabilityReason === 'PENDING') return '待主管审批'
  if (row.availabilityReason === 'REJECTED') return '已退回'
  if (row.availabilityReason === 'INELIGIBLE' && ['UPLOADED', 'READY', 'PENDING'].includes(modelStatus)) return '原图清单不完整'
  if (['UPLOADED', 'READY', 'PENDING'].includes(modelStatus)) return '待初次检测'
  return '—'
}

export function isAwaitingInitialDetection(row) {
  return availabilityLabel(row) === '待初次检测'
}

export function uploadApprovalActions(row, { supervisor, ownUpload }) {
  if (row.usable !== false || !Number.isSafeInteger(row.uploadApprovalVersion) || row.uploadApprovalVersion < 0) return []
  if (supervisor && row.availabilityReason === 'PENDING') return ['approve', 'reject']
  if (!supervisor && ownUpload && ['DRAFT', 'REJECTED'].includes(row.availabilityReason)) return ['submit']
  return []
}
