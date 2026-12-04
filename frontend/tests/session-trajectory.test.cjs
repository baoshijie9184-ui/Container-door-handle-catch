const {test}=require('node:test')
const assert=require('node:assert/strict')
const modulePath=require('node:url').pathToFileURL(require('node:path').resolve(__dirname,'../src/utils/sessionTrajectory.js')).href
test('builds trajectory rows in turn order and filters calls, sub-calls and keywords',async()=>{
  const {buildTrajectory,filterTrajectory}=await import(modulePath)
  const run={known:true,phase:'COMPLETED',mainAgent:'main',models:[],events:[
    {sequence:2,type:'TOOL_STARTED',payload:{callId:'c1',tool:'read_workspace_file',agent:'main'}},
    {sequence:3,type:'TOOL_COMPLETED',payload:{callId:'c1',tool:'read_workspace_file',agent:'main',durationMs:40}},
    {sequence:4,type:'TOOL_COMPLETED',payload:{callId:'c2',tool:'get_task_detail',agent:'detection-task'}}]}
  const rows=buildTrajectory([{id:1,role:'user',content:'读取文件'},{id:2,role:'assistant',content:'',runId:'r1'}],{r1:run})
  assert.deepEqual(rows.map(row=>row.type),['user','tool','tool','assistant'])
  assert.equal(rows[3].text,'（仅工具调用）')
  assert.equal(rows[2].sub,true)
  assert.equal(filterTrajectory(rows,{calls:false}).length,2)
  assert.equal(filterTrajectory(rows,{subCalls:false}).length,3)
  assert.equal(filterTrajectory(rows,{keyword:'read_workspace'}).length,1)
})
test('formats trajectory tool rows with argsSummary, resultSummary and error styling',async()=>{
  const {buildTrajectory,filterTrajectory}=await import(modulePath)
  const run={known:true,phase:'COMPLETED',mainAgent:'main',models:[],events:[
    {sequence:2,type:'TOOL_STARTED',payload:{callId:'c1',tool:'get_task_detail',agent:'detection-task',argsSummary:'{"taskId": "JC-108"}'}},
    {sequence:3,type:'TOOL_COMPLETED',payload:{callId:'c1',tool:'get_task_detail',agent:'detection-task',durationMs:35,resultSummary:'{"status": "OK", "taskId": "JC-108"}'}},
    {sequence:4,type:'TOOL_STARTED',payload:{callId:'c2',tool:'read_workspace_file',agent:'main',argsSummary:'{"fileId": "missing-id"}'}},
    {sequence:5,type:'TOOL_ERROR',payload:{callId:'c2',tool:'read_workspace_file',agent:'main',durationMs:12,resultSummary:'文件不存在或无访问权限'}}
  ]}
  const rows=buildTrajectory([{id:1,role:'user',content:'查任务'},{id:2,role:'assistant',content:'已查询',runId:'r1'}],{r1:run})
  assert.equal(rows[1].toolName,'get_task_detail')
  assert.equal(rows[1].callArgs,'{"taskId": "JC-108"}')
  assert.equal(rows[1].outcomeText,'{"status": "OK", "taskId": "JC-108"}')
  assert.equal(rows[1].outcomeError,false)
  assert.equal(rows[2].outcomeText,'Error: 文件不存在或无访问权限')
  assert.equal(rows[2].outcomeError,true)
  assert.equal(filterTrajectory(rows,{keyword:'JC-108'}).length,1)
})
