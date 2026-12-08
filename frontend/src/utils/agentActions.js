// Both entry points accept only known confirmation DTOs before enabling a write.
const token=value=>typeof value==='string'&&/^[A-Za-z0-9_-]{1,128}$/.test(value)
const states=new Set(['PENDING','APPROVED','EXECUTING','NEEDS_REVIEW','SUCCEEDED','REJECTED','CANCELLED','EXPIRED','INVALIDATED'])
const activeStates=new Set(['PENDING','APPROVED','EXECUTING','NEEDS_REVIEW'])
export const isActiveAgentAction=action=>activeStates.has(action.status)
export function readAgentActionPage(value,group,before=null){
  if(!Array.isArray(value?.items)||value.items.length>100
    ||(value.nextCursor!==null&&(!token(value.nextCursor)||value.nextCursor===before))
    ||!value.items.every(action=>validAgentAction(action)&&isActiveAgentAction(action)===(group==='active'))
    ||new Set(value.items.map(action=>action.actionId)).size!==value.items.length){
    throw new Error('操作记录格式异常 请刷新核对')
  }
  return value
}
export function agentCreationReviewSession(action){
  return action.operation==='CREATE_DETECTION'&&action.status==='NEEDS_REVIEW'
    &&validReviewSession(action.sessionId)?action.sessionId:''
}
export const validReviewSession=value=>typeof value==='string'&&/^[A-Za-z0-9_.-]{1,128}$/.test(value)
export function agentCreationReviewPath(sessionId){
  return validReviewSession(sessionId)?'/agent/actions?sessionId='+encodeURIComponent(sessionId)+'#creation-review':''
}
export function agentImagePreview(image){
 const path=image?.previewPath
 if(image?.origin!=null){const origin=image.origin;if(!token(origin.taskId)||typeof origin.fileId!=='string'||!/^[a-f0-9-]{36}$/.test(origin.fileId)||typeof origin.resourceVersion!=='string'||!/^[a-f0-9]{64}$/.test(origin.resourceVersion))return '';const expected='/api/agent/business-files/DETECTION/'+origin.taskId+'/'+origin.fileId;return path===expected?expected:''}
 return typeof path==='string'&&/^\/api\/agent\/conversations\/[A-Za-z0-9_.-]{1,128}\/files\/[a-f0-9-]{36}\/image$/.test(path)?path:''
}
export function businessImagePreview(image){
 const path=image?.previewPath
 return typeof path==='string'&&/^\/api\/agent\/business-files\/DETECTION\/[A-Za-z0-9_-]{1,128}\/[a-f0-9-]{36}$/.test(path)?path:''
}
export function validAgentAction(value){
 if(!value||!token(value.actionId)||!Number.isSafeInteger(value.version)||value.version<1||!states.has(value.status))return false
 if(value.operation==='ASSIGN_QUALITY_TASK'){
  const c=value.command,pinned=c?.assigneeUserId!=null||c?.assigneeRevision!=null
  return token(c?.taskId)&&!!value.before&&typeof value.before==='object'&&(c.qualityStation==null||typeof c.qualityStation==='string')&&typeof c.assignee==='string'&&(!pinned||Number.isSafeInteger(c.assigneeUserId)&&c.assigneeUserId>0&&/^[a-f0-9]{64}$/.test(c.assigneeRevision))
 }
 if(value.operation==='CREATE_DETECTION'){
  const p=value.creation
  return !!p&&Array.isArray(p.images)&&p.images.length>0&&p.images.length<=200&&p.images.every(image=>typeof image.name==='string'&&!!agentImagePreview(image)&&/^[a-f0-9]{64}$/.test(image.sha256))&&Number.isInteger(p.model?.id)&&p.model.id>0&&!!p.capture&&typeof p.capture.captureDate==='string'&&/^[a-f0-9]{64}$/.test(p.resourceVersion)&&Number.isFinite(p.threshold)&&p.threshold>=0&&p.threshold<=1
 }
 if(value.operation==='DISPATCH_COLLECTION_TASK'){
  const p=value.collectionDispatch,c=p?.command,b=p?.before,r=value.collectionDispatchResult
  return !!p&&!!c&&typeof c==='object'&&!!b&&typeof b==='object'
    &&/^[a-f0-9]{64}$/.test(p.resourceVersion)
    &&typeof c.employeeNumber==='string'&&c.employeeNumber.length>0
    &&typeof c.deviceCode==='string'&&c.deviceCode.length>0
    &&typeof c.title==='string'&&c.title.length>0
    &&Number.isSafeInteger(c.targetCount)&&c.targetCount>=1&&c.targetCount<=100000
    &&(c.city==null||typeof c.city==='string')&&(c.portLocation==null||typeof c.portLocation==='string')
    &&(c.priority==null||['NORMAL','HIGH','URGENT'].includes(c.priority))
    &&(c.dueDate==null||typeof c.dueDate==='string')&&(c.remarks==null||typeof c.remarks==='string')
    &&(!r||(token(r.dispatchId)&&r.employeeNumber===c.employeeNumber&&r.deviceCode===c.deviceCode&&typeof r.status==='string'))
 }
 if(value.operation!=='RETRY_DETECTION')return false
 const p=value.retry
 return !!p&&token(p.taskId)&&/^[a-f0-9]{64}$/.test(p.resourceVersion)&&typeof p.status==='string'&&(p.flowStatus==null||typeof p.flowStatus==='string')&&typeof p.impact==='string'&&Number.isSafeInteger(p.imageCount)&&p.imageCount>0&&(!value.execution||value.execution.operation==='RETRY'&&value.execution.taskId===p.taskId&&token(value.execution.dispatchId)&&value.execution.status==='QUEUED'&&(value.execution.taskNumber==null||token(value.execution.taskNumber)))
}
