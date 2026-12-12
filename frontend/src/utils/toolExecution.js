import { captureWorkspaceFetch } from './captureWorkspaceFetch.js'
import { modelFailureLabel, normalizeTraceEvents, traceModelRequests } from './agentTrace.js'

// Shared presentation/read boundary for Vue and React. Never derive receipts from prose.
const valid=value=>typeof value==='string'&&/^[A-Za-z0-9_:.-]{1,160}$/.test(value);
const states={TOOL_STARTED:'calling',TOOL_COMPLETED:'returned',TOOL_ERROR:'failed',TOOL_CANCELLED:'cancelled'};
const terminal=new Set(['COMPLETED','ERROR','CANCELLED','INTERRUPTED','finished','error','cancelled','IDLE']);
const modelEvents = new Set(['MODEL_ATTEMPT_STARTED', 'MODEL_ATTEMPT_COMPLETED', 'MODEL_ATTEMPT_ERROR',
  'MODEL_ATTEMPT_CANCELLED', 'MODEL_CANDIDATE_SKIPPED'])
const modelLifecycleEvents = new Set(['MODEL_STARTED', 'MODEL_COMPLETED', 'MODEL_ERROR', 'MODEL_CANCELLED'])
const contextJournalEvents = new Set(['CONTEXT_STARTED', 'CONTEXT_COMPLETED', 'CONTEXT_FAILED', 'SKILL_COMMAND_LOADED'])
const modelStatuses = { CANCELLED:'已取消', SKIPPED:'冷却中，已跳过', PENDING:'等待响应', INCOMPLETE:'未记录结果' }
const knownFailures = new Set(['QUOTA', 'AUTH', 'TIMEOUT', 'CAPACITY', 'EMPTY_RESPONSE', 'TRANSIENT', 'OTHER', 'CIRCUIT_OPEN'])

function modelAttemptLabel(attempt) {
  if (attempt.status === 'SUCCESS') return attempt.attempt > 1 ? '备用已响应' : '已响应'
  if (attempt.status !== 'ERROR') return modelStatuses[attempt.status] || '状态待核对'
  if (Number.isInteger(attempt.httpStatus) && attempt.httpStatus >= 400 && attempt.httpStatus <= 599)
    return 'HTTP ' + attempt.httpStatus
  return knownFailures.has(attempt.failureReason) ? modelFailureLabel(attempt.failureReason) : '请求失败'
}

export function mergeModelEvents(savedModels = [], liveModels = []) {
  const base = Array.isArray(savedModels) ? savedModels : []
  const live = Array.isArray(liveModels) ? liveModels : []
  if (!live.length) return base
  const completedKeys = new Set()
  for (const event of base) {
    const p = event?.payload || {}
    if (/^MODEL_ATTEMPT_(COMPLETED|ERROR|CANCELLED)$/.test(event?.type) && p.modelRequestId && p.attempt) {
      completedKeys.add(JSON.stringify([p.agent || '', p.parentCallId || '', p.modelRequestId, p.attempt]))
    }
  }
  let nextSeq = base.reduce((max, item) => Number.isSafeInteger(item?.sequence) && item.sequence > max ? item.sequence : max, 0) + 100000
  const appended = []
  for (const raw of live.slice(-400)) {
    const source = raw?.payload || raw
    const type = typeof raw?.type === 'string' ? raw.type : typeof source?.eventType === 'string' ? source.eventType : ''
    if (!type.startsWith('MODEL_') || typeof source?.modelRequestId !== 'string') continue
    const attemptKey = JSON.stringify([source.agent || '', source.parentCallId || '', source.modelRequestId, source.attempt || 1])
    if (completedKeys.has(attemptKey)) continue
    const normalized = normalizeTraceEvents([{ sequence: nextSeq++, type, payload: source }])
    if (normalized.length) appended.push(normalized[0])
  }
  return appended.length ? base.concat(appended) : base
}

