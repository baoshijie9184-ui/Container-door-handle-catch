import { captureWorkspaceFetch } from './captureWorkspaceFetch.js'

export const controlPhaseLabels={IDLE:'空闲',RUNNING:'执行中',PAUSE_REQUESTED:'等待安全切点暂停',PAUSED:'已暂停',REMOTE_RUNNING:'其他实例执行中',WAITING_PLAN:'等待计划审阅',WAITING_INPUT:'等待补充信息',WAITING_CHILD:'后台专业任务执行中',AWAITING_RECOVERY:'等待核对与恢复'}
export const inputStatusLabels={QUEUED:'待处理',STARTED:'已领取执行',APPLIED:'已送达当前 Agent',COMPLETED:'已完成',FAILED:'已停止或失败',CANCELLED:'已撤回',EXPIRED:'已过期'}
export function canGuide(run) {
 return !!run?.local && !!run.runId && ['RUNNING','PAUSE_REQUESTED','PAUSED'].includes(run.phase)
}
export function isRunBlockingComposer(run) {
 return Boolean(run?.phase && !['IDLE', 'AWAITING_RECOVERY'].includes(run.phase))
}
export function isInternalQueueItem(item) {
 const text = typeof item?.content === 'string' ? item.content.trim() : ''
 return text.startsWith('专业子任务已结束，请使用 get_background_task')
}
export function visibleQueuedInputs(inputs) {
 return Array.isArray(inputs) ? inputs.filter(item => item.status === 'QUEUED' && !isInternalQueueItem(item)) : []
}
export function showConversationQueue(state){
 return state?.enabled===true && visibleQueuedInputs(state.inputs).length > 0
}
export function latestDeliveryNotice(state){
 const item=state?.inputs?.[0]
 if(!state?.enabled || !item || item.clockStatus==='UNRESOLVED')return ''
 if(item.status==='STARTED' && !state.run?.runId)return '消息已接收，正在启动助手…'
 if(item.status==='FAILED')return '上一条消息执行失败。请核对所选模型、个人限额和执行记录后再发送。'
 if(item.status==='EXPIRED')return '上一条消息等待超时。请核对会话状态后重新发送。'
 return ''
}
export function normalizeControl(value,sessionId){
 const run=value?.run
 if(run?.sessionId!==sessionId||!Object.hasOwn(controlPhaseLabels,run.phase)||!Number.isSafeInteger(run.revision)||run.revision<0||typeof run.local!=='boolean'||typeof run.text!=='string'||run.text.length>64000||!Array.isArray(value.inputs)||value.inputs.length>50)throw Error('INVALID_CONTROL')
 const ids=new Set()
 const inputs=value.inputs.map(item=>{
  if(typeof item?.id!=='string'||!/^[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$/.test(item.id)||ids.has(item.id)||!['NEXT_TURN','NEXT_STEP'].includes(item.mode)||!Object.hasOwn(inputStatusLabels,item.status)||!Number.isSafeInteger(item.revision)||item.revision<0||typeof item.content!=='string'||item.content.length>8000)throw Error('INVALID_INPUT')
  const normalized={id:item.id,mode:item.mode,status:item.status,revision:item.revision,content:item.content}
  if(item.clockStatus!==undefined){
   const times=item.sourceWallTimes
   if(!['UTC','UNRESOLVED'].includes(item.clockStatus)||!times||typeof times!=='object'||Array.isArray(times)||Object.keys(times).length>64||Object.entries(times).some(([key,value])=>!/^[A-Za-z_][A-Za-z0-9_]{0,63}$/.test(key)||value!==null&&(typeof value!=='string'||!/^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}(?:\.\d{1,6})?$/.test(value))))throw Error('INVALID_INPUT_CLOCK')
   normalized.clockStatus=item.clockStatus;normalized.sourceWallTimes={...times}
  }
  ids.add(item.id);return normalized
 })
 return {run:{sessionId,runId:typeof run.runId==='string'?run.runId:null,phase:run.phase,revision:run.revision,local:run.local,text:run.text},inputs}
}
// Reads may be repeated. Mutations are never retried automatically; an uncertain submit retains its request ID.
export class ConversationControlClient{
 constructor({base='/api/agent/conversations',entryPoint='CHAT',fetcher=captureWorkspaceFetch(),onState=()=>{},onRefresh=()=>{}}={}){Object.assign(this,{base,entryPoint,fetcher,onState,onRefresh});this.generation=0;this.enabled=false;this.timer=null;this.session='';this.uncertain=new Map();this.writing=false}
 async request(path,body){
  const response=await this.fetcher(this.base+path,{credentials:'include',cache:'no-store',...(body===undefined?{}:{method:'POST',headers:{'Content-Type':'application/json','X-Agent-Action':'conversation-control'},body:JSON.stringify(body)})})
  if(!response.ok)throw Error(response.status===409?'状态已变化，请刷新核对；不会自动重试。':response.status===429?'待处理消息或本轮补充要求已达上限，请等待或撤回。':'操作结果未确认，请刷新核对；不会自动重试。')
  return response.json()
 }
 async open(session){
  clearTimeout(this.timer);const generation=++this.generation;this.session=session;this.state=null;this.fingerprint='';this.onState({enabled:false,run:null,inputs:[],error:''})
  if(!session)return
  try{this.queueEnabled=globalThis.sessionStorage?.getItem('conversation-queue:'+session)!=='off'}catch{this.queueEnabled=true}
  try{const capability=await this.request('/capabilities');if(generation!==this.generation)return;this.enabled=capability.enabled===true;
   if(this.enabled)await this.poll(generation)
  }catch{if(generation===this.generation){this.enabled=false;this.onState({enabled:false,run:null,inputs:[],error:''})}}
 }
 async poll(generation=this.generation){
  if(generation!==this.generation||!this.enabled)return
  const readVersion=this.readVersion=(this.readVersion||0)+1
  clearTimeout(this.timer)
  try{
   const data=normalizeControl(await this.request('/'+encodeURIComponent(this.session)+'/control'),this.session)
   if(generation!==this.generation||readVersion!==this.readVersion)return
   this.state=data;this.onState({enabled:true,...data,queueEnabled:this.queueEnabled!==false,error:''})
   const fingerprint=JSON.stringify([data.run.runId,data.run.phase,data.inputs.map(item=>[item.id,item.status,item.revision])])
   if(fingerprint!==this.fingerprint){this.fingerprint=fingerprint;this.onRefresh(this.session)}
  }catch{if(generation===this.generation&&readVersion===this.readVersion){this.state=null;this.onState({enabled:true,run:null,inputs:[],error:'执行状态暂不可用，已禁用控制操作，请刷新核对。'})}}
  finally{if(generation===this.generation&&readVersion===this.readVersion)this.timer=setTimeout(()=>this.poll(generation),2000)}
 }
 async write(path,body){if(this.writing)throw Error('正在提交，请稍候');this.writing=true;const generation=this.generation;
  try{const result=await this.request(path,body);if(generation===this.generation)await this.poll(generation);return result}finally{this.writing=false}
 }
 async submit(content,mode='NEXT_TURN'){
  if(this.writing)throw Error('正在提交，请稍候')
  if(!this.enabled||!this.state)throw Error('请先刷新执行状态')
  if(mode==='NEXT_TURN'&&this.queueEnabled===false&&(this.state.run.runId||this.state.inputs.some(item=>['QUEUED','STARTED'].includes(item.status))))throw Error('消息排队已关闭，请等待待发消息处理完毕，或开启排队后再发送')
  const signature=JSON.stringify([this.session,mode,content]);
  if(!this.uncertain.has(signature)){if(this.uncertain.size>=16)throw Error('存在未核实的提交，请先刷新核对');this.uncertain.set(signature,crypto.randomUUID())}
  const id=this.uncertain.get(signature)
  const result=await this.write('/'+encodeURIComponent(this.session)+'/inputs',{id,mode,content,entryPoint:this.entryPoint,startIfIdle:true,queueIfBusy:this.queueEnabled!==false})
  if(this.uncertain.get(signature)===id)this.uncertain.delete(signature)
  return result
 }
 async reorder(order){
  const generation=this.generation
  try{return await this.write('/'+encodeURIComponent(this.session)+'/inputs/order',{order})}
  catch(error){await this.poll(generation);throw error}
 }
 change(item,content){if(item.clockStatus==='UNRESOLVED')throw Error('历史时区未确认，原消息需要核对');return this.write('/'+encodeURIComponent(this.session)+'/inputs/'+encodeURIComponent(item.id),{revision:item.revision,content})}
 setQueueEnabled(enabled){this.queueEnabled=enabled===true;try{globalThis.sessionStorage?.setItem('conversation-queue:'+this.session,this.queueEnabled?'on':'off')}catch{/* The current view still retains the choice. */}if(this.state)this.onState({enabled:this.enabled,...this.state,queueEnabled:this.queueEnabled,error:''})}
 async guide(content,runId,item) {
  if (!canGuide(this.state?.run) || this.state.run.runId!==runId) throw Error('当前没有可引导的任务，请核对后发送')
  if (!content?.trim() || content.length>4000) throw Error('引导内容须在 1 至 4000 字之间')
  const signature=JSON.stringify([this.session,'guide',runId,content])
  if (!item && !this.uncertain.has(signature)) {
   if (this.uncertain.size>=16) throw Error('请先核对先前的提交')
   this.uncertain.set(signature,crypto.randomUUID())
  }
  const id=item?.id || this.uncertain.get(signature)
  const result=await this.write('/'+encodeURIComponent(this.session)+'/guide',{
   id,runId,content,entryPoint:this.entryPoint,...(item?{revision:item.revision}:{})
  })
  if (!item) this.uncertain.delete(signature)
  return result
 }
 steer(item){
  if(item.clockStatus==='UNRESOLVED')throw Error('历史时区未确认，原消息需要核对')
  if(!canGuide(this.state?.run))throw Error('当前没有可引导的任务，请刷新核对')
  return this.guide(item.content,this.state.run.runId,item)
 }
 command(action){const run=this.state?.run;if(!run?.local||!run.runId)throw Error('当前实例无法控制此执行，请刷新核对');return this.write('/'+encodeURIComponent(this.session)+'/control',{runId:run.runId,action,revision:run.revision,confirmed:action==='cancel'})}
 close(){this.generation++;this.enabled=false;clearTimeout(this.timer);this.state=null}
}
