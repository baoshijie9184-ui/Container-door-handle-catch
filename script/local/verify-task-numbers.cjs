// Actual local UI journeys. Each write is recorded before the next step; no formal assignment is approved.
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict');
const {randomUUID,createHash}=require('node:crypto'),{execFileSync}=require('node:child_process');
const {chromium}=require('playwright-core');
const root=path.resolve(__dirname,'../..'),out=path.join(root,'work/task-numbers-8080');
const base='http://127.0.0.1:8080',sessions='/api/chat-assistant/sessions',skills='/api/agent/skills';
const creds=Object.fromEntries(fs.readFileSync(path.join(root,'work/test-access/credentials-8080.txt'),'utf8').trim().split(/\r?\n/).map(s=>s.split(/=(.*)/).slice(0,2)));
const phase=process.argv[2]||'core',file=path.join(out,phase+'-browser.json');
assert(!fs.existsSync(file),'Existing receipt must be reconciled, never overwritten or blindly replayed');
const revision=execFileSync('git',['rev-parse','HEAD'],{cwd:root,encoding:'utf8'}).trim();
assert.equal(JSON.parse(fs.readFileSync(path.join(out,'deployment.json'))).revision,revision);
const report={revision,phase,site:base,startedAt:new Date().toISOString(),sessions:[],steps:[],errors:[]};
const save=()=>fs.writeFileSync(file,JSON.stringify(report,null,2)+'\n',{mode:0o600});
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
async function poll(fn,ms=210000){const end=Date.now()+ms;while(Date.now()<end){const r=await fn();if(r)return r;await sleep(900)}throw Error('No terminal result within '+ms+' ms');}
async function request(o,url,method='GET',body,extra={}){
 return o.page.evaluate(async({url,method,body,extra,context})=>{
  const headers={'X-Account-Context':context,...extra};
  if(method!=='GET'){headers['X-Request-ID']=crypto.randomUUID();const csrf=document.cookie.split('; ').find(v=>v.startsWith('XSRF-TOKEN='));if(csrf)headers['X-XSRF-TOKEN']=decodeURIComponent(csrf.slice(11));}
  if(body!==undefined)headers['Content-Type']='application/json';
  const r=await fetch(url,{method,headers,body:body===undefined?undefined:JSON.stringify(body),signal:AbortSignal.timeout(30000)});
  const raw=await r.text();let data;try{data=JSON.parse(raw)}catch{data={bytes:raw.length}}
  return {status:r.status,data};
 },{url,method,body,extra,context:o.context});
}
async function api(...args){const r=await request(...args);assert(r.status>=200&&r.status<300&&!(r.data?.code>=400),args[1]+' HTTP '+r.status+' '+(r.data?.message||r.data?.msg||''));return typeof r.data?.code==='number'&&Object.hasOwn(r.data,'data')?r.data.data:r.data;}
const denied=r=>[403,404].includes(r.status)||[403,404].includes(r.data?.code);
const board=s=>'/api/agent/conversations/'+s+'/workbench';
async function login(b,role){const context=await b.newContext({viewport:{width:1440,height:1000}}),page=await context.newPage();page.setDefaultTimeout(25000);await page.goto(base+'/#/login');await page.locator('[name=username]').fill(creds[role+'_USERNAME']);await page.locator('[name=password]').fill(creds[role+'_PASSWORD']);await page.getByRole('button',{name:'登录系统',exact:true}).click();await page.waitForURL('**/#/home');const check=(await (await page.request.get(base+'/api/auth/check')).json()).data;assert.equal(check.username,creds[role+'_USERNAME']);await page.locator('.home-page h1').waitFor();return {page,context:check.accountContext,role,account:check.username};}
async function open(o,s,react=false){o.s=s;o.react=react;await o.page.goto(base+(react?'/agent-ui/?sessionId=':'/#/agent/chat?sessionId=')+s);await o.page.locator(react?'.composer-area textarea':'textarea.composer-textarea').waitFor();}
async function chat(o,title,react=false){const c=await api(o,sessions,'POST',{});report.sessions.push({id:c.sessionId,role:o.role,title});save();await api(o,sessions+'/'+c.sessionId+'/title','PUT',{title});await open(o,c.sessionId,react);return c.sessionId;}
async function mode(o,value){const select=o.page.getByRole('combobox',{name:'审批模式',exact:true});await poll(async()=>await select.count()&&!await select.isDisabled()&&await select.inputValue(),25000);if(await select.inputValue()!==value){const flight=o.page.waitForResponse(r=>r.url().endsWith('/'+o.s+'/approval-mode')&&r.request().method()==='POST');await select.selectOption(value);assert.equal((await flight).status(),200);}assert.equal((await api(o,'/api/agent/conversations/'+o.s+'/approval-mode')).mode,value);}
async function turn(o,label,prompt,expected,manual=false){
 const s=o.s,p=o.page,old=await api(o,sessions+'/'+s),prev=new Set((await api(o,'/api/agent/runs?sessionId='+s)).map(x=>x.runId));
 const row={label,role:o.role,sessionId:s,prompt,startedAt:new Date().toISOString(),reviews:[]};report.steps.push(row);save();
 await p.locator(o.react?'.composer-area textarea':'textarea.composer-textarea').fill(prompt);
 const flight=p.waitForResponse(r=>r.url().endsWith('/'+s+'/inputs')&&r.request().method()==='POST');await p.getByRole('button',{name:'发送消息',exact:true}).click();row.queueHttp=(await flight).status();assert.equal(row.queueHttp,200);save();
 const handled=new Set();let work;
 await poll(async()=>{
  work=await api(o,board(s));const top=work.items.find(i=>i.kind==='EXECUTION');
  if(work.items.some(i=>['CHILD','EXECUTION'].includes(i.kind)&&i.status==='NEEDS_REVIEW'))throw Error('Execution needs recovery review: '+label);
  for(const q of work.items.filter(i=>i.kind==='QUESTION'&&i.status==='PENDING'&&!handled.has(i.id))){
   assert(manual,'Unexpected human input: '+label);const text=q.data?.text||'';
   assert(/get_task_detail|delegate_detection_quality|get_background_task|search_detection_tasks|load_skill_through_path/.test(text)&&!/propose_|edit_report|create_report/.test(text),'Unrecognized manual tool; leave pending');
   const allow=p.getByRole('button',{name:'允许本次调用',exact:true});if(!await allow.count()){const opener=p.getByRole('button',{name:/打开任务面板|查看待确认工具|查看工具审查|打开工作台/});if(await opener.count()===1)await opener.click();}
   await allow.first().click();handled.add(q.id);row.reviews.push({id:q.id,text});save();
  }
  const rows=(await api(o,'/api/agent/runs?sessionId='+s)).filter(r=>!prev.has(r.runId));
  if((!top||top.status==='COMPLETED')&&rows.some(r=>r.status==='COMPLETED'))return true;
  if(top?.status==='CANCELLED'||rows.some(r=>['ERROR','FAILED'].includes(r.status)))throw Error('Run failed: '+label);
 });
 const ledger=await poll(async()=>{const x=await api(o,sessions+'/'+s);return x.messages.length>old.messages.length&&x.messages.at(-1)?.role==='assistant'&&x},12000);
 const last=ledger.messages.at(-1);row.savedContent=last.content;row.answer=last.messageType==='AGENT_CARDS'?JSON.parse(last.content).text:last.content;row.userMessagesAdded=ledger.messages.filter(m=>m.role==='user').length-old.messages.filter(m=>m.role==='user').length;
 assert.equal(row.userMessagesAdded,1,'Internal continuation appeared as a human message');
 const roots=(await api(o,'/api/agent/runs?sessionId='+s)).filter(r=>!prev.has(r.runId));
 const ids=[...new Set([...roots.map(r=>r.runId),...work.items.filter(i=>i.kind==='CHILD'&&i.data?.runId).map(i=>i.data.runId)])];
 row.traces=[];
 for(const id of ids){const events=await api(o,'/api/agent/runs/'+id+'/events?limit=100');row.traces.push({runId:id,events:events.map(e=>({type:e.type,tool:e.payload?.tool,result:e.payload?.result,model:e.payload?.modelId,error:e.payload?.errorCode}))});}
 save();if(expected)assert(row.traces.some(t=>t.events.some(e=>e.type==='TOOL_COMPLETED'&&e.tool===expected&&(e.result===undefined||e.result==='SUCCESS'))),'Successful tool missing: '+expected);
 await p.reload({waitUntil:'domcontentloaded'});await p.locator(o.react?'.composer-area textarea':'textarea.composer-textarea').waitFor();
 assert((await api(o,sessions+'/'+s)).messages.some(m=>m.content===row.savedContent),'Answer lost after reload');
 const fragment=row.answer.replace(/[#*`\s]/g,'').slice(0,25);await poll(async()=>(await p.locator('body').innerText()).replace(/[#*`\s]/g,'').includes(fragment),12000);
 await p.screenshot({path:path.join(out,label+'.png'),fullPage:true});row.finishedAt=new Date().toISOString();save();return row;
}
async function scenario(name,fn){try{await fn();console.log(name+' PASS')}catch(e){report.errors.push({name,message:e.message});save();console.log(name+' FAIL '+e.message.split('\n')[0]);}}

(async()=>{
 const browser=await chromium.launch({headless:true,executablePath:'/usr/bin/google-chrome',args:['--no-proxy-server']});
 let sup,emp;
 try{
  sup=await login(browser,'SUPERVISOR');emp=await login(browser,'INSPECTOR');
  const canonical='det_folder_71d1eacaee2246aca155814d99fe1465';
  const baseline=await api(sup,'/api/detection/tasks/'+canonical);report.sample={taskId:canonical,uploadNumber:baseline.uploadNumber,detectionNumber:baseline.detectionNumber,verificationNumber:baseline.verificationNumber};save();
  assert.match(baseline.detectionNumber,/^JC-\d{3,}$/);assert.match(baseline.verificationNumber,/^JY-\d{3,}$/);
  for(const o of [sup,emp]){
   await scenario(o.account+'-references',async()=>{
    for(const number of [baseline.detectionNumber,baseline.verificationNumber]){
     const ref=await api(o,'/api/detection/task-references?ids='+number);assert.equal(ref.length,1);assert.equal(ref[0].taskId,canonical);assert.equal(ref[0].taskNumber,number);
     const detail=await api(o,'/api/detection/tasks/'+number+'/trace');assert.equal(detail.taskId,canonical);assert.equal(detail.taskNumber,number);assert(detail.stageHistory.some(x=>x.number===number));
     const search=await api(o,'/api/detection/board?keyword='+number+'&page=1&size=20');assert(search.items.some(x=>x.taskId===canonical));
    }
    const uploads=await api(o,'/api/detection/board/uploads?scope=mine&page=1&size=20');assert(uploads.items.length);assert(uploads.items.every(x=>/^SC-\d{3,}$/.test(x.taskNumber)));
    await o.page.goto(base+'/#/inspection/history?keyword='+baseline.detectionNumber);await poll(async()=>(await o.page.locator('body').innerText()).includes(baseline.detectionNumber),20000);await o.page.screenshot({path:path.join(out,o.account+'-检测记录.png'),fullPage:true});
    report.steps.push({label:o.account+'-lookup-and-history',numbers:report.sample,uploadRows:uploads.items.length});save();
   });
   await scenario(o.account+'-agent-short-reference',async()=>{
    await chat(o,'检测与人工校验编号核对',o===emp);
    await turn(o,o.account+'短号查询',`请使用工具查询检测任务 ${baseline.detectionNumber} 的详情，说明上传、检测和人工校验分别对应哪个短号，以及图片数量和人工校验结论。保持业务记录。`,'get_task_detail');
    for(const react of [false,true]){await open(o,o.s,react);await poll(async()=>(await o.page.locator('body').innerText()).includes(baseline.detectionNumber),15000);await o.page.screenshot({path:path.join(out,o.account+(react?'-React':'-Vue')+'-短号.png'),fullPage:true});}
   });
  }
  await scenario('cross-account-rejected',async()=>{
   let foreign;
   for(let page=1;page<=4&&!foreign;page++){
    const list=await api(sup,'/api/detection/board?page='+page+'&size=100');if(!list.items.length)break;
    const rows=await api(emp,'/api/detection/task-references?ids='+list.items.map(x=>x.taskId).join(','));const visible=new Set(rows.map(x=>x.taskId));foreign=list.items.find(x=>x.detectionNumber&&!visible.has(x.taskId));
   }
   assert(foreign,'A denied task is required for this acceptance');
   assert.deepEqual(await api(emp,'/api/detection/task-references?ids='+foreign.detectionNumber),[]);
   assert(denied(await request(emp,'/api/detection/tasks/'+foreign.detectionNumber+'/trace')));report.steps.push({label:'cross-account-rejected',number:foreign.detectionNumber});save();
  });
  await scenario('old-report-source-preserved',async()=>{
   const r=await api(emp,'/api/detection/reports/qr-7df277b9-c465-4931-81c3-301c5178c71e');assert.equal(r.status,'DRAFT');assert.equal(r.version,2);assert.equal(r.taskId,canonical);assert.equal(r.taskNumber,baseline.detectionNumber);
   await emp.page.goto(base+'/#/quality/reports?reportId='+r.reportId);await poll(async()=>(await emp.page.locator('body').innerText()).includes(r.taskNumber),20000);await emp.page.screenshot({path:path.join(out,'报告关联短号.png'),fullPage:true});report.steps.push({label:'old-report-source-preserved',reportId:r.reportId,version:r.version,taskNumber:r.taskNumber,sourceSha256:r.sourceSha256});save();
  });
  assert.deepEqual(await api(sup,'/api/detection/tasks/'+canonical),baseline,'Read-only acceptance changed the task');
 }catch(e){report.errors.push({name:'journey',message:e.message});save();}
 finally{
  for(const entry of report.sessions){const o=entry.role==='SUPERVISOR'?sup:emp;if(!o)continue;try{const state=await api(o,board(entry.id));if(state.items.some(i=>i.kind==='EXECUTION'&&i.status==='RUNNING'))throw Error('Run is still active; preserve session');await api(o,sessions+'/'+entry.id+'/archive','PUT',{});entry.archived=true;}catch(e){report.errors.push({name:'archive',message:e.message});}}
  report.passed=report.errors.length===0;report.finishedAt=new Date().toISOString();save();await browser.close();
 }
 console.log(JSON.stringify({passed:report.passed,steps:report.steps.length,errors:report.errors}));if(!report.passed)process.exitCode=1;
})().catch(e=>{console.error(e.message);process.exitCode=1});
