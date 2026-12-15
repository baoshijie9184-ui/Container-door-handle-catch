import { knownCount } from './countPresentation.js'

// Counts describe a recorded human review, not a pending review's initial field values.
export function qualityReviewCountText(status,value) {
  if (status==='REVIEWED') return knownCount(value)?.toLocaleString('zh-CN') ?? '数量未记录'
  if (status==='PENDING') return '待复检'
  if (status==='SKIPPED') return '当前记录已跳过复检'
  return '复检状态待核对'
}

export const formatEvidenceConfidence = (value) => {
  if ((typeof value !== 'number' && typeof value !== 'string') || (typeof value === 'string' && !value.trim())) return '—'
  const number = Number(value)
  if (!Number.isFinite(number) || number < 0 || number > 1) return '—'
  return `${Math.round(number * 1000) / 10}%`
}
