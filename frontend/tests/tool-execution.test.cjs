const {test}=require('node:test')
const assert=require('node:assert/strict')
const modulePath=require('node:url').pathToFileURL(require('node:path').resolve(__dirname,'../src/utils/toolExecution.js')).href
test('pairs actual receipts by call ID and counts four failures without counting starts twice',async()=>{
 const {toolRows,toolSummary}=await import(modulePath);const events=[]
 for(let i=1;i<=11;i++){const payload={callId:'call-'+i,tool:'read_workspace_file',agent:'reader'};events.push({type:'TOOL_STARTED',payload},{type:[2,4,7,10].includes(i)?'TOOL_ERROR':'TOOL_COMPLETED',payload:{...payload,durationMs:35}})}
 const rows=toolRows(events);assert.equal(rows.length,11);assert.equal(toolSummary(rows,'COMPLETED'),'执行工具 11 次，其中 4 次失败');assert.equal(toolRows(events.concat(events)).length,11)
})
test('keeps cancelled and unconfirmed results distinct from failure or success',async()=>{
 const {toolRows,toolSummary}=await import(modulePath)
 const rows=toolRows([{type:'TOOL_STARTED',callId:'one',tool:'get_task_detail'},{type:'TOOL_CANCELLED',callId:'two',tool:'get_task_detail'},{type:'REASONING',text:'已成功运行十次'}]);assert.equal(rows.length,2);assert.equal(rows[0].status,'calling');assert.equal(rows[1].status,'cancelled');assert.equal(toolSummary(rows,'COMPLETED'),'执行工具 2 次');assert.equal(toolSummary(rows,'RUNNING'),'正在执行工具 2 次')
 assert.equal(toolSummary([], 'finished'), '查看工具执行记录');assert.equal(toolSummary(rows,'COMPLETED',{complete:false}), '已记录工具 2 次')
})
test('does not forward raw parameters, private errors, invalid metadata or invented file changes',async()=>{
 const {toolRows,messageRunId}=await import(modulePath);const rows=toolRows([{type:'TOOL_ERROR',payload:{callId:'call1',tool:'read_workspace_file',arguments:'SECRET',error:'PRIVATE',fileDiff:'FAKE',durationMs:4}}]);assert.equal(rows.length,1);assert.doesNotMatch(JSON.stringify(rows),/SECRET|PRIVATE|FAKE/)
 assert.equal(toolRows([{type:'TOOL_STARTED',callId:'../x',tool:'read_file'}]).length,0);assert.equal(messageRunId({messageType:'AGENT_CARDS',content:JSON.stringify({version:1,runId:'owned-run'})}),'owned-run');assert.equal(messageRunId({content:'运行编号 owned-run'}),'')
})
test('a late live snapshot cannot downgrade a completed durable tool receipt',async()=>{
 const {toolRows}=await import(modulePath);assert.equal(toolRows([{type:'TOOL_COMPLETED',callId:'one',tool:'read_file'}],{one:{id:'one',name:'read_file',status:'calling'}})[0].status,'returned')
})
test('unknown historical execution provenance keeps raw wall time separate from message dates',async()=>{
 const {messageExecutionEvidence,executionClockHint}=await import(modulePath)
 const original={executionClockStatus:'UNRESOLVED',executionSourceWallTimes:{created_at:'2025-01-02 03:04:05.123456',privateBody:'PRIVATE'},createdAt:'2026-11-07T00:00:00Z'}
 const result=messageExecutionEvidence(original);assert.equal(result.executionClockStatus,'UNRESOLVED');assert.deepEqual(result.executionSourceWallTimes,{created_at:'2025-01-02 03:04:05.123456'})
 assert.equal(executionClockHint(result.executionClockStatus,result.executionSourceWallTimes),'原关联时间 2025-01-02 03:04:05.123456（时区未确认）');assert.equal(original.createdAt,'2026-11-07T00:00:00Z')
 assert.equal(executionClockHint('UTC',{}),'');assert.equal(executionClockHint('UNRESOLVED',{created_at:'2025-01-02T03:04:05+08:00'}),'历史关联时区未确认')
})
test('reader pages actual owned records and clears events on permission loss',async()=>{
 const {ToolExecutionReader}=await import(modulePath);let denied=false;const calls=[]
 const reader=new ToolExecutionReader({fetcher:async url=>{calls.push(url);if(denied)return new Response('',{status:403});return Response.json(url.includes('/events?')?[{sequence:1,type:'TOOL_STARTED',payload:{callId:'c1',tool:'read_file'}},{sequence:2,type:'TOOL_COMPLETED',payload:{callId:'c1',tool:'read_file'}}]:{runId:'r1',sessionId:'s1',lastSequence:2,status:'COMPLETED'})}})
 reader.open('s1','r1');await reader.read();assert.equal(reader.state.complete,true);assert.equal(reader.state.events.length,2);assert.equal(calls.length,2);denied=true;await reader.read();assert.equal(reader.state.denied,true);assert.deepEqual(reader.state.events,[]);reader.close()
})
test('reader rejects cross-session metadata and ignores responses after switching session',async()=>{
 const {ToolExecutionReader}=await import(modulePath);let finish;const reader=new ToolExecutionReader({fetcher:()=>new Promise(resolve=>{finish=resolve})});reader.open('s1','r1');const first=reader.read();reader.open('s2','r2');finish(Response.json({runId:'r1',sessionId:'s1',lastSequence:0,status:'COMPLETED'}));await first;assert.equal(reader.state.known,false);reader.close()
 const mismatch=new ToolExecutionReader({fetcher:async()=>Response.json({runId:'r1',sessionId:'other',lastSequence:0,status:'COMPLETED'})});mismatch.open('s1','r1');await mismatch.read();assert.equal(mismatch.state.known,false);assert.deepEqual(mismatch.state.events,[]);mismatch.close()
})

