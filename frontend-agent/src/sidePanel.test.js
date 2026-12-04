import {test} from 'node:test';
import assert from 'node:assert/strict';
import {subAgentGroups,subAgentName,sideChats,latestForkPoint,relativeTime,avatarHue} from './sidePanel.js';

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
