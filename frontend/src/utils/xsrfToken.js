export const XSRF_COOKIE_NAME = 'XSRF-TOKEN'
export const XSRF_HEADER_NAME = 'X-XSRF-TOKEN'

export function readXsrfToken(cookieSource = globalThis.document?.cookie) {
  if (typeof cookieSource !== 'string' || !cookieSource) return ''
  for (const part of cookieSource.split(';')) {
    const idx = part.indexOf('=')
    if (idx === -1) continue
    const name = part.slice(0, idx).trim()
    if (name !== XSRF_COOKIE_NAME) continue
    const raw = part.slice(idx + 1).trim()
    if (!raw) continue
    try {
      const decoded = decodeURIComponent(raw).trim()
      if (decoded) return decoded
    } catch {
      return raw
    }
  }
  return ''
}