test('only a completed attempt confirms a response, including for parallel agents and context compaction', async () => {
  const { modelRouteRows, executionSummary } = await import(modulePath)
  const event = (sequence, type, attempt, modelId, extra = {}) => ({ sequence, type,
    payload:{ agent:'main', modelRequestId:'request1', attempt, modelId, ...extra } })
  const events = [
    event(1,'MODEL_ATTEMPT_ERROR',1,'gemini:hydrogen',{httpStatus:503}),
    event(2,'MODEL_FALLBACK_SELECTED',1,'gemini:hydrogen',{nextModelId:'gemini:lite'}),
    event(3,'MODEL_ATTEMPT_STARTED',2,'gemini:lite'),
    event(4,'MODEL_CANDIDATE_SKIPPED',1,'gemini:lite',{agent:'worker',parentCallId:'call1'}),
    event(5,'MODEL_ATTEMPT_ERROR',2,'gemini:other',{agent:'worker',parentCallId:'call1',failureReason:'private error body'}),
    event(6,'MODEL_ATTEMPT_CANCELLED',1,'gemini:lite',{purpose:'CONTEXT_COMPACTION',modelRequestId:'compact'}),
  ]
  const pending = modelRouteRows(events, 'RUNNING')
  assert.equal(pending.length,3)
  assert.match(pending[0].text,/hydrogen（HTTP 503） → gemini:lite（等待响应）/)
  assert.equal(pending[0].recovered,false)
  assert.match(pending[1].text,/冷却中，已跳过.*请求失败/)
  assert.match(pending[2].label,/上下文压缩/)
  assert.match(pending[2].text,/已取消/)
  assert.doesNotMatch(JSON.stringify(pending),/private error body/)
  assert.match(modelRouteRows(events,'ERROR')[0].text,/未记录结果/)
  const finished=modelRouteRows([...events,event(7,'MODEL_ATTEMPT_COMPLETED',2,'gemini:lite')],'COMPLETED')
  assert.equal(finished[0].recovered,true)
  assert.match(finished[0].text,/备用已响应/)
  assert.equal(executionSummary(finished,[],'COMPLETED',{}),'备用模型已响应')
})

