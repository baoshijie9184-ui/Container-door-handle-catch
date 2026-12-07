import { annotationClasses } from './annotationGeometry.js'

export function reviewLabelName(code) {
  return annotationClasses[code]?.[0] || code || '未知类别'
}

export function reviewLabelColor(code) {
  return annotationClasses[code]?.[1] || '#475569'
}

export function hasReviewCorrections(summary) {
  if (!summary || typeof summary !== 'object') return false
  return Number(summary.editedImageCount || 0) > 0 || Number(summary.totalCorrectionCount || 0) > 0
}

export function formatReviewCorrectionItems(summary) {
  if (!summary || typeof summary !== 'object') return []
  const items = []
  for (const row of summary.transitions || []) {
    if (!row?.count) continue
    const fromName = reviewLabelName(row.fromLabel)
    const toName = reviewLabelName(row.toLabel)
    items.push({
      key: `transition:${row.fromLabel}->${row.toLabel}`,
      kind: 'transition',
      fromLabel: row.fromLabel,
      toLabel: row.toLabel,
      fromName,
      toName,
      count: row.count,
      text: `${fromName} → ${toName}`
    })
  }
  for (const row of summary.removed || []) {
    if (!row?.count) continue
    const name = reviewLabelName(row.label)
    items.push({
      key: `removed:${row.label}`,
      kind: 'removed',
      label: row.label,
      name,
      count: row.count,
      text: `移除 ${name}`
    })
  }
  for (const row of summary.added || []) {
    if (!row?.count) continue
    const name = reviewLabelName(row.label)
    items.push({
      key: `added:${row.label}`,
      kind: 'added',
      label: row.label,
      name,
      count: row.count,
      text: `新增 ${name}`
    })
  }
  return items
}
