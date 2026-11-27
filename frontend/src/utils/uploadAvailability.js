const reasonLabels = {
  UPLOAD_INCOMPLETE: '上传未完成',
  DRAFT: '待提交申请',
  PENDING: '待主管审批',
  REJECTED: '已退回',
  DISPATCHED: '已派单',
  INELIGIBLE: '不符合派单条件'
}

export function availabilityLabel(row) {
  if (row.usable === true) return '可使用'
  if (row.usable !== false) return '—'
  const reason = reasonLabels[row.availabilityReason]
  return reason ? `不可使用（${reason}）` : '不可使用'
}

export function uploadApprovalActions(row, { supervisor, ownUpload }) {
  if (row.usable !== false || !Number.isSafeInteger(row.uploadApprovalVersion) || row.uploadApprovalVersion < 0) return []
  if (supervisor && row.availabilityReason === 'PENDING') return ['approve', 'reject']
  if (!supervisor && ownUpload && ['DRAFT', 'REJECTED'].includes(row.availabilityReason)) return ['submit']
  return []
}
