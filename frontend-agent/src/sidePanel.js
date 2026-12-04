// 右侧栏的纯数据整理：子智能体分组、侧边聊天列表、相对时间与头像配色。
import {businessTimestamp} from '../../frontend/src/utils/beijingTime.js';

export const SUB_AGENT_ACTIVE=new Set(['RUNNING','QUEUED','READY','WAITING_PLAN','WAITING_INPUT','WAITING_CHILD','PENDING','NEEDS_REVIEW']);
export const SUB_AGENT_DONE=new Set(['COMPLETED','CANCELLED']);

const stamp=value=>businessTimestamp(value);

export function subAgentName(item){
  const data=item?.data||{};
  return [data.title,data.specialist].find(value=>typeof value==='string'&&value.trim())?.trim()||'专业子任务';
}

/** 当前会话的子智能体（专业子任务），按“已开启”和“完成”分组，各自按更新时间倒序。 */
export function subAgentGroups(items){
  const rows=(Array.isArray(items)?items:[]).filter(item=>item?.kind==='CHILD');
  const order=(a,b)=>stamp(b.updatedAt)-stamp(a.updatedAt)||String(a.id).localeCompare(String(b.id));
  return {
    active:rows.filter(item=>!SUB_AGENT_DONE.has(item.status)).sort(order),
    done:rows.filter(item=>SUB_AGENT_DONE.has(item.status)).sort(order),
  };
}

/** 侧边聊天：从当前会话分出的会话，按更新时间倒序。 */
export function sideChats(sessions,sessionId){
  if(!sessionId)return [];
  return (Array.isArray(sessions)?sessions:[]).filter(session=>session?.sourceSessionId===sessionId&&session.sessionId!==sessionId)
    .sort((a,b)=>stamp(b.updatedAt)-stamp(a.updatedAt));
}

/** 新侧边聊天继承到当前会话最近一条已保存的回复（候选来自 forkCandidates）。 */
export function latestForkPoint(candidates){
  const rows=Array.isArray(candidates)?candidates.filter(row=>/^[1-9]\d*$/.test(String(row?.id))):[];
  return rows.length?rows.reduce((latest,row)=>Number(row.id)>Number(latest.id)?row:latest).id:null;
}

export function relativeTime(value,now=Date.now()){
  const time=stamp(value);
  if(!time)return '';
  const seconds=Math.max(0,Math.round((now-time)/1000));
  if(seconds<60)return '刚刚';
  const minutes=Math.floor(seconds/60);if(minutes<60)return minutes+'分钟前';
  const hours=Math.floor(minutes/60);if(hours<24)return hours+'小时前';
  const days=Math.floor(hours/24);if(days<7)return days+'天前';
  const weeks=Math.floor(days/7);if(days<30)return weeks+'周前';
  const months=Math.floor(days/30);return months<12?months+'个月前':Math.floor(days/365)+'年前';
}

/** 按名称稳定生成头像色相，同一专业角色在各处颜色一致。 */
export function avatarHue(name){
  let hash=0;for(const char of String(name||''))hash=(hash*31+char.codePointAt(0))>>>0;
  return hash%360;
}
