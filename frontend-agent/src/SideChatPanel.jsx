import React,{useEffect,useRef,useState} from 'react';
import {ArrowLeft,MessageCircle,Plus,Send,Square} from 'lucide-react';
import {accountFetch as fetch} from '../../frontend/src/utils/accountFetch';
import {forkCandidates} from '../../frontend/src/utils/forkPresentation';
import AgentMarkdown from './AgentMarkdown';
import {readAnswer} from './aguiClient';
import {readSession,sessionItems} from './sessionClient';
import {sideChats,latestForkPoint,relativeTime,deriveSideChatTitle} from './sidePanel';

const plainCards=()=>undefined;

function SideChatThread({chat,sessionsBase,api,agentId,onBack,onChanged}){
  const [messages,setMessages]=useState([]),[loading,setLoading]=useState(true),[error,setError]=useState('');
  const [draft,setDraft]=useState(''),[streaming,setStreaming]=useState(false),[live,setLive]=useState('');
  const [localTitle,setLocalTitle]=useState('');
  const abort=useRef(null),list=useRef(null),alive=useRef(true);
  const displayTitle=localTitle||(chat.title&&chat.title!=='新对话'?chat.title:'')||'侧边聊天';
  async function load({preserveError=false}={}){
    try{const session=await readSession(await fetch(sessionsBase+'/'+encodeURIComponent(chat.sessionId),{credentials:'include',cache:'no-store'}));if(alive.current){setMessages(sessionItems(session.messages,plainCards));if(!preserveError)setError('')}}
    catch(cause){if(alive.current&&!preserveError)setError(cause.message)}
    finally{if(alive.current)setLoading(false)}
  }
  useEffect(()=>{alive.current=true;setLoading(true);setMessages([]);setLocalTitle('');load();return()=>{alive.current=false;abort.current?.abort()}},[chat.sessionId]);
  useEffect(()=>{if(list.current)list.current.scrollTop=list.current.scrollHeight},[messages,live]);
  async function send(event){
    event?.preventDefault();
    const text=draft.trim();if(!text||streaming||!agentId)return;
    if(text.length>4000){setError(`侧边聊天单条消息不能超过 4000 字符（当前 ${text.length} 字符），请精简后再发送。`);return;}
    const controller=new AbortController();abort.current=controller;
    const needsAutoTitle=!localTitle&&(!chat.title||chat.title==='新对话');
    let failed=false;
    setStreaming(true);setLive('');setError('');setDraft('');
    setMessages(old=>[...old,{key:'side-user-'+Date.now(),role:'user',text}]);
    try{
      if(needsAutoTitle){
        const nextTitle=deriveSideChatTitle(text);
        if(nextTitle){
          setLocalTitle(nextTitle);
          fetch(sessionsBase+'/'+encodeURIComponent(chat.sessionId)+'/title',{method:'PUT',credentials:'include',headers:{'Content-Type':'application/json'},body:JSON.stringify({title:nextTitle})}).catch(()=>{});
        }
      }
      const response=await fetch(api,{method:'POST',credentials:'include',signal:controller.signal,headers:{'Content-Type':'application/json',Accept:'text/event-stream','X-Agent-Id':agentId},
        body:JSON.stringify({threadId:chat.sessionId,runId:crypto.randomUUID(),messages:[{id:crypto.randomUUID(),role:'user',content:text}]})});
      await readAnswer(response,content=>{if(alive.current)setLive(content)},()=>{},{signal:controller.signal});
    }catch(cause){failed=true;if(alive.current){setError(controller.signal.aborted?'已停止接收，已完成的工具操作不会回滚。':cause.message||'侧边聊天发送失败，请稍后重试');setDraft(current=>current||text)}}
    finally{abort.current=null;if(alive.current){setStreaming(false);setLive('');await load({preserveError:failed});onChanged?.()}}
  }
  return <section className="sp-thread" aria-label={'侧边聊天：'+displayTitle}>
    <header className="sp-thread-head">
      <button type="button" aria-label="返回侧边聊天列表" title="返回列表" onClick={onBack}><ArrowLeft size={16} aria-hidden="true"/></button>
      <strong title={displayTitle}>{displayTitle}</strong>
    </header>
    <p className="sp-note">继承主对话截至回复 #{chat.forkMessageId||'—'} 的内容；这里的提问不会写入主对话。</p>
    <div ref={list} className="sp-messages" tabIndex={0} role="region" aria-label="侧边聊天消息">
      {loading?<p className="sp-muted" role="status">正在读取…</p>:messages.map(item=><div key={item.key} className={'sp-msg sp-msg-'+item.role}>
        {item.role==='assistant'?<AgentMarkdown text={item.text||item.content||''}/>:<p>{item.text||item.content}</p>}
      </div>)}
      {streaming&&<div className="sp-msg sp-msg-assistant" aria-live="polite">{live?<AgentMarkdown text={live}/>:<p className="sp-muted">正在思考…</p>}</div>}
    </div>
    {error&&<p className="sp-error" role="alert">{error}</p>}
    <form className="sp-composer" onSubmit={send}>
      <textarea value={draft} rows={2} maxLength={4000} placeholder={agentId?'在侧边提问，不打断主对话':'正在读取能力目录…'} disabled={!agentId} aria-label="侧边聊天输入"
        onChange={event=>setDraft(event.target.value)} onKeyDown={event=>{if(event.key==='Enter'&&!event.shiftKey&&!event.nativeEvent.isComposing){event.preventDefault();send()}}}/>
      {streaming?<button type="button" className="sp-send" aria-label="停止接收" title="停止接收" onClick={()=>abort.current?.abort()}><Square size={14} aria-hidden="true"/></button>
        :<button type="submit" className="sp-send" aria-label="发送" title="发送（Enter）" disabled={!draft.trim()||!agentId}><Send size={14} aria-hidden="true"/></button>}
    </form>
  </section>;
}

