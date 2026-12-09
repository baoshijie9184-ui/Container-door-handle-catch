import { businessDate, beijingDateTime } from './beijingTime.js'
const types = {
  CREATED:{category:'任务登记',icon:'Tickets'}, DISPATCHED:{category:'检测记录',icon:'Picture'},
  FINISHED:{category:'检测记录',icon:'Document'}, ASSIGNED:{category:'人工处理',icon:'User'},
  REVIEWED:{category:'人工处理',icon:'Search'}, DISPOSED:{category:'人工处理',icon:'Document'},
  REWORK_COMPLETED:{category:'人工处理',icon:'Edit'}
}
const REVIEW_CONCLUSIONS = {
  CONFIRMED_DEFECT: '确认缺陷', DEFECT: '确认缺陷', DEFECT_CONFIRMED: '确认缺陷',
  FALSE_POSITIVE: '误报', NORMAL_RELEASE: '正常放行', PASS: '正常放行',
  NEEDS_RECHECK: '需二次复查', RECHECK: '需二次复查', RECHECK_REQUIRED: '需二次复查',
  REJECT: '复检拒绝'
}
const DISPOSITION_ACTIONS = {
  RELEASE: '正常放行', REWORK: '返工处理', RECHECK: '安排重新检测',
  HOLD: '待进一步处置', SCRAP: '隔离处理', ARCHIVE: '归档保存'
}
const REWORK_RESULTS = {
  FIXED: '已修复', SCRAPPED: '已隔离处理', RECHECK_NEEDED: '需重新检测'
}
const EVENT_NAMES = {
  '开始检测': '开始初次检测',
  '检测完成': '初次检测完成'
}
const text = value => typeof value === 'string' ? value : ''
export function normalizeTimelineDescription(raw) {
  let out = text(raw)
  if (!out) return ''
  out = out.replace(/[，,]\s*\u4e25\u91cd\u7b49\u7ea7\s*[A-Za-z0-9_—-]+/g, '')
  out = out.replace(/结论\s+([A-Z_]+)/g, (full, code) => Object.hasOwn(REVIEW_CONCLUSIONS, code) ? `结论 ${REVIEW_CONCLUSIONS[code]}` : full)
  out = out.replace(/动作\s+([A-Z_]+)/g, (full, code) => Object.hasOwn(DISPOSITION_ACTIONS, code) ? `动作 ${DISPOSITION_ACTIONS[code]}` : full)
  out = out.replace(/结果\s+([A-Z_]+)/g, (full, code) => Object.hasOwn(REWORK_RESULTS, code) ? `结果 ${REWORK_RESULTS[code]}` : full)
  return out
}
export function taskTimelineGroups(events) {
  if (!Array.isArray(events)) return null
  const occurrences = new Map()
  const rows = events.map((value,index) => {
    const complete = value != null && typeof value === 'object' && !Array.isArray(value)
    const event = complete ? value : {}
    const type=text(event.eventType).trim(),rawName=text(event.eventName).trim(),name=EVENT_NAMES[rawName]||rawName,operator=text(event.operator).trim(),description=normalizeTimelineDescription(event.description),rawTime=text(event.occurredAt)
    const knownType=Object.prototype.hasOwnProperty.call(types,type)?types[type]:null
    const timestamp=rawTime?businessDate(rawTime)?.getTime():null
    const identity=JSON.stringify([type,name,operator,rawTime])
    const occurrence=occurrences.get(identity)||0
    occurrences.set(identity,occurrence+1)
    return {index,key:identity+':'+occurrence,complete,type,name:name||'节点名称未记录',operator:operator||'未记录',description,
      category:knownType?.category||(type?'其他节点':'类型未记录'),icon:knownType?.icon||'Document',timestamp,
      timeLabel:timestamp!=null?beijingDateTime(rawTime):rawTime?'时间格式待核对':'时间未记录',rawTime,
      longDescription:description.length>240||description.split(/\r?\n/).length>4}
  })
  const dated=rows.filter(row=>row.timestamp!=null).sort((left,right)=>left.timestamp-right.timestamp||left.index-right.index)
  const undated=rows.filter(row=>row.timestamp==null)
  return [{key:'dated',label:'按已知时间排列',rows:dated},{key:'undated',label:'时间未核对的节点',rows:undated}].filter(group=>group.rows.length)
}
