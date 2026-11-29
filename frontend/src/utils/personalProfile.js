export const profileFields = [{ key:'name', label:'姓名' }, { key:'gender', label:'性别' }, { key:'contact', label:'联系方式' }]
export const profileStatus = { PENDING:'待主管审核', APPROVED:'已通过', REJECTED:'已退回', WITHDRAWN:'已撤回' }
export const profileStatusType = { PENDING:'warning', APPROVED:'success', REJECTED:'danger', WITHDRAWN:'info' }
export function profileChanges(profile) {
  return Object.fromEntries(profileFields.map(({key})=>[key,profile?.[key] ?? '']))
}
export function profileHasChanges(profile, changes) {
  return profileFields.some(({key}) => (profile?.[key] ?? '') !== (changes?.[key] ?? ''))
}
export function profileApplyPayload(profile, changes, reason, requestId) {
  if(!profile || !Number.isSafeInteger(profile.version) || profile.version<0)throw new Error('请先读取正式资料版本')
  return {requestId,expectedEmployeeVersion:profile.version,changes:profileChanges(changes),reason:reason.trim()}
}
