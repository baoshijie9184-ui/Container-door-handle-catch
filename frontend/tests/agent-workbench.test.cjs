const test=require('node:test'),assert=require('node:assert/strict')
const {importFrontendModule}=require('./helpers/project-source.cjs')
const utility=importFrontendModule('src','utils','agentWorkbench.js')
const id='00000000-0000-0000-0000-000000000001'
test('tool review detection requires the server question marker, exact choices and a pending decision',async()=>{
 const {isWorkbenchToolReview,pendingWorkbenchToolReview,TOOL_REVIEW_ALLOW,TOOL_REVIEW_DENY}=await importFrontendModule('src','utils','workbenchToolReview.js')
 const {workbenchTaskGroups}=await utility
 const {workbenchInteractionRecords}=await importFrontendModule('src','utils','workbenchRecordPresentation.js')
 const review={id,kind:'QUESTION',status:'PENDING',revision:1,
  data:{questionType:'SINGLE',text:'工具调用待确认，请核对调用范围',options:[TOOL_REVIEW_ALLOW,TOOL_REVIEW_DENY]}}
 const question={...review,id:'00000000-0000-0000-0000-000000000002',data:{...review.data,text:'这是一道普通问题'}}
 const malformed={...review,data:{...review.data,options:[TOOL_REVIEW_ALLOW,'继续']}}
 const decided={...review,status:'ANSWERED',data:{...review.data,answer:TOOL_REVIEW_DENY}}
 assert.equal(isWorkbenchToolReview(review),true)
 assert.equal(isWorkbenchToolReview(question),false)
 assert.equal(isWorkbenchToolReview(malformed),false)
 assert.equal(pendingWorkbenchToolReview([question,decided,review]),id)
 assert.equal(pendingWorkbenchToolReview([question,malformed,decided]),'')
 assert.deepEqual(workbenchTaskGroups([question,review],{questions:false}).current,[review])
 assert.deepEqual(workbenchInteractionRecords(decided).map(record=>record.label),['工具调用信息','已保存的审查决定'])
})
test('creation workbench links open review for the current owned session in both clients',async()=>{
 const {workbenchManagementPath,availableWorkbenchTabs}=await utility
 assert.equal(availableWorkbenchTabs({enabled:true,files:true}).some(([key])=>key==='FILE'),false)
 const item={kind:'EXTERNAL_JOB',data:{managementPath:'/agent/actions',source:'DETECTION_CREATION'}}
 assert.equal(workbenchManagementPath(item,'owned.session-1'),'/agent/actions?sessionId=owned.session-1#creation-review')
 assert.equal(workbenchManagementPath(item,'../foreign'),'')
 assert.equal(workbenchManagementPath(item,''),'')
 assert.equal(workbenchManagementPath({data:{managementPath:'/detection'}},'owned'),'')
 assert.equal(workbenchManagementPath({data:{managementPath:'/inspection/tasks'}},'owned'),'/inspection/tasks')
 assert.equal(workbenchManagementPath({data:{managementPath:'https://example.invalid'}},'owned'),'')
})
test('file normalization retains unknown historical civil time without coercing an offset',async()=>{
 const {normalizeWorkbench}=await utility
 const times={created_at:'2026-10-17 11:43:52.871087',updated_at:null}
 const file={id,name:'private.md',contentType:'text/plain',bytes:7,folder:'uploads',clockStatus:'UNRESOLVED',sourceWallTimes:times}
 const value=normalizeWorkbench({items:[],files:[file]})
 assert.equal(value.files[0].clockStatus,'UNRESOLVED');assert.deepEqual(value.files[0].sourceWallTimes,times)
 times.created_at='changed';assert.equal(value.files[0].sourceWallTimes.created_at,'2026-10-17 11:43:52.871087')
 assert.throws(()=>normalizeWorkbench({items:[],files:[{...file,sourceWallTimes:{created_at:'2026-10-17T11:43:52Z'}}]}),/历史时钟信息无效/)
})
test('recovery model choice is explicit and bound to a verified configuration version',async()=>{
 const {recoveryInput}=await utility
 assert.deepEqual(recoveryInput('KEEP',{}),{})
 const state={recoveryConfigVersion:9,recoveryDefault:'dashscope:new',recoveryModels:[{id:'dashscope:new'},{id:'deepseek:new'}]}
 assert.deepEqual(recoveryInput('CURRENT_DEFAULT',state),{replacementModelId:'',replacementConfigVersion:9})
 assert.deepEqual(recoveryInput('deepseek:new',state),{replacementModelId:'deepseek:new',replacementConfigVersion:9})
 assert.throws(()=>recoveryInput('removed',state),/已不可用/)
 assert.throws(()=>recoveryInput('CURRENT_DEFAULT',{...state,recoveryModelError:'unavailable'}),/先核对/)
 assert.throws(()=>recoveryInput('CURRENT_DEFAULT',{...state,recoveryModelsLoading:true}),/先核对/)
})
test('catalog failure preserves the workbench and reconciliation never submits a mutation',async()=>{
 const {AgentWorkbenchClient,recoveryInput}=await utility
 let fails=true;const requests=[]
 const client=new AgentWorkbenchClient({fetcher:async(path,options)=>{requests.push([path,options.method]);if(path.endsWith('/capabilities'))return response({enabled:true,modelConfig:true});if(path==='/agui/models'){if(fails)throw Error('offline');return response({configVersion:9,selectedModel:'dashscope:new',models:[{id:'dashscope:new',model:'new',provider:'dashscope',configured:true},{id:'unconfigured',model:'none',configured:false}]})}return response({items:[],files:[]})}})
 try{await client.open('mine');assert.equal(client.value.enabled,true);assert.match(client.value.recoveryModelError,/尚未核对/);assert.deepEqual(recoveryInput('KEEP',client.value),{});fails=false;await client.loadRecoveryModels();assert.equal(client.value.recoveryConfigVersion,9);assert.equal(client.value.recoveryModels.length,1);assert.equal(client.value.recoveryModelError,'');assert.ok(requests.every(([,method])=>!method))}finally{client.close()}
})
test('late recovery catalog cannot overwrite another session or leave its spinner active',async()=>{
 const {AgentWorkbenchClient}=await utility
 let release,reads=0
 const client=new AgentWorkbenchClient({fetcher:async path=>path.endsWith('/capabilities')?response({enabled:true,modelConfig:true}):path==='/agui/models'?(++reads===1?new Promise(resolve=>{release=()=>resolve(response({configVersion:7,selectedModel:'old',models:[]}))}):response({configVersion:8,selectedModel:'new',models:[]})):response({items:[],files:[]})})
 try{const old=client.open('old');while(!release)await new Promise(resolve=>setImmediate(resolve));await client.open('new');release();await old;assert.equal(client.value.recoveryConfigVersion,8);assert.equal(client.value.recoveryDefault,'new');assert.equal(client.value.recoveryModelsLoading,false)}finally{client.close()}
})
const snapshot={items:[{id,kind:'QUESTION',status:'PENDING',revision:0,data:{text:'<script>plain text</script>',questionType:'TEXT'}}],files:[],lineage:{sourceSessionId:'parent'}}
const response=(body,ok=true,status=200)=>({ok,status,json:async()=>body})
test('a failed capability read is distinct from disabled and can be retried without a write',async()=>{
 const {AgentWorkbenchClient,normalizeWorkbench}=await utility
 const requests=[]
 let capability=response({},false,503)
 const client=new AgentWorkbenchClient({fetcher:async(path,options)=>{
  requests.push({path,method:options.method})
  return path.endsWith('/capabilities')?capability:response(snapshot)
 }})
 try{
  const first=client.open('mine')
  assert.equal(client.value.capabilityPending,true)
  await first
  assert.equal(client.value.capabilityPending,false)
  assert.match(client.value.capabilityError,/暂时无法读取/)
  assert.equal(client.value.enabled,false)
  capability=response({enabled:false})
  await client.open('mine')
  assert.equal(client.value.capabilityError,'')
  assert.equal(client.value.enabled,false)
  capability=response({enabled:true})
  await client.open('mine')
  assert.equal(client.value.enabled,true)
  assert.equal(client.value.loaded,true)
  assert.deepEqual(client.value.items,normalizeWorkbench(snapshot).items)
  assert.deepEqual(requests.map(row=>row.path),[
   '/api/agent/workbench/capabilities',
   '/api/agent/workbench/capabilities',
   '/api/agent/workbench/capabilities',
   '/api/agent/conversations/mine/workbench'
  ])
  assert.ok(requests.every(row=>!row.method))
 }finally{client.close()}
})
test('workbench projection validates private IDs, versions and files while preserving plain text',async()=>{const {normalizeWorkbench}=await utility;assert.equal(normalizeWorkbench(snapshot).items[0].data.text,snapshot.items[0].data.text);assert.throws(()=>normalizeWorkbench({...snapshot,items:[snapshot.items[0],snapshot.items[0]]}));assert.throws(()=>normalizeWorkbench({...snapshot,items:[{...snapshot.items[0],revision:-1}]}));assert.throws(()=>normalizeWorkbench({...snapshot,files:[{id,name:'x',bytes:-1,contentType:'text/plain'}]}))})
test('unknown answers retain request identity and never automatically resubmit',async()=>{const {AgentWorkbenchClient}=await utility;let attempts=0;const posts=[];const client=new AgentWorkbenchClient({fetcher:async(path,options)=>{if(options.method){posts.push(JSON.parse(options.body));if(++attempts===1)throw Error('network')}return response(snapshot)}});client.session='s1';client.value.enabled=true;try{await assert.rejects(()=>client.command(snapshot.items[0],'answer',{answer:'A'}));assert.equal(posts.length,1);await client.command(snapshot.items[0],'answer',{answer:'A'});assert.equal(posts.length,2);assert.equal(posts[0].requestId,posts[1].requestId)}finally{client.close()}})
test('late reads cannot replace the selected conversation',async()=>{const {AgentWorkbenchClient}=await utility;let release;const client=new AgentWorkbenchClient({fetcher:async path=>path.endsWith('/capabilities')?response({enabled:true}):path.includes('/old/')?new Promise(resolve=>release=()=>resolve(response(snapshot))):response({...snapshot,items:[]})});try{const old=client.open('old');await new Promise(resolve=>setImmediate(resolve));await client.open('new');release();await old;assert.equal(client.session,'new');assert.equal(client.value.items.length,0)}finally{client.close()}})
test('missing usage stays unknown, and values are not presented as billing',async()=>{const {tokenDisplay,workbenchRows}=await utility;assert.equal(tokenDisplay(null),'未知');assert.equal(tokenDisplay(-1),'未知');assert.equal(tokenDisplay(0),'0');assert.equal(workbenchRows([{kind:'EXECUTION',status:'NEEDS_REVIEW'}],'RECOVERY').length,1)})

