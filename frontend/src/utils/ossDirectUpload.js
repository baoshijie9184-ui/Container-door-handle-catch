import request from '../api/request'

const STORAGE_MODE_KEY = 'doorhandle_oss_upload_mode'
const DEFAULT_TIMEOUT_MS = 30000
const RETRY_DELAYS_MS = [300, 800]

export function resolveOssUploadMode() {
  try {
    const override = globalThis.localStorage?.getItem(STORAGE_MODE_KEY)
    if (override === 'proxy' || override === 'direct') return override
  } catch {
    // Ignore storage read errors in restricted contexts.
  }
  const envFlag = import.meta?.env?.VITE_OSS_DIRECT_UPLOAD
  if (envFlag === 'false' || envFlag === '0') return 'proxy'
  return 'direct'
}

export function buildProxyUploadUrl(putUrl) {
  const ossUrl = new URL(putUrl)
  return `/oss-upload${ossUrl.pathname}${ossUrl.search}`
}

async function putDirect(putUrl, file, contentType, timeoutMs = DEFAULT_TIMEOUT_MS) {
  const controller = typeof AbortController === 'function' ? new AbortController() : null
  const timer = controller ? setTimeout(() => controller.abort(), timeoutMs) : null
  try {
    const response = await fetch(putUrl, {
      method: 'PUT',
      body: file,
      headers: contentType ? { 'Content-Type': contentType } : undefined,
      mode: 'cors',
      credentials: 'omit',
      signal: controller?.signal
    })
    if (!response.ok) {
      const error = new Error(`OSS 直传失败 (HTTP ${response.status})`)
      error.status = response.status
      error.retryable = response.status >= 500 || response.status === 408 || response.status === 429
      throw error
    }
    return response
  } catch (err) {
    if (err?.name === 'AbortError') {
      const timeoutErr = new Error('OSS 直传超时')
      timeoutErr.networkOrCors = true
      timeoutErr.retryable = true
      throw timeoutErr
    }
    if (typeof err?.status !== 'number') {
      // Browser fetch throws TypeError on CORS rejection or unreachable OSS host.
      err.networkOrCors = true
      err.retryable = true
    }
    throw err
  } finally {
    if (timer) clearTimeout(timer)
  }
}

async function putViaProxy(putUrl, file, contentType, account, timeoutMs = DEFAULT_TIMEOUT_MS) {
  const proxyUrl = buildProxyUploadUrl(putUrl)
  await request.put(proxyUrl, file, {
    headers: { 'Content-Type': contentType },
    timeout: timeoutMs,
    _accountStamp: account
  })
}

const wait = (ms) => new Promise((resolve) => setTimeout(resolve, ms))

/**
 * Create a per-batch uploader that prefers direct presigned PUT to Alibaba Cloud OSS
 * and automatically falls back to the same-origin `/oss-upload` proxy if CORS or direct
 * network access is unavailable.
 */
export function createOssBatchUploader({ account, onFallback } = {}) {
  const initialMode = resolveOssUploadMode()
  let useProxy = initialMode === 'proxy'
  let fallbackNotified = false

  const switchToProxy = (reason) => {
    useProxy = true
    if (!fallbackNotified) {
      fallbackNotified = true
      onFallback?.(reason)
    }
  }

  const uploadObject = async ({ putUrl, file, contentType }) => {
    if (!useProxy) {
      try {
        await putDirect(putUrl, file, contentType)
        return { mode: 'direct' }
      } catch (err) {
        // Network/CORS/unreachable OSS or 403 CORS denial -> immediately fall back to /oss-upload proxy
        if (err?.networkOrCors || err?.status === 403) {
          switchToProxy(err?.message || '直连不可用或未配置 CORS')
        } else if (err?.retryable) {
          for (const delay of RETRY_DELAYS_MS) {
            await wait(delay)
            try {
              await putDirect(putUrl, file, contentType)
              return { mode: 'direct' }
            } catch (retryErr) {
              if (retryErr?.networkOrCors || retryErr?.status === 403) {
                switchToProxy(retryErr?.message || '直连重试失败')
                break
              }
              if (delay === RETRY_DELAYS_MS[RETRY_DELAYS_MS.length - 1]) {
                switchToProxy(retryErr?.message || '直连多次失败')
              }
            }
          }
        } else {
          throw err
        }
      }
    }

    let lastError = null
    for (let attempt = 0; attempt <= RETRY_DELAYS_MS.length; attempt++) {
      try {
        await putViaProxy(putUrl, file, contentType, account)
        return { mode: 'proxy' }
      } catch (err) {
        lastError = err
        const status = err?.response?.status
        const retryable = !status || status >= 500 || status === 408 || status === 429
        if (!retryable || attempt === RETRY_DELAYS_MS.length) break
        await wait(RETRY_DELAYS_MS[attempt])
      }
    }
    throw lastError
  }

  return {
    initialMode,
    get currentMode() {
      return useProxy ? 'proxy' : 'direct'
    },
    uploadObject
  }
}
