import { captureWorkspaceFetch } from './captureWorkspaceFetch.js'
import { agentCreationReviewPath } from './agentActions.js'
import { isWorkbenchToolReview } from './workbenchToolReview.js'

export function workbenchManagementPath(item,sessionId){
 const path=item?.data?.managementPath
 if(path==='/agent/actions'&&item.kind==='EXTERNAL_JOB'&&item.data.source==='DETECTION_CREATION')return agentCreationReviewPath(sessionId)
 return ['/detection','/agent/mcp','/agent/actions'].includes(path)?path:''
}

export const workbenchTabs=[['PLAN','计划与任务'],['QUESTION','待回答'],['CHILD','子 Agent'],['EXECUTION','后台任务'],['USAGE','用量'],['RECOVERY','恢复'],['FORK','分支']]
export function availableWorkbenchTabs(capabilities={}){const keys={PLAN:'plans',QUESTION:'questions',CHILD:'children',EXECUTION:'jobs',USAGE:'usage',RECOVERY:'recovery',FORK:'forks'};return workbenchTabs.filter(([key])=>capabilities[keys[key]]!==false)}
export const workbenchStatus={PENDING:'待处理',APPROVED:'已批准',CHANGES_REQUESTED:'待修订',RUNNING:'执行中',READY:'待继续',QUEUED:'排队中',WAITING_PLAN:'等待审阅',WAITING_INPUT:'等待回答',WAITING_CHILD:'等待专业任务',COMPLETED:'已完成',CANCELLED:'已取消',NEEDS_REVIEW:'中断待核对',ANSWERED:'已回答',ACTIVE:'进行中',REFERENCE_ONLY:'仅供参考',INSTALLED:'已安装',INSTALLING:'安装中',UNINSTALLED:'已移除',NOT_INSTALLED:'未安装',ERROR:'异常',FAILED:'失败'}
export function recoveryInput(choice='KEEP',state={}){
 if(choice==='KEEP')return {}
 if(state.recoveryModelError||state.recoveryModelsLoading||!Number.isSafeInteger(state.recoveryConfigVersion)||state.recoveryConfigVersion<1)throw Error('请先核对当前模型配置')
 const modelId=choice==='CURRENT_DEFAULT'?state.recoveryDefault:choice
 if(!state.recoveryModels?.some(model=>model.id===modelId))throw Error('所选恢复模型已不可用，请刷新模型列表')
 return {replacementModelId:choice==='CURRENT_DEFAULT'?'':choice,replacementConfigVersion:state.recoveryConfigVersion}
}
export function workbenchNotifications(previous,current){const before=new Map(previous.map(row=>[row.id,row]));return current.filter(row=>['EXECUTION','CHILD'].includes(row.kind)&&['COMPLETED','CANCELLED','NEEDS_REVIEW'].includes(row.status)&&before.has(row.id)&&before.get(row.id).status!==row.status).map(row=>({id:row.id+':'+row.revision,text:(row.data.title||row.data.specialist||'后台任务')+'：'+workbenchStatus[row.status]}))}
export function normalizeWorkbench(value){
 if(!Array.isArray(value?.items)||value.items.length>256||!Array.isArray(value.files)||value.files.length>200)throw Error('工作区响应格式无效')
 const ids=new Set();const items=value.items.map(row=>{if(typeof row?.id!=='string'||! /^[a-f0-9-]{36}$/.test(row.id)||ids.has(row.id)||!Number.isSafeInteger(row.revision)||row.revision<0||typeof row.kind!=='string'||typeof row.status!=='string'||!row.data||typeof row.data!=='object'||Array.isArray(row.data))throw Error('工作项格式无效');ids.add(row.id);return {id:row.id,kind:row.kind,status:row.status,revision:row.revision,data:row.data,updatedAt:row.updatedAt}})
 const files=value.files.map(file=>{
  if(typeof file?.id!=='string'||! /^[a-f0-9-]{36}$/.test(file.id)||typeof file.name!=='string'||typeof file.contentType!=='string'||!Number.isSafeInteger(file.bytes)||file.bytes<0)throw Error('文件信息无效')
  const normalized={id:file.id,name:file.name,contentType:file.contentType,bytes:file.bytes,folder:file.folder}
  if(file.clockStatus!==undefined){
   const times=file.sourceWallTimes
   if(!['UTC','UNRESOLVED'].includes(file.clockStatus)||!times||typeof times!=='object'||Array.isArray(times)||Object.keys(times).length>64||Object.entries(times).some(([key,value])=>!/^[A-Za-z_][A-Za-z0-9_]{0,63}$/.test(key)||value!==null&&(typeof value!=='string'||!/^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}(?:\.\d{1,6})?$/.test(value))))throw Error('文件历史时钟信息无效')
   normalized.clockStatus=file.clockStatus;normalized.sourceWallTimes={...times}
  }
  return normalized
 })
 const businessFiles=(Array.isArray(value.businessFiles)?value.businessFiles:[]).filter(file=>['DETECTION','REPORT'].includes(file?.kind)&&typeof file.resourceId==='string'&&typeof file.fileId==='string'&&typeof file.name==='string'&&typeof file.previewPath==='string'&&/^\/api\/agent\/business-files\/(DETECTION|REPORT)\/[A-Za-z0-9_-]+\/[A-Za-z0-9_-]+$/.test(file.previewPath))
 const limits={maxFileBytes:26214400,quotaBytes:524288000,previewBytes:64000};for(const key of Object.keys(limits))if(Number.isSafeInteger(value.limits?.[key])&&value.limits[key]>0)limits[key]=value.limits[key]
 return {items,files,businessFiles,limits,lineage:typeof value.lineage?.sourceSessionId==='string'?value.lineage:null}
}
export class AgentWorkbenchClient {
 constructor({base='',fetcher=captureWorkspaceFetch(),onState=()=>{}}={}){Object.assign(this,{base,fetcher,onState});this.generation=0;this.pending=new Map();this.busy=false;this.value={enabled:false,items:[],files:[],capabilities:{}}}
 async read(path,options={}){const response=await this.fetcher(this.base+path,{credentials:'include',cache:'no-store',...options});if(!response.ok){const error=Error(response.status===409?'状态已变化，请刷新核对；不会自动重试':response.status===403?'当前账号无法执行此操作':response.status===415?'文件格式、编码或内容无效，请核对后重新上传':response.status===429?'文件解析繁忙，请稍后重试':response.status===413?'文件大小、尺寸或存储配额超出限制':'结果尚未确认，请刷新核对；不会自动重试');error.status=response.status;throw error}return response}
 publish(value){this.value={...this.value,...value};this.onState(this.value)}
 async open(session){
  clearTimeout(this.timer)
  const generation=++this.generation
  this.session=session
  this.publish({sessionId:session,enabled:false,items:[],files:[],businessFiles:[],limits:null,loaded:false,loading:false,lineage:null,error:'',capabilities:{},capabilityPending:!!session,capabilityError:'',notifications:[],recoveryModels:[],recoveryConfigVersion:0,recoveryDefault:'',recoveryModelError:'',recoveryModelsLoading:false})
  if(!session)return
  let capability
  try{
   capability=await (await this.read('/api/agent/workbench/capabilities')).json()
   if(typeof capability?.enabled!=='boolean')throw Error('工作台能力响应无效')
  }catch(error){
   if(generation!==this.generation)return
   const message=error.status===404?'':error.status===401||error.status===403
    ?'当前无法读取任务面板，请核对登录身份。'
    :'任务面板暂时无法读取，请重试。'
   this.publish({capabilityPending:false,capabilityError:message})
   return
  }
  if(generation!==this.generation)return
  this.publish({enabled:capability.enabled,capabilities:capability,capabilityPending:false})
  if(!capability.enabled)return
  await this.poll(generation)
  if(capability.modelConfig===true)await this.loadRecoveryModels(generation)
 }
 async loadRecoveryModels(generation=this.generation){
  if(generation!==this.generation||!this.value.enabled)return
  const readVersion=this.modelReadVersion=(this.modelReadVersion||0)+1
  this.publish({recoveryModelsLoading:true,recoveryModelError:''})
  try{const catalog=await (await this.read('/agui/models')).json();if(!Number.isSafeInteger(catalog.configVersion)||catalog.configVersion<1||!Array.isArray(catalog.models)||typeof catalog.selectedModel!=='string')throw Error('模型版本响应无效');const models=catalog.models.filter(model=>model.configured===true&&typeof model.id==='string'&&typeof model.model==='string').map(({id,model,provider})=>({id,model,provider}));if(generation===this.generation&&readVersion===this.modelReadVersion)this.publish({recoveryModels:models,recoveryConfigVersion:catalog.configVersion,recoveryDefault:catalog.selectedModel})}
  catch{if(generation===this.generation&&readVersion===this.modelReadVersion)this.publish({recoveryModelError:'当前模型列表尚未核对，可刷新后再选择；未更改任务配置'})}
  finally{if(generation===this.generation&&readVersion===this.modelReadVersion)this.publish({recoveryModelsLoading:false})}
 }
 path(){return '/api/agent/conversations/'+encodeURIComponent(this.session)}
 async poll(generation=this.generation){
  if(generation!==this.generation||!this.value.enabled||!this.session)return
  clearTimeout(this.timer);const readVersion=this.readVersion=(this.readVersion||0)+1
  this.publish({loading:true})
  try{const data=normalizeWorkbench(await (await this.read(this.path()+'/workbench')).json());if(generation===this.generation&&readVersion===this.readVersion)this.publish({...data,loaded:true,error:'',notifications:[...(this.value.notifications||[]),...workbenchNotifications(this.value.items,data.items)].slice(-3)})}
  catch(error){if(generation===this.generation&&readVersion===this.readVersion)this.publish({error:error.message})}
  finally{if(generation===this.generation&&readVersion===this.readVersion&&this.value.enabled){this.publish({loading:false});this.timer=setTimeout(()=>this.poll(generation),2500)}}
 }
 async mutate(path,body,signature,form){if(this.busy)throw Error('正在提交，请稍候');if(!this.value.enabled)throw Error('工作台尚未启用');const generation=this.generation;if(!this.pending.has(signature)){if(this.pending.size>=16)throw Error('存在未核对的请求，请先刷新确认');this.pending.set(signature,crypto.randomUUID())}const requestId=this.pending.get(signature);this.busy=true;try{let payload;if(form){form.set('requestId',requestId);payload=form}else payload=JSON.stringify({...body,requestId});const response=await this.read(path,{method:'POST',headers:{'X-Agent-Action':'workbench',...(form?{}:{'Content-Type':'application/json'})},body:payload});const result=await response.json();this.pending.delete(signature);if(generation===this.generation)await this.poll(generation);return result}catch(error){if(form&&[400,413,415,429].includes(error.status))this.pending.delete(signature);throw error}finally{this.busy=false}}
 command(item,action,input={}){return this.mutate(this.path()+'/workbench/'+encodeURIComponent(item.id),{revision:item.revision,action,input},JSON.stringify([this.session,item.id,item.revision,action,input]))}
 fork(messageId){return this.mutate(this.path()+'/fork',{throughMessageId:Number(messageId)},JSON.stringify([this.session,'fork',messageId]))}
 async upload(file){const generation=this.generation,session=this.session;if(file.size>(this.value.limits?.maxFileBytes||26214400))throw Error('文件超过当前账号的单文件上限');const data=new FormData();data.set('file',file);const hash=Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',await file.arrayBuffer())),byte=>byte.toString(16).padStart(2,'0')).join('');if(generation!==this.generation||session!==this.session)throw Error('已切换会话 丢弃旧上传请求');return this.mutate(this.path()+'/files',{},JSON.stringify([this.session,'upload',file.name,hash]),data)}
 remove(file){return this.mutate(this.path()+'/files/'+encodeURIComponent(file.id)+'/remove',{},JSON.stringify([this.session,'remove',file.id]))}
 attachBusiness(kind,resourceId){return this.mutate(this.path()+'/business-files',{kind,resourceId},JSON.stringify([this.session,'business-files',kind,resourceId]))}
 async content(file){const generation=this.generation;const response=await this.read(this.path()+'/files/'+encodeURIComponent(file.id)+'/content');const value=await response.blob();if(generation!==this.generation)throw Error('已切换会话，丢弃旧文件响应');return value}
 close(){this.generation++;clearTimeout(this.timer)}
}
export function workbenchRows(items,tab){if(tab==='PLAN')return items.filter(row=>['PLAN','TASKS','FORK_SNAPSHOT'].includes(row.kind));if(tab==='RECOVERY')return items.filter(row=>row.status==='NEEDS_REVIEW');if(tab==='EXECUTION')return items.filter(row=>['EXECUTION','CHILD','EXTERNAL_JOB'].includes(row.kind));if(tab==='USAGE')return items.filter(row=>['USAGE','CONTEXT','TOOL_TIMING'].includes(row.kind));return items.filter(row=>row.kind===tab)}

const taskCapability = { PLAN:'plans', TASKS:'plans', FORK_SNAPSHOT:'plans', QUESTION:'questions', CHILD:'children', EXECUTION:'jobs', EXTERNAL_JOB:'jobs' }
const settledTaskStatus = new Set(['APPROVED','CHANGES_REQUESTED','ANSWERED','COMPLETED','SUCCEEDED','CANCELLED','REJECTED','FAILED','EXPIRED','INVALIDATED','REFERENCE_ONLY','STOPPED','ABANDONED'])
export function workbenchTaskGroups(items, capabilities = {}) {
  const attention = [], active = [], history = []
  for (const row of items) {
    if (!Object.hasOwn(taskCapability, row.kind)) continue
    const needsRecovery = row.status === 'NEEDS_REVIEW' && capabilities.recovery !== false
    if (capabilities[taskCapability[row.kind]] === false && !needsRecovery && !isWorkbenchToolReview(row)) continue
    if (needsRecovery || (row.status === 'PENDING' && ['PLAN','QUESTION'].includes(row.kind))) attention.push(row)
    else if (settledTaskStatus.has(row.status)) history.push(row)
    else active.push(row)
  }
  return { current:[...attention, ...active], history }
}
export function tokenDisplay(value){return Number.isSafeInteger(value)&&value>=0?value.toLocaleString('zh-CN'):'未知'}

export function contextPhaseText(phase){return ({PERSISTED:'已保存摘要',OFFLOADED:'私有工具资料',CONTEXT_STARTED:'正在生成摘要',CONTEXT_COMPLETED:'已应用压缩',CONTEXT_FAILED:'保留原上下文',CONTEXT_CANCELLED:'摘要已取消'})[phase]||phase||'未知'}