test('background completion notifies once after an observed transition, without replaying history or crossing sessions',async()=>{
 const {AgentWorkbenchClient}=await utility
 let status='COMPLETED',revision=1
 const client=new AgentWorkbenchClient({fetcher:async path=>response(path.endsWith('/capabilities')?{enabled:true}:{items:[{id,kind:'CHILD',status,revision,data:{title:'专业分析'}}],files:[]})})
 try{await client.open('one');assert.deepEqual(client.value.notifications,[])
  status='RUNNING';revision++;await client.poll();assert.deepEqual(client.value.notifications,[])
  status='COMPLETED';revision++;await client.poll();assert.equal(client.value.notifications.length,1);assert.match(client.value.notifications[0].text,/专业分析：已完成/)
  await client.poll();assert.equal(client.value.notifications.length,1)
  await client.open('two');assert.deepEqual(client.value.notifications,[])
 }finally{client.close()}
})

test('interrupted child task allows recovery model switch when parent is waiting and no sibling is running',async()=>{
 const {canSelectRecoveryModel,recoveryPresentation,recoveryReviewError}=await importFrontendModule('src','utils','recoveryPresentation.js')
 const parent={id:'00000000-0000-0000-0000-000000000010',kind:'EXECUTION',status:'WAITING_CHILD',revision:3,data:{logicalTaskId:'task-main'}}
 const child={id:'00000000-0000-0000-0000-000000000011',kind:'CHILD',status:'NEEDS_REVIEW',revision:2,data:{parentId:parent.id,parentTaskId:'task-main',logicalTaskId:'task-child',modelId:'gemini:gemini-4-neon',modelConfigVersion:7}}
 const state={loaded:true,capabilities:{recovery:true,modelConfig:true},recoveryConfigVersion:8,recoveryDefault:'dashscope:qwen3.5-flash',recoveryModels:[{id:'dashscope:qwen3.5-flash',model:'qwen3.5-flash',provider:'dashscope'}],items:[parent,child]}
 assert.equal(canSelectRecoveryModel(child,state),true)
 const view=recoveryPresentation(child,state,'dashscope:qwen3.5-flash')
 assert.equal(view.canSelectModel,true)
 assert.equal(view.canResume,true)
 assert.equal(recoveryReviewError(child,state,'dashscope:qwen3.5-flash',{replacementModelId:'dashscope:qwen3.5-flash',replacementConfigVersion:8}),'')

 const runningSibling={id:'00000000-0000-0000-0000-000000000012',kind:'CHILD',status:'RUNNING',revision:1,data:{parentId:parent.id,parentTaskId:'task-main',logicalTaskId:'task-sib'}}
 assert.equal(canSelectRecoveryModel(child,{...state,items:[parent,child,runningSibling]}),false)
 assert.equal(canSelectRecoveryModel({...child,data:{parentId:parent.id,logicalTaskId:'task-child'}},state),true)
 assert.equal(canSelectRecoveryModel(child,{...state,items:[{...parent,status:'COMPLETED'},child]}),false)
})
