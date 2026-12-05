import React,{useEffect,useRef,useState} from 'react';
import {Modal} from 'antd';
import {Bot,ChevronDown,ChevronRight,ListChecks,RefreshCw,X} from 'lucide-react';
import StatusBadge from './StatusBadge';
import AgentRecoveryPanel from './AgentRecoveryPanel';
import {useReducedMotion} from './useReducedMotion';
import {workbenchTime} from '../../frontend/src/utils/workbenchPresentation';
import {recoveryInput,workbenchStatus} from '../../frontend/src/utils/agentWorkbench';
import {canSelectRecoveryModel,recoveryReviewError} from '../../frontend/src/utils/recoveryPresentation';
import {subAgentGroups,subAgentName,relativeTime,avatarHue} from './sidePanel';

const PAGE=10;

export function SubAgentAvatar({name,size=26}){
  const hue=avatarHue(name);
  return <span className="sp-avatar" aria-hidden="true" style={{width:size,height:size,background:`hsl(${hue} 70% 94%)`,color:`hsl(${hue} 60% 38%)`}}><Bot size={Math.round(size*0.6)}/></span>;
}

function useNow(){const [now,setNow]=useState(()=>Date.now());useEffect(()=>{const timer=setInterval(()=>setNow(Date.now()),60000);return()=>clearInterval(timer)},[]);return now}

function SubAgentRow({item,state,client,choice='KEEP',busy=false,onChoice,onResume,onCancel,now,open,onToggle,onTasks,base}){
  const name=subAgentName(item),data=item.data||{};
  const runId=typeof data.runId==='string'&&/^[a-f0-9-]{36}$/.test(data.runId)?data.runId:'';
  const detailId='sp-agent-'+item.id;
  const showRecovery=Boolean(client&&item.status==='NEEDS_REVIEW'&&state?.capabilities?.recovery!==false);
  const canCancelActive=Boolean(client&&['RUNNING','QUEUED','WAITING_PLAN','WAITING_INPUT'].includes(item.status));
  return <li className={'sp-agent'+(open?' is-open':'')}>
    <button type="button" className="sp-agent-row" aria-expanded={open} aria-controls={detailId} onClick={onToggle}>
      <SubAgentAvatar name={data.specialist||name}/>
      <span className="sp-agent-name">{name}</span>
      {item.status!=='COMPLETED'&&<StatusBadge domain="task" code={item.status} label={workbenchStatus[item.status]}/>}
      <time className="sp-time" title={workbenchTime(item.updatedAt)}>{relativeTime(item.updatedAt,now)}</time>
      {open?<ChevronDown size={15} aria-hidden="true"/>:<ChevronRight size={15} aria-hidden="true"/>}
    </button>
    {open&&<div id={detailId} className="sp-agent-detail">
      {data.specialist&&data.specialist!==name&&<p><span>专业角色</span>{data.specialist}</p>}
      {typeof data.progress==='string'&&data.progress&&<p><span>进度</span>{data.progress}</p>}
      {typeof data.result==='string'&&data.result?<pre tabIndex={0} aria-label="子智能体保存的结果">{data.result}</pre>
        :<p className="sp-muted">{item.status==='COMPLETED'?'本次读取没有返回可显示的结果。':item.status==='NEEDS_REVIEW'?'子智能体已中断，请核对下方恢复选项或结束此子任务。':item.status==='CANCELLED'?'此专业子任务已结束。':'子智能体仍在处理，结果保存后显示在这里。'}</p>}
      {showRecovery&&<AgentRecoveryPanel item={item} state={state} choice={choice} busy={busy} onChoice={value=>onChoice?.(item.id,value)} onRefresh={()=>client.loadRecoveryModels()} onResume={()=>onResume?.(item)} onEnd={()=>onCancel?.(item)}/>}
      <div className="sp-agent-actions">
        {canCancelActive&&<button type="button" className="wb-button-danger" disabled={busy} onClick={()=>onCancel?.(item)}><X size={14} aria-hidden="true"/>取消此专业任务</button>}
        {onTasks&&<button type="button" onClick={onTasks}><ListChecks size={14} aria-hidden="true"/>在任务面板中处理</button>}
        {runId&&<a href={base+'/#/agent/trace?runId='+encodeURIComponent(runId)}>查看执行轨迹</a>}
      </div>
    </div>}
  </li>;
}

