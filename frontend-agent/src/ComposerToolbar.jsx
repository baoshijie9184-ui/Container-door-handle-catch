import React,{forwardRef,useEffect,useId,useImperativeHandle,useRef,useState} from 'react';
import {Lock,Square,ArrowUp,WifiOff,TriangleAlert,Minimize2,Paperclip,FileText,X} from 'lucide-react';
import {APPROVAL_MODES,approvalModeDetails,ComposerResources,modelLabel,selectedModelMissing} from '../../frontend/src/utils/composerResources.js';
import {composerAttachment,composerDefaultModel,composerModelTitle} from '../../frontend/src/utils/composerPresentation';
import {computeContextUsage} from '../../frontend/src/utils/contextUsage.js';
import {canGuide,isRunBlockingComposer} from '../../frontend/src/utils/conversationControl.js';
import '../../frontend/src/assets/composer-presentation.css';

function ContextRing({ratio,tone}){
 const r=6.5,c=2*Math.PI*r,offset=c*(1-Math.max(0,Math.min(1,ratio)));
 return <svg className={`composer-context-ring is-${tone}`} width="16" height="16" viewBox="0 0 18 18" aria-hidden="true">
  <circle className="composer-context-track" cx="9" cy="9" r={r} fill="none" strokeWidth="2.2"/>
  <circle className="composer-context-fill" cx="9" cy="9" r={r} fill="none" strokeWidth="2.2" strokeDasharray={c} strokeDashoffset={offset} strokeLinecap="round" transform="rotate(-90 9 9)"/>
 </svg>;
}