export function modelRouteRows(events = [], phase) {
  return traceModelRequests(events, phase).flatMap(request => {
    const attempts = request.attempts.filter(attempt => /^[A-Za-z0-9:_./-]{1,180}$/.test(attempt.modelId))
    if (!attempts.length) return []
    const label = request.purpose === 'CONTEXT_COMPACTION' ? '上下文压缩' : '模型调用'
    const last = attempts.at(-1)
    const winner = attempts.find(attempt => attempt.status === 'SUCCESS') || last
    const thinkingAttempt = [...attempts].reverse().find(attempt => typeof attempt.thinkingSummary === 'string' && attempt.thinkingSummary.trim())
    return [{ key: request.key, label: valid(request.agent) ? label + ' · ' + request.agent : label,
      seq: request.events[0]?.sequence, agent: valid(request.agent) ? request.agent : '',
      parentCallId: valid(request.parentCallId) ? request.parentCallId : '',
      modelId: winner?.modelId || '',
      firstContentMs: typeof winner?.firstContentMs === 'number' ? winner.firstContentMs : undefined,
      thinkingSummary: thinkingAttempt?.thinkingSummary || '',
      compaction: request.purpose === 'CONTEXT_COMPACTION',
      status: attempts.some(attempt => attempt.status === 'SUCCESS') ? 'returned' : last.status === 'ERROR' ? 'failed' : last.status === 'PENDING' ? 'calling' : last.status === 'CANCELLED' ? 'cancelled' : 'unconfirmed',
      durationMs: attempts.reduce((sum, attempt) => sum + (typeof attempt.durationMs === 'number' ? attempt.durationMs : 0), 0) || undefined,
      recovered: attempts.some(attempt => attempt.attempt > 1 && attempt.status === 'SUCCESS'),
      text: attempts.map(attempt => attempt.modelId + '（' + modelAttemptLabel(attempt) + '）').join(' → ') }]
  })
}

