import React,{useEffect,useMemo,useRef,useState} from 'react';
import {Clock,GitBranch,ListOrdered,Search,Wrench} from 'lucide-react';
import {ToolExecutionReader} from '../../frontend/src/utils/toolExecution';
import {buildTrajectory,filterTrajectory,trajectoryRunIds,trajectoryTypeLabel as typeLabel,trajectoryDuration as duration} from '../../frontend/src/utils/sessionTrajectory';
import '../../frontend/src/assets/session-trajectory.css';

const options=[{key:'duration',label:'时长',Icon:Clock},{key:'turns',label:'轮次',Icon:ListOrdered},{key:'calls',label:'调用',Icon:Wrench},{key:'subCalls',label:'子调用',Icon:GitBranch}];
const lanes=[{key:'input',label:'输入'},{key:'model',label:'模型'},{key:'tool',label:'工具'}];
const toMessage=item=>({id:item.key,role:item.role,content:typeof item.text==='string'?item.text:typeof item.content==='string'?item.content:'',runId:item.runId||item.controlRun?.runId||'',streaming:!!item.loading});

export function SessionTrajectory({sessionId,items=[]}) {
  const messages=useMemo(()=>items.filter(item=>item.role==='user'||item.role==='assistant').map(toMessage),[items]);
  const [runs,setRuns]=useState({}),[loading,setLoading]=useState(false),[failed,setFailed]=useState(0);
  const [view,setView]=useState({duration:true,turns:false,calls:true,subCalls:true}),[keyword,setKeyword]=useState('');
  const [expanded,setExpanded]=useState(()=>new Set()),[focused,setFocused]=useState('');
  const version=useRef(0),known=useRef({}),listRef=useRef(null);
  const runKey=trajectoryRunIds(messages).join(',')+':'+messages.some(m=>m.streaming);

  async function loadRuns(force=false){
    const current=++version.current,ids=trajectoryRunIds(messages).filter(id=>force||!known.current[id]?.known||!known.current[id]?.complete||known.current[id]?.phase==='RUNNING');
    if(!ids.length){setLoading(false);return;}
    setLoading(true);const queue=[...ids];
    const worker=async()=>{while(queue.length&&current===version.current){const id=queue.shift(),reader=new ToolExecutionReader({onChange:state=>{if(current!==version.current)return;known.current={...known.current,[id]:state};setRuns(known.current);}});reader.open(sessionId,id,false);try{await reader.read();}finally{reader.close();}}};
    await Promise.all([worker(),worker(),worker(),worker()]);
    if(current!==version.current)return;
    setLoading(false);setFailed(ids.filter(id=>known.current[id]?.error&&!known.current[id]?.denied).length);
  }
  useEffect(()=>{version.current++;known.current={};setRuns({});setExpanded(new Set());setFocused('');},[sessionId]);
  useEffect(()=>{loadRuns();},[sessionId,runKey]);

  const rows=useMemo(()=>buildTrajectory(messages,runs),[messages,runs]);
  const visible=useMemo(()=>filterTrajectory(rows,{calls:view.calls,subCalls:view.subCalls,keyword}),[rows,view,keyword]);
  const blocks=useMemo(()=>{const total=Math.max(visible.length,1),width=Math.max(100/total*.82,.35),result={input:[],model:[],tool:[]};
    visible.forEach((row,index)=>{const lane=row.lane==='context'?'model':row.lane;result[lane]?.push({key:row.key,type:row.type,status:row.status,left:index/total*100,width,title:typeLabel[row.type]+' · '+row.text.slice(0,80)});});return result;},[visible]);
  function toggle(key){setExpanded(old=>{const next=new Set(old);next.has(key)?next.delete(key):next.add(key);return next;});setFocused(key);}
  function locate(key){setFocused(key);requestAnimationFrame(()=>listRef.current?.querySelector('#'+CSS.escape('trajectory-'+key))?.scrollIntoView({block:'center',behavior:window.matchMedia('(prefers-reduced-motion: reduce)').matches?'auto':'smooth'}));}

  return <section className="session-trajectory" aria-label="会话轨迹">
    <div className="trajectory-toolbar">
      {options.map(({key,label,Icon})=><label key={key} className="trajectory-toggle"><input type="checkbox" checked={view[key]} onChange={event=>setView(old=>({...old,[key]:event.target.checked}))}/><Icon size={14} aria-hidden="true"/>{label}</label>)}
      <span className="trajectory-count">{visible.length} / {rows.length} 步</span>
      <label className="trajectory-search"><Search size={14} aria-hidden="true"/><input type="search" value={keyword} onChange={event=>setKeyword(event.target.value)} placeholder="搜索" aria-label="搜索轨迹"/></label>
    </div>
    {rows.length>0&&<div className="trajectory-map" role="group" aria-label="轨迹概览，点击色块定位">
      {lanes.map(lane=><div key={lane.key} className="trajectory-lane"><span className="trajectory-lane-name">{lane.label}</span><div className="trajectory-lane-track">
        {blocks[lane.key].map(block=><button key={block.key} type="button" className={`trajectory-block ${block.key===focused?'is-current':''}`} data-type={block.type} data-status={block.status} style={{left:block.left+'%',width:block.width+'%'}} title={block.title} aria-label={block.title} onClick={()=>locate(block.key)}/>)}
      </div></div>)}
    </div>}
    <div ref={listRef} className="trajectory-list" tabIndex={0} role="list" aria-label="轨迹步骤">
      {loading&&!rows.length?<p className="trajectory-empty">正在读取轨迹…</p>:!rows.length?<p className="trajectory-empty">本会话暂无轨迹</p>:null}
      {visible.map((row,index)=><React.Fragment key={row.key}>
        {view.turns&&(index===0||visible[index-1].turn!==row.turn)&&<div className="trajectory-turn" role="presentation">第 {row.turn||1} 轮</div>}
        <div id={'trajectory-'+row.key} className={`trajectory-row ${expanded.has(row.key)?'is-open':''} ${row.key===focused?'is-current':''} ${row.sub?'is-sub':''}`} role="listitem" data-type={row.type} data-status={row.status}>
          <button type="button" className="trajectory-row-main" aria-expanded={expanded.has(row.key)} onClick={()=>toggle(row.key)}>
            <span className="trajectory-badge">{typeLabel[row.type]}</span>
            {row.type==='tool'?<span className="trajectory-text is-mono"><strong className="trajectory-tool-name">{row.toolName}</strong><span className="trajectory-tool-args">{' '+(expanded.has(row.key)?row.callArgs:row.callArgsShort)}</span><span className="trajectory-tool-arrow" aria-hidden="true"> → </span><span className={`trajectory-tool-outcome ${row.outcomeError?'is-error':''}`}>{row.outcomeText}</span></span>
              :<span className={`trajectory-text ${row.mono?'is-mono':''} ${row.muted?'is-muted':''}`}>{row.text}</span>}
            {row.status==='failed'&&row.type!=='tool'&&<span className="trajectory-flag">失败</span>}
            {view.duration&&duration(row)&&<span className="trajectory-time">{duration(row)}</span>}
          </button>
        </div>
      </React.Fragment>)}
      {failed>0&&<p className="trajectory-empty">{failed} 轮执行记录未读取<button type="button" onClick={()=>loadRuns(true)}>重新读取</button></p>}
    </div>
  </section>;
}
