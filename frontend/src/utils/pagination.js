export const DEFAULT_PAGE_SIZE = 5
export const DEFAULT_PAGE_SIZES = Object.freeze([5, 10, 20, 50, 100])
export const DEFAULT_PAGE_SIZE_STORAGE_KEY = 'doorhandle:default-page-size'

const listeners = new Set()
let storageListenerBound = false

function defaultStorage() {
  try {
    return typeof globalThis !== 'undefined' && globalThis.localStorage ? globalThis.localStorage : null
  } catch {
    return null
  }
}

export function normalizePage(value, fallback = 1) {
  const num = Number(value)
  return Number.isSafeInteger(num) && num >= 1 ? num : fallback
}

export function normalizePageSize(value, allowedSizes = DEFAULT_PAGE_SIZES, fallback = DEFAULT_PAGE_SIZE) {
  const num = Number(value)
  if (!Number.isSafeInteger(num) || num < 1) return fallback
  if (Array.isArray(allowedSizes) && allowedSizes.length && !allowedSizes.includes(num)) return fallback
  return num
}

export function readDefaultPageSize(storage = defaultStorage(), allowedSizes = DEFAULT_PAGE_SIZES) {
  if (!storage || typeof storage.getItem !== 'function') return DEFAULT_PAGE_SIZE
  try {
    const raw = storage.getItem(DEFAULT_PAGE_SIZE_STORAGE_KEY)
    if (raw === null || raw === undefined || raw === '') return DEFAULT_PAGE_SIZE
    return normalizePageSize(raw, allowedSizes, DEFAULT_PAGE_SIZE)
  } catch {
    return DEFAULT_PAGE_SIZE
  }
}

function notifyDefaultPageSize(nextSize) {
  for (const listener of [...listeners]) {
    try {
      listener(nextSize)
    } catch {
      // Keep notifying other subscribers if one callback fails.
    }
  }
}

function ensureStorageSync() {
  if (storageListenerBound || typeof window === 'undefined' || typeof window.addEventListener !== 'function') return
  storageListenerBound = true
  window.addEventListener('storage', event => {
    if (event.key !== DEFAULT_PAGE_SIZE_STORAGE_KEY && event.key !== null) return
    notifyDefaultPageSize(readDefaultPageSize())
  })
}

export function writeDefaultPageSize(value, storage = defaultStorage(), allowedSizes = DEFAULT_PAGE_SIZES) {
  const normalized = normalizePageSize(value, allowedSizes, DEFAULT_PAGE_SIZE)
  if (storage) {
    try {
      if (normalized === DEFAULT_PAGE_SIZE && typeof storage.removeItem === 'function') {
        storage.removeItem(DEFAULT_PAGE_SIZE_STORAGE_KEY)
      } else if (typeof storage.setItem === 'function') {
        storage.setItem(DEFAULT_PAGE_SIZE_STORAGE_KEY, String(normalized))
      }
    } catch {
      // Ignore storage quota / privacy mode errors; in-memory preference still applies.
    }
  }
  notifyDefaultPageSize(normalized)
  return normalized
}

export function resetDefaultPageSize(storage = defaultStorage(), allowedSizes = DEFAULT_PAGE_SIZES) {
  return writeDefaultPageSize(DEFAULT_PAGE_SIZE, storage, allowedSizes)
}

export function subscribeDefaultPageSize(listener) {
  if (typeof listener !== 'function') return () => {}
  ensureStorageSync()
  listeners.add(listener)
  return () => {
    listeners.delete(listener)
  }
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
  const safeSize = normalizePage(size, DEFAULT_PAGE_SIZE)
  const pages = totalPages(count, safeSize)
  const safePage = clampPage(page, count, safeSize)
  const start = Math.min((safePage - 1) * safeSize + 1, count)
  const end = Math.min(safePage * safeSize, count)
  return `第 ${start}–${end} ${unit}，共 ${count} ${unit} · 第 ${safePage} / ${pages} 页`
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