export function executionSummary(routes, tools, phase, options) {
  if (tools.length) {
    const summary = toolSummary(tools, phase, options)
    return routes.some(row => row.recovered) ? '备用模型已响应 · ' + summary : summary
  }
  if (routes.some(row => row.recovered)) return '备用模型已响应'
  return '查看模型与工具记录'
}
const labels={read_workspace_file:'读取文件',read_context_file:'读取上下文文件',list_workspace_files:'查看会话文件',create_artifact:'生成文件',get_task_detail:'读取任务',get_my_detection_tasks:'查询检测任务',search_detection_tasks:'检索任务',get_quality_records:'读取复检记录',get_my_quality_records:'读取本人复检记录',get_department_work_metrics:'读取工作统计',get_my_work_metrics:'读取工作统计',get_dashboard_overview:'查询首页总览统计',get_employee_counts:'查询人员统计',list_employees:'查询人员名单',find_employees_by_name:'按姓名查询人员',manage_employee:'管理员工档案',create_employee:'新增人员档案',update_employee:'编辑人员档案',delete_employee:'删除人员档案',list_devices:'查询设备状态',manage_device:'管理采集设备',create_device:'新增采集设备',update_device:'编辑设备信息',delete_device:'删除设备',list_device_usage_records:'查询设备使用记录',list_device_alerts:'查询设备告警',get_device_alert:'读取告警详情',list_models:'查询检测模型',get_model_operations:'读取模型指标',manage_detection_model:'管理检测模型',update_model_lifecycle:'管理检测模型状态',update_model_info:'编辑检测模型信息',record_model_evaluation:'登记模型评估指标',configure_model_rollout:'配置模型发布策略',get_system_health:'查询系统健康',list_field_dispatches:'查询采集/维修派单',dispatch_collection_task:'派发采集任务',dispatch_maintenance_task:'派发设备维修单',update_field_dispatch_status:'更新派单状态',assign_device:'分配设备给员工',release_device:'归还设备',update_device_status:'调整设备状态',handle_device_alert:'处置设备告警',update_employee_status:'更新员工在岗状态',list_upload_batches:'查询上传批次',manage_upload_batch:'处理上传批次',submit_upload_batch:'提交上传批次审批',review_upload_batch:'审批上传批次',dispatch_detection_task:'派发初检任务',operate_detection_task:'操作检测任务',reassign_detection_task:'改派初检任务',start_detection_task:'启动模型检测',retry_detection_task:'重跑检测任务',assign_quality_review:'派发复检任务',submit_quality_stage:'提交复检/处置/返工',submit_quality_review:'提交复检结论',submit_quality_disposition:'提交质量处置',submit_rework_result:'提交返工结果',list_duplicate_tickets:'查询重复图片复查',resolve_duplicate_ticket:'处理重复图片复查',list_quality_reports:'查询质检报告',get_quality_report:'读取质检报告详情',create_report_draft:'保存质检报告',edit_report_draft:'修改质检报告',save_and_submit_review_report:'保存并提交复检报告',spawn_work_report_subagent:'委派报告整理助手',get_report_audit_trail:'查询报告审批历史',submit_quality_report:'提交质检报告',withdraw_quality_report:'撤回质检报告',revise_quality_report:'修订质检报告',decide_quality_report:'审批质检报告',list_departments:'查询部门列表',create_department:'新增部门',list_accounts:'查询登录账号列表',manage_account:'管理登录账号',bind_account_employee:'管理账号员工关联',update_account_access:'调整账号登录权限',get_personal_profile:'查询个人档案',manage_profile_request:'处理个人资料申请',submit_profile_change_request:'提交个人资料修改申请',withdraw_profile_change_request:'撤回资料修改申请',list_profile_change_requests:'查询资料修改申请',decide_profile_change_request:'审批资料修改申请',list_operations_audit:'查询系统审计日志',propose_collection_dispatch:'生成采集派单提议',propose_quality_assignment:'生成复检派单提议',propose_detection_creation:'发起图片检测提议',propose_detection_retry:'发起重跑检测提议',update_task_list:'更新任务清单',submit_plan:'提交计划',ask_user_question:'请求用户补充',start_background_task:'启动专业任务',get_background_task:'读取专业任务',fetch:'读取网页'};
export const toolTitle=name=>labels[name]||(/^delegate_/.test(name)?'调用专业助手':/report/.test(name)?'处理报告':/knowledge|search/.test(name)?'检索资料':'调用工具');
export const toolStatus=status=>({calling:'正在调用','awaiting-result':'等待返回',returned:'已返回',failed:'运行失败',cancelled:'已取消',unconfirmed:'未收到返回'})[status]||'状态待核对';
export const toolTime=value=>typeof value==='number'&&Number.isFinite(value)&&value>=0?(value>=1000?(value/1000).toLocaleString('zh-CN',{maximumFractionDigits:2})+' 秒':Math.round(value)+' ms'):'';
const GENERIC_RESULT='工具已返回；业务结论以结果为准';
const cleanSummary=(value,max=300)=>typeof value==='string'?value.replace(/[\u0000-\u001f\u007f]+/g,' ').replace(/\s+/g,' ').trim().slice(0,max):'';
export function toolRows(events=[],live={}) {
  const rows=new Map();
  for(const event of Array.isArray(events)?events.slice(-800):[]) {
    const p=event?.payload||event,kind=event?.type;
    if(!Object.hasOwn(states,kind)||!valid(p?.callId)||!valid(p?.tool))continue;
    const previous=rows.get(p.callId);
    const args=cleanSummary(p?.argsSummary,260)||previous?.args||'';
    const result=cleanSummary(p?.resultSummary,300)||previous?.result||'';
    const parentCallId=valid(p?.parentCallId)?p.parentCallId:previous?.parentCallId||'';
    rows.set(p.callId,{...previous,id:p.callId,name:p.tool,status:states[kind],agent:valid(p.agent)?p.agent:previous?.agent||'',parentCallId,args,result,durationMs:typeof p.durationMs==='number'?p.durationMs:previous?.durationMs,seq:previous?.seq??(Number.isSafeInteger(event?.sequence)?event.sequence:undefined),at:previous?.at||(typeof event?.occurredAt==='string'?event.occurredAt:undefined)});
  }
  for(const item of Object.values(live||{})) {
    if(!valid(item?.id)||!valid(item?.name)||!['calling','awaiting-result','returned','failed','cancelled'].includes(item.status))continue;
    const previous=rows.get(item.id);
    // An older stream frame cannot overwrite a durable terminal receipt.
    if(previous&&['returned','failed','cancelled'].includes(previous.status)&&['calling','awaiting-result'].includes(item.status))continue;
    const liveResult=typeof item.result==='string'&&item.result!==GENERIC_RESULT?item.result.slice(0,1200):'';
    const liveArgs=cleanSummary(item.argsSummary,260);
    const parentCallId=previous?.parentCallId||(valid(item.parentCallId)?item.parentCallId:'');
    rows.set(item.id,{...previous,id:item.id,name:item.name,status:item.status,parentCallId,args:previous?.args||liveArgs||'',result:previous?.result||liveResult||(typeof item.result==='string'?item.result.slice(0,1200):''),agent:previous?.agent||(valid(item.agent)?item.agent:'')});
  }
  return Array.from(rows.values()).slice(-200);
}
export function toolSummary(rows,phase,{complete=true,truncated=false,known=false}={}) {
  const failed=rows.filter(row=>row.status==='failed').length,waiting=rows.some(row=>['calling','awaiting-result'].includes(row.status));
  if(!rows.length)return terminal.has(phase)?known?'本轮未记录工具调用':'查看工具执行记录':'正在处理';
  const prefix=truncated?'最近记录工具':!complete?'已记录工具':!terminal.has(phase)&&waiting?'正在执行工具':'执行工具';
  return `${prefix} ${rows.length} 次${failed?`，其中 ${failed} 次失败`:''}`;
}
export function messageRunId(message) {
  if(valid(message?.runId))return message.runId;
  if(message?.messageType!=='AGENT_CARDS'||typeof message.content!=='string')return '';
  try{const value=JSON.parse(message.content);return value.version===1&&valid(value.runId)?value.runId:'';}catch{return '';}
}
// Only the execution-link provenance is normalized here; the message body date is independent.
export function messageExecutionEvidence(message) {
  const unresolved=message?.executionClockStatus==='UNRESOLVED',raw=message?.executionSourceWallTimes?.created_at;
  const wall=unresolved&&(raw===null||typeof raw==='string'&&/^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}(?:\.\d{1,6})?$/.test(raw))?{created_at:raw}:{};
  return {executionClockStatus:unresolved?'UNRESOLVED':'UTC',executionSourceWallTimes:wall};
}
export function executionClockHint(status,wallTimes) {
  if(status!=='UNRESOLVED')return '';
  const raw=messageExecutionEvidence({executionClockStatus:status,executionSourceWallTimes:wallTimes}).executionSourceWallTimes.created_at;
  return raw?`原关联时间 ${raw}（时区未确认）`:'历史关联时区未确认';
}

