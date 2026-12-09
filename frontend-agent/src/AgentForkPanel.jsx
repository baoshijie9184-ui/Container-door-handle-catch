import React,{useId,useMemo,useRef,useState} from 'react';
import {Copy,ArrowLeft,Search} from 'lucide-react';
import {forkCandidates,filterForkCandidates,forkLineage} from '../../frontend/src/utils/forkPresentation';
import '../../frontend/src/assets/agent-fork-panel.css';
export default function AgentForkPanel({sessionId,messages=[],lineage,known,loading,readError,busy,onFork,onSource}){
 const [query,setQuery]=useState(''),[selected,setSelected]=useState(null),queryId=useId();
 const root=useRef(null);
 function clearSelection(id){setSelected(null);root.current?.querySelector(`[data-fork-select="${id}"]`)?.focus({preventScroll:true})}
 const candidates=useMemo(()=>forkCandidates(messages),[messages]),visible=filterForkCandidates(candidates,query),source=forkLineage(lineage);
 const selectedReply=selected && selected.sessionId===sessionId?candidates.find(reply=>reply.id===selected.id && reply.signature===selected.signature):null;
 const ready=!busy && known && !loading && !readError;
 return <section ref={root} className="wb-fork-panel" aria-label="会话分支与回复切点">
  {source&&<section className="wb-fork-source" aria-label="本会话的来源"><strong>分支来源</strong><code>{source.id}</code><p>{source.cutoff?'来源回复 #'+source.cutoff:'来源切点未记录'}</p><button type="button" disabled={busy} onClick={()=>onSource?.(source.id)}><ArrowLeft size={14} aria-hidden="true"/>返回来源会话</button></section>}
  <label className="wb-fork-query" htmlFor={queryId}>查找已保存回复<input id={queryId} type="search" value={query} placeholder="回复内容或消息编号" onChange={event=>setQuery(event.target.value)}/></label>
  <p className="wb-fork-count" role="status">显示 {visible.length} / {candidates.length} 个切点</p>
  {(!known||loading||readError)&&<p className="wb-note" role={readError?'alert':'status'}>{readError?'工作台未能核对当前状态，请刷新后再创建分支。':loading?'正在读取工作台，暂不可创建分支。':'工作台尚未完成读取。'}</p>}
  {!visible.length&&<div className="wb-fork-empty">{query.trim()?<Search size={23} aria-hidden="true"/>:<Copy size={23} aria-hidden="true"/>}<strong>{query.trim()?'没有匹配的已加载回复':'暂无可列出的已保存回复'}</strong>{query.trim()&&<button type="button" onClick={()=>setQuery('')}>清空查找条件</button>}</div>}
  {visible.map(reply=><section key={reply.id} className={'wb-fork-reply'+(selected?.id===reply.id?' is-selected':'')}>
   <header><strong>回复 #{reply.id}</strong><span>{reply.time?reply.time:'回复时间未记录'}</span></header><p>{reply.excerpt||'暂无纯文本摘录'}</p>
   {reply.preview&&<details><summary>展开回复片段</summary><pre tabIndex={0} aria-label="回复纯文本片段">{reply.preview}</pre></details>}
   <button type="button" data-fork-select={reply.id} disabled={!ready} aria-pressed={selected?.id===reply.id} aria-expanded={selected?.id===reply.id} aria-controls={queryId+'-confirm-'+reply.id} onClick={()=>setSelected({sessionId,id:reply.id,signature:reply.signature})}><Copy size={14} aria-hidden="true"/>{selected?.id===reply.id?'已选此回复':'选择此回复创建分支'}</button>
   {selected?.id===reply.id && selected.sessionId===sessionId&&<section id={queryId+'-confirm-'+reply.id} className="wb-fork-confirm" aria-label="核对分支切点"><strong>所选切点：回复 #{selected.id}</strong>{!selectedReply&&<p role="alert">此回复资料已变化，请重新选择后再创建。</p>}<div><button type="button" className="wb-button-primary" disabled={!ready||!selectedReply} onClick={()=>{if(ready&&selectedReply)onFork?.(selectedReply.id)}}>{busy?'正在等待工作台操作':'创建并打开分支'}</button><button type="button" disabled={busy} onClick={()=>clearSelection(reply.id)}>取消选择</button></div></section>}
  </section>)}
  {selected && selected.sessionId===sessionId && !visible.some(reply=>reply.id===selected.id)&&<p className="wb-note" role="status">所选回复不在当前可见范围，请重新选择可见回复后创建分支。</p>}
 </section>;
}
