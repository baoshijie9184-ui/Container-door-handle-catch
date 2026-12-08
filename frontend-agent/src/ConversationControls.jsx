import React,{forwardRef,useEffect,useImperativeHandle,useRef,useState} from 'react';
import {Button,Modal,Input,Dropdown} from 'antd';
import {Pause,Play,RefreshCw,GripVertical,CornerDownRight,ArrowRight,Trash2,Ellipsis,Pencil,ListX,Clock} from 'lucide-react';
import {ConversationControlClient,canGuide,controlPhaseLabels,inputStatusLabels,showConversationQueue,latestDeliveryNotice,visibleQueuedInputs} from '../../frontend/src/utils/conversationControl.js';
import {queueSorting} from '../../frontend/src/utils/conversationQueueSort.js';
import '../../frontend/src/assets/conversation-control.css';
import StatusBadge from './StatusBadge';
import {useReducedMotion} from './useReducedMotion';
export const ConversationControls=forwardRef(function Controls({sessionId,base,onSnapshot,onRefresh,onUserCancel},ref){
 const [state,setState]=useState({enabled:false,run:null,inputs:[]}),[busy,setBusy]=useState(false),[error,setError]=useState(''),[notice,setNotice]=useState(''),[edit,setEdit]=useState(null);
 const [optionsOpen,setOptionsOpen]=useState(false);
 const reducedMotion=useReducedMotion();
 const callbacks=useRef({onSnapshot,onRefresh,onUserCancel});callbacks.current={onSnapshot,onRefresh,onUserCancel};
 const ready=useRef(Promise.resolve());
 const cancelModalRef=useRef(null),cancelRunIdRef=useRef(''),cancelledInputIdRef=useRef('');
 const client=useRef(null);if(!client.current)client.current=new ConversationControlClient({base,entryPoint:'AGUI',onState:value=>{setState(value);callbacks.current.onSnapshot(value)},onRefresh:session=>callbacks.current.onRefresh(session)});
 useEffect(()=>{cancelModalRef.current?.destroy();cancelModalRef.current=null;cancelRunIdRef.current='';cancelledInputIdRef.current='';setError('');setNotice('');setEdit(null);setOptionsOpen(false);setBusy(false);ready.current=client.current.open(sessionId);return()=>{cancelModalRef.current?.destroy();cancelModalRef.current=null;client.current.close()}},[sessionId]);
 useEffect(()=>{
  if(!cancelModalRef.current)return;
  if(!state.run||state.run.phase==='IDLE'||(cancelRunIdRef.current&&state.run.runId!==cancelRunIdRef.current)){
   cancelModalRef.current.destroy();
   cancelModalRef.current=null;
   cancelRunIdRef.current='';
  }
 },[state.run?.runId,state.run?.phase]);
 async function mutate(action){const generation=client.current.generation;setBusy(true);setError('');setNotice('');try{return await action()}catch(cause){if(generation===client.current.generation)setError(cause.message);throw cause}finally{if(generation===client.current.generation)setBusy(false)}}
 function requestCancel(){
  const generation=client.current.generation,runId=client.current.state?.run?.runId;
  if(!runId)return;
  cancelModalRef.current?.destroy();
  cancelRunIdRef.current=runId;
  cancelModalRef.current=Modal.confirm({
   transitionName:reducedMotion?'':'ant-zoom',
   maskTransitionName:reducedMotion?'':'ant-fade',
   title:'停止当前任务',
   content:'取消本轮执行，排队消息保留并在本轮结束后处理。如需停止后续消息，请先逐条撤回。已完成的工具操作不会回滚。',
   okText:'确认停止',
   cancelText:'继续执行',
   onCancel:()=>{cancelModalRef.current=null;cancelRunIdRef.current='';},
   onOk:()=>{
    cancelModalRef.current=null;cancelRunIdRef.current='';
    if(generation!==client.current.generation)return;
    const latestRun=client.current.state?.run;
    if(!latestRun?.runId||latestRun.phase==='IDLE'||latestRun.phase==='AWAITING_RECOVERY'){
     cancelledInputIdRef.current=client.current.state?.inputs?.[0]?.id||'__cancelled__';
     callbacks.current.onUserCancel?.(runId);
     setNotice('当前任务已结束，可直接继续输入。');
     return;
    }
    if(runId!==latestRun.runId){setError('当前任务已变化，请重新核对后操作');return}
    cancelledInputIdRef.current=client.current.state?.inputs?.[0]?.id||'__cancelled__';
    callbacks.current.onUserCancel?.(runId);
    return command('cancel');
   }
  });
  return cancelModalRef.current;
 }
 useImperativeHandle(ref,()=>({ready:async()=>{await ready.current;return client.current.enabled},submit:content=>mutate(()=>client.current.submit(content)),guide:(content,runId)=>mutate(()=>client.current.guide(content,runId)),cancel:requestCancel,openOptions:()=>{if(client.current.enabled)setOptionsOpen(true)}}));
 async function command(action){try{await mutate(()=>client.current.command(action))}catch{/* Show the result and require a new explicit action. */}}
 const run=state.run,pending=visibleQueuedInputs(state.inputs).reverse();
 const movable=pending.filter(item=>item.clockStatus!=='UNRESOLVED');
 const canSort=item=>movable.length>1 && item.clockStatus!=='UNRESOLVED';
 const sortingState=useRef(null),sortRef=useRef(null);
 sortingState.current={movable,busy,mutate};
 if(!sortRef.current)sortRef.current=queueSorting(()=>sortingState.current.movable,order=>{
  const current=sortingState.current;
  if(!current.busy)current.mutate(()=>client.current.reorder(order)).catch(()=>{});
 });
 const sorting=sortRef.current;
 useEffect(()=>sorting.end,[sessionId,sorting]);
 const latestInput=state.inputs?.[0];
 const userCancelledLatest=latestInput?.status==='FAILED'&&!!cancelledInputIdRef.current&&(cancelledInputIdRef.current==='__cancelled__'||cancelledInputIdRef.current===latestInput.id);
 const deliveryNotice=notice||(userCancelledLatest?'已停止本次回复，可直接继续对话。':latestDeliveryNotice(state));
 const currentEdit=state.inputs.find(item=>item.id===edit?.id),editStale=!currentEdit||currentEdit.status!=='QUEUED'||currentEdit.revision!==edit?.revision;
 if(!state.enabled)return null;
 return <>
  <Modal rootClassName="queue-edit-modal conversation-options-modal" transitionName={reducedMotion?'':'ant-zoom'} maskTransitionName={reducedMotion?'':'ant-fade'} open={optionsOpen} title="任务操作" onCancel={()=>{if(!busy)setOptionsOpen(false)}} maskClosable={!busy} keyboard={!busy} closable={!busy} footer={<Button disabled={busy} onClick={()=>setOptionsOpen(false)}>关闭</Button>}>
  <div className="conversation-control-bar"><span role="status"><StatusBadge domain="executionPhase" code={run?.phase} label={run?controlPhaseLabels[run.phase]:'状态待核对'}/></span><div>
   {run?.local&&run.phase==='RUNNING'&&<Button size="small" icon={<Pause size={13}/>} disabled={busy} onClick={()=>command('pause')}>暂停任务</Button>}
   {run?.local&&['PAUSED','PAUSE_REQUESTED'].includes(run.phase)&&<Button size="small" icon={<Play size={13}/>} disabled={busy} onClick={()=>command('resume')}>继续任务</Button>}
   {run?.local&&run.runId&&<Button size="small" danger disabled={busy} onClick={requestCancel}>取消任务</Button>}
   <Button size="small" icon={<RefreshCw size={13}/>} disabled={busy} onClick={()=>client.current.poll()}>刷新</Button>
  </div></div>
  <details className="control-help"><summary>执行说明</summary><p className="control-note">暂停在安全切点生效，当前调用可能继续完成；仅在服务进程存活期间继续。排队输入 15 分钟有效，失败不自动重试。</p></details>
  {state.inputs.some(item=>item.status!=='QUEUED')&&<details className="control-help"><summary>最近交付记录</summary>{state.inputs.filter(item=>item.status!=='QUEUED').slice(0,3).map(item=><p key={item.id} className="control-receipt"><span>{item.mode==='NEXT_STEP'?'补充要求':'消息'}</span><StatusBadge domain="queuedInput" code={item.status} label={inputStatusLabels[item.status]}/><small>{item.id.slice(0,8)}</small></p>)}</details>}
  {(error||state.error)&&<p className="control-error" role="alert">{error||state.error}</p>}
  {state.queueEnabled===false&&<p className="queue-preference">消息排队已关闭，已有消息继续处理<button type="button" onClick={()=>client.current.setQueueEnabled(true)}>开启排队</button></p>}
  </Modal>
  {((!edit&&!optionsOpen&&(error||state.error)) || (deliveryNotice&&!optionsOpen&&!edit))&&<div className="conversation-control-overlay"><div className="conversation-control-banners">
   {!edit&&!optionsOpen&&(error||state.error)&&<p className="control-error conversation-control-error" role="alert">{error||state.error}</p>}
   {deliveryNotice&&!optionsOpen&&!edit&&<p className="control-note control-delivery-banner" role="status">{deliveryNotice}</p>}
  </div></div>}
  {showConversationQueue(state)&&<section className="conversation-controls" aria-label="待处理消息队列">
  {state.queueEnabled===false&&!optionsOpen&&<p className="queue-preference" role="status"><Clock size={14} aria-hidden="true"/><span>消息排队已关闭</span><button type="button" disabled={busy} onClick={()=>client.current.setQueueEnabled(true)}>开启排队</button></p>}
  {!!pending.length&&<p className="queue-count" role="status">{state.queueEnabled===false?'已有 ':''}{pending.length} 条消息待处理</p>}
  {!!pending.length&&<ol className="conversation-queue" aria-label="待处理消息" onDragStart={sorting.start} onDragOver={sorting.over} onDrop={sorting.drop} onDragEnd={sorting.end}>{pending.map((item,index)=><li key={item.id} data-queue-id={item.id}>
   {canSort(item)?<button type="button" className="queue-grip" draggable disabled={busy} aria-label={'调整第 '+(index+1)+' 条消息顺序'} title="拖动排序，或使用上下方向键" onKeyDown={event=>{
    if(!['ArrowUp','ArrowDown'].includes(event.key))return;
    event.preventDefault();sorting.adjacent(item.id,event.key==='ArrowUp'?-1:1);
   }}><GripVertical size={16} aria-hidden="true"/></button>:<CornerDownRight className="queue-entry-icon" size={16} aria-hidden="true"/>}
   <p className="queue-content" title={item.content}>{item.content}</p>
   {item.clockStatus==='UNRESOLVED'?<span className="queue-steering-status">历史时区未确认 · 需核对</span>:item.mode==='NEXT_STEP'?<span className="queue-steering-status">等待引导</span>:<button type="button" className="queue-steer" disabled={busy||!canGuide(run)} title="将这条消息发给当前 Agent" onClick={()=>mutate(()=>client.current.steer(item)).catch(()=>{})}><ArrowRight size={14} aria-hidden="true"/>引导</button>}
   <button type="button" className="queue-icon-button" aria-label={'撤回第 '+(index+1)+' 条待处理消息'} title="撤回消息" disabled={busy||item.clockStatus==='UNRESOLVED'} onClick={()=>mutate(()=>client.current.change(item,null)).catch(()=>{})}><Trash2 size={15} aria-hidden="true"/></button>
   <Dropdown trigger={['click']} disabled={busy||item.clockStatus==='UNRESOLVED'} menu={{items:[{key:'edit',label:'编辑消息',icon:<Pencil size={14}/>},...(canSort(item)?[{key:'up',label:'上移',disabled:item.id===movable[0].id},{key:'down',label:'下移',disabled:item.id===movable.at(-1).id}]:[]),{key:'close-queue',label:'关闭排队',icon:<ListX size={14}/>,disabled:state.queueEnabled===false}],onClick:({key})=>{if(key==='edit'){setError('');setEdit({...item})}else if(key==='close-queue')client.current.setQueueEnabled(false);else sorting.adjacent(item.id,key==='up'?-1:1)}}}><button type="button" className="queue-icon-button" aria-label="更多消息操作" title="更多消息操作" disabled={busy||item.clockStatus==='UNRESOLVED'}><Ellipsis size={16} aria-hidden="true"/></button></Dropdown>
  </li>)}</ol>}
  </section>}

  <Modal rootClassName="queue-edit-modal" transitionName={reducedMotion?'':'ant-zoom'} maskTransitionName={reducedMotion?'':'ant-fade'} open={!!edit} title="编辑待处理消息" onCancel={()=>{if(!busy)setEdit(null)}} maskClosable={false} keyboard={!busy} closable={!busy} okText="保存修改" cancelText="取消" confirmLoading={busy} cancelButtonProps={{disabled:busy}} okButtonProps={{disabled:editStale||!edit?.content.trim()}} onOk={async()=>{if(busy||editStale||!edit?.content.trim())return;const generation=client.current.generation,snapshot=edit;try{await mutate(()=>client.current.change(snapshot,snapshot.content));if(generation===client.current.generation)setEdit(current=>current?.id===snapshot.id?null:current)}catch{/* Preserve draft. */}}}><p className="control-edit-note">{edit?.mode==='NEXT_STEP'?'此消息将在当前任务的安全切点交付':'此消息排到后续轮次处理'}。保存失败时保留草稿，不会自动重试。</p><Input.TextArea aria-label="待处理消息内容" rows={4} disabled={busy} showCount maxLength={edit?.mode==='NEXT_STEP'?4000:8000} value={edit?.content} onChange={event=>setEdit({...edit,content:event.target.value})}/>{editStale&&!busy&&<p className="control-error" role="status">原消息已变化、交付或尚未读取，请先复制编辑内容，再关闭并核对当前队列。</p>}{(error||state.error)&&<p className="control-error" role="alert">{error||state.error}</p>}</Modal>
 </>
});