export class ToolExecutionReader {
  constructor({fetcher=captureWorkspaceFetch(),onChange=()=>{}}={}){Object.assign(this,{fetcher,onChange});this.version=0;this.timer=null;this.controller=null;}
  open(sessionId, runId, active = false) {
    this.close()
    this.session = sessionId
    this.runId = runId
    this.active = active
    this.events = []
    this.models = []
    this.modelCompletions = []
    this.contextEvents = []
    this.cursor = 0
    this.truncated = false
    this.refreshAfterRead = false
    this.state = { events:[], models:[], modelCompletions:[], contextEvents:[], phase:active ? 'RUNNING' : 'finished', known:false, complete:false, error:'', denied:false }
    if (active) this.read()
    return this.state
  }
  setActive(active) {
    if (this.active === active) return
    this.active = active
    if (this.pending) this.refreshAfterRead = true
    else if (!this.state.denied) this.read()
  }
  publish(patch){this.state={...this.state,...patch};this.onChange(this.state);}
  async read(){
    if(this.pending||!valid(this.runId)||typeof this.session!=='string'||!this.session)return;
    const version=this.version,controller=new AbortController();this.controller=controller;this.pending=true;
    clearTimeout(this.timer);
    const get=async path=>{const response=await this.fetcher(path,{credentials:'include',cache:'no-store',signal:controller.signal});if(!response.ok){const error=Error('执行记录暂不可读取');error.denied=[401,403,404].includes(response.status);throw error;}return response.json();};
    try{
      const base='/api/agent/runs/'+encodeURIComponent(this.runId),run=await get(base);
      if(version!==this.version)return;
      if(run.runId!==this.runId||run.sessionId!==this.session){const error=Error('执行记录与当前会话不匹配');error.denied=true;throw error;}
      if(!Number.isSafeInteger(run.lastSequence)||run.lastSequence<0)throw Error('执行事件序号无效');
      let pages=0;
      while(this.cursor<run.lastSequence&&pages++<8){
        const events=await get(base+'/events?after='+this.cursor+'&limit=100');if(version!==this.version)return;
        if(!Array.isArray(events)||events.length>100)throw Error('执行事件格式无效');
        const fresh = events.filter(event => Number.isSafeInteger(event?.sequence) && event.sequence > this.cursor)
        if (!fresh.length || fresh.some((event, index) => event.sequence !== this.cursor + index + 1))
          throw Error('执行事件不连续')
        this.events = this.events.concat(fresh.filter(event => Object.hasOwn(states, event.type)))
        this.models = this.models.concat(normalizeTraceEvents(fresh.filter(event => modelEvents.has(event.type))))
        this.modelCompletions = this.modelCompletions.concat(fresh.filter(event => modelLifecycleEvents.has(event.type)))
        this.contextEvents = this.contextEvents.concat(fresh.filter(event => contextJournalEvents.has(event.type)))
        this.truncated ||= this.events.length > 800 || this.models.length > 800
        this.events = this.events.slice(-800)
        this.models = this.models.slice(-800)
        this.modelCompletions = this.modelCompletions.slice(-400)
        this.contextEvents = this.contextEvents.slice(-200)
        this.cursor = fresh.at(-1).sequence
      }
      this.publish({events:this.events,models:this.models,modelCompletions:this.modelCompletions,contextEvents:this.contextEvents,phase:run.status,startedAt:typeof run.startedAt==='string'?run.startedAt:'',mainAgent:typeof run.mainAgent==='string'&&valid(run.mainAgent)?run.mainAgent:'',endedAt:typeof run.endedAt==='string'?run.endedAt:'',known:true,complete:this.cursor>=run.lastSequence,truncated:this.truncated||new Set(this.events.map(event=>(event.payload||event).callId)).size>200,error:'',denied:false});
    } catch (error) {
      if (version !== this.version || error.name === 'AbortError') return
      if (error.denied) {
        this.events = []
        this.models = []
        this.modelCompletions = []
        this.contextEvents = []
        this.cursor = 0
        this.truncated = false
      }
      this.publish({ events:this.events, models:this.models, modelCompletions:this.modelCompletions, contextEvents:this.contextEvents, denied:!!error.denied, complete:false,
        known:!error.denied && this.state.known, truncated:!error.denied && this.state.truncated,
        error:error.denied ? '当前账号无权读取此执行，已清除记录' : '执行记录未更新，请重新读取' })
    } finally {
      if (version === this.version) {
        this.pending = false
        if (!this.state.denied && (this.refreshAfterRead || this.active && !terminal.has(this.state.phase)))
          this.timer = setTimeout(() => this.read(), this.refreshAfterRead ? 0 : 2000)
        this.refreshAfterRead = false
      }
    }
  }
  close(){this.version++;this.controller?.abort();clearTimeout(this.timer);this.pending=false;}
}

