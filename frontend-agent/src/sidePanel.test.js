import {test} from 'node:test';
import assert from 'node:assert/strict';
import {
  subAgentGroups,
  subAgentName,
  primarySessions,
  sideChats,
  SIDE_PANEL_MIN_WIDTH,
  SIDE_PANEL_DEFAULT_WIDTH,
  maxSidePanelWidth,
  clampSidePanelWidth,
  deriveSideChatTitle,
  latestForkPoint,
  relativeTime,
  avatarHue,
} from './sidePanel.js';

test('groups only CHILD items into started and finished sub-agents, newest first',()=>{
  const items=[
    {id:'a',kind:'CHILD',status:'COMPLETED',updatedAt:'2026-12-01T10:00:00+08:00',data:{title:'检测复核'}},
    {id:'b',kind:'CHILD',status:'RUNNING',updatedAt:'2026-12-04T10:00:00+08:00',data:{specialist:'报告专员'}},
    {id:'c',kind:'CHILD',status:'CANCELLED',updatedAt:'2026-12-03T10:00:00+08:00',data:{}},
    {id:'d',kind:'EXECUTION',status:'RUNNING',updatedAt:'2026-12-04T10:00:00+08:00',data:{}},
    {id:'e',kind:'CHILD',status:'NEEDS_REVIEW',updatedAt:'2026-12-02T10:00:00+08:00',data:{title:'中断任务'}},
  ];
  const groups=subAgentGroups(items);
  assert.deepEqual(groups.active.map(item=>item.id),['b','e']);
  assert.deepEqual(groups.done.map(item=>item.id),['c','a']);
  assert.equal(subAgentName(items[1]),'报告专员');
  assert.equal(subAgentName(items[2]),'专业子任务');
  assert.deepEqual(subAgentGroups(null),{active:[],done:[]});
});

test('primarySessions excludes forked side chats so they appear only in the right panel',()=>{
  const sessions=[
    {sessionId:'main1',updatedAt:'2026-12-04 10:00:00'},
    {sessionId:'s1',sourceSessionId:'main1',updatedAt:'2026-12-04 09:00:00'},
    {sessionId:'main2',sourceSessionId:'',updatedAt:'2026-12-04 08:00:00'},
    {sessionId:'s2',sourceSessionId:'main1',updatedAt:'2026-12-04 11:00:00'},
  ];
  assert.deepEqual(primarySessions(sessions).map(row=>row.sessionId),['main1','main2']);
  assert.deepEqual(primarySessions(null),[]);
});

test('side chats are sessions forked from the current conversation only',()=>{
  const sessions=[
    {sessionId:'main',updatedAt:'2026-12-04 10:00:00'},
    {sessionId:'s1',sourceSessionId:'main',updatedAt:'2026-12-04 09:00:00'},
    {sessionId:'s2',sourceSessionId:'main',updatedAt:'2026-12-04 11:00:00'},
    {sessionId:'s3',sourceSessionId:'other',updatedAt:'2026-12-04 12:00:00'},
  ];
  assert.deepEqual(sideChats(sessions,'main').map(row=>row.sessionId),['s2','s1']);
  assert.deepEqual(sideChats(sessions,''),[]);
});

test('resizable side panel width clamps within viewport and minimum reading column bounds',()=>{
  assert.equal(clampSidePanelWidth(undefined,1600,true),SIDE_PANEL_DEFAULT_WIDTH);
  assert.equal(clampSidePanelWidth(180,1600,true),SIDE_PANEL_MIN_WIDTH);
  // 1440 - 296 (left sidebar) - 400 (min main) = 744
  assert.equal(maxSidePanelWidth(1440,true),744);
  assert.equal(clampSidePanelWidth(900,1440,true),744);
  // collapsed left rail: 1440 - 56 - 400 = 984 -> capped at 920
  assert.equal(maxSidePanelWidth(1440,false),920);
});

test('deriveSideChatTitle shortens whitespace and long prompts cleanly',()=>{
  assert.equal(deriveSideChatTitle('  规划单体转微服务架构 \n 细节  '),'规划单体转微服务架构 细节');
  assert.equal(deriveSideChatTitle('这是一条非常非常长的侧边聊天提问用于测试截断效果是否正常显示',12),'这是一条非常非常长的侧边…');
  assert.equal(deriveSideChatTitle('   '),'');
});

test('new side chat inherits up to the latest saved reply',()=>{
  assert.equal(latestForkPoint([{id:'3'},{id:'12'},{id:'7'}]),'12');
  assert.equal(latestForkPoint([{id:'pending-x'}]),null);
  assert.equal(latestForkPoint([]),null);
});

test('relative time follows business clock and avatar hue is stable',()=>{
  const now=Date.parse('2026-12-04T12:00:00+08:00');
  assert.equal(relativeTime('2026-12-04 11:59:30',now),'刚刚');
  assert.equal(relativeTime('2026-12-04 11:00:00',now),'1小时前');
  assert.equal(relativeTime('2026-12-01T12:00:00+08:00',now),'3天前');
  assert.equal(relativeTime('2026-11-20T12:00:00+08:00',now),'2周前');
  assert.equal(relativeTime('not a time',now),'');
  assert.equal(avatarHue('报告专员'),avatarHue('报告专员'));
  assert.ok(avatarHue('x')>=0&&avatarHue('x')<360);
});
