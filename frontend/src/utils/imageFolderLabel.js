// Only the display label drops the storage hierarchy. Navigation keeps the original key.
export function imageFolderLabel(path) {
  const parts = String(path ?? '').split(/[\\/]+/).map(part => part.trim()).filter(Boolean)
  if ((parts.at(-2) === 'Original' || parts[0] === 'CDHC') && parts.at(-1) === 'images') parts.pop()
  if (parts.length > 1 && /^originals?$/i.test(parts.at(-1))) parts.pop()
  const leaf = parts.at(-1) || ''
  if ((parts.at(-4) === '图片上传' && ['主管上传', '员工上传'].includes(parts.at(-3))) || (parts[0] === 'CDHC' && parts[2] === '上传图片')) {
    return leaf.replace(/_det_(?:\d{8}_\d{6}_[a-f0-9]{8}|[a-f0-9]{32})$/i, '')
  }
  return leaf
}

export function recordFolderLabel(row) {
  const storageName = imageFolderLabel(row.prefix || row.sourceOssPrefix)
  const archivePath=row.prefix || row.sourceOssPrefix || ''
  if (row.taskType === 'OSS_FOLDER' && storageName && !/^CDHC\/(主管|员工)\/[^/]+\/SC\//.test(archivePath)) return storageName
  return imageFolderLabel(row.captureInfo?.imageFolderName || row.imageFolderName || row.folder)
    || imageFolderLabel(row.folderName) || storageName || '未命名文件夹'
}
