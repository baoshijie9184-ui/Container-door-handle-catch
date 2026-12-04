import {useEffect,useMemo,useState} from 'react';
import {AgentWorkbenchClient} from '../../frontend/src/utils/agentWorkbench';

/** 任务面板、子智能体和侧边聊天共用同一个工作台读取与轮询，避免重复请求。 */
export function useWorkbench(base,sessionId){
  const [state,setState]=useState({enabled:false,items:[],files:[],capabilities:{}});
  const client=useMemo(()=>new AgentWorkbenchClient({base,onState:setState}),[base]);
  useEffect(()=>{client.open(sessionId);return()=>client.close()},[client,sessionId]);
  return {client,state};
}
