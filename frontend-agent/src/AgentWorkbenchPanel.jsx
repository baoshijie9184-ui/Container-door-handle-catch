import React,{useEffect,useMemo,useRef,useState} from 'react';
import {Modal,Dropdown} from 'antd';
import {useReducedMotion} from './useReducedMotion';
import {AgentWorkbenchClient,availableWorkbenchTabs,workbenchStatus,workbenchRows,workbenchTaskGroups,tokenDisplay,recoveryInput,workbenchManagementPath} from '../../frontend/src/utils/agentWorkbench';
import '../../frontend/src/assets/agent-workbench.css';
import StatusBadge from './StatusBadge';
import AgentUsageSummary from './AgentUsageSummary';
import AgentContextSummary from './AgentContextSummary';
import AgentForkPanel from './AgentForkPanel';
import AgentChildTask from './AgentChildTask';
import AgentTaskChecklist from './AgentTaskChecklist';
import AgentRecoveryPanel from './AgentRecoveryPanel';
import {recoveryReviewError} from '../../frontend/src/utils/recoveryPresentation';
import {contextStatusCode} from '../../frontend/src/utils/contextPresentation';
import WorkbenchInteraction from './WorkbenchInteraction';
import WorkbenchInteractionRecord from './WorkbenchInteractionRecord';
import {FileText,FileCheck,Files,ListChecks,MessageSquare,Network,Activity,ChartNoAxesCombined,Clock,Copy,RefreshCw,Upload,Image,TriangleAlert,ChevronRight,Ellipsis,X} from 'lucide-react';
import {workbenchKind,workbenchTabIcon,workbenchInteractionStatus,workbenchTitle,workbenchEmpty,workbenchTime} from '../../frontend/src/utils/workbenchPresentation';
import {isWorkbenchToolReview,pendingWorkbenchToolReview} from '../../frontend/src/utils/workbenchToolReview.js';

const workbenchIcons={Document:FileText,DocumentChecked:FileCheck,Files,Tickets:ListChecks,ChatDotRound:MessageSquare,Connection:Network,Operation:Activity,DataAnalysis:ChartNoAxesCombined,Picture:Image,Clock,DocumentCopy:Copy,Refresh:RefreshCw,Upload,Warning:TriangleAlert,ArrowRight:ChevronRight,Close:X};
const workbenchHistoryLabels={PLAN:'计划记录',QUESTION:'回答记录',CHILD:'专业任务记录',EXECUTION:'全部执行记录',USAGE:'用量与上下文',RECOVERY:'恢复记录',FORK:'会话分支'};
const activeExecutionStates=new Set(['RUNNING','QUEUED','READY','WAITING_PLAN','WAITING_INPUT','WAITING_CHILD']);

function WorkbenchIcon({name,size=18,className}){const Icon=workbenchIcons[name]||FileText;return <Icon size={size} className={className} aria-hidden="true"/>}

