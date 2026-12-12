const FOLDER_DETECTION_RE = /图片文件夹检测|文件夹检测|批次文件夹|上传图片|图片上传|上传批次|submit_upload_batch|start_detection_task|propose_detection_task|create_detection_task|start_folder_detection|imageFolderName|OSS_FOLDER/i
const IMAGE_EXT_RE = /\.(png|jpe?g|webp|bmp|gif|tif|tiff)$/i

export function isFolderDetectionSession({ messages = [], items = [], files = [] } = {}) {
  if (Array.isArray(files) && files.some(file => {
    if (!file || (file.folder && file.folder !== 'uploads')) return false
    const ct = typeof file.contentType === 'string' ? file.contentType.toLowerCase() : ''
    const name = typeof file.name === 'string' ? file.name : ''
    return ct.startsWith('image/') || IMAGE_EXT_RE.test(name)
  })) return true

  if (Array.isArray(items) && items.some(item => {
    if (!item) return false
    const parts = [
      item.title,
      item.data?.title,
      item.data?.text,
      item.data?.toolName,
      item.data?.actionType,
      item.data?.taskType,
      item.data?.imageFolderName,
      typeof item.data?.payload === 'string' ? item.data.payload : ''
    ]
    return parts.some(val => typeof val === 'string' && FOLDER_DETECTION_RE.test(val))
  })) return true

  if (Array.isArray(messages) && messages.some(msg => {
    if (!msg) return false
    const text = typeof msg.content === 'string' ? msg.content
      : typeof msg.text === 'string' ? msg.text
      : typeof msg.data?.text === 'string' ? msg.data.text : ''
    if (text && FOLDER_DETECTION_RE.test(text)) return true
    if (msg.data?.capture?.imageFolderName || msg.creation?.capture?.imageFolderName) return true
    return false
  })) return true

  return false
}

export function hasWorkbenchAttention({ items = [], attentionPhase = '', pendingToolReview = '' } = {}) {
  if (['WAITING_PLAN', 'AWAITING_RECOVERY'].includes(attentionPhase)) return true
  if (pendingToolReview) return true
  return Array.isArray(items) && items.some(row => row && (
    row.status === 'NEEDS_REVIEW' ||
    (row.status === 'PENDING' && row.kind === 'PLAN')
  ))
}
