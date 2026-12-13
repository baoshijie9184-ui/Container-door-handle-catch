import { beijingDateTime } from './beijingTime'
import { knownCount } from './countPresentation'

const domains = { EMPLOYEE_PROFILE:'个人资料修改', DETECTION:'初次检测任务', QUALITY_REPORT:'检测报告', DEVICE:'设备', DEVICE_USAGE:'设备使用', EMPLOYEE:'人员', ORGANIZATION:'账号与组织', DETECTION_MODEL:'检测模型', DETECTION_MODEL_FILE:'模型文件', MODEL_CONFIG:'Agent 模型配置', MODEL_BUDGET:'模型额度', LLM_QUOTA_APPLICATION:'个人额度申请', DETECTION_IDENTITY_SOURCE:'任务身份来源' }
export const auditDomainOptions=Object.entries(domains).map(([value,label])=>({value,label}))
export const auditDomainLabel = value => domains[value] || value || '业务域未记录'
const actions = {
  createTask: '创建原图上传批次草稿',
  presignUpload: '申请原图直传预签名',
  resumeUpload: '申请断点续传预签名',
  finalizeUpload: '完善元数据并封存上传批次',
  markUploaded: '确认原图与采集元数据上传',
  DETECTION_UPLOAD_COMPLETED: '完成图片批次上传',
  DETECTION_UPLOAD_SUBMITTED: '员工提交批次使用申请',
  DETECTION_UPLOAD_APPROVED: '主管批准图片批次使用',
  DETECTION_UPLOAD_REJECTED: '主管退回批次使用申请',
  DETECTION_APPLICATION_SUBMITTED: '提交检测申请',
  DETECTION_APPLICATION_REJECTED: '主管驳回检测申请',
  DETECTION_APPLICATION_WITHDRAWN: '员工撤回检测申请',
  DETECTION_APPLICATION_APPROVED: '主管审批检测申请',
  DETECTION_FOLDER_ASSIGNED: '主管分配初次检测任务',
  DETECTION_FOLDER_REASSIGNED: '主管改派初次检测任务',
  DISPATCH_ENQUEUED: '员工启动模型检测',
  DETECTION_RESULT_SUBMITTED: '员工提交检测结果与检测元数据审批',
  DETECTION_RESULT_APPROVED: '主管审批通过检测结果与元数据',
  DETECTION_RESULT_REJECTED: '主管驳回检测结果（需重检）',
  assignQualityTask: '主管分派复检',
  reviewTask: '员工提交复检结论',
  QUALITY_VERIFICATION_APPROVED: '主管终审通过复检',
  FIELD_COLLECTION_DISPATCHED: '主管派发采集任务',
  FIELD_MAINTENANCE_DISPATCHED: '主管派发设备维修任务',
  FIELD_DISPATCH_STATUS_UPDATED: '主管更新现场派发任务状态',
  CREATE: '保存检测报告',
  EDIT: '修改检测报告',
  SUBMIT: '提交复检报告审核',
  WITHDRAW: '撤回质检报告',
  REVISE: '创建修订报告',
  APPROVE: '主管审批通过报告',
  REJECT: '主管驳回报告',
  EXPORT: '导出报告',
  DRAFT: '保存草稿',
  VALIDATE: '校验',
  JSON_PROBE: '兼容检查',
  PUBLISH: '发布',
  RETIRE: '停用旧版本',
  REVOKE: '撤销',
  REVOKE_KEY: '撤销密钥',
  RESTORE: '恢复',
  ROLLBACK: '回滚',
  ACTIVATE: '启用',
  RECONCILE_SNAPSHOT: '同步身份记录',
  RETRY_ACCEPTED: '重试已受理',
  PROFILE_APPROVE: '批准资料修改',
  CREATE_OBJECT_UPLOAD_STARTED: '开始上传对象',
  CREATE_OBJECT_UPLOAD_ACK: '确认对象上传',
  CREATE_TRANSFER_MANIFEST: '生成传输清单'
}
export const auditActionLabel = value => actions[value] || value || '动作未记录'
export const auditScopeLabel = value => ({ENTERPRISE:'企业业务',PRIVATE:'本人私有'})[value] || '范围未记录'
export const auditTime = value => value ? beijingDateTime(value) || '时间格式未知' : '未记录'
export const auditValue = value => value == null || value === '' ? '未记录' : value
const cleanText = value => typeof value === 'string' ? value.trim() : ''
export function auditActorLabel(row) {
  const displayName = cleanText(row?.actor_display_name)
  const username = cleanText(row?.actor_username)
  const employeeNumber = cleanText(row?.actor_employee_number)
  if (displayName) return displayName
  if (username) return username
  if (employeeNumber) return employeeNumber
  return row?.actor_user_id == null || row?.actor_user_id === '' ? '系统执行' : '历史账号'
}
export function auditActorSublabel(row) {
  const primary = auditActorLabel(row)
  const employeeNumber = cleanText(row?.actor_employee_number)
  const username = cleanText(row?.actor_username)
  const parts = []
  if (employeeNumber && employeeNumber !== primary) parts.push(employeeNumber)
  if (username && username !== primary && username !== employeeNumber) parts.push(username)
  return parts.join(' · ')
}
export function auditActorFullLabel(row) {
  const primary = auditActorLabel(row)
  const sub = auditActorSublabel(row)
  return sub ? `${primary}（${sub}）` : primary
}
export function deliveryBytes(row) {
  if(row.state==='REDIRECT_AUTHORIZED')return '未观测'
  if(['HEAD_AUTHORIZED','HEAD_COMPLETED'].includes(row.state))return 'HEAD 无正文'
  const bytes=knownCount(row.accepted_bytes_lower_bound)
  return bytes===null?'未知':'至少 '+bytes.toLocaleString('zh-CN')+' B'
}
export function deliveryExpectedBytes(row) {
  const bytes=knownCount(row.expected_bytes)
  return bytes===null?'未知':bytes.toLocaleString('zh-CN')+' B'
}
export function deliveryStateHint(state) {
  return ({
    AUTHORIZED:'记录显示读取已授权，尚无服务端响应完成回执。可刷新此列表核对，不据此判断文件已收到。',
    HEAD_AUTHORIZED:'本次只授权读取响应头，不包含文件正文。',
    HEAD_COMPLETED:'本次响应头处理已完成，没有传输文件正文。',
    STREAMING:'最近记录为服务端写出中，可刷新交付状态核对；这不是浏览器接收进度。',
    SERVER_COMPLETED:'服务端响应已完成。请在浏览器下载记录中确认文件，不能据此证明浏览器已经收到。',
    INTERRUPTED:'本次响应记录为中断，请核对原业务和浏览器下载记录；系统不会在此自动重复下载。',
    UNKNOWN:'结果尚未确认，请刷新交付记录核对。未知结果不作为重新执行业务操作的依据。',
    REDIRECT_AUTHORIZED:'仅签发了外部读取授权，后续 OSS 传输未在此观测。'
  })[state] || '交付状态尚未核对，请保留响应编号并刷新查看，不根据缺失记录推断结果。'
}
export function auditPageLink(domain) {
  return ({DEVICE:'/devices',DEVICE_USAGE:'/device-records',EMPLOYEE:'/employees',ORGANIZATION:'/organization',DETECTION:'/inspection/history',QUALITY_REPORT:'/quality/reports',DETECTION_MODEL:'/models',DETECTION_MODEL_FILE:'/models'})[domain] || ''
}