// Reply-process presentation: one ordered list of model and tool steps, grouped under a run heading.
const stepKinds=[
  [name=>/^(read_workspace_file|read_context_file)$/.test(name),{kind:'read',label:'读取文件',icon:'Document',done:'已读取文件'}],
  [name=>name==='list_workspace_files',{kind:'list',label:'查看文件',icon:'FolderOpened',done:'已查看文件'}],
  [name=>name==='create_artifact',{kind:'write',label:'写入',icon:'Edit',done:'已写入文件'}],
  [name=>name==='fetch',{kind:'web',label:'读取网页',icon:'Compass',done:'已读取网页'}],
  [name=>/^(update_task_list|submit_plan)$/.test(name),{kind:'plan',label:'更新计划',icon:'List',done:'已更新计划'}],
  [name=>name==='ask_user_question',{kind:'ask',label:'请求补充',icon:'ChatDotRound',done:'已请求补充信息'}],
  [name=>/^(start_background_task|get_background_task|delegate_)/.test(name),{kind:'delegate',label:'委派助手',icon:'Connection',done:'已委派专业助手'}],
  [name=>name==='propose_collection_dispatch',{kind:'write',label:'采集派单',icon:'Tickets',done:'已生成采集派单提议'}],
  [name=>/^propose_/.test(name),{kind:'write',label:'操作提议',icon:'DocumentChecked',done:'已生成待确认提议'}],
  [name=>/report/.test(name),{kind:'report',label:'处理报告',icon:'DocumentChecked',done:'已处理报告'}],
  [name=>/^(get_|search_|list_employees|find_employees_by_name|list_devices)|knowledge|search/.test(name),{kind:'query',label:'查询',icon:'Search',done:'已查询业务数据'}]
]
const fallbackKind={kind:'tool',label:'运行工具',icon:'Operation',done:'执行了工具'}
export const toolKind=name=>stepKinds.find(([match])=>match(String(name||'')))?.[1]||fallbackKind
const firstLine=text=>typeof text==='string'?text.split(/\r?\n/).map(line=>line.trim()).find(Boolean)?.slice(0,160)||'':''
function stepDesc(tool) {
  if (tool.args && tool.args !== '{}') {
    try {
      const parsed = JSON.parse(tool.args)
      if (parsed && typeof parsed === 'object') {
        for (const key of ['filename', 'fileId', 'url', 'taskId', 'reportId', 'keyword', 'name', 'employeeNumber', 'deviceCode', 'portLocation', 'city', 'deviceId', 'modelId', 'alertId', 'skillId']) {
          if (typeof parsed[key] === 'string' && parsed[key]) return parsed[key]
        }
        if (typeof parsed.question === 'string' && parsed.question) return (typeof parsed.specialist === 'string' ? parsed.specialist + ' · ' : '') + parsed.question
      }
    } catch { /* truncated JSON args — show tool + args directly */ }
    return tool.name + ' ' + tool.args
  }
  const res = firstLine(tool.result)
  if (res && res !== GENERIC_RESULT) return tool.name + ' → ' + res
  return tool.name + (tool.agent ? ' · ' + tool.agent : '')
}
export function processSteps(routes=[],tools=[]) {
  const steps=[]
  routes.forEach((route,index)=>steps.push({key:'model:'+route.key,kind:'think',label:route.compaction?'压缩上下文':'思考',icon:'MagicStick',
    desc:(route.agent?route.agent+' · ':'')+route.text,status:route.status||'returned',durationMs:route.durationMs,seq:route.seq??Number.MAX_SAFE_INTEGER,order:index,route}))
  tools.forEach((tool,index)=>{const kind=toolKind(tool.name);steps.push({key:'tool:'+tool.id,kind:kind.kind,label:kind.label,icon:kind.icon,done:kind.done,
    desc:stepDesc(tool),status:tool.status,durationMs:tool.durationMs,seq:tool.seq??Number.MAX_SAFE_INTEGER,order:routes.length+index,tool})})
  return steps.sort((a,b)=>a.seq-b.seq||a.order-b.order)
}
export function processSummary(steps=[]) {
  const done=[...new Set(steps.filter(step=>step.kind!=='think').map(step=>step.done))]
  if(done.length)return done.join('，')
  return steps.length?'已完成模型推理':''
}
export function processElapsed(ms) {
  if(typeof ms!=='number'||!Number.isFinite(ms)||ms<0)return ''
  const total=Math.max(1,Math.round(ms/1000)),hours=Math.floor(total/3600),minutes=Math.floor(total%3600/60),seconds=total%60
  return hours?hours+'小时'+minutes+'分':minutes?minutes+'分'+seconds+'秒':seconds+'秒'
}
const timeOf=value=>{const time=typeof value==='string'&&value?Date.parse(value):NaN;return Number.isFinite(time)?time:null}
export function processDuration(startedAt,endedAt,now=Date.now()) {
  const start=timeOf(startedAt);if(start===null)return null
  const end=timeOf(endedAt)??now;return end>=start?end-start:null
}
export function processHeading(phase,active,ms) {
  const elapsed=processElapsed(ms)
  if(active)return '正在处理'+(elapsed?'，已用时 '+elapsed:'')
  const head=['ERROR','error'].includes(phase)?'运行失败':['CANCELLED','cancelled'].includes(phase)?'已停止':phase==='INTERRUPTED'?'等待后台任务':'已完成'
  return head+(elapsed?'，用时 '+elapsed:'')
}