export const ComposerToolbar=forwardRef(function Toolbar({sessionId,base,locked,run,streaming=false,draft='',messages=[],workbenchItems=[],onDraft,onSend,onStop,onModelState,disabled},ref){
 const [state,setState]=useState({ready:false,filesEnabled:false,files:[],models:[],modelId:'',busy:false,error:''});
 const client=useRef(null);
 const fileInputRef=useRef(null);
 const [browserOffline,setBrowserOffline]=useState(()=>navigator.onLine===false);
 useEffect(()=>{const update=()=>setBrowserOffline(navigator.onLine===false);window.addEventListener('online',update);window.addEventListener('offline',update);return()=>{window.removeEventListener('online',update);window.removeEventListener('offline',update)}},[]);
 if(!client.current)client.current=new ComposerResources({base,onState:setState,onDraft:value=>onDraft?.(value)});
 useEffect(()=>{client.current.open(sessionId);return()=>client.current.close()},[sessionId]);
 useEffect(()=>{client.current.draft(draft)},[draft]);
 useEffect(()=>{onModelState?.({ready:Boolean(state.ready),busy:Boolean(state.busy),modelId:state.modelId||'',models:state.models||[]});},[state.ready,state.busy,state.modelId,state.models]);
 useImperativeHandle(ref,()=>({
  content:text=>client.current.content(text),
  clear:()=>client.current.clear(),
  selectModel:modelId=>client.current.select(modelId),
  busy:()=>client.current.state.busy||client.current.state.approvalMode.unverified
 }));
 const approvalMode=state.approvalMode;
 const approvalModeHintId=useId();
 const showApprovalMode=sessionId&&approvalMode&&!approvalMode.unavailable;
 const approvalModeHint=approvalMode?.error||approvalMode?.notice||
   (approvalMode?.ready?approvalModeDetails(approvalMode.mode).description:'正在读取当前会话的审批模式。');
 const blocksSend=state.busy||approvalMode?.unverified;
 const runLocked=Boolean(locked||streaming||isRunBlockingComposer(run));
 const hasContent=Boolean(draft.trim()||(state.files&&state.files.length>0));
 const contextUsage=computeContextUsage({workbenchItems,messages});

 async function handleFileChange(event){
  const list=Array.from(event.target.files||[]);
  event.target.value='';
  if(!list.length)return;
  try{await client.current.upload(list)}catch{/* Error published to state.error */}
 }

 return <div className="composer-resources">
  {state.files&&state.files.length>0&&<div className="composer-attachments" role="list" aria-label="已上传附件">
   {state.files.map(file=>{
    const info=composerAttachment(file);
    const displayName=file.name||info.label||'已上传文件';
    return <div key={file.id} className="composer-attachment" role="listitem">
     <span className="composer-file-icon" aria-hidden="true"><FileText size={15}/></span>
     <span className="composer-file-copy"><strong title={displayName}>{displayName}</strong><small>{info.size}</small></span>
     <button type="button" aria-label={`移除附件 ${displayName}`} title="移除附件" disabled={state.busy||runLocked||disabled} onClick={()=>client.current.remove(file.id)}><X size={14} aria-hidden="true"/></button>
    </div>;
   })}
  </div>}
  {canGuide(run)&&draft.trim()&&<div className="composer-guidance composer-guidance-floating"><button type="button" disabled={disabled||blocksSend||!draft.trim()} title="把补充要求发给当前 Agent" onClick={()=>onSend(draft,run.runId)}>引导当前任务</button></div>}
  <div className="composer-resource-toolbar">
   <div className="composer-tools-left">
    <input ref={fileInputRef} type="file" multiple className="composer-a11y-only" tabIndex={-1} aria-hidden="true" onChange={handleFileChange}/>
    <button type="button" className="composer-icon-btn composer-upload-btn" disabled={!sessionId||!state.filesEnabled||state.busy||runLocked||disabled} title={state.filesEnabled?'上传文件（最多 8 个，单个 ≤ 25 MB）':'当前会话暂未开启文件上传'} aria-label="上传文件" onClick={()=>fileInputRef.current?.click()}>
     <Paperclip size={16} aria-hidden="true"/>
    </button>
    <div className="composer-preferences" data-locked={runLocked?'true':undefined} role="group" aria-label="模型与审批">
     <select className="composer-model" aria-label="使用模型" title={runLocked?'智能体正在调用中，当前不可修改模型':composerModelTitle(state,locked,disabled)} value={state.modelId} disabled={!state.ready||state.busy||runLocked||disabled} onChange={event=>{if(runLocked)return;client.current.select(event.target.value).catch(()=>{})}}><option value="">{composerDefaultModel(state)}</option>{selectedModelMissing(state)&&<option value={state.modelId} disabled>{state.modelId}（已不可用）</option>}{state.models.map(model=><option key={model.id} value={model.id}>{modelLabel(model)}</option>)}</select>
     {showApprovalMode&&<div className="composer-approval-mode">
       <Lock size={13} aria-hidden="true" />
       <select aria-label="审批模式" aria-describedby={approvalModeHintId} title={runLocked?'智能体正在调用中，当前不可修改审批权限':approvalModeHint}
         value={approvalMode.ready?approvalMode.mode:''}
         disabled={!approvalMode.ready||approvalMode.loading||state.busy||runLocked||disabled}
         onChange={event=>{if(runLocked)return;client.current.selectApprovalMode(event.target.value).catch(()=>{})}}>
         {!approvalMode.ready&&<option value="">{approvalMode.loading?'读取审批模式…':'审批模式未核对'}</option>}
         {APPROVAL_MODES.map(option=><option key={option.value} value={option.value}>{option.label}</option>)}
       </select>
      </div>}
    </div>
   </div>
   <div className="composer-tools-right">
    {sessionId&&<span className={`composer-context-meter is-${contextUsage.tone}`} title={contextUsage.tooltip} aria-label={contextUsage.tooltip}>
     <ContextRing ratio={contextUsage.ratio} tone={contextUsage.tone}/>
     <span className="composer-context-pct">{contextUsage.percentLabel}</span>
    </span>}
    {sessionId&&<button type="button" className="composer-compact-btn" disabled={disabled||blocksSend||runLocked} title="压缩当前会话上下文，精简历史对话 (/compact)" onClick={()=>onSend('/compact')}><Minimize2 size={13} aria-hidden="true"/><span>压缩</span></button>}
    {state.busy&&<span className="composer-upload-status" role="status">处理中</span>}
    {streaming||run?.local&&run.runId&&!hasContent?<button type="button" className="gpt-stop" aria-label="停止任务" title="停止当前任务" onClick={onStop}><Square size={14} fill="currentColor" aria-hidden="true"/></button>:<button type="button" className="gpt-send" aria-label="发送消息" title="发送消息" disabled={disabled||blocksSend||!hasContent} onClick={()=>onSend(draft)}><ArrowUp size={17} aria-hidden="true"/></button>}
   </div>
  </div>
  {state.error&&<p className="control-error" role="alert">{state.error}</p>}
  {(selectedModelMissing(state)||state.modelNotice||state.modelError)&&<div className="model-selection-feedback"><span role="status">{selectedModelMissing(state)?'原选模型已不在可用目录，请选择其他模型':state.modelNotice||''}</span>{state.modelError&&<button type="button" disabled={state.busy||disabled} onClick={()=>client.current.refreshModels()}>重新读取</button>}</div>}
  {showApprovalMode&&<div className={'model-selection-feedback composer-approval-feedback'+(!approvalMode.error&&!approvalMode.notice?' composer-a11y-only':'')}>
    <span id={approvalModeHintId} role="status">{approvalModeHint}</span>
    {approvalMode.error&&<button type="button" disabled={state.busy||approvalMode.loading} onClick={()=>client.current.refreshApprovalMode()}>重新读取审批模式</button>}
  </div>}
  {state.draftWarning&&<p className="command-hint" role="status">{state.draftWarning}</p>}
  {state.storageWarning&&<p className="composer-state-note" data-tone="warning" role="status"><TriangleAlert size={14} aria-hidden="true"/>{state.storageWarning}</p>}
  {browserOffline&&<p className="composer-state-note" data-tone="warning" role="status"><WifiOff size={14} aria-hidden="true"/>浏览器报告网络离线，当前输入保留；恢复连接后请手动发送，不会自动重发。</p>}
 </div>
});