test('long histories resume lazily and clear model receipts when account access is lost', async () => {
  const {ToolExecutionReader,modelRouteRows}=await import(modulePath)
  let denied=false
  const calls=[]
  const events=Array.from({length:802},(_,i)=>({sequence:i+1,type:'TEXT_CHUNK'}))
  events[800]={sequence:801,type:'MODEL_ATTEMPT_COMPLETED',payload:{modelRequestId:'rr',modelId:'gemini:lite',attempt:2,secret:'private'}}
  const reader=new ToolExecutionReader({fetcher:async url=>{
    calls.push(url)
    if(denied)return new Response('',{status:403})
    if(!url.includes('/events?'))return Response.json({sessionId:'s1',runId:'r1',lastSequence:events.length,status:'COMPLETED'})
    const after=Number(new URL(url,'http://localhost').searchParams.get('after'))
    return Response.json(events.slice(after,after+100))
  }})
  reader.open('s1','r1')
  assert.equal(calls.length,0)
  await reader.read()
  assert.equal(reader.state.complete,false)
  await reader.read()
  assert.equal(reader.state.complete,true)
  assert.match(modelRouteRows(reader.state.models,'COMPLETED')[0].text,/备用已响应/)
  assert.doesNotMatch(JSON.stringify(reader.state),/private/)
  denied=true
  await reader.read()
  assert.equal(reader.state.denied,true)
  assert.deepEqual(reader.state.models,[])
  reader.close()
})

test('a missing page cannot produce a successful model receipt before the gap is repaired', async () => {
  const {ToolExecutionReader}=await import(modulePath)
  let gap=true
  const receipt={sequence:2,type:'MODEL_ATTEMPT_COMPLETED',payload:{modelRequestId:'rr',modelId:'gemini:lite',attempt:1}}
  const reader=new ToolExecutionReader({fetcher:async url=>Response.json(url.includes('/events?')
    ? gap ? [receipt] : [{sequence:1,type:'RUN_STARTED'},receipt]
    : {sessionId:'s1',runId:'r1',lastSequence:2,status:'COMPLETED'})})
  reader.open('s1','r1')
  await reader.read()
  assert.equal(reader.state.complete,false)
  assert.deepEqual(reader.state.models,[])
  gap=false
  await reader.read()
  assert.equal(reader.state.complete,true)
  assert.equal(reader.state.models.length,1)
  reader.close()
})
test('orders reply-process steps by sequence and summarises actions with elapsed time',async()=>{
  const {toolRows,processSteps,processSummary,processHeading,processElapsed,processDuration}=await import(modulePath)
  const rows=toolRows([{type:'TOOL_COMPLETED',sequence:5,payload:{callId:'w',tool:'create_artifact'}},{type:'TOOL_COMPLETED',sequence:3,payload:{callId:'r',tool:'read_workspace_file'}}])
  const steps=processSteps([{key:'m',text:'gpt（已响应）',seq:1,status:'returned'}],rows)
  assert.deepEqual(steps.map(step=>step.label),['思考','读取文件','写入'])
  assert.equal(processSummary(steps),'已读取文件，已写入文件')
  assert.equal(processSummary(steps.slice(0,1)),'已完成模型推理')
  assert.equal(processElapsed(199000),'3分19秒')
  assert.equal(processHeading('COMPLETED',false,199000),'已完成，用时 3分19秒')
  assert.equal(processHeading('RUNNING',true,4000),'正在处理，已用时 4秒')
  assert.equal(processHeading('ERROR',false,null),'运行失败')
  assert.equal(processDuration('2026-12-02T00:55:12.104','2026-12-02T00:55:17.411'),5307)
})
test('retains redacted argsSummary and resultSummary across durable events and process steps',async()=>{
  const {toolRows,processSteps}=await import(modulePath)
  const rows=toolRows([
    {sequence:2,type:'TOOL_STARTED',payload:{callId:'c1',tool:'create_artifact',agent:'main',argsSummary:'{"filename": "note.md", "content": "[正文 12 字]"}'}},
    {sequence:3,type:'TOOL_COMPLETED',payload:{callId:'c1',tool:'create_artifact',agent:'main',durationMs:28,resultSummary:'{"id": "f1", "name": "note.md"}'}}
  ])
  assert.equal(rows[0].args,'{"filename": "note.md", "content": "[正文 12 字]"}')
  assert.equal(rows[0].result,'{"id": "f1", "name": "note.md"}')
  const steps=processSteps([],rows)
  assert.equal(steps[0].desc,'note.md')
})
test('maps employee directory listing tools to query labels',async()=>{
  const {toolTitle,toolKind}=await import(modulePath)
  assert.equal(toolTitle('list_employees'),'查询人员名单')
  assert.equal(toolKind('list_employees').kind,'query')
  assert.equal(toolTitle('find_employees_by_name'),'按姓名查询人员')
  assert.equal(toolKind('find_employees_by_name').kind,'query')
  assert.equal(toolTitle('propose_collection_dispatch'),'生成采集派单提议')
  assert.equal(toolKind('propose_collection_dispatch').kind,'write')
})