// DeepSeek Harness process presentation: ReasoningRow + hierarchical ToolCallTree + IN/OUT ioCard + Turn usage pills.
export const INITIAL_VISIBLE_SUBCALLS = 24

function stripBoldMarkers(line) {
  return String(line || '').replace(/\*\*/g, '').replace(/^#+\s*/, '').trim()
}

export function extractReasoningPreview(thinkingText = '', streaming = false) {
  if (typeof thinkingText !== 'string' || !thinkingText.trim()) return ''
  const normalized = thinkingText.replace(/\r\n/g, '\n')
  if (streaming) {
    const lastBreak = normalized.lastIndexOf('\n\n')
    if (lastBreak > 0) {
      const completed = normalized.slice(0, lastBreak).trimEnd()
      const start = completed.lastIndexOf('\n\n')
      const paragraph = start >= 0 ? completed.slice(start + 2) : completed
      const candidate = stripBoldMarkers(firstLine(paragraph))
      if (candidate) return candidate
    }
  }
  return stripBoldMarkers(firstLine(normalized))
}

export function formatToolIoPayload(raw = '') {
  if (typeof raw !== 'string') return ''
  const trimmed = raw.trim()
  if (!trimmed || trimmed === '{}' || trimmed === GENERIC_RESULT) return ''
  if ((trimmed.startsWith('{') && trimmed.endsWith('}')) || (trimmed.startsWith('[') && trimmed.endsWith(']'))) {
    try {
      const parsed = JSON.parse(trimmed)
      return JSON.stringify(parsed, null, 2)
    } catch {
      return trimmed
    }
  }
  return trimmed
}

const UNDERLINE_KEYS = new Set(['filename', 'fileId', 'url', 'taskId', 'taskNumber', 'reportId', 'employeeNumber', 'deviceCode', 'deviceId', 'modelId', 'alertId', 'skillId', 'folderId', 'batchName', 'itemId', 'actionId', 'dispatchId'])
const TARGET_KEYS = ['filename', 'fileId', 'url', 'taskNumber', 'taskId', 'batchName', 'folderId', 'reportId', 'employeeName', 'name', 'employeeNumber', 'deviceCode', 'deviceId', 'city', 'portLocation', 'imageCount', 'departmentName', 'keyword', 'itemId', 'actionId', 'dispatchId', 'modelId', 'alertId', 'skillId']

export function summarizeToolTarget(tool = {}) {
  const failed = tool.status === 'failed'
  const errorLine = failed && tool.result && tool.result !== GENERIC_RESULT ? firstLine(tool.result) : ''
  if (tool.args && tool.args !== '{}') {
    try {
      const parsed = JSON.parse(tool.args)
      if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
        const parts = []
        let underline = false
        for (const key of TARGET_KEYS) {
          const val = parsed[key]
          if ((typeof val === 'string' && val.trim()) || (typeof val === 'number' && Number.isFinite(val))) {
            const text = key === 'imageCount' ? `${val}张` : String(val).trim()
            if (!parts.includes(text)) {
              parts.push(text)
              if (UNDERLINE_KEYS.has(key)) underline = true
            }
            if (parts.length >= 3) break
          }
        }
        if (parts.length) return { text: parts.join(' · '), underline: parts.length === 1 && underline, errorLine }
        if (typeof parsed.question === 'string' && parsed.question.trim()) {
          const prefix = typeof parsed.specialist === 'string' && parsed.specialist.trim() ? parsed.specialist.trim() + ' · ' : ''
          return { text: (prefix + parsed.question.trim()).slice(0, 140), underline: false, errorLine }
        }
      }
    } catch {
      return { text: cleanSummary(tool.args, 120), underline: false, errorLine }
    }
    return { text: cleanSummary(tool.args, 120), underline: false, errorLine }
  }
  if (!failed) {
    const res = firstLine(tool.result)
    if (res && res !== GENERIC_RESULT) return { text: res, underline: false, errorLine: '' }
  }
  return { text: tool.agent ? tool.agent : tool.name || '', underline: false, errorLine }
}

