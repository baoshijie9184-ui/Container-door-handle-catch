import React,{useEffect,useState} from 'react';
import {Bot,ChevronDown,ChevronRight,ListChecks,RefreshCw} from 'lucide-react';
import StatusBadge from './StatusBadge';
import {workbenchTime} from '../../frontend/src/utils/workbenchPresentation';
import {workbenchStatus} from '../../frontend/src/utils/agentWorkbench';
import {subAgentGroups,subAgentName,relativeTime,avatarHue} from './sidePanel';

const PAGE=10;

export function SubAgentAvatar({name,size=26}){
  const hue=avatarHue(name);
  return <span className="sp-avatar" aria-hidden="true" style={{width:size,height:size,background:`hsl(${hue} 70% 94%)`,color:`hsl(${hue} 60% 38%)`}}><Bot size={Math.round(size*0.6)}/></span>;
}

function useNow(){const [now,setNow]=useState(()=>Date.now());useEffect(()=>{const timer=setInterval(()=>setNow(Date.now()),60000);return()=>clearInterval(timer)},[]);return now}

function SubAgentRow({item,now,open,onToggle,onTasks,base}){
  const name=subAgentName(item),data=item.data||{};
  const runId=typeof data.runId==='string'&&/^[a-f0-9-]{36}$/.test(data.runId)?data.runId:'';
  const detailId='sp-agent-'+item.id;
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
        :<p className="sp-muted">{item.status==='COMPLETED'?'本次读取没有返回可显示的结果。':'子智能体仍在处理，结果保存后显示在这里。'}</p>}
      <div className="sp-agent-actions">
        {onTasks&&<button type="button" onClick={onTasks}><ListChecks size={14} aria-hidden="true"/>在任务面板中处理</button>}
        {runId&&<a href={base+'/#/agent/trace?runId='+encodeURIComponent(runId)}>查看执行轨迹</a>}
      </div>
    </div>}
  </li>;
}

export function SubAgentsPanel({state,sessionId,base='',onTasks,onRefresh}){
  const now=useNow();
  const [openId,setOpenId]=useState(''),[shown,setShown]=useState(PAGE);
  useEffect(()=>{setOpenId('');setShown(PAGE)},[sessionId]);
  if(!sessionId)return <p className="sp-empty">打开一个对话后即可查看子智能体。</p>;
  if(state.sessionId!==sessionId||state.capabilityPending||(state.enabled&&!state.loaded&&!state.error))return <p className="sp-empty" role="status">正在读取子智能体…</p>;
  if(state.capabilityError)return <p className="sp-empty" role="alert">{state.capabilityError}</p>;
  if(!state.enabled||state.capabilities?.children===false)return <p className="sp-empty" role="status">当前环境未启用子智能体视图。</p>;
  const {active,done}=subAgentGroups(state.items);
  const row=item=><SubAgentRow key={item.id} item={item} now={now} base={base} open={openId===item.id} onToggle={()=>setOpenId(openId===item.id?'':item.id)} onTasks={onTasks}/>;
  return <section className="sp-agents" aria-label="子智能体">
    <div className="sp-toolbar"><span>专业委派产生的子智能体</span><button type="button" aria-label="刷新子智能体" title="刷新" onClick={onRefresh}><RefreshCw size={14} aria-hidden="true"/></button></div>
    {state.error&&<p className="sp-error" role="alert">{state.error}</p>}
    <h3 className="sp-group">已开启 · {active.length}</h3>
    {active.length?<ul className="sp-list">{active.map(row)}</ul>:<p className="sp-muted">没有已开启的子智能体</p>}
    <h3 className="sp-group">完成 · {done.length}</h3>
    {done.length?<ul className="sp-list">{done.slice(0,shown).map(row)}</ul>:<p className="sp-muted">暂无已完成的子智能体</p>}
    {done.length>shown&&<button type="button" className="sp-more" onClick={()=>setShown(shown+PAGE)}>再显示 {Math.min(PAGE,done.length-shown)} 个</button>}
  </section>;
}
