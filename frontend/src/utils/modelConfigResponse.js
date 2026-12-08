const unavailable = () => new Error('模型管理暂不可用，请核对主管权限、服务开关及前后端版本')
const record = value => value !== null && typeof value === 'object' && !Array.isArray(value)
const validThinking = value => {
  if (value == null) return true
  if (!record(value)) return false
  if (value.mode != null && typeof value.mode !== 'string') return false
  if (value.includeThoughts != null && typeof value.includeThoughts !== 'boolean') return false
  if (value.paramName != null && typeof value.paramName !== 'string') return false
  if (value.paramValue != null && typeof value.paramValue !== 'string') return false
  return true
}
const validProvider = value =>
  record(value) && typeof value.key === 'string' && value.key.length > 0 && typeof value.name === 'string'

export function readModelConfiguration(value) {
  // Some legacy deployments return an HTTP 200 envelope for an absent route.
  // Validate the entire view before replacing any previously verified state.
  if (!record(value) || !Number.isSafeInteger(value.activeRevision) || value.activeRevision < 1
      || !Array.isArray(value.versions) || !value.versions.length) throw unavailable()
  if (value.allowedFallbackModels != null && (!Array.isArray(value.allowedFallbackModels)
      || !value.allowedFallbackModels.every(id => typeof id === 'string' && id.length > 0))) throw unavailable()
  const revisions = new Set()
  for (const version of value.versions) {
    const document = version?.document
    if (!record(version) || !Number.isSafeInteger(version.revision) || version.revision < 1
        || revisions.has(version.revision) || !record(document) || !record(version.credentials)
        || !Array.isArray(document.models) || !document.models.length
        || !document.models.every(model => record(model) && typeof model.id === 'string' && typeof model.enabled === 'boolean'
            && (model.displayName == null || typeof model.displayName === 'string')
            && validThinking(model.thinking))
        || (document.providers != null && (!Array.isArray(document.providers) || !document.providers.every(validProvider)))
        || !Array.isArray(document.fallbackModels) || !document.fallbackModels.every(id => typeof id === 'string')
        || typeof document.defaultModel !== 'string' || typeof document.memoryModel !== 'string'
        || typeof document.fallbackEnabled !== 'boolean'
        || !['timeoutMs', 'firstTokenTimeoutMs', 'maxOutputTokens'].every(field => Number.isSafeInteger(document[field]) && document[field] > 0)
        || !['DRAFT', 'VALIDATED', 'PUBLISHED', 'RETIRED'].includes(version.status)
        || !['dashscope', 'deepseek', 'openai'].every(provider => typeof version.credentials[provider] === 'boolean')
        || !Object.values(version.credentials).every(flag => typeof flag === 'boolean')
        || version.jsonProbes != null && !Array.isArray(version.jsonProbes)) throw unavailable()
    revisions.add(version.revision)
  }
  if (!revisions.has(value.activeRevision)) throw unavailable()
  return value
}