export function buildHarnessProcessTree(routes = [], tools = [], { active = false } = {}) {
  const allNodes = []
  const toolMap = new Map()
  routes.forEach((route, index) => {
    const running = active && route.status === 'calling'
    const hasThinking = Boolean(route.thinkingSummary && route.thinkingSummary.trim())
    const preview = hasThinking
      ? extractReasoningPreview(route.thinkingSummary, running)
      : route.text || ''
    allNodes.push({
      key: 'model:' + route.key,
      nodeType: 'reasoning',
      kind: 'think',
      icon: 'MagicStick',
      compaction: Boolean(route.compaction),
      title: route.compaction ? '上下文已压缩' : '思考',
      agent: route.agent || '',
      modelId: route.modelId || '',
      modelText: route.text || '',
      thinking: hasThinking ? route.thinkingSummary.trim() : '',
      hasThinking,
      preview,
      status: route.status || 'returned',
      running,
      recovered: Boolean(route.recovered),
      durationMs: route.durationMs,
      durationText: toolTime(route.durationMs),
      firstContentMs: route.firstContentMs,
      parentCallId: route.parentCallId || '',
      seq: route.seq ?? Number.MAX_SAFE_INTEGER,
      order: index,
      route
    })
  })

  tools.forEach((tool, index) => {
    const kind = toolKind(tool.name)
    const running = ['calling', 'awaiting-result'].includes(tool.status)
    const targetInfo = summarizeToolTarget(tool)
    const node = {
      key: 'tool:' + tool.id,
      nodeType: 'tool',
      id: tool.id,
      name: tool.name,
      kind: kind.kind,
      icon: kind.icon,
      title: toolTitle(tool.name),
      shortLabel: kind.label,
      done: kind.done,
      target: targetInfo.text,
      underlineTarget: Boolean(targetInfo.underline || ['read', 'write', 'list'].includes(kind.kind)),
      errorPreview: targetInfo.errorLine,
      status: tool.status,
      running,
      durationMs: tool.durationMs,
      durationText: toolTime(tool.durationMs),
      agent: tool.agent || '',
      inputText: formatToolIoPayload(tool.args),
      outputText: formatToolIoPayload(tool.result),
      parentCallId: tool.parentCallId || '',
      children: [],
      seq: tool.seq ?? Number.MAX_SAFE_INTEGER,
      order: routes.length + index,
      tool
    }
    toolMap.set(tool.id, node)
    allNodes.push(node)
  })

  allNodes.sort((a, b) => a.seq - b.seq || a.order - b.order)

  const roots = []
  for (const node of allNodes) {
    const parentId = node.parentCallId
    if (parentId && parentId !== node.id && toolMap.has(parentId)) {
      let cursor = toolMap.get(parentId)
      let cyclic = false
      let depth = 0
      while (cursor && depth++ < 16) {
        if (cursor === node) { cyclic = true; break }
        cursor = cursor.parentCallId ? toolMap.get(cursor.parentCallId) : null
      }
      if (!cyclic) {
        toolMap.get(parentId).children.push(node)
        continue
      }
    }
    roots.push(node)
  }
  return roots
}

