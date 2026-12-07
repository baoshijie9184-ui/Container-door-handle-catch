import { annotationClasses } from './annotationGeometry.js'

const MAX_TARGETS = 300

const clamp = (value, min, max) => Math.max(min, Math.min(max, value))

export function normalizeTrialTargets(detections, width, height) {
  if (!Array.isArray(detections) || !Number.isFinite(width) || !Number.isFinite(height) || width <= 0 || height <= 0) {
    return []
  }
  const normalized = []
  for (const item of detections) {
    if (normalized.length >= MAX_TARGETS) break
    if (!item || typeof item.label !== 'string' || !annotationClasses[item.label]) continue
    if (!Array.isArray(item.box) || item.box.length !== 4) continue
    const raw = item.box.map(Number)
    if (raw.some(n => !Number.isFinite(n))) continue
    const left = clamp(Math.min(raw[0], raw[2]), 0, width)
    const top = clamp(Math.min(raw[1], raw[3]), 0, height)
    const right = clamp(Math.max(raw[0], raw[2]), 0, width)
    const bottom = clamp(Math.max(raw[1], raw[3]), 0, height)
    if (left >= right || top >= bottom) continue
    normalized.push({
      label: item.label,
      box: [
        Number(left.toFixed(2)),
        Number(top.toFixed(2)),
        Number(right.toFixed(2)),
        Number(bottom.toFixed(2))
      ]
    })
  }
  return normalized
}

export function buildTrialMaintenanceRows(preview) {
  if (!preview) return []
  const groups = preview.modelMaintenance?.groups
  if (Array.isArray(groups) && groups.length) {
    const rows = []
    for (const group of groups) {
      for (const item of group.categories || []) {
        if (!item?.count) continue
        rows.push({
          code: item.code,
          label: annotationClasses[item.code]?.[0] || item.label || item.code,
          count: item.count,
          action: group.label || '待核对'
        })
      }
    }
    if (rows.length) return rows
  }
  const counts = new Map()
  for (const item of preview.detections || []) {
    if (!item?.label || !annotationClasses[item.label]) continue
    counts.set(item.label, (counts.get(item.label) || 0) + 1)
  }
  return [...counts].map(([code, count]) => ({
    code,
    label: annotationClasses[code][0],
    count,
    action: code === 'Normal' ? '正常' : '待核对'
  }))
}

export function formatTrialThreshold(value) {
  return Number.isFinite(Number(value)) ? Number(value).toFixed(2) : '0.50'
}

export function formatTrialCaption(preview) {
  if (!preview) return '试跑模型标注图'
  const name = preview.modelName || (preview.modelId ? `模型 #${preview.modelId}` : '试跑模型')
  return `试跑：${name}（阈值 ${formatTrialThreshold(preview.threshold)}）`
}
