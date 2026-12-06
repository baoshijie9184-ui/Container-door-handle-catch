const reasonLabels = {
  UPLOAD_INCOMPLETE: '上传未完成',
  DRAFT: '待提交申请',
  PENDING: '待主管审批',
  REJECTED: '已退回',
  DISPATCHED: '已派单'
}

const listPhaseLabels = {
  CHECKED: '已复检',
  VERIFYING: '复检中',
  WAITING_CHECK: '待复检',
  FOLLOW_UP: '待跟进',
  MODEL_DONE: '检测完成',
  DETECTING: '检测中',
  FAILED: '检测失败',
  CANCELLED: '已取消',
  UPLOADING: '上传未完成',
  READY: '已上传'
}

const modelStatusLabels = {
  COMPLETED: '检测完成',
  PARTIAL_FAILED: '检测完成',
  DETECTING: '检测中',
  RUNNING: '检测中',
  QUEUED: '检测中',
  FAILED: '检测失败',
  CANCELLED: '已取消',
  UPLOADING: '上传未完成',
  UPLOADED: '已上传',
  READY: '已上传'
}

function lifecycleStatusLabel(row) {
  if (listPhaseLabels[row.listPhase]) return listPhaseLabels[row.listPhase]
  if (row.reviewStatus === 'REVIEWED') return '已复检'
  if (row.reviewStatus === 'PENDING' && ['COMPLETED', 'PARTIAL_FAILED'].includes(row.modelStatus)) return '待复检'
  return modelStatusLabels[row.modelStatus] || '—'
}

export function availabilityLabel(row) {
  if (row.usable === true) return '可使用'
  if (row.usable !== false) return '—'
  if (reasonLabels[row.availabilityReason]) return reasonLabels[row.availabilityReason]
  if (row.availabilityReason === 'INELIGIBLE') return lifecycleStatusLabel(row)
  return '—'
}

export function uploadApprovalActions(row, { supervisor, ownUpload }) {
  if (row.usable !== false || !Number.isSafeInteger(row.uploadApprovalVersion) || row.uploadApprovalVersion < 0) return []
  if (supervisor && row.availabilityReason === 'PENDING') return ['approve', 'reject']
  if (!supervisor && ownUpload && ['DRAFT', 'REJECTED'].includes(row.availabilityReason)) return ['submit']
  return []
}