export function buildHarnessTurnMeta(treeNodes = [], tools = [], routes = []) {
  const toolCount = tools.length
  const failedCount = tools.filter(t => t.status === 'failed').length
  const subagentCount = tools.filter(t => /^delegate_|^(start_background_task)$/.test(t.name)).length
  const hasThinking = routes.some(r => r.thinkingSummary && r.thinkingSummary.trim())
  const parts = []
  if (hasThinking && !toolCount) parts.push('已思考')
  if (toolCount > 0) parts.push(`${toolCount} 次工具调用`)
  if (subagentCount > 0) parts.push(`${subagentCount} 个子助手`)
  if (failedCount > 0) parts.push(`${failedCount} 次失败`)
  return {
    toolCount,
    failedCount,
    subagentCount,
    hasThinking,
    summaryText: parts.join(' · ')
  }
}

export function deriveTurnUsageStats(saved = {}, routes = [], tools = [], elapsedMs = null) {
  const completions = Array.isArray(saved?.modelCompletions)
    ? saved.modelCompletions.filter(e => e?.type === 'MODEL_COMPLETED')
    : []
  let inputTokens = null
  let outputTokens = null
  if (completions.length > 0) {
    const inList = completions.map(e => (e.payload || e).inputTokens).filter(v => typeof v === 'number' && Number.isFinite(v) && v >= 0)
    const outList = completions.map(e => (e.payload || e).outputTokens).filter(v => typeof v === 'number' && Number.isFinite(v) && v >= 0)
    if (inList.length === completions.length) inputTokens = inList.reduce((a, b) => a + b, 0)
    if (outList.length === completions.length) outputTokens = outList.reduce((a, b) => a + b, 0)
  }
  const activeRoute = [...routes].reverse().find(r => r.modelId)
  const firstTtft = routes.find(r => typeof r.firstContentMs === 'number' && r.firstContentMs >= 0)?.firstContentMs ?? null
  const totalTokens = inputTokens !== null && outputTokens !== null ? inputTokens + outputTokens : null
  return {
    modelId: activeRoute?.modelId || '',
    inputTokens,
    outputTokens,
    totalTokens,
    firstContentMs: firstTtft,
    toolCalls: tools.length,
    durationMs: typeof elapsedMs === 'number' && elapsedMs >= 0 ? elapsedMs : null
  }
}
