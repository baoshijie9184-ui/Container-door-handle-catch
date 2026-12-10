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
    || reviewStatus === 'SKIPPED'
    || listPhase === 'VERIFYING'
    || ['WAITING_CHECK', 'MODEL_DONE'].includes(listPhase)
    || (listPhase === 'FOLLOW_UP' && modelStatus !== 'FAILED')
    || ['COMPLETED', 'PARTIAL_FAILED'].includes(modelStatus)
}

function hasReadableUploadState(row) {
  if (!row) return false
  const listPhase = row.effectiveListPhase || row.listPhase
  const modelStatus = row.effectiveModelStatus || row.modelStatus
  const reviewStatus = row.effectiveReviewStatus || row.reviewStatus
  return Boolean(listPhase || modelStatus || reviewStatus || row.availabilityReason || row.usable != null || row.dispatched === true)
}

function nonNegativeInt(value) {
  if (value == null || value === '') return null
  const num = Number(value)
  return Number.isInteger(num) && num >= 0 ? num : null
}

function initialProgressText(row) {
  const total = nonNegativeInt(row?.effectiveTotalImages ?? row?.totalImages)
  if (total === null) return ''
  const processed = nonNegativeInt(row?.effectiveProcessedImages ?? row?.processedImages)
  const missed = nonNegativeInt(row?.noDetectionImages)
  return `已处理 ${processed ?? '—'} / ${total} 张${missed !== null ? ` · 漏检 ${missed} 张` : ''}`
}

function verificationProgressText(row) {
  const total = nonNegativeInt(row?.effectiveTotalImages ?? row?.totalImages)
  if (total === null) return ''
  const missed = nonNegativeInt(row?.verificationNoDetectionImages) ?? 0
  return `已处理 ${total} / ${total} 张 · 漏检 ${missed} 张`
}

export function initialDetectionStatus(row) {
  if (!hasReadableUploadState(row)) {
    return { label: '—', person: '', progress: '', available: false, done: false, muted: true }
  }
  const listPhase = row.effectiveListPhase || row.listPhase
  const modelStatus = row.effectiveModelStatus || row.modelStatus
  const dispatched = row.dispatched === true || row.availabilityReason === 'DISPATCHED'
  const detector = formatPersonParts(row.detectorName, row.detectorEmployeeNumber)

  if (hasCompletedInitialDetection(row)) {
    return { label: '初次检测完成', person: detector, progress: initialProgressText(row), available: false, done: true, muted: false }
  }
  if (listPhase === 'DETECTING'
    || ['DETECTING', 'RUNNING', 'QUEUED'].includes(modelStatus)) {
    return { label: '初次检测中', person: detector, progress: '', available: false, done: false, muted: false }
  }
  if (dispatched && (!modelStatus || ['READY', 'UPLOADED', 'PENDING'].includes(modelStatus))) {
    return { label: '待初次检测', person: detector, progress: '', available: false, done: false, muted: false }
  }
  if (listPhase === 'FAILED' || modelStatus === 'FAILED') {
    return { label: '检测失败', person: detector, progress: initialProgressText(row), available: false, done: false, muted: false }
  }
  if (listPhase === 'CANCELLED' || modelStatus === 'CANCELLED') {
    return { label: '已取消', person: '', progress: '', available: false, done: false, muted: true }
  }
  if (row.usable === true) {
    return { label: '待初次检测', person: '', progress: '', available: true, done: false, muted: false }
  }
  if (row.availabilityReason === 'UPLOAD_INCOMPLETE' || modelStatus === 'UPLOADING') {
    return { label: '上传未完成', person: '', progress: '', available: false, done: false, muted: true }
  }
  if (row.availabilityReason === 'DRAFT') {
    return { label: '待提交申请', person: '', progress: '', available: false, done: false, muted: false }
  }
  if (row.availabilityReason === 'PENDING') {
    return { label: '待主管审批', person: '', progress: '', available: false, done: false, muted: false }
  }
  if (row.availabilityReason === 'REJECTED') {
    return { label: '已退回', person: '', progress: '', available: false, done: false, muted: false }
  }
  if (row.availabilityReason === 'INELIGIBLE' && ['UPLOADED', 'READY', 'PENDING'].includes(modelStatus)) {
    return { label: '原图清单不完整', person: '', progress: '', available: false, done: false, muted: true }
  }
  if (['UPLOADED', 'READY', 'PENDING'].includes(modelStatus)) {
    return { label: '待初次检测', person: '', progress: '', available: false, done: false, muted: false }
  }
  return { label: '—', person: '', progress: '', available: false, done: false, muted: true }
}

export function verificationStatus(row) {
  if (!hasReadableUploadState(row)) {
    return { label: '—', person: '', progress: '', done: false, muted: true }
  }
  const listPhase = row.effectiveListPhase || row.listPhase
  const reviewStatus = row.effectiveReviewStatus || row.reviewStatus
  const verifier = formatPersonParts(row.verifierName, row.verifierEmployeeNumber)

  if (listPhase === 'CHECKED' || reviewStatus === 'REVIEWED') {
    return { label: '复检完成', person: verifier, progress: verificationProgressText(row), done: true, muted: false }
  }
  if (reviewStatus === 'SKIPPED') {
    return { label: '已跳过复检', person: verifier, progress: '', done: true, muted: false }
  }
  if (listPhase === 'VERIFYING') {
    return { label: '复检中', person: verifier, progress: '', done: false, muted: false }
  }
  if (listPhase === 'FOLLOW_UP') {
    return { label: '待跟进', person: verifier, progress: '', done: false, muted: false }
  }
  if (hasCompletedInitialDetection(row)) {
    return { label: '待复检', person: '', progress: '', done: false, muted: false }
  }
  return { label: '未开始复检', person: '', progress: '', done: false, muted: true }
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
  if (listPhase === 'DETECTING' || ['DETECTING', 'RUNNING', 'QUEUED'].includes(modelStatus)) {
    return `初次检测中${formatOperator(row.detectorName, row.detectorEmployeeNumber)}`
  }
  if (dispatched && (!modelStatus || ['READY', 'UPLOADED', 'PENDING'].includes(modelStatus))) {
    return `待初次检测${formatOperator(row.detectorName, row.detectorEmployeeNumber)}`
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