export function AgentWorkbenchPanel({sessionId,base='',messages=[],attentionPhase,onFork,onPendingReview}){
 const reducedMotion=useReducedMotion();
 const [state,setState]=useState({enabled:false,items:[],files:[],capabilities:{}}),[tab,setTab]=useState('TASK'),[busy,setBusy]=useState(false),[error,setError]=useState(''),[drafts,setDrafts]=useState({});
 const client=useMemo(()=>new AgentWorkbenchClient({base,onState:setState}),[base]);const operationVersion=useRef(0),operationBusy=useRef(false);
 const [recoveryChoices,setRecoveryChoices]=useState({});
 const recoveryChoicesRef=useRef({});
 function updateRecoveryChoice(id,value){recoveryChoicesRef.current={...recoveryChoicesRef.current,[id]:value};setRecoveryChoices(recoveryChoicesRef.current)}
 const workbenchTabs=useRef(null),workbenchViewFocus=useRef(null);
 function openWorkbenchView(view){
  if(view!=='TASK'&&!availableWorkbenchTabs(client.value.capabilities).some(([key])=>key===view))return;
  if(tab===view){workbenchTabs.current?.querySelector('[aria-pressed="true"]')?.focus({preventScroll:true});return;}
  workbenchViewFocus.current={sessionId,generation:client.generation,view};
  setTab(view);
 }
 useEffect(()=>{const pending=workbenchViewFocus.current;if(!pending)return;workbenchViewFocus.current=null;if(tab===pending.view && pending.sessionId===sessionId && pending.generation===client.generation)workbenchTabs.current?.querySelector('[aria-pressed="true"]')?.focus({preventScroll:true})},[tab,sessionId,client]);
 useEffect(()=>{operationVersion.current++;operationBusy.current=false;setBusy(false);setError('');setDrafts({});recoveryChoicesRef.current={};setRecoveryChoices({});setTab('TASK');client.open(sessionId);return()=>{operationVersion.current++;operationBusy.current=false;client.close()}},[client,sessionId]);
 useEffect(()=>{if(['WAITING_PLAN','WAITING_INPUT','AWAITING_RECOVERY'].includes(attentionPhase))setTab('TASK')},[attentionPhase]);
 const pendingReview=state.sessionId===sessionId?pendingWorkbenchToolReview(state.items):'';
 useEffect(()=>{
  if(pendingReview)setTab('TASK');
  onPendingReview?.({sessionId,id:pendingReview});
 },[onPendingReview,pendingReview,sessionId]);
 async function run(action){if(operationBusy.current)return;const generation=client.generation,operation=++operationVersion.current;operationBusy.current=true;setBusy(true);setError('');try{const result=await action();return generation===client.generation&&operation===operationVersion.current?result:undefined}catch(cause){if(generation===client.generation&&operation===operationVersion.current){setError(cause.message||'操作结果尚未核对，请刷新任务面板')}}finally{if(operation===operationVersion.current){operationBusy.current=false;setBusy(false)}}}
 function confirmWorkbench(options){return Modal.confirm({transitionName:reducedMotion?'':'ant-zoom',maskTransitionName:reducedMotion?'':'ant-fade',...options})}
 const act=(item,action,input={})=>run(()=>client.command(item,action,input));
 const recoveryPayload=item=>recoveryInput(item.kind==='EXECUTION'?(recoveryChoicesRef.current[item.id]||'KEEP'):'KEEP',client.value);
 function resume(item){
  if(operationBusy.current)return;
  try{
   const input=recoveryPayload(item),generation=client.generation;
   const submit=()=>{if(generation!==client.generation || operationBusy.current)return;const error=recoveryReviewError(item,client.value,recoveryChoicesRef.current[item.id]||'KEEP',input);if(error){setError(error);return}return act(item,'resume',input)};
   if(Object.hasOwn(input,'replacementModelId'))confirmWorkbench({title:'确认恢复模型',content:`将任务及未结束的专业任务改用 V${input.replacementConfigVersion} 的 ${input.replacementModelId||client.value.recoveryDefault}。已完成工具结果仍保留，未知写结果不会重新执行。`,okText:'确认更换并恢复',cancelText:'保留现状',onOk:submit});else submit();
  }catch(cause){setError(cause.message)}
 }
 function draft(id,value){setDrafts(current=>({...current,[id]:value}))}
 function cancelTask(item){
  if(operationBusy.current)return;
  const generation=client.generation,interrupted=item.status==='NEEDS_REVIEW';
  confirmWorkbench({title:interrupted?'结束此任务':'取消任务',content:`取消任务 ${item.id}（V${item.revision}）及其活动子任务？已完成操作不会回滚，排队消息仍按原设置处理。`,okText:interrupted?'确认结束':'确认取消',cancelText:interrupted?'保留当前状态':'继续执行',okButtonProps:{danger:true},onOk:()=>{if(generation!==client.generation || operationBusy.current)return;const current=client.value.items.find(row=>row.id===item.id);if(!current || current.kind!=='EXECUTION' || current.revision!==item.revision){setError('任务记录已变化，请重新核对后再确认取消');return}return act(item,'cancel')}});
 }
 function cancelChild(item){if(operationBusy.current)return;const generation=client.generation;confirmWorkbench({title:'取消此专业任务',content:`取消所选专业任务 ${item.id}（V${item.revision}）？已完成的业务操作不会回滚，主任务和其他专业任务状态需分别核对。`,okText:'确认取消此任务',cancelText:'保留当前状态',okButtonProps:{danger:true},onOk:()=>{if(generation!==client.generation || operationBusy.current)return;const current=client.value.items.find(row=>row.id===item.id);if(!current || current.kind!=='CHILD' || current.revision!==item.revision){setError('子任务记录已变化，请重新核对后再确认取消');return}return act(item,'cancel')}})}
 if(!state.enabled||state.sessionId!==sessionId)return <div className="agent-workbench compact-workbench">
  <div className="wb-empty">
   {!sessionId?<p>打开一个对话后即可查看会话任务。</p>
    :state.sessionId!==sessionId||state.capabilityPending?<p role="status">正在读取会话任务…</p>
    :state.capabilityError?<><p className="wb-error" role="alert">{state.capabilityError}</p><button type="button" onClick={()=>client.open(sessionId)}>重试读取</button></>
    :<p role="status">当前环境未启用任务面板。</p>}
  </div>
 </div>;
 const historyTabs=availableWorkbenchTabs(state.capabilities);
 const activeHistory=historyTabs.some(([key])=>key===tab);
 const groups=tab==='TASK'?workbenchTaskGroups(state.items,state.capabilities):null;
 const rows=groups?groups.current:workbenchRows(state.items,tab);
 const empty=tab==='TASK'&&state.loaded&&!state.error?{title:'暂无进行中的任务',icon:'Operation'}:workbenchEmpty(tab,state);
 function renderRecord(item){
  const managementPath=workbenchManagementPath(item,sessionId);
  return <article key={item.id} data-kind={item.kind}>
    <header><span className="wb-kind-icon"><WorkbenchIcon name={workbenchKind(item.kind).icon}/></span><strong>{workbenchTitle(item)}</strong><StatusBadge domain={item.kind==='CONTEXT'?'contextRecord':item.kind==='TASKS'?'checklistRecord':'task'} code={item.kind==='CONTEXT'?contextStatusCode(item):item.status} label={['CONTEXT','TASKS'].includes(item.kind)?undefined:workbenchInteractionStatus(item)||workbenchStatus[item.status]} /></header>
    {item.kind==='QUESTION'&&item.status==='PENDING'&&<p className="wb-purpose"><MessageSquare size={14} aria-hidden="true"/>{isWorkbenchToolReview(item)?'决定仅适用于本次调用，业务审批仍按原流程':'补充任务信息，回答不等于业务授权'}</p>}
    {item.kind==='PLAN'&&item.status==='PENDING'&&<p className="wb-purpose"><FileCheck size={14} aria-hidden="true"/>审阅执行范围，业务操作仍需单独确认</p>}
    {managementPath&&<a href={base+'/#'+managementPath}>打开原任务页面</a>}
    {['PLAN','QUESTION'].includes(item.kind)?<WorkbenchInteractionRecord key={item.id+':'+item.revision+':body'} item={item} part="body"/>:item.data.text&&item.kind!=='CONTEXT'&&<pre tabIndex={0} aria-label="工作记录正文">{item.data.text}</pre>}
    {item.kind==='EXECUTION'&&item.data.result&&<p className="wb-output">{item.data.result}</p>}
    {item.kind==='EXECUTION'&&activeExecutionStates.has(item.status)&&<button type="button" className="wb-button-danger wb-execution-cancel" disabled={busy} onClick={()=>cancelTask(item)}><WorkbenchIcon name="Close" size={14}/>取消任务</button>}
    <AgentTaskChecklist tasks={item.data.tasks} traceBase={base}/>
    {['PLAN','QUESTION'].includes(item.kind)&&<WorkbenchInteractionRecord key={item.id+':'+item.revision+':response'} item={item} part="response"/>}

    {['PLAN','QUESTION'].includes(item.kind)&&item.status==='PENDING'&&<WorkbenchInteraction item={item} value={drafts[item.id]??(item.data.questionType==='MULTIPLE'?[]:'')} busy={busy} onChange={value=>draft(item.id,value)} onCommand={(action,input)=>act(item,action,input)}/>}
    {item.kind==='CHILD'&&<AgentChildTask item={item} value={drafts[item.id]||''} busy={busy} recoveryShown={item.status==='NEEDS_REVIEW'} availableViews={historyTabs.map(([key])=>key)} onChange={value=>draft(item.id,value)} onCommand={content=>act(item,'child-message',{content})} onCancel={()=>cancelChild(item)} onView={openWorkbenchView}/>}
    {item.kind==='USAGE'&&<AgentUsageSummary data={item.data}/>}
    {item.kind==='CONTEXT'&&<AgentContextSummary item={item} files={state.files} filesEnabled={false}/>}
    {item.kind==='TOOL_TIMING'&&<p>工具批次耗时 {tokenDisplay(item.data.durationMs)} ms</p>}
    {state.capabilities.recovery!==false&&item.status==='NEEDS_REVIEW'&&<AgentRecoveryPanel item={item} state={state} choice={recoveryChoices[item.id]||'KEEP'} busy={busy} onChoice={value=>updateRecoveryChoice(item.id,value)} onRefresh={()=>client.loadRecoveryModels()} onResume={()=>resume(item)} onEnd={()=>item.kind==='CHILD'?cancelChild(item):cancelTask(item)}/>}
    <details className="wb-execution-details">
     <summary>执行详情</summary>
     <p className="wb-record-meta">{workbenchKind(item.kind).label} · 版本 {item.revision}{workbenchTime(item.updatedAt)&&<span> · 更新于 {workbenchTime(item.updatedAt)}</span>}</p>
     {typeof item.data.runId==='string'&&/^[a-f0-9-]{36}$/.test(item.data.runId)&&<a href={base+'/#/agent/trace?runId='+encodeURIComponent(item.data.runId)}>查看本次执行轨迹</a>}
    </details>
   </article>;
 }
 return <section className="agent-workbench compact-workbench" aria-label="任务面板">
  <nav ref={workbenchTabs} className="wb-primary-views" aria-label="工作台视图">
   <button type="button" className={tab==='TASK'?'active':''} aria-pressed={tab==='TASK'} onClick={()=>setTab('TASK')}><ListChecks size={15} aria-hidden="true"/>任务</button>
   {!!historyTabs.length&&<Dropdown autoFocus trigger={['click']} menu={{items:historyTabs.map(([key,label])=>({key,label:workbenchHistoryLabels[key]||label,icon:<WorkbenchIcon name={workbenchTabIcon(key)} size={14}/>})),onClick:({key})=>openWorkbenchView(key)}}>
    <button type="button" className={activeHistory?'active':''} aria-label="更多工作台视图" aria-pressed={activeHistory} title="更多工作台视图"><Ellipsis size={16} aria-hidden="true"/></button>
   </Dropdown>}
   <button className="wb-refresh-button" type="button" disabled={busy} aria-label="刷新工作台" title="刷新工作台" onClick={()=>client.poll()}><RefreshCw size={14} aria-hidden="true"/></button>
  </nav>
  {activeHistory&&<h3 className="wb-view-title">{workbenchHistoryLabels[tab]}</h3>}
  {!!state.notifications?.length&&<ul className="wb-notifications" aria-live="polite" aria-label="工作台状态变化">{state.notifications.map(item=><li key={item.id}>{item.text}</li>)}</ul>}
  {(error||state.error)&&<p role="alert" className="wb-error">{error||state.error}</p>}
  {tab==='RECOVERY'&&<p className="wb-note">仅能恢复已保存检查点的任务；未保存检查点的历史任务只能追溯，无法续跑。</p>}
  {tab==='FORK'?<AgentForkPanel key={sessionId} sessionId={sessionId} messages={messages} lineage={state.lineage} known={state.loaded} loading={state.loading} readError={state.error} busy={busy} onSource={onFork} onFork={async id=>{const result=await run(()=>client.fork(id));if(result)onFork?.(result.sessionId)}}/>:<>
   {rows.map(renderRecord)}
   {tab==='TASK'&&groups.history.length>0&&<details key={sessionId} className="wb-history">
    <summary>历史记录（{groups.history.length}）</summary>
    {groups.history.map(renderRecord)}
   </details>}
   {!rows.length&&<div className="wb-empty"><WorkbenchIcon name={empty.icon} size={22}/><strong>{empty.title}</strong>{empty.description&&<p>{empty.description}</p>}</div>}
  </>}
 </section>
}