export function SubAgentsPanel({state,client,sessionId,base='',onTasks,onRefresh}){
  const now=useNow();
  const reducedMotion=useReducedMotion();
  const [openId,setOpenId]=useState(''),[shown,setShown]=useState(PAGE);
  const [busy,setBusy]=useState(false),[actionError,setActionError]=useState('');
  const [recoveryChoices,setRecoveryChoices]=useState({});
  const recoveryChoicesRef=useRef({}),operationVersion=useRef(0),operationBusy=useRef(false);
  function updateChoice(id,value){recoveryChoicesRef.current={...recoveryChoicesRef.current,[id]:value};setRecoveryChoices(recoveryChoicesRef.current);}
  useEffect(()=>{operationVersion.current++;operationBusy.current=false;setBusy(false);setActionError('');recoveryChoicesRef.current={};setRecoveryChoices({});setOpenId('');setShown(PAGE);return()=>{operationVersion.current++;operationBusy.current=false;}},[sessionId,client]);
  const {active,done}=subAgentGroups(state?.items);
  const firstInterrupted=active.find(row=>row.status==='NEEDS_REVIEW')?.id||'';
  useEffect(()=>{if(firstInterrupted&&!openId)setOpenId(firstInterrupted);},[firstInterrupted,openId]);
  async function run(action){
    if(!client||operationBusy.current)return;
    const generation=client.generation,operation=++operationVersion.current;
    operationBusy.current=true;setBusy(true);setActionError('');
    try{const result=await action();return generation===client.generation&&operation===operationVersion.current?result:undefined;}
    catch(cause){if(generation===client.generation&&operation===operationVersion.current)setActionError(cause.message||'操作结果尚未核对，请刷新子智能体列表');}
    finally{if(operation===operationVersion.current){operationBusy.current=false;setBusy(false);}}
  }
  function confirmModal(options){return Modal.confirm({transitionName:reducedMotion?'':'ant-zoom',maskTransitionName:reducedMotion?'':'ant-fade',...options});}
  function resumeChild(item){
    if(!client||operationBusy.current)return;
    try{
      const choice=recoveryChoicesRef.current[item.id]||'KEEP';
      const input=recoveryInput(canSelectRecoveryModel(item,client.value)?choice:'KEEP',client.value);
      const generation=client.generation;
      const submit=()=>{
        if(generation!==client.generation||operationBusy.current)return;
        const err=recoveryReviewError(item,client.value,recoveryChoicesRef.current[item.id]||'KEEP',input);
        if(err){setActionError(err);return;}
        return run(()=>client.command(item,'resume',input));
      };
      if(Object.hasOwn(input,'replacementModelId')){
        confirmModal({title:'确认恢复模型',content:`将此专业任务及所属主任务改用 V${input.replacementConfigVersion} 的 ${input.replacementModelId||client.value.recoveryDefault}。已完成工具结果仍保留，未知写结果不会重新执行。`,okText:'确认更换并恢复',cancelText:'保留现状',onOk:submit});
      }else submit();
    }catch(cause){setActionError(cause.message);}
  }
  function cancelChild(item){
    if(!client||operationBusy.current)return;
    const generation=client.generation;
    confirmModal({title:'取消此专业任务',content:`取消所选专业任务 ${item.id}（V${item.revision}）？已完成的业务操作不会回滚，主任务和其他专业任务状态需分别核对。`,okText:'确认取消此任务',cancelText:'保留当前状态',okButtonProps:{danger:true},onOk:()=>{
      if(generation!==client.generation||operationBusy.current)return;
      const current=(client.value.items||[]).find(row=>row.id===item.id);
      if(!current||current.kind!=='CHILD'||current.revision!==item.revision){setActionError('子任务记录已变化，请重新核对后再确认取消');return;}
      return run(()=>client.command(item,'cancel'));
    }});
  }
  if(!sessionId)return <p className="sp-empty">打开一个对话后即可查看子智能体。</p>;
  if(state.sessionId!==sessionId||state.capabilityPending||(state.enabled&&!state.loaded&&!state.error))return <p className="sp-empty" role="status">正在读取子智能体…</p>;
  if(state.capabilityError)return <p className="sp-empty" role="alert">{state.capabilityError}</p>;
  if(!state.enabled||state.capabilities?.children===false)return <p className="sp-empty" role="status">当前环境未启用子智能体视图。</p>;
  const row=item=><SubAgentRow key={item.id} item={item} state={state} client={client} choice={recoveryChoices[item.id]||'KEEP'} busy={busy} onChoice={updateChoice} onResume={resumeChild} onCancel={cancelChild} now={now} base={base} open={openId===item.id} onToggle={()=>setOpenId(openId===item.id?'':item.id)} onTasks={onTasks}/>;
  return <section className="sp-agents" aria-label="子智能体">
    <div className="sp-toolbar"><span>专业委派产生的子智能体</span><button type="button" disabled={busy} aria-label="刷新子智能体" title="刷新" onClick={onRefresh}><RefreshCw size={14} aria-hidden="true"/></button></div>
    {(actionError||state.error)&&<p className="sp-error" role="alert">{actionError||state.error}</p>}
    <h3 className="sp-group">已开启 · {active.length}</h3>
    {active.length?<ul className="sp-list">{active.map(row)}</ul>:<p className="sp-muted">没有已开启的子智能体</p>}
    <h3 className="sp-group">完成 · {done.length}</h3>
    {done.length?<ul className="sp-list">{done.slice(0,shown).map(row)}</ul>:<p className="sp-muted">暂无已完成的子智能体</p>}
    {done.length>shown&&<button type="button" className="sp-more" onClick={()=>setShown(shown+PAGE)}>再显示 {Math.min(PAGE,done.length-shown)} 个</button>}
  </section>;
}
