import request from '../api/request'
import { isOssSignatureExpiredText } from './uploadPipelineStateMachine'

const STORAGE_MODE_KEY = 'doorhandle_oss_upload_mode'
const DEFAULT_TIMEOUT_MS = 45000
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

export function isPostPolicyValid(postPolicy, minRemainingSec = 120) {
  if (!postPolicy || !postPolicy.host || !postPolicy.policy || !postPolicy.signature || !postPolicy.accessKeyId) {
    return false
  }
  if (typeof postPolicy.expireEpochSeconds === 'number' && postPolicy.expireEpochSeconds > 0) {
    const nowSec = Math.floor(Date.now() / 1000)
    return postPolicy.expireEpochSeconds - nowSec > minRemainingSec
  }
  return true
}

export function buildPostFormData(postPolicy, objectKey, file, fileName) {
  const formData = new FormData()
  formData.append('key', objectKey)
  formData.append('policy', postPolicy.policy)
  formData.append('OSSAccessKeyId', postPolicy.accessKeyId)
  formData.append('success_action_status', String(postPolicy.successActionStatus || '200'))
  formData.append('signature', postPolicy.signature)
  // Alibaba Cloud OSS requires `file` to be the very last field in multipart/form-data.
  if (fileName && typeof Blob !== 'undefined' && file instanceof Blob) {
    formData.append('file', file, fileName)
  } else {
    formData.append('file', file)
  }
  return formData
}

export function buildProxyUploadUrl(putUrl) {
  const ossUrl = new URL(putUrl)
  return `/oss-upload${ossUrl.pathname}${ossUrl.search}`
}

async function fetchWithTimeout(url, options, timeoutMs = DEFAULT_TIMEOUT_MS, label = 'OSS 上传') {
  const controller = typeof AbortController === 'function' ? new AbortController() : null
  const timer = controller ? setTimeout(() => controller.abort(), timeoutMs) : null
  try {
    const response = await fetch(url, {
      ...options,
      signal: controller?.signal
    })
    if (!response.ok) {
      let bodySnippet = ''
      try {
        bodySnippet = (await response.text()).slice(0, 1024)
      } catch {
        bodySnippet = ''
      }
      const error = new Error(`${label}失败 (HTTP ${response.status})`)
      error.status = response.status
      error.ossBody = bodySnippet
      error.signatureExpired = response.status === 403 && isOssSignatureExpiredText(bodySnippet)
      error.retryable = response.status >= 500 || response.status === 408 || response.status === 429
      throw error
    }
    return response
  } catch (err) {
    if (err?.name === 'AbortError') {
      const timeoutErr = new Error(`${label}超时`)
      timeoutErr.networkOrCors = true
      timeoutErr.retryable = true
      throw timeoutErr
    }
    if (typeof err?.status !== 'number') {
      err.networkOrCors = true
      err.retryable = true
    }
    throw err
  } finally {
    if (timer) clearTimeout(timer)
  }
}

async function postDirect(postPolicy, objectKey, file, fileName, timeoutMs = DEFAULT_TIMEOUT_MS) {
  const formData = buildPostFormData(postPolicy, objectKey, file, fileName)
  return fetchWithTimeout(
    postPolicy.host,
    { method: 'POST', body: formData, mode: 'cors', credentials: 'omit' },
    timeoutMs,
    'OSS PostObject 直传'
  )
}

async function postViaProxy(postPolicy, objectKey, file, fileName, timeoutMs = DEFAULT_TIMEOUT_MS) {
  const formData = buildPostFormData(postPolicy, objectKey, file, fileName)
  const proxyPath = postPolicy.proxyPath || '/oss-upload/'
  return fetchWithTimeout(
    proxyPath,
    { method: 'POST', body: formData, credentials: 'same-origin' },
    timeoutMs,
    'OSS PostObject 代理上传'
  )
}

