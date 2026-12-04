import React,{useEffect,useId,useRef,useState} from 'react';
import {Check,ChevronDown,Copy,FileCheck,FileText,FolderOpen,Globe,ListChecks,LoaderCircle,MessageCircleQuestion,Network,PenLine,Search,Sparkles,Wrench} from 'lucide-react';
import {ToolExecutionReader,toolRows,modelRouteRows,toolTitle,toolStatus,toolTime,executionClockHint,processSteps,processSummary,processHeading,processDuration} from '../../frontend/src/utils/toolExecution';
import '../../frontend/src/assets/tool-execution.css';

const kindIcons={think:Sparkles,read:FileText,list:FolderOpen,write:PenLine,web:Globe,plan:ListChecks,ask:MessageCircleQuestion,delegate:Network,report:FileCheck,query:Search,tool:Wrench};
const running=status=>['calling','awaiting-result'].includes(status);

function ProcessStep({step}) {
  const [copyState,setCopyState]=useState('');
  const Icon=running(step.status)?LoaderCircle:kindIcons[step.kind]||Wrench,tool=step.tool;
  async function copy(){try{await navigator.clipboard.writeText([toolTitle(tool.name),tool.name,toolStatus(tool.status),'调用编号 '+tool.id,tool.agent?'执行助手 '+tool.agent:'',toolTime(tool.durationMs)].filter(Boolean).join('\n'));setCopyState('已复制调用记录');}catch{setCopyState('复制未完成，请手动选择调用记录');}}
  return <details className="process-step" data-kind={step.kind} data-status={step.status}>
    <summary>
      <span className={`process-step-icon ${running(step.status)?'is-spinning':''}`}><Icon size={15} aria-hidden="true"/></span>
      <span className="process-step-label">{step.label}</span><span className="process-step-dot" aria-hidden="true">·</span>
      <span className="process-step-desc" title={step.desc}>{step.desc}</span>
      {step.status==='failed'?<span className="process-step-flag is-failed">失败</span>:step.status==='unconfirmed'?<span className="process-step-flag">未收到返回</span>:null}
      {toolTime(step.durationMs)&&<span className="process-step-time">{toolTime(step.durationMs)}</span>}
    </summary>
    <div className="process-step-detail">
      <header><span>{tool?'工具调用记录':'模型调用记录'}</span>{tool&&<button type="button" className="tool-call-copy" aria-label="复制工具调用记录" onClick={copy}>{copyState.startsWith('已复制')?<Check size={13}/>:<Copy size={13}/>}</button>}</header>
      {tool?<dl><dt>工具</dt><dd>{tool.name}</dd>{tool.args&&<><dt>参数</dt><dd className="process-step-code">{tool.args}</dd></>}<dt>调用编号</dt><dd>{tool.id}</dd><dt>状态</dt><dd>{toolStatus(step.status)}</dd>{tool.agent&&<><dt>执行助手</dt><dd>{tool.agent}</dd></>}{toolTime(step.durationMs)&&<><dt>耗时</dt><dd>{toolTime(step.durationMs)}</dd></>}</dl>
        :<dl>{step.route.agent&&<><dt>助手</dt><dd>{step.route.agent}</dd></>}<dt>模型</dt><dd>{step.route.text}</dd>{toolTime(step.durationMs)&&<><dt>耗时</dt><dd>{toolTime(step.durationMs)}</dd></>}</dl>}
      {tool?.result&&<p className="process-step-result">{tool.result}</p>}
      {copyState&&<p role="status">{copyState}</p>}
    </div>
  </details>;
}

export function ExecutionTimeline({state,sessionId,runId,controlRun,executionClockStatus,executionSourceWallTimes}) {
  const [saved,setSaved]=useState({events:[],known:false,complete:true});
  const reader=useRef(null),root=useRef(null),mountedAt=useRef(Date.now()),bodyId=useId();
  const source=runId||controlRun?.runId||'',phase=state?.phase||controlRun?.phase||saved.phase||'finished';
  const active=['connecting','running','RUNNING','REMOTE_RUNNING','WAITING_CHILD','PAUSE_REQUESTED'].includes(phase);
  const [open,setOpen]=useState(active),[now,setNow]=useState(Date.now());
  useEffect(()=>{const client=new ToolExecutionReader({onChange:setSaved});reader.current=client;setSaved(client.open(sessionId,source,active));return()=>client.close();},[sessionId,source]);
  useEffect(()=>{reader.current?.setActive(active);setOpen(active);setNow(Date.now());if(!active)return;const timer=setInterval(()=>setNow(Date.now()),1000);return()=>clearInterval(timer);},[active]);
  // Finished runs read their summary once visible, so the heading can show the elapsed time.
  useEffect(()=>{
    if(active||!source||typeof IntersectionObserver==='undefined'||!root.current)return;
    const observer=new IntersectionObserver(entries=>{if(entries.some(entry=>entry.isIntersecting)){observer.disconnect();reader.current?.read();}},{rootMargin:'200px'});
    observer.observe(root.current);return()=>observer.disconnect();
  },[source,active]);
  const rows=(saved.denied?[]:toolRows(saved.events,state?.tools)).map(tool=>!active&&running(tool.status)?{...tool,status:'unconfirmed'}:tool),known=!!state||saved.known;
  if(!rows.length&&!source&&!active)return null;
  const routes=saved.denied?[]:modelRouteRows(saved.models,saved.phase);
  const steps=processSteps(routes,rows),groupSummary=processSummary(steps);
  const recorded=processDuration(saved.startedAt,active?'':saved.endedAt,now);
  const heading=processHeading(phase,active,recorded??(active?now-mountedAt.current:null));
  function toggle(){const value=!open;setOpen(value);if(value&&source&&!saved.denied&&(!saved.known||!saved.complete||saved.phase==='RUNNING'))reader.current?.read();}
  return <section ref={root} className={`reply-process execution-timeline ${open?'is-open':''} ${active?'is-active':''}`}>
    <button type="button" className="reply-process-heading" aria-expanded={open} aria-controls={bodyId} onClick={toggle}>
      <span className="reply-process-title">{heading}</span>
      {active&&<LoaderCircle size={14} className="reply-process-spin" aria-hidden="true"/>}
      <ChevronDown size={14} className="reply-process-chevron" aria-hidden="true"/>
      {executionClockStatus==='UNRESOLVED'&&<small title={executionClockHint(executionClockStatus,executionSourceWallTimes)}>历史关联时区未确认</small>}
    </button>
    <div id={bodyId} className="reply-process-body" hidden={!open}>
      {steps.length>0&&<details className="reply-process-group" open>
        <summary><ChevronDown size={13} className="reply-process-chevron" aria-hidden="true"/><span>{groupSummary}</span></summary>
        <ol className="reply-process-steps">{steps.map(step=><li key={step.key}><ProcessStep step={step}/></li>)}</ol>
      </details>}
      {!steps.length&&!saved.error&&<p className="tool-execution-notice">{!known||active?'等待执行记录':'本轮未记录模型或工具调用'}</p>}
      {saved.known&&!saved.complete&&!saved.error&&<button type="button" className="tool-execution-reload" onClick={()=>reader.current?.read()}>继续读取记录</button>}
      {saved.truncated&&<p className="tool-execution-notice">当前仅展示近期记录</p>}
      {saved.error&&<p className="tool-execution-notice" role="status">{saved.error}{!saved.denied&&<button type="button" className="tool-execution-reload" onClick={()=>reader.current?.read()}>重新读取</button>}</p>}
    </div>
  </section>;
}