test('extracts DeepSeek Harness reasoning previews, merges live thinking deltas and builds nested tool call trees', async () => {
  const {
    INITIAL_VISIBLE_SUBCALLS,
    extractReasoningPreview,
    formatToolIoPayload,
    mergeModelEvents,
    modelRouteRows,
    toolRows,
    buildHarnessProcessTree,
    buildHarnessTurnMeta,
    deriveTurnUsageStats
  } = await import(modulePath)

  assert.equal(INITIAL_VISIBLE_SUBCALLS, 24)
  assert.equal(
    extractReasoningPreview('**第一步：核对人员**\n查询陈二在岗状态\n\n**第二步：创建派单**\n正在写入派单参数', true),
    '第一步：核对人员'
  )
  assert.equal(
    extractReasoningPreview('**第一步：核对人员**\n查询陈二在岗状态\n\n**第二步：创建派单**', false),
    '第一步：核对人员'
  )

  const liveModels = [
    { type: 'MODEL_ATTEMPT_STARTED', agent: 'supervisor-main', modelRequestId: 'req-1', modelId: 'deepseek:chat', provider: 'deepseek', attempt: 1 },
    { type: 'MODEL_THINKING_DELTA', agent: 'supervisor-main', modelRequestId: 'req-1', modelId: 'deepseek:chat', provider: 'deepseek', attempt: 1, thinkingSummary: '**核对人员**\n先查陈二工号\n\n**准备派单**\n地点武汉市区' },
    { type: 'MODEL_ATTEMPT_STARTED', agent: 'collection-specialist', parentCallId: 'call-delegate', modelRequestId: 'req-sub', modelId: 'deepseek:chat', provider: 'deepseek', attempt: 1 },
    { type: 'MODEL_THINKING_DELTA', agent: 'collection-specialist', parentCallId: 'call-delegate', modelRequestId: 'req-sub', modelId: 'deepseek:chat', provider: 'deepseek', attempt: 1, thinkingSummary: '校验采集设备归属' }
  ]
  const liveRoutes = modelRouteRows(mergeModelEvents([], liveModels), 'RUNNING')
  assert.equal(liveRoutes.length, 2)
  assert.equal(liveRoutes[0].status, 'calling')
  assert.match(liveRoutes[0].thinkingSummary, /核对人员/)
  assert.equal(liveRoutes[1].parentCallId, 'call-delegate')

  // Once durable MODEL_ATTEMPT_COMPLETED arrives, live deltas for that attempt deduplicate cleanly
  const durableModels = [
    { sequence: 1, type: 'MODEL_ATTEMPT_STARTED', payload: { agent: 'supervisor-main', modelRequestId: 'req-1', modelId: 'deepseek:chat', provider: 'deepseek', attempt: 1 } },
    { sequence: 2, type: 'MODEL_ATTEMPT_COMPLETED', payload: { agent: 'supervisor-main', modelRequestId: 'req-1', modelId: 'deepseek:chat', provider: 'deepseek', attempt: 1, firstContentMs: 320, durationMs: 910, thinkingSummary: '最终思考摘要：确认陈二可派单' } }
  ]
  const mergedAfterDurable = mergeModelEvents(durableModels, liveModels)
  const settledRoutes = modelRouteRows(mergedAfterDurable, 'COMPLETED')
  const mainRoutes = settledRoutes.filter(r => r.agent === 'supervisor-main')
  assert.equal(mainRoutes.length, 1)
  assert.equal(mainRoutes[0].thinkingSummary, '最终思考摘要：确认陈二可派单')
  assert.equal(mainRoutes[0].firstContentMs, 320)

  const tools = toolRows([
    { sequence: 3, type: 'TOOL_STARTED', payload: { callId: 'call-delegate', tool: 'delegate_resource_ops', agent: 'supervisor-main', argsSummary: '{"specialist":"resource-ops","question":"给陈二派武汉市区100张采集单"}' } },
    { sequence: 4, type: 'TOOL_COMPLETED', payload: { callId: 'sub-1', tool: 'find_employees_by_name', agent: 'resource-ops', parentCallId: 'call-delegate', durationMs: 18, argsSummary: '{"name":"陈二"}', resultSummary: '{"employeeNumber":"COL-007"}' } },
    { sequence: 5, type: 'TOOL_ERROR', payload: { callId: 'sub-2', tool: 'dispatch_collection_task', agent: 'resource-ops', parentCallId: 'call-delegate', durationMs: 24, argsSummary: '{"employeeName":"陈二","city":"武汉市区","imageCount":100}', resultSummary: '该员工当前无可用采集设备' } },
    { sequence: 6, type: 'TOOL_COMPLETED', payload: { callId: 'call-delegate', tool: 'delegate_resource_ops', agent: 'supervisor-main', durationMs: 65, resultSummary: '[子助手已返回 42 字]' } }
  ])

  const tree = buildHarnessProcessTree(settledRoutes, tools, { active: false })
  assert.equal(tree.length, 2)
  assert.equal(tree[0].nodeType, 'reasoning')
  assert.equal(tree[0].hasThinking, true)
  assert.equal(tree[1].nodeType, 'tool')
  assert.equal(tree[1].id, 'call-delegate')
  // Delegate node contains 1 child reasoning step + 2 child tool calls
  assert.equal(tree[1].children.length, 3)
  const failedSubTool = tree[1].children.find(c => c.id === 'sub-2')
  assert.equal(failedSubTool.target, '陈二 · 武汉市区 · 100张')
  assert.equal(failedSubTool.errorPreview, '该员工当前无可用采集设备')
  assert.match(formatToolIoPayload('{"name":"陈二"}'), /\n  "name": "陈二"\n/)

  const bgTaskTree = buildHarnessProcessTree([], toolRows([
    { sequence: 1, type: 'TOOL_COMPLETED', payload: { callId: 'bg-1', tool: 'get_background_task', agent: 'supervisor-main', argsSummary: '{"itemId":"5a464243-f880-38cb"}' } }
  ]))
  assert.equal(bgTaskTree[0].target, '5a464243-f880-38cb')
  assert.equal(bgTaskTree[0].underlineTarget, true)

  const meta = buildHarnessTurnMeta(tree, tools, settledRoutes)
  assert.equal(meta.toolCount, 3)
  assert.equal(meta.failedCount, 1)
  assert.equal(meta.subagentCount, 1)

  const stats = deriveTurnUsageStats(
    { modelCompletions: [{ type: 'MODEL_COMPLETED', payload: { inputTokens: 420, outputTokens: 95 } }] },
    settledRoutes,
    tools,
    1850
  )
  assert.equal(stats.totalTokens, 515)
  assert.equal(stats.inputTokens, 420)
  assert.equal(stats.outputTokens, 95)
  assert.equal(stats.firstContentMs, 320)
})

test('Vue and React process timelines share DeepSeek Harness ReasoningRow and IN/OUT ioCard structure', () => {
  const fs = require('node:fs')
  const path = require('node:path')
  const vueNode = fs.readFileSync(path.resolve(__dirname, '../src/components/chat/HarnessProcessNode.vue'), 'utf8')
  const vueTimeline = fs.readFileSync(path.resolve(__dirname, '../src/components/chat/ToolExecutionTimeline.vue'), 'utf8')
  const reactTimeline = fs.readFileSync(path.resolve(__dirname, '../../frontend-agent/src/ExecutionTimeline.jsx'), 'utf8')

  for (const src of [vueNode, reactTimeline]) {
    assert.match(src, /dsh-think-body/)
    assert.match(src, /dsh-io-card/)
    assert.match(src, /dsh-io-grid/)
    assert.match(src, /dsh-subcall-list/)
    assert.match(src, /展开其余/)
    assert.match(src, />输入</)
    assert.match(src, />输出</)
  }
  assert.match(vueTimeline, /buildHarnessProcessTree/)
  assert.match(reactTimeline, /buildHarnessProcessTree/)
})
