import { beijingDateTime as formatClock, subscribeClock } from '../../frontend/src/utils/beijingTime';
import '../../frontend/src/assets/beijing-clock.css';
import { AccountBoundary } from './AccountBoundary';
import { accountFetch as fetch } from '../../frontend/src/utils/accountFetch';
import {SYSTEM_NAME,SYSTEM_SHORT_NAME} from '../../frontend/src/utils/systemBrand';
import React, { useEffect, useRef, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { Button, Dropdown, Layout, message,Skeleton } from 'antd';
import ConfigProvider from '@agentscope-ai/design/lib/components/commonComponents/ConfigProvider';
import { PlusOutlined } from '@ant-design/icons';
import { PanelLeft, PanelRight, ArrowDown, ScanLine, ClipboardCheck, ChartNoAxesCombined, Compass, BrainCircuit, ArrowLeft, X, ShieldCheck, Blocks, Plug, RefreshCw, List, Cpu, Ellipsis, Bot, MessagesSquare, ListChecks } from 'lucide-react';
import { Bubble } from '@agentscope-ai/chat';
import '../../frontend/src/assets/design-tokens.css';
import '../../frontend/src/assets/status-badge.css';
import './styles.css';
import '../../frontend/src/assets/agent-appearance.css';
import '../../frontend/src/assets/agent-unified.css';
import { readAnswer,initialRunState } from './aguiClient';
import {applyA2uiMessage} from './a2uiState';
import {framePublisher} from './framePublisher';
import {WorkbenchMessage} from './WorkbenchMessage';
import {SessionTrajectory} from './SessionTrajectory';
import './workbench-ui.css';
import { AgentResultCards } from './AgentResultCards';
import { validCardReference } from '../../frontend/src/utils/agentCards';
import { isRunBlockingComposer } from '../../frontend/src/utils/conversationControl.js';
import { AgentMessageInput } from './AgentMessageInput';
import { readSession, sessionItems } from './sessionClient';
import { ConversationControls } from './ConversationControls';
import {ComposerToolbar} from './ComposerToolbar';
import {splitFileReferences} from '../../frontend/src/utils/chatFileReferences';
import { AgentWorkbenchPanel } from './AgentWorkbenchPanel';
import { useWorkbench } from './useWorkbench';
import { SubAgentsPanel } from './SubAgentsPanel';
import { SideChatPanel } from './SideChatPanel';
import { subAgentGroups, primarySessions, SIDE_PANEL_MIN_WIDTH, SIDE_PANEL_DEFAULT_WIDTH, maxSidePanelWidth, clampSidePanelWidth } from './sidePanel';
import './side-panel.css';
import { AgentActionList } from './AgentActionList';
import { skillInstallNavigation } from '../../frontend/src/utils/skillInstallNavigation';
import { SessionHistory } from './SessionHistory';
import AgentModelOverview from './AgentModelOverview';
import {readAgentRoleCatalog,readAgentModelCatalog} from '../../frontend/src/utils/agentCatalogPresentation';
import { AgentErrorBoundary } from './AgentErrorBoundary';
import {useReadableMessageRegions} from './useReadableMessageRegions';
import {observeTranscriptLayout} from '../../frontend/src/utils/transcriptLayout';
import {hasForegroundDialog,keepTabInWorkspace} from '../../frontend/src/utils/workspaceFocus';
import {isFolderDetectionSession,hasWorkbenchAttention} from '../../frontend/src/utils/workbenchPresentation';
import {useReducedMotion} from './useReducedMotion';

const API = import.meta.env.VITE_AGENT_API_URL || '/agui/run';
const LOGIN = new URL(import.meta.env.VITE_BUSINESS_LOGIN_URL || '/#/login', window.location.href).toString();
const ACTIONS = LOGIN.replace(/#.*$/, '') + '#/agent/actions';
const MEMORIES = LOGIN.replace(/#.*$/, '') + '#/agent/memory';
const PLUGINS = LOGIN.replace(/#.*$/, '') + '#/agent/plugins';
const SKILLS = LOGIN.replace(/#.*$/, '') + '#/agent/skills';
const MCP = LOGIN.replace(/#.*$/, '') + '#/agent/mcp';
const MARKETS = LOGIN.replace(/#.*$/, '') + '#/agent/markets';
const MODEL_QUOTAS=LOGIN.replace(/#.*$/,'')+'#/agent/model-quotas';
const MODEL_CONFIG=LOGIN.replace(/#.*$/,'')+'#/agent/model-config';
const BUSINESS = LOGIN.replace(/#.*$/, '') + '#/home';
const TRACE = LOGIN.replace(/#.*$/, '') + '#/agent/trace';
const REPORTS = LOGIN.replace(/#.*$/, '') + '#/quality/reports';
const OPERATIONS_AUDIT = LOGIN.replace(/#.*$/, '') + '#/operations/audit';
const COMMANDS = new URL('/api/agent/commands', new URL(API, window.location.href)).toString();
const SESSIONS = new URL('/api/chat-assistant/sessions',new URL(API,window.location.href)).toString();
const CONVERSATION_CONTROLS = new URL('/api/agent/conversations',new URL(API,window.location.href)).toString();
const BusinessCardBubble = ({ data }) => <AgentResultCards {...data} />;
const WorkbenchMessageBubble = ({ data }) => <WorkbenchMessage {...data} />;
const SkillInstallLinkBubble=({data})=><p style={{whiteSpace:'pre-wrap'}}>{data.before}<a href={data.href}>{data.label}</a>{data.after}</p>;

function BeijingClock() {
  const [now, setNow] = useState(() => new Date());
  useEffect(() => subscribeClock(setNow), []);
  return <time className="beijing-clock" dateTime={now.toISOString()}><span>北京时间</span><b>{formatClock(now)}</b></time>;
}

function App() {
  const reducedMotion=useReducedMotion();
  const [items, setItems] = useState([]);
  const [chatView, setChatView] = useState('chat');
  const [controlState,setControlState]=useState({enabled:false,run:null});
  const [composerModelState,setComposerModelState]=useState({ready:false,busy:false,modelId:'',models:[]});
  const controlsRef=useRef(null);
  const resourcesRef=useRef(null);
  const [sidebarOpen, setSidebarOpen] = useState(window.innerWidth > 900);
  const [infoOpen, setInfoOpen] = useState(false);
  const [showModels,setShowModels]=useState(false);
  const [panelTab,setPanelTab]=useState('agents');
  const [activeSideChatId,setActiveSideChatId]=useState('');
  const [viewportWidth,setViewportWidth]=useState(()=>window.innerWidth);
  const LEFT_DEFAULT_WIDTH=296,LEFT_MIN_WIDTH=200,LEFT_MAX_WIDTH=440,LEFT_COLLAPSE_THRESHOLD=128;
  const clampLeftWidth=(val,vw)=>{const max=Math.max(LEFT_MIN_WIDTH,Math.min(LEFT_MAX_WIDTH,Math.floor((vw||1280)-380)));return Math.round(Math.min(max,Math.max(LEFT_MIN_WIDTH,Number.isFinite(val)?val:LEFT_DEFAULT_WIDTH)));};
  const [leftWidth,setLeftWidth]=useState(()=>{
    try{const saved=parseInt(localStorage.getItem('agent_session_sidebar_width')||'',10);return Number.isFinite(saved)?clampLeftWidth(saved,window.innerWidth):LEFT_DEFAULT_WIDTH;}catch{return LEFT_DEFAULT_WIDTH;}
  });
  const [resizingLeft,setResizingLeft]=useState(false);
  const leftResizeRef=useRef(false);
  const [infoWidth,setInfoWidth]=useState(()=>{
    try{const saved=parseInt(localStorage.getItem('agent_side_panel_width')||'',10);return Number.isFinite(saved)?clampSidePanelWidth(saved,window.innerWidth,window.innerWidth>900):SIDE_PANEL_DEFAULT_WIDTH;}catch{return SIDE_PANEL_DEFAULT_WIDTH;}
  });
  const [resizingInfo,setResizingInfo]=useState(false);
  const infoResizeRef=useRef(false);
  useEffect(()=>{
    const onResize=()=>{
      const vw=window.innerWidth;
      setViewportWidth(vw);
      setLeftWidth(w=>clampLeftWidth(w,vw));
      setInfoWidth(w=>clampSidePanelWidth(w,vw,sidebarOpen));
    };
    window.addEventListener('resize',onResize);
    return()=>window.removeEventListener('resize',onResize);
  },[sidebarOpen]);
  const saveLeftWidth=val=>{try{localStorage.setItem('agent_session_sidebar_width',String(val));}catch{}};
  const clampedLeftWidth=clampLeftWidth(leftWidth,viewportWidth);
  const activeLeftWidth=sidebarOpen?clampedLeftWidth:56;
  function startLeftResize(event){
    if(viewportWidth<=900)return;
    event.preventDefault();
    event.currentTarget?.focus({preventScroll:true});
    leftResizeRef.current=true;
    setResizingLeft(true);
    document.body.style.cursor='col-resize';
    document.body.style.userSelect='none';
    let latest=clampedLeftWidth;
    let openState=sidebarOpen;
    const onMove=e=>{
      if(!leftResizeRef.current)return;
      const x=e.touches?e.touches[0].clientX:e.clientX;
      if(x<LEFT_COLLAPSE_THRESHOLD){openState=false;setSidebarOpen(false);return;}
      openState=true;setSidebarOpen(true);
      latest=clampLeftWidth(x,window.innerWidth);
      setLeftWidth(latest);
    };
    const onUp=()=>{
      leftResizeRef.current=false;
      setResizingLeft(false);
      document.body.style.cursor='';
      document.body.style.userSelect='';
      window.removeEventListener('mousemove',onMove);
      window.removeEventListener('mouseup',onUp);
      window.removeEventListener('touchmove',onMove);
      window.removeEventListener('touchend',onUp);
      window.removeEventListener('touchcancel',onUp);
      if(openState)saveLeftWidth(latest);
    };
    window.addEventListener('mousemove',onMove);
    window.addEventListener('mouseup',onUp);
    window.addEventListener('touchmove',onMove,{passive:false});
    window.addEventListener('touchend',onUp);
    window.addEventListener('touchcancel',onUp);
  }
  function resetLeftWidth(){
    if(viewportWidth<=900)return;
    setSidebarOpen(true);
    setLeftWidth(LEFT_DEFAULT_WIDTH);
    saveLeftWidth(LEFT_DEFAULT_WIDTH);
  }
  function handleLeftResizeKeyDown(event){
    if(viewportWidth<=900||event.altKey||event.ctrlKey||event.metaKey)return;
    if(event.key==='Enter'||event.key==='0'){event.preventDefault();resetLeftWidth();return;}
    if(!['ArrowLeft','ArrowRight','Home','End'].includes(event.key))return;
    event.preventDefault();
    const step=event.shiftKey?48:16;
    const max=clampLeftWidth(LEFT_MAX_WIDTH,viewportWidth);
    const next=event.key==='Home'?LEFT_MIN_WIDTH:event.key==='End'?max:clampLeftWidth(clampedLeftWidth+(event.key==='ArrowRight'?step:-step),viewportWidth);
    setSidebarOpen(true);
    setLeftWidth(next);
    saveLeftWidth(next);
  }
  const saveInfoWidth=val=>{try{localStorage.setItem('agent_side_panel_width',String(val));}catch{}};
  const clampedInfoWidth=clampSidePanelWidth(infoWidth,viewportWidth,sidebarOpen);
  const maxInfoWidth=maxSidePanelWidth(viewportWidth,sidebarOpen);
  function startInfoResize(event){
    if(viewportWidth<=900)return;
    event.preventDefault();
    event.currentTarget?.focus({preventScroll:true});
    infoResizeRef.current=true;
    setResizingInfo(true);
    document.body.style.cursor='ew-resize';
    document.body.style.userSelect='none';
    let latest=clampedInfoWidth;
    const onMove=e=>{if(!infoResizeRef.current)return;const x=e.touches?e.touches[0].clientX:e.clientX;latest=clampSidePanelWidth(window.innerWidth-x,window.innerWidth,sidebarOpen);setInfoWidth(latest);};
    const onUp=()=>{infoResizeRef.current=false;setResizingInfo(false);document.body.style.cursor='';document.body.style.userSelect='';window.removeEventListener('mousemove',onMove);window.removeEventListener('mouseup',onUp);window.removeEventListener('touchmove',onMove);window.removeEventListener('touchend',onUp);window.removeEventListener('touchcancel',onUp);saveInfoWidth(latest);};
    window.addEventListener('mousemove',onMove);
    window.addEventListener('mouseup',onUp);
    window.addEventListener('touchmove',onMove,{passive:false});
    window.addEventListener('touchend',onUp);
    window.addEventListener('touchcancel',onUp);
  }
  function handleInfoResizeKeyDown(event){
    if(viewportWidth<=900||event.altKey||event.ctrlKey||event.metaKey)return;
    if(!['ArrowLeft','ArrowRight','Home','End'].includes(event.key))return;
    event.preventDefault();
    const step=event.shiftKey?64:20;
    const next=event.key==='Home'?SIDE_PANEL_MIN_WIDTH:event.key==='End'?maxInfoWidth:clampSidePanelWidth(clampedInfoWidth+(event.key==='ArrowLeft'?step:-step),viewportWidth,sidebarOpen);
    setInfoWidth(next);
    saveInfoWidth(next);
  }
  const attentionPhase=controlState.run?.phase;
  const senderRef = useRef(null);
  const infoToggleRef = useRef(null);
  const infoPanelRef = useRef(null);
  const closeInfoRef = useRef(null);
  const sidebarToggleRef = useRef(null);
  function closeSessionSidebar() {
    setSidebarOpen(false);
    sidebarToggleRef.current?.focus({preventScroll:true});
  }
  function selectHistorySession(id) {
    loadSession(id);
    if (window.innerWidth <= 900) closeSessionSidebar();
    else sidebarToggleRef.current?.focus({preventScroll:true});
  }
  const transcriptRef = useRef(null);
  const followTranscript = useRef(true);
  const [showTranscriptReturn, setShowTranscriptReturn] = useState(false);
  function handleTranscriptScroll(event) {
    const el = event.currentTarget;
    const nearBottom = el.scrollHeight - el.scrollTop - el.clientHeight < 72;
    followTranscript.current = nearBottom;
    setShowTranscriptReturn(!nearBottom);
  }
  function returnToLatest() {
    followTranscript.current = true;
    setShowTranscriptReturn(false);
    if (transcriptRef.current) transcriptRef.current.scrollTop = transcriptRef.current.scrollHeight;
  }
  function handleReturnToLatest() {
    returnToLatest();
    transcriptRef.current?.focus({preventScroll:true});
  }
  useEffect(() => {
    const compact = window.matchMedia('(max-width: 900px)');
    const enterCompactLayout = event => {
      if (event.matches) { setSidebarOpen(false); setInfoOpen(false); setShowModels(false); }
    };
    compact.addEventListener('change', enterCompactLayout);
    return () => compact.removeEventListener('change', enterCompactLayout);
  }, []);
  useEffect(() => {
    if (infoOpen && !hasForegroundDialog(infoPanelRef.current)) closeInfoRef.current?.focus({preventScroll:true});
  }, [infoOpen, showModels]);
  useEffect(() => {
    const dismiss = event => {
      if (!['Escape','Tab'].includes(event.key) || event.defaultPrevented) return;
      if (event.target?.closest?.('[role="menu"], [role="listbox"]') || hasForegroundDialog(infoPanelRef.current, event.target)) return;
      if (event.key === 'Tab') {
        if (infoOpen && window.matchMedia('(max-width: 1100px)').matches) keepTabInWorkspace(event, infoPanelRef.current);
      } else if (infoOpen) {
        closeWorkbench();
      } else if (sidebarOpen && window.innerWidth <= 900) closeSessionSidebar();
    };
    window.addEventListener('keydown', dismiss);
    return () => window.removeEventListener('keydown', dismiss);
  }, [infoOpen, sidebarOpen]);
  useEffect(() => {
    if (followTranscript.current && transcriptRef.current) transcriptRef.current.scrollTop = transcriptRef.current.scrollHeight;
  }, [items, controlState.run?.text]);

  const [loading, setLoading] = useState(false);
  const [runState,setRunState]=useState(null),[streamNotice,setStreamNotice]=useState('');
  const streamAbort=useRef(null),liveStream=useRef(null);
  const uncertainStream=useRef(false);
  const executionCache=useRef(new Map());
  const withExecution=records=>records.map(item=>({...item,...(executionCache.current.get(currentSession.current+'|'+item.key)||{})}));
  const [catalog, setCatalog] = useState(null);
  const [catalogError, setCatalogError] = useState('');
  const [modelCatalog, setModelCatalog] = useState(null);
  const [catalogLoading,setCatalogLoading]=useState(true),[modelCatalogLoading,setModelCatalogLoading]=useState(true);
  const [modelCatalogError,setModelCatalogError]=useState('');
  const [catalogAuthRequired,setCatalogAuthRequired]=useState(false),[modelAuthRequired,setModelAuthRequired]=useState(false);
  const catalogRequests=useRef({roles:null,models:null}),catalogVersions=useRef({roles:0,models:0}),catalogAlive=useRef(true),catalogAbort=useRef(null);
  function readServiceCatalog(kind,signal=catalogAbort.current?.signal){
    if(!catalogAlive.current || signal?.aborted)return Promise.resolve();
    const existing=catalogRequests.current[kind];
    if(existing && existing.signal===signal)return existing.promise;
    const version=++catalogVersions.current[kind],pending={signal,promise:null};
    catalogRequests.current[kind]=pending;
    const model=kind==='models',setReading=model?setModelCatalogLoading:setCatalogLoading,setError=model?setModelCatalogError:setCatalogError,setAuth=model?setModelAuthRequired:setCatalogAuthRequired;
    const active=()=>catalogAlive.current && catalogVersions.current[kind]===version && !signal?.aborted;
    setReading(true);setError('');
    if(!model)setCatalog(null);
    pending.promise=(async()=>{
      try{
        const response=await fetch(API.replace(/\/run\/?$/,model?'/models':'/catalog'),{credentials:'include',signal,cache:'no-store'});
        if(!response.ok){const failure=new Error(model?'模型目录暂不可读取':'能力目录暂不可读取');failure.status=response.status;throw failure;}
        const value=(model?readAgentModelCatalog:readAgentRoleCatalog)(await response.json());
        if(active()){setAuth(false);(model?setModelCatalog:setCatalog)(value);}
      }catch(failure){
        if(active() && failure.name!=='AbortError'){
          const denied=[401,403].includes(failure.status);
          setAuth(denied);setError(denied?'当前账号需要重新登录或核对目录访问权限':failure instanceof TypeError?'网络请求未完成，请手动重新读取目录':failure instanceof SyntaxError?'目录响应未完整解析，请重新读取':failure.message || (model?'模型目录读取失败，请重新核对':'能力目录读取失败，请重新核对'));
          if(denied)(model?setModelCatalog:setCatalog)(null);
        }
      }finally{
        if(catalogRequests.current[kind]===pending)catalogRequests.current[kind]=null;
        if(active())setReading(false);
      }
    })();
    return pending.promise;
  }
  const refreshServiceCatalogs=()=>Promise.allSettled([readServiceCatalog('roles'),readServiceCatalog('models')]);
  const [draft, setDraft] = useState('');
  const [draftError, setDraftError] = useState('');
  const userCancelledRunIdRef = useRef('');
  const [commandCatalog, setCommandCatalog] = useState(null);
  const [commandError, setCommandError] = useState('');
  const commandGeneration = useRef(0);
  async function refreshCommands(signal) {
    const generation = ++commandGeneration.current;
    setCommandCatalog(null);setCommandError('');
    try {const response=await fetch(COMMANDS,{credentials:'include',signal});if(!response.ok)throw new Error('技能目录暂不可用 可用 /help 查看命令帮助');const value=await response.json();if(generation===commandGeneration.current)setCommandCatalog(value);}
    catch(error){if(error.name!=='AbortError'&&generation===commandGeneration.current){setCommandCatalog(null);setCommandError(error.message);}}
  }
  const [threadId,setThreadId]=useState('');
  const [reportedToolReview,setReportedToolReview]=useState(null);
  const pendingToolReview=reportedToolReview?.sessionId===threadId?reportedToolReview.id:'';
  const workbench=useWorkbench(new URL(API,window.location.href).origin,threadId);
  const workbenchItems=workbench.state.sessionId===threadId?workbench.state.items:[];
  const subAgents=subAgentGroups(workbenchItems);
  const hasFolderTaskPanel=isFolderDetectionSession({
    messages: items,
    items: workbenchItems,
    files: workbench.state.sessionId===threadId?workbench.state.files:[]
  });
  const needsTaskAttention=hasWorkbenchAttention({
    items: workbenchItems,
    attentionPhase,
    pendingToolReview
  });
  const showTaskPanel=hasFolderTaskPanel||needsTaskAttention;
  useEffect(()=>{
    if(!showTaskPanel&&panelTab==='tasks')setPanelTab('agents');
  },[showTaskPanel,panelTab]);
  useEffect(()=>{
    if(needsTaskAttention){
      const currentRunId=controlState.run?.runId||'';
      if(attentionPhase==='AWAITING_RECOVERY'&&userCancelledRunIdRef.current&&(!currentRunId||userCancelledRunIdRef.current===currentRunId))return;
      setShowModels(false);
      setPanelTab('tasks');
      setInfoOpen(true);
    }
  },[needsTaskAttention,attentionPhase,controlState.run?.runId]);
  useReadableMessageRegions(transcriptRef,threadId);
  useEffect(()=>{
    const viewport=transcriptRef.current;
    return observeTranscriptLayout(viewport,{isFollowing:()=>followTranscript.current,follow:()=>{
      if(transcriptRef.current===viewport && followTranscript.current)viewport.scrollTop=viewport.scrollHeight;
    }});
  },[threadId]);
  const [sessions,setSessions]=useState([]);
  const [sessionLoading,setSessionLoading]=useState(true);
  const [sessionError,setSessionError]=useState('');
  const currentSession=useRef('');
  const sessionGeneration=useRef(0);
  const sessionMetadataVersion=useRef(0);
  const busy=useRef(false);
  const cardView=(text,references)=>[{code:'WorkbenchMessage',component:WorkbenchMessageBubble,data:{text,references,sessionId:currentSession.current,businessBase:LOGIN.replace(/#.*$/,''),onFollowUp:question=>sendUiFollowUp(question)}}];
  async function refreshControlHistory(sessionId){try{
    const session=await readSession(await fetch(SESSIONS+'/'+encodeURIComponent(sessionId),{credentials:'include',cache:'no-store'}));
    if(currentSession.current===sessionId)setItems(withExecution(sessionItems(session.messages,cardView)));
  }catch{if(currentSession.current===sessionId)setSessionError('会话消息暂不可读取，请刷新核对')}}
  async function loadSession(id) {
    const operationFetch=fetch.capture();
    if(busy.current)return;
    const generation=++sessionGeneration.current;
    const metadataVersion=sessionMetadataVersion.current;
    const refreshingCurrent = !!id && id === currentSession.current;
    if (!refreshingCurrent) setSessionLoading(true);
    setSessionError('');
    try{
      const list=await readSession(await operationFetch(SESSIONS,{credentials:'include',cache:'no-store'}));
      const mainList=primarySessions(list);
      const requestedRow=id?list.find(s=>s.sessionId===id):null;
      let sideTarget='';
      let selected=id||mainList[0]?.sessionId;
      if(requestedRow?.sourceSessionId){
        let root=requestedRow,guard=0;
        while(root?.sourceSessionId&&guard++<8){
          const parent=list.find(s=>s.sessionId===root.sourceSessionId);
          if(!parent)break;
          root=parent;
        }
        if(root&&!root.sourceSessionId){selected=root.sessionId;sideTarget=requestedRow.sessionId;}
      }
      const session=selected?await readSession(await operationFetch(SESSIONS+'/'+encodeURIComponent(selected),{credentials:'include',cache:'no-store'})):await readSession(await operationFetch(SESSIONS,{method:'POST',credentials:'include'}));
      if(generation!==sessionGeneration.current)return;
      if(currentSession.current!==session.sessionId){setDraft('');setDraftError('');userCancelledRunIdRef.current='';setRunState(null);setStreamNotice('');executionCache.current.clear();followTranscript.current=true;setShowTranscriptReturn(false);if(!sideTarget)setActiveSideChatId('');}currentSession.current=session.sessionId;setThreadId(session.sessionId);
      if(sideTarget){setShowModels(false);setPanelTab('chats');setActiveSideChatId(sideTarget);setInfoOpen(true);}
      const nextSessions=list.some(s=>s.sessionId===session.sessionId)?list:[session,...list];
      setSessions(current=>metadataVersion===sessionMetadataVersion.current?nextSessions:nextSessions.map(row=>{const latest=current.find(value=>value.sessionId===row.sessionId);return latest?{...row,title:latest.title,pinned:latest.pinned}:row;}));
      const url=new URL(window.location.href);url.searchParams.set('sessionId',session.sessionId);window.history.replaceState(null,'',url.pathname+url.search+url.hash);
      setItems(withExecution(sessionItems(session.messages,cardView)));
    }catch(error){if(generation===sessionGeneration.current){setSessionError(error.message);setItems([]);setThreadId('');currentSession.current='';setSessions([]);}}
    finally{if(generation===sessionGeneration.current)setSessionLoading(false);}
  }
  async function newSession(){
    const operationFetch=fetch.capture();
    if(busy.current||sessionLoading)return;
    setSessionLoading(true);
    try{const session=await readSession(await operationFetch(SESSIONS,{method:'POST',credentials:'include'}));await loadSession(session.sessionId);}
    catch(error){setSessionError(error.message);setSessionLoading(false);}
  }
  useEffect(() => {
    const abort = new AbortController();
    loadSession(new URLSearchParams(window.location.search).get('sessionId'));
    const focus=()=>{if(!busy.current&&!uncertainStream.current)loadSession(currentSession.current);};window.addEventListener('focus',focus);
    refreshCommands(abort.signal);
    catalogAlive.current=true;catalogAbort.current=abort;
    readServiceCatalog('roles',abort.signal);readServiceCatalog('models',abort.signal);
    const modelRefresh=setInterval(()=>readServiceCatalog('models',abort.signal),30000);
    return () => { catalogAlive.current=false;streamAbort.current?.abort();catalogVersions.current.roles++;catalogVersions.current.models++;catalogRequests.current={roles:null,models:null};sessionGeneration.current++;commandGeneration.current++;clearInterval(modelRefresh); abort.abort();window.removeEventListener('focus',focus); };
  }, []);

  async function submit(text, guideRunId) {
    const operationFetch=fetch.capture();
    if(resourcesRef.current?.busy() || catalogAuthRequired || modelAuthRequired)return;
    const query = resourcesRef.current?.content(text)||text.trim();
    const limit = guideRunId ? 4000 : 8000;
    if (query.length > limit) {
      setDraftError(`消息长度不能超过 ${limit} 字符（当前 ${query.length} 字符），请精简后再发送。`);
      return false;
    }
    setDraftError('');
    userCancelledRunIdRef.current='';
    const selectedSession=currentSession.current
    const controlled=await controlsRef.current?.ready()
    operationFetch.assert()
    if(selectedSession!==currentSession.current||resourcesRef.current?.busy())return
    if(controlled || guideRunId){
      if(!query)return;returnToLatest();const sessionId=currentSession.current;setDraft('');
      try{if(guideRunId)await controlsRef.current.guide(query,guideRunId);else await controlsRef.current.submit(query);if(currentSession.current===sessionId)resourcesRef.current?.clear();return true;}catch{if(currentSession.current===sessionId)setDraft(current=>current||query);return false;}
    }
    if (!query || busy.current || sessionLoading || !threadId || !catalog) return;
    returnToLatest();
    busy.current=true;
    uncertainStream.current=false;
    const requestSession=threadId,requestId=crypto.randomUUID(),abort=new AbortController();
    const pendingKey='pending-'+requestId;
    streamAbort.current=abort;liveStream.current={sessionId:requestSession,runId:requestId};
    setRunState(initialRunState());setStreamNotice('');
    setDraft('');
    setItems((old) => [...old, { key: crypto.randomUUID(), role: 'user', content: query, createdAt: new Date().toISOString() }, { key: pendingKey, role: 'assistant', content: '', msgStatus:'generating', loading: true }]);
    setLoading(true);
    let completed=false;
    let displayPublisher;
    try {
      const response = await operationFetch(API, { method: 'POST', credentials: 'include',signal:abort.signal, headers: { 'Content-Type': 'application/json', Accept: 'text/event-stream', 'X-Agent-Id': catalog.mainAgent }, body: JSON.stringify({ threadId:requestSession, runId:requestId, messages: [{ id: crypto.randomUUID(), role: 'user', content: query }] }) });
      let references = [];
      let surfaces={};
      let committed={};
      let display={text:'',state:initialRunState(),surfaces,references};
      displayPublisher=framePublisher(snapshot=>{if(!catalogAlive.current||currentSession.current!==requestSession)return;setRunState(snapshot.state);setItems(old=>old.map(item=>item.key===pendingKey?{...item,content:snapshot.text,execution:snapshot.state,surfaces:snapshot.surfaces,references:snapshot.references,loading:!snapshot.text&&!Object.keys(snapshot.surfaces).length}:item));});
      const answer = await readAnswer(response, content => {display={...display,text:content};displayPublisher.push(display);}, value => {
        if (value?.version === 1 && Array.isArray(value.cards) && value.cards.length <= 8 && value.cards.every(validCardReference)) references = value.cards;
      },{signal:abort.signal,onEvent:event=>{if(event.type==='CUSTOM'&&event.name==='doorhandle.execution.v1'&&typeof event.value?.runId==='string')committed=event.value;},onSnapshot:state=>{display={...display,state};displayPublisher.push(display);},onA2ui:envelope=>{try{surfaces=applyA2uiMessage(surfaces,envelope);display={...display,surfaces,references};displayPublisher.push(display);}catch{setStreamNotice('部分动态界面未通过校验，正文和业务引用仍可阅读');}}});
      displayPublisher.finish();
      if(Number.isSafeInteger(committed.messageId)&&committed.messageId>0){if(executionCache.current.size>=80)executionCache.current.delete(executionCache.current.keys().next().value);executionCache.current.set(requestSession+'|'+committed.messageId,{execution:display.state,runId:committed.runId});}
      resourcesRef.current?.clear();
      completed=true;
      setItems((old) => [...old.filter((item) => item.key !== pendingKey), { key: crypto.randomUUID(), role: 'assistant', text: answer,references,surfaces,execution:display.state,runId:committed.runId,
        content: references.length ? '' : answer,
        cards: references.length ? [{ code: 'BusinessResults', component: BusinessCardBubble, data: { text: answer, references, businessBase: LOGIN.replace(/#.*$/, '') } }] : undefined }]);
      return true;
    } catch (error) {
      displayPublisher?.finish();
      uncertainStream.current=true;
      if(!catalogAlive.current)return;
      setDraft(current=>current||query);
      setItems(old=>old.map(item=>item.key===pendingKey?{...item,loading:false,execution:item.execution?{...item.execution,phase:abort.signal.aborted?'cancelled':'error'}:undefined,msgStatus:abort.signal.aborted?'interrupted':'error',content:item.content||'本轮未收到正文，请核对执行记录'}:item));
      setStreamNotice(error.message);setRunState(current=>({...current,phase:abort.signal.aborted?'cancelled':'error'}));
      return false;
    } finally { displayPublisher?.close();busy.current=false;streamAbort.current=null;liveStream.current=null;if(catalogAlive.current){setLoading(false);if(completed)await loadSession(requestSession);} }
  }

  function stopStream(){
    if(!liveStream.current)return;
    streamAbort.current?.abort();
    setStreamNotice('已停止接收，已完成的工具操作不会回滚；请在执行记录核对状态。');
  }
  async function sendUiFollowUp(question){
    if(busy.current||sessionLoading||resourcesRef.current?.busy())throw Error('请等待当前消息处理完成，再发送后续问题');
    if(!await submit(question))throw Error('后续问题尚未确认提交，请核对输入框与执行记录；不会自动重试');
  }

  const visibleItems=controlState.run?.runId&&controlState.run.phase!=='IDLE'?[...items,{key:'control-preview',role:'assistant',content:controlState.run.text,runId:controlState.run.runId,controlRun:controlState.run}]:items;
  const displayedItems=visibleItems.map(item=>{if(typeof item.content!=='string')return item;const files=splitFileReferences(item.content,item.role);if(item.role==='assistant'){const link=skillInstallNavigation(item.content,LOGIN);if(link)return {...item,content:'',cards:[{code:'SkillInstallNavigation',component:SkillInstallLinkBubble,data:link}]};}const messageText=files.ids.length?files.text:(item.text||item.content);const fileRefs=files.ids.length?{ids:files.ids,text:'',sessionId:threadId,base:new URL(API,window.location.href).origin}:null;return {...item,content:'',loading:false,cards:[{code:'WorkbenchMessage',component:WorkbenchMessageBubble,data:{text:messageText,fileRefs,role:item.role,createdAt:item.createdAt,status:item.msgStatus,execution:item.execution,runId:item.runId,controlRun:item.controlRun,executionClockStatus:item.executionClockStatus,executionSourceWallTimes:item.executionSourceWallTimes,references:item.references||[],sessionId:threadId,businessBase:LOGIN.replace(/#.*$/,''),onFollowUp:question=>sendUiFollowUp(question),surfaces:item.surfaces}}]};});
  const activeSession = sessions.find(session => session.sessionId === threadId);
  const traceHref=TRACE+(threadId?'?sessionId='+encodeURIComponent(threadId):'');
  const actionsHref=ACTIONS+(threadId?'?sessionId='+encodeURIComponent(threadId):'');
  const moreLinks={modelsConfig:MODEL_CONFIG,mcp:MCP,skills:SKILLS,plugins:PLUGINS,memory:MEMORIES,quotas:MODEL_QUOTAS,trace:traceHref,actions:actionsHref};
  const moreActions=[
    ...(catalog && catalog.role === 'SUPERVISOR' ? [{key:'modelsConfig',label:<a href={moreLinks.modelsConfig}>供应商</a>,icon:<Cpu size={15} aria-hidden="true"/>}] : []),
    {key:'mcp',label:<a href={moreLinks.mcp}>MCP（工具协议）</a>,icon:<Plug size={15} aria-hidden="true"/>},
    {key:'skills',label:<a href={moreLinks.skills}>Skills（技能）</a>,icon:<Compass size={15} aria-hidden="true"/>},
    {key:'plugins',label:<a href={moreLinks.plugins}>插件</a>,icon:<Blocks size={15} aria-hidden="true"/>},
    {key:'memory',label:<a href={moreLinks.memory}>提示词</a>,icon:<BrainCircuit size={15} aria-hidden="true"/>},
    {key:'quotas',label:<a href={moreLinks.quotas}>用量统计</a>,icon:<ChartNoAxesCombined size={15} aria-hidden="true"/>},
  ];
  function showWorkbench(){
    if(showModels){
      setShowModels(false);
      setInfoOpen(true);
    }else setInfoOpen(value=>!value);
  }
  function toggleModelsPanel(){
    if(infoOpen && showModels){
      closeWorkbench();
    }else{
      setShowModels(true);
      setInfoOpen(true);
    }
  }
  function closeWorkbench(){
    setInfoOpen(false);
    setShowModels(false);
    infoToggleRef.current?.focus({preventScroll:true});
  }
  function selectMoreAction({key,domEvent}){
    if (Object.hasOwn(moreLinks,key) && !domEvent.target?.closest?.('a[href]')) {
      window.location.assign(moreLinks[key]);
      return;
    }
    if(key==='task-control')controlsRef.current?.openOptions();
    if(key==='models'){
      setShowModels(true);
      setInfoOpen(true);
    }
  }
  async function openForkInSidePanel(forkSessionId){
    await loadSession(threadId);
    setShowModels(false);
    setPanelTab('chats');
    setActiveSideChatId(forkSessionId);
    setInfoOpen(true);
  }
  return <ConfigProvider prefixCls="ant" iconfont="" theme={{ cssVar:{key:'doorhandle-workbench'}, token: { colorPrimary: '#2563eb', colorSuccess: '#375c85', colorWarning: '#b45309', colorError: '#dc2626', colorText: '#181b23', colorTextSecondary: '#525b6a', colorBorder: '#e6e8ec', borderRadius: 8, fontSize: 15, fontFamily: '"Segoe UI", "PingFang SC", "Microsoft YaHei", sans-serif', motion: !reducedMotion, motionDurationMid: '0.2s' } }}>
    <Layout className={`agent-shell ${sidebarOpen ? 'with-sessions' : ''} ${infoOpen ? 'with-info' : ''} ${resizingInfo || resizingLeft ? 'is-resizing' : ''}`} style={{ '--agent-info-width': `${clampedInfoWidth}px`, '--agent-left-width': `${clampedLeftWidth}px`, '--agent-left-handle-pos': `${activeLeftWidth}px` }}>
      <nav id="agent-sessions" className="session-sidebar" aria-label="对话历史" hidden={!sidebarOpen}>
        <a className="agent-brand" href={BUSINESS} title={SYSTEM_NAME} aria-label={SYSTEM_NAME}><span className="brand-symbol"><ScanLine size={20} aria-hidden="true" /></span><span>{SYSTEM_SHORT_NAME}</span></a>
        <Button className="new-session" aria-label="新建对话" type="primary" icon={<PlusOutlined aria-hidden="true" />} onClick={newSession} disabled={loading||sessionLoading}>新建对话</Button>
        <SessionHistory sessions={primarySessions(sessions)} selectedId={threadId} disabled={loading||sessionLoading} loading={sessionLoading} error={sessionError} currentTaskActive={!!controlState.run&&controlState.run.phase!=='IDLE'} base={SESSIONS} traceBase={TRACE} businessBase={LOGIN.replace(/#.*$/,'')} onSelect={selectHistorySession} onRefresh={()=>loadSession(threadId)} onChanged={(id,patch)=>{sessionMetadataVersion.current++;setSessions(current=>current.map(session=>session.sessionId===id?{...session,...patch}:session));}} onDeleted={async id=>{sessionMetadataVersion.current++;const nextList=sessions.filter(session=>session.sessionId!==id&&session.sourceSessionId!==id);setSessions(nextList);if(threadId===id)await loadSession(primarySessions(nextList)[0]?.sessionId||'');}}/>
        <div className="sidebar-links"><a href={BUSINESS}><ArrowLeft size={16} aria-hidden="true"/>返回业务系统</a></div>
      </nav>
      {!sidebarOpen && <nav className="agent-rail" aria-label="Agent 快捷导航">
        <Button type="text" aria-label="展开会话列表" title="展开会话列表" aria-expanded={sidebarOpen} aria-controls="agent-sessions" icon={<PanelLeft size={18} aria-hidden="true"/>} onClick={()=>setSidebarOpen(true)}/>
        <Button type="text" aria-label="新建对话" title={sessionLoading?'正在读取会话，暂不能新建':loading?'当前消息正在处理，暂不能新建':'新建对话'} disabled={loading||sessionLoading} icon={<PlusOutlined aria-hidden="true"/>} onClick={newSession}/>
        <div aria-hidden="true"/>
        <a href={BUSINESS} aria-label="返回业务系统" title="返回业务系统"><ArrowLeft size={18} aria-hidden="true"/></a>
      </nav>}
      {viewportWidth > 900 && <div className={`agent-left-resize-handle ${resizingLeft ? 'is-dragging' : ''}`} role="separator" aria-orientation="vertical" aria-label="拖拽调整左侧导航栏宽度" aria-valuenow={activeLeftWidth} aria-valuemin={LEFT_MIN_WIDTH} aria-valuemax={clampLeftWidth(LEFT_MAX_WIDTH, viewportWidth)} tabIndex={0} title="拖拽调整左侧导航栏宽度，双击恢复默认" onMouseDown={startLeftResize} onTouchStart={startLeftResize} onDoubleClick={resetLeftWidth} onKeyDown={handleLeftResizeKeyDown}><span className="agent-left-resize-grip" aria-hidden="true" /></div>}
      {sidebarOpen && <button className="sidebar-scrim" aria-label="收起会话列表" onClick={closeSessionSidebar} />}
      <main className="agent-main">
        <header className="agent-header">
          <Button ref={sidebarToggleRef} type="text" aria-label={sidebarOpen?'收起会话列表':'展开会话列表'} title={sidebarOpen?'收起会话列表':'展开会话列表'} aria-expanded={sidebarOpen} aria-controls="agent-sessions" icon={<PanelLeft size={18} aria-hidden="true" />} onClick={()=>setSidebarOpen(!sidebarOpen)} />
          <div className="chat-view-tabs" role="tablist" aria-label="会话视图"><button type="button" role="tab" aria-selected={chatView==='chat'} className={chatView==='chat'?'active':''} onClick={()=>setChatView('chat')}>对话</button><button type="button" role="tab" aria-selected={chatView==='trace'} className={chatView==='trace'?'active':''} disabled={!threadId} onClick={()=>setChatView('trace')}>轨迹</button></div>
          <div className="conversation-heading"><h1>{activeSession?.title||'智能对话助手'}</h1><span className="composer-a11y-only">{catalog?.role === 'SUPERVISOR' ? '主管工作助手' : catalog ? '员工工作助手' : '检测与复检工作助手'}</span></div>
          {window.self === window.top && <BeijingClock />}
          <Button className="info-toggle" type="text" aria-label="供应商与能力" title="供应商与能力" aria-expanded={infoOpen&&showModels} aria-controls="agent-info" icon={<Cpu size={16} aria-hidden="true"/>} onClick={toggleModelsPanel}><span className="agent-toolbar-label">供应商</span></Button>
          <Button ref={infoToggleRef} className="info-toggle" type="text" aria-label="侧栏：子智能体与侧边聊天" title="侧栏：子智能体与侧边聊天" aria-expanded={infoOpen&&!showModels} aria-controls="agent-info" icon={<PanelRight size={17} aria-hidden="true"/>} onClick={showWorkbench}><span className="agent-toolbar-label">侧栏</span>{subAgents.active.length>0&&<span className="sp-toggle-count" aria-label={subAgents.active.length+' 个子智能体进行中'}>{subAgents.active.length}</span>}</Button>
          <Dropdown autoFocus trigger={['click']} menu={{items:moreActions,onClick:selectMoreAction}}>
            <Button className="agent-more-toggle" type="text" aria-label="更多对话操作" title="更多对话操作" icon={<Ellipsis size={19} aria-hidden="true"/>} />
          </Dropdown>
        </header>
        <section className="chat-panel" aria-label="智能对话">
          {sessionError&&<p role="alert" className="session-error">{sessionError} <a href={LOGIN}>前往登录</a> · <button onClick={()=>loadSession(threadId)}>重试</button></p>}
          {chatView==='trace'&&threadId&&<SessionTrajectory sessionId={threadId} items={visibleItems} compactDisabled={loading||controlState.busy} onCompact={()=>{if(!loading&&!controlState.busy)submit('/compact');}}/>}
          <div ref={transcriptRef} hidden={chatView==='trace'&&!!threadId} className="bubble-list transcript-reading-region" tabIndex={0} role="region" aria-label="对话消息，可在此区域滚动阅读" onScroll={handleTranscriptScroll}>
            {!items.length && !sessionLoading && (
              <div className="chat-welcome">
                <div className="dsh-hero-headline">
                  <span className="dsh-hero-mark" aria-hidden="true"><Bot size={20} /></span>
                  <h2>今天想处理什么任务？</h2>
                </div>
              </div>
            )}
            {sessionLoading ? <div className="workbench-skeleton" role="status" aria-label="正在加载对话"><Skeleton active paragraph={{rows:4}}/></div> : items.length > 0 && <Bubble.List classNames={{wrapper: 'conversation-transcript', list: 'conversation-messages'}} items={displayedItems} />}
            {streamNotice&&<p className="stream-notice" role="status">{streamNotice} <a href={traceHref}>核对执行记录</a></p>}
            {!sessionLoading&&<AgentActionList key={threadId} sessionId={threadId} base={new URL(API,window.location.href).origin} refreshKey={loading+':'+(items.at(-1)?.key||'')}/>}
          </div>
          {chatView!=='trace' && showTranscriptReturn && items.length > 0 && <div className="transcript-return"><button type="button" onClick={handleReturnToLatest}><ArrowDown size={16} aria-hidden="true"/>回到最新消息</button></div>}
          {(catalogError || catalogAuthRequired || modelAuthRequired) && <p className="agent-service-error agent-service-gate" role="alert">{catalogError || modelCatalogError || '正在核对目录访问权限'}<button type="button" disabled={catalogLoading || modelCatalogLoading} onClick={refreshServiceCatalogs}><RefreshCw size={13} aria-hidden="true"/>重新读取目录</button>{(catalogAuthRequired || modelAuthRequired) && <a href={LOGIN}>前往登录</a>}</p>}
          <ConversationControls ref={controlsRef} sessionId={threadId} base={CONVERSATION_CONTROLS} onSnapshot={setControlState} onRefresh={refreshControlHistory} onUserCancel={runId=>{userCancelledRunIdRef.current=runId||'__cancelled__';}}/>
          {showTaskPanel&&pendingToolReview&&(!infoOpen||showModels)&&<div className="composer-guidance" role="status">
            <button type="button" onClick={()=>{setShowModels(false);setPanelTab('tasks');setInfoOpen(true)}}>查看待审查的工具调用</button>
          </div>}
          <div className="composer-area"><div className="resource-input" title="Enter 发送 · Shift + Enter 换行 · / 选择技能"><AgentMessageInput senderRef={senderRef} catalog={commandCatalog} draft={draft} loading={loading}
            disabled={!catalog||!threadId||sessionLoading||catalogAuthRequired||modelAuthRequired}
            onChange={value=>{setDraft(value);if(draftError&&value.trim().length<=8000)setDraftError('');}} onFocus={refreshCommands} onSubmit={submit} /><ComposerToolbar ref={resourcesRef} sessionId={threadId} base={new URL(API,window.location.href).origin} locked={loading||isRunBlockingComposer(controlState.run)} run={controlState.run} draft={draft} messages={items} workbenchItems={workbench.state.sessionId===threadId?workbench.state.items:[]} onDraft={value=>{setDraft(value);if(draftError&&value.trim().length<=8000)setDraftError('');}} onSend={submit} onStop={()=>loading?stopStream():controlsRef.current?.cancel()} onModelState={setComposerModelState} streaming={loading} disabled={!catalog||!threadId||sessionLoading||catalogAuthRequired||modelAuthRequired}/></div>{draftError&&<p className="control-error" role="alert">{draftError}</p>}{commandError&&draft.startsWith('/')&&<p className="command-hint" role="status">{commandError}</p>}</div>
        </section>
      </main>
      {infoOpen && <button className="info-scrim" type="button" aria-label="收起右侧栏" onClick={closeWorkbench} />}
      <aside ref={infoPanelRef} id="agent-info" className="agent-info" aria-labelledby="agent-info-heading" hidden={!infoOpen}>
        {viewportWidth>900&&<div
          className={`sp-resizer ${resizingInfo?'is-active':''}`}
          role="separator"
          tabIndex={0}
          aria-label="拖拽或使用左右方向键调整右侧栏宽度"
          aria-orientation="vertical"
          aria-valuemin={SIDE_PANEL_MIN_WIDTH}
          aria-valuemax={maxInfoWidth}
          aria-valuenow={clampedInfoWidth}
          aria-valuetext={`${clampedInfoWidth} 像素，左右方向键调整，Home 最窄，End 最宽`}
          title="拖拽调整右侧栏宽度"
          onMouseDown={startInfoResize}
          onTouchStart={startInfoResize}
          onKeyDown={handleInfoResizeKeyDown}
        />}
        <header className="info-heading">
          {showModels&&<Button type="text" aria-label="返回侧栏" title="返回侧栏" icon={<ArrowLeft size={17} aria-hidden="true"/>} onClick={()=>setShowModels(false)}/>}
          {showModels?<strong id="agent-info-heading">供应商与能力</strong>:<div className="sp-tabs" role="tablist" aria-labelledby="agent-info-heading">
            <strong id="agent-info-heading" className="composer-a11y-only">侧栏</strong>
            {[['agents','子智能体',Bot],['chats','侧边聊天',MessagesSquare],...(showTaskPanel?[['tasks','任务面板',ListChecks]]:[])].map(([key,label,Icon])=><button key={key} type="button" role="tab" id={'sp-tab-'+key} aria-selected={panelTab===key} aria-controls={'sp-panel-'+key} className={panelTab===key?'active':''} onClick={()=>setPanelTab(key)}><Icon size={15} aria-hidden="true"/>{label}{key==='agents'&&subAgents.active.length>0&&<span className="sp-tab-count">{subAgents.active.length}</span>}</button>)}
          </div>}
          <Button ref={closeInfoRef} type="text" aria-label="关闭侧栏" title="关闭侧栏" icon={<X size={17} aria-hidden="true"/>} onClick={closeWorkbench}/>
        </header>
        <div id="sp-panel-agents" role="tabpanel" aria-labelledby="sp-tab-agents" className="agent-info-body" hidden={showModels||panelTab!=='agents'}>
          <SubAgentsPanel state={workbench.state} client={workbench.client} sessionId={threadId} base={new URL(API,window.location.href).origin} onTasks={showTaskPanel?()=>setPanelTab('tasks'):undefined} onRefresh={()=>workbench.client.poll()}/>
        </div>
        <div id="sp-panel-chats" role="tabpanel" aria-labelledby="sp-tab-chats" className="agent-info-body" hidden={showModels||panelTab!=='chats'}>
          <SideChatPanel sessionId={threadId} sessions={sessions} messages={items} workbench={workbench} sessionsBase={SESSIONS} api={API} agentId={catalog?.mainAgent} mainBusy={loading} openChatId={activeSideChatId} onOpenChatChange={setActiveSideChatId} onChanged={()=>loadSession(threadId)}/>
        </div>
        <div id="sp-panel-tasks" role="tabpanel" aria-labelledby="sp-tab-tasks" className="agent-info-body" hidden={showModels||panelTab!=='tasks'}>
          <AgentWorkbenchPanel sessionId={threadId} base={new URL(API,window.location.href).origin} client={workbench.client} state={workbench.state} messages={items} attentionPhase={attentionPhase} onPendingReview={setReportedToolReview} onFork={openForkInSidePanel} onSource={loadSession}/>
        </div>
        {showModels&&<div className="agent-info-body">
          <AgentModelOverview catalog={catalog} modelCatalog={modelCatalog} catalogLoading={catalogLoading} modelLoading={modelCatalogLoading} catalogError={catalogError} modelError={modelCatalogError} authRequired={catalogAuthRequired || modelAuthRequired} onRefresh={refreshServiceCatalogs} activeSessionModel={composerModelState.modelId} canSwitchModel={Boolean(threadId && composerModelState.ready && !composerModelState.busy && !loading && !isRunBlockingComposer(controlState.run))} onSelectModel={id=>resourcesRef.current?.selectModel?.(id)} loginHref={LOGIN} traceHref={traceHref} actionsHref={ACTIONS} reportsHref={REPORTS} modelQuotasHref={MODEL_QUOTAS} modelConfigHref={MODEL_CONFIG} mcpHref={MCP} skillsHref={SKILLS} pluginsHref={PLUGINS} memoryHref={MEMORIES}/>
        </div>}
      </aside>
    </Layout>
  </ConfigProvider>;

}

createRoot(document.getElementById('root')).render(<AgentErrorBoundary businessHref={BUSINESS} traceHref={TRACE}><AccountBoundary loginHref={LOGIN}><App /></AccountBoundary></AgentErrorBoundary>);