export function SideChatPanel({sessionId,sessions=[],messages=[],workbench,sessionsBase,api,agentId,mainBusy,openChatId='',onOpenChatChange,onChanged}){
  const [internalOpenId,setInternalOpenId]=useState(''),[creating,setCreating]=useState(false),[error,setError]=useState('');
  const openId=openChatId||internalOpenId;
  const setOpenId=value=>{setInternalOpenId(value);onOpenChatChange?.(value)};
  const now=Date.now();
  useEffect(()=>{setInternalOpenId('');setError('')},[sessionId]);
  const chats=sideChats(sessions,sessionId);
  const opened=chats.find(chat=>chat.sessionId===openId)||(openId?{sessionId:openId,title:'侧边聊天'}:null);
  if(opened)return <SideChatThread key={opened.sessionId} chat={opened} sessionsBase={sessionsBase} api={api} agentId={agentId} onBack={()=>setOpenId('')} onChanged={onChanged}/>;
  const {client,state}=workbench;
  const forksReady=state.sessionId===sessionId&&state.enabled&&state.capabilities?.forks!==false&&state.loaded;
  const cutoff=latestForkPoint(forkCandidates(messages));
  const disabledReason=!sessionId?'请先打开一个对话':!forksReady?'工作台尚未就绪，暂不能创建侧边聊天':!cutoff?'主对话还没有已保存的回复，等回复结束后再创建':mainBusy?'主对话正在处理，结束后再创建':'';
  async function create(){
    if(disabledReason||creating)return;
    setCreating(true);setError('');
    try{const result=await client.fork(cutoff);if(result?.sessionId){await onChanged?.();setOpenId(result.sessionId)}}
    catch(cause){setError(cause.message||'侧边聊天尚未创建，请刷新核对')}
    finally{setCreating(false)}
  }
  return <section className="sp-chats" aria-label="侧边聊天">
    <p className="sp-note">从主对话最近一条已保存的回复分出，在这里追问细节或尝试其他思路，不影响主对话。</p>
    <button type="button" className="sp-new-chat" disabled={!!disabledReason||creating} title={disabledReason||'新建侧边聊天'} onClick={create}><Plus size={15} aria-hidden="true"/>{creating?'正在创建…':'新建侧边聊天'}</button>
    {disabledReason&&<p className="sp-muted">{disabledReason}</p>}
    {error&&<p className="sp-error" role="alert">{error}</p>}
    <h3 className="sp-group">侧边聊天 · {chats.length}</h3>
    {chats.length?<ul className="sp-list">{chats.map(chat=>{
      const label=(chat.title&&chat.title!=='新对话'?chat.title:'')||(chat.lastMessage?deriveSideChatTitle(chat.lastMessage):'')||'侧边聊天';
      return <li key={chat.sessionId}>
        <button type="button" className="sp-chat-row" onClick={()=>setOpenId(chat.sessionId)}>
          <MessageCircle size={16} aria-hidden="true"/>
          <span className="sp-agent-name">{label}</span>
          <time className="sp-time">{relativeTime(chat.updatedAt,now)}</time>
        </button>
      </li>;
    })}</ul>:<p className="sp-muted">还没有侧边聊天</p>}
  </section>;
}
