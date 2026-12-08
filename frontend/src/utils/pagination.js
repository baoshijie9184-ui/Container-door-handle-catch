export const DEFAULT_PAGE_SIZES = Object.freeze([10, 20, 50, 100])

export function normalizePage(value, fallback = 1) {
  const num = Number(value)
  return Number.isSafeInteger(num) && num >= 1 ? num : fallback
}

export function normalizePageSize(value, allowedSizes = DEFAULT_PAGE_SIZES, fallback = 20) {
  const num = Number(value)
  if (!Number.isSafeInteger(num) || num < 1) return fallback
  if (Array.isArray(allowedSizes) && allowedSizes.length && !allowedSizes.includes(num)) return fallback
  return num
}

export function totalPages(total, size) {
  const safeTotal = Number(total)
  const safeSize = Number(size)
  if (!Number.isFinite(safeTotal) || safeTotal <= 0 || !Number.isFinite(safeSize) || safeSize <= 0) return 1
  return Math.max(1, Math.ceil(safeTotal / safeSize))
}

export function clampPage(page, total, size) {
  return Math.min(normalizePage(page, 1), totalPages(total, size))
}

export function pageRangeSummary(page, size, total, unit = '条') {
  if (total === null || total === undefined || !Number.isFinite(Number(total)) || Number(total) < 0) return ''
  const count = Math.trunc(Number(total))
  if (count === 0) return `共 0 ${unit}`
  const safeSize = normalizePage(size, 20)
  const safePage = clampPage(page, count, safeSize)
  const start = Math.min((safePage - 1) * safeSize + 1, count)
  const end = Math.min(safePage * safeSize, count)
  return `第 ${start}–${end} ${unit}，共 ${count} ${unit}`
}

export function scrollListToTop(target = '#main-content') {
  if (typeof document === 'undefined' || !target) return
  const el = typeof target === 'string' ? document.querySelector(target) : target
  if (!el || typeof el.scrollTo !== 'function') return
  const reduceMotion = typeof window !== 'undefined'
    && typeof window.matchMedia === 'function'
    && window.matchMedia('(prefers-reduced-motion: reduce)').matches
  el.scrollTo({ top: 0, behavior: reduceMotion ? 'instant' : 'smooth' })
}