async function putDirect(putUrl, file, contentType, timeoutMs = DEFAULT_TIMEOUT_MS) {
  return fetchWithTimeout(
    putUrl,
    {
      method: 'PUT',
      body: file,
      headers: contentType ? { 'Content-Type': contentType } : undefined,
      mode: 'cors',
      credentials: 'omit'
    },
    timeoutMs,
    'OSS PUT 直传'
  )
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
 * Create a per-batch uploader that prefers single-signature Alibaba Cloud OSS `PostObject`
 * direct upload (falling back to presigned PUT only when no `postPolicy` was issued),
 * and automatically switches to the same-origin `/oss-upload/` proxy if CORS or direct
 * network access is unavailable.
 */
export function createOssBatchUploader({ account, postPolicy = null, onFallback } = {}) {
  const initialMode = resolveOssUploadMode()
  let currentPolicy = postPolicy
  const hasPostObject = () => Boolean(currentPolicy && currentPolicy.policy && currentPolicy.signature)
  let useProxy = initialMode === 'proxy'
  let fallbackNotified = false

  const switchToProxy = (reason) => {
    useProxy = true
    if (!fallbackNotified) {
      fallbackNotified = true
      onFallback?.(reason)
    }
  }

  const updatePostPolicy = (nextPolicy) => {
    if (nextPolicy && nextPolicy.policy && nextPolicy.signature) {
      currentPolicy = nextPolicy
    }
  }

  const ensurePolicyFresh = () => {
    if (hasPostObject() && !isPostPolicyValid(currentPolicy, 15)) {
      const expiredErr = new Error('OSS 预签名已临近或到达有效期，需重新申请预签名')
      expiredErr.status = 403
      expiredErr.signatureExpired = true
      throw expiredErr
    }
  }

  const sendDirect = ({ objectKey, fileName, putUrl, file, contentType }) => {
    ensurePolicyFresh()
    if (hasPostObject()) return postDirect(currentPolicy, objectKey, file, fileName)
    return putDirect(putUrl, file, contentType)
  }

  const sendProxy = ({ objectKey, fileName, putUrl, file, contentType }) => {
    ensurePolicyFresh()
    if (hasPostObject()) return postViaProxy(currentPolicy, objectKey, file, fileName)
    return putViaProxy(putUrl, file, contentType, account)
  }

  const uploadObject = async (target) => {
    if (!useProxy) {
      try {
        await sendDirect(target)
        return { mode: 'direct', protocol: hasPostObject() ? 'post_policy' : 'presigned_put' }
      } catch (err) {
        if (err?.signatureExpired || (err?.status === 403 && hasPostObject() && !isPostPolicyValid(currentPolicy, 90))) {
          err.signatureExpired = true
          throw err
        }
        if (err?.networkOrCors || err?.status === 403) {
          switchToProxy(err?.message || '直连不可用或未开放 CORS')
        } else if (err?.retryable) {
          for (const delay of RETRY_DELAYS_MS) {
            await wait(delay)
            try {
              await sendDirect(target)
              return { mode: 'direct', protocol: hasPostObject() ? 'post_policy' : 'presigned_put' }
            } catch (retryErr) {
              if (retryErr?.signatureExpired) throw retryErr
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
        await sendProxy(target)
        return { mode: 'proxy', protocol: hasPostObject() ? 'post_policy' : 'presigned_put' }
      } catch (err) {
        lastError = err
        if (err?.signatureExpired || (err?.status === 403 && hasPostObject() && !isPostPolicyValid(currentPolicy, 90))) {
          err.signatureExpired = true
          throw err
        }
        const status = err?.response?.status || err?.status
        const retryable = !status || status >= 500 || status === 408 || status === 429
        if (!retryable || attempt === RETRY_DELAYS_MS.length) break
        await wait(RETRY_DELAYS_MS[attempt])
      }
    }
    throw lastError
  }

  return {
    initialMode,
    get protocol() {
      return hasPostObject() ? 'post_policy' : 'presigned_put'
    },
    get currentMode() {
      return useProxy ? 'proxy' : 'direct'
    },
    updatePostPolicy,
    uploadObject
  }
}
