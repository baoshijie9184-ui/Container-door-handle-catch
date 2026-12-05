export const UPLOAD_PIPELINE_STEPS = [
  { key: 'DRAFT', label: '创建草稿' },
  { key: 'PRESIGN', label: '申请预签名' },
  { key: 'TRANSFER', label: '直传文件' },
  { key: 'VERIFY', label: '内容确认' },
  { key: 'FINALIZE', label: '完善元数据' }
]

const STAGE_LAYOUT = {
  DRAFT_CREATING: { activeIndex: 0, failed: false },
  DRAFT_FAILED: { activeIndex: 0, failed: true },
  DRAFT_CREATED: { activeIndex: 1, failed: false },
  PRESIGNING: { activeIndex: 1, failed: false },
  PRESIGN_FAILED: { activeIndex: 1, failed: true },
  PRESIGNED: { activeIndex: 2, failed: false },
  TRANSFERRING: { activeIndex: 2, failed: false },
  TRANSFER_FAILED: { activeIndex: 2, failed: true },
  FILES_UPLOADED: { activeIndex: 3, failed: false },
  VERIFYING: { activeIndex: 3, failed: false },
  INTEGRITY_FAILED: { activeIndex: 3, failed: true },
  CONTENT_VERIFIED: { activeIndex: 4, failed: false },
  FINALIZING: { activeIndex: 4, failed: false },
  METADATA_FAILED: { activeIndex: 4, failed: true },
  COMPLETED: { activeIndex: 5, failed: false }
}

export function resolveUploadStepper(pipelineStage, taskStage = '') {
  const effective = taskStage === 'uploaded' || taskStage === 'queued' || taskStage === 'detecting' || taskStage === 'completed'
    ? 'COMPLETED'
    : (pipelineStage || 'TRANSFERRING')
  const layout = STAGE_LAYOUT[effective] || STAGE_LAYOUT.TRANSFERRING
  return UPLOAD_PIPELINE_STEPS.map((step, index) => {
    let status = 'pending'
    if (index < layout.activeIndex) status = 'done'
    else if (index === layout.activeIndex) status = layout.failed ? 'error' : 'active'
    return { ...step, index: index + 1, status }
  })
}

export function classifyPresignFailure(error) {
  const httpStatus = error?.response?.status ?? error?.status
  const serverMsg = error?.response?.data?.message || error?.message || ''
  if (httpStatus === 401 || httpStatus === 403) {
    return {
      code: 'PERMISSION_DENIED',
      message: serverMsg || '权限核验未通过，请确认登录状态与检测/主管上传权限后重新申请预签名'
    }
  }
  if (httpStatus === 409) {
    return {
      code: 'STATE_CONFLICT',
      message: serverMsg || '当前草稿状态已更新，请刷新核对'
    }
  }
  return {
    code: 'PRESIGN_RETRYABLE',
    message: serverMsg || '预签名申请未完成，请点击重新申请预签名'
  }
}

export function isOssSignatureExpiredText(text = '') {
  return /Request has expired|Policy expired|InvalidPolicyDocument|SignatureDoesNotMatch|AccessDenied.*expired/i.test(String(text || ''))
}

export function formatDefectiveFileReason(item) {
  if (!item) return '文件异常'
  const label = item.relativePath || item.fileName || item.objectKey || '未知文件'
  switch (item.reason) {
    case 'MISSING':
      return `${label}（OSS 对象缺失）`
    case 'EMPTY':
      return `${label}（0 B 空文件）`
    case 'OVERSIZE':
      return `${label}（超出大小上限：${item.actualBytes ?? 0} B）`
    case 'SIZE_MISMATCH':
      return `${label}（字节不一致：期望 ${item.expectedBytes ?? '?'} B，实际 ${item.actualBytes ?? '?'} B）`
    default:
      return item.detail ? `${label}（${item.detail}）` : `${label}（完整性未通过）`
  }
}

export function reconcileDefectiveFiles(uploadedFiles = [], defectiveFiles = []) {
  const brokenKeySet = new Set(
    (Array.isArray(defectiveFiles) ? defectiveFiles : [])
      .map((item) => item?.objectKey)
      .filter(Boolean)
  )
  const intactFiles = (Array.isArray(uploadedFiles) ? uploadedFiles : [])
    .filter((item) => item?.objectKey && !brokenKeySet.has(item.objectKey))
  const formattedDefects = (Array.isArray(defectiveFiles) ? defectiveFiles : []).map((item) => ({
    ...item,
    summary: formatDefectiveFileReason(item)
  }))
  return {
    intactFiles,
    brokenKeySet,
    formattedDefects
  }
}

export function pipelineActionKind(pipelineStage) {
  switch (pipelineStage) {
    case 'DRAFT_FAILED':
      return 'RETRY_DRAFT'
    case 'PRESIGN_FAILED':
      return 'RETRY_PRESIGN'
    case 'TRANSFER_FAILED':
      return 'RETRY_TRANSFER'
    case 'INTEGRITY_FAILED':
      return 'REPAIR_INTEGRITY'
    case 'CONTENT_VERIFIED':
    case 'METADATA_FAILED':
      return 'RETRY_FINALIZE'
    default:
      return ''
  }
}
