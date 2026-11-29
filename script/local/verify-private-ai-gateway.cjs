// Exercise real account-owned gateway installations and model/tool calls through both frontends.
const fs=require('fs'),path=require('path'),assert=require('assert/strict'),crypto=require('crypto'),Module=require('module');
const original=Module._load;Module._load=function(name,...args){return original.call(this,name==='playwright'?'playwright-core':name,...args)};
const root=path.resolve(__dirname,'../..'),dir=path.join(root,'work/private-ai-gateway-8080');
const {chromium,base,login}=require(path.join(root,'work/business-flow-current/browser-base.cjs'));
const revision=require('child_process').execFileSync('git',['rev-parse','HEAD'],{cwd:root,encoding:'utf8'}).trim();
const report={revision,fromStartTime:new Date().toISOString(),site:base,passed:false,accounts:[]};
report.gatewayAccessLog='/var/log/higress/gateway.log';
report.gatewayAccessOffset=Number(require('child_process').execFileSync('docker',['exec','doorhandle-monolith-higress-1','stat','-c','%s',report.gatewayAccessLog],{encoding:'utf8'}).trim());
const save=()=>fs.writeFileSync(path.join(dir,'business-receipt.json'),JSON.stringify(report,null,2)+'\n');
const delay=ms=>new Promise(r=>setTimeout(r,ms));
async function request(owner,url,method='GET',body,extra={}){
 return owner.page.evaluate(async({url,method,body,extra,context})=>{
  const headers={'X-Account-Context':context,...extra};
  if(method!=='GET'){headers['X-Request-ID']=crypto.randomUUID();headers['X-XSRF-TOKEN']=decodeURIComponent(document.cookie.split('; ').find(x=>x.startsWith('XSRF-TOKEN='))?.split('=').slice(1).join('=')||'')}
  if(body!==undefined)headers['Content-Type']='application/json';
  const r=await fetch(url,{method,headers,body:body===undefined?undefined:JSON.stringify(body),signal:AbortSignal.timeout(45000)});return {status:r.status,body:await r.json()};
 },{url,method,body,extra,context:owner.context})
}
async function call(...args){const r=await request(...args);assert(r.status>=200&&r.status<300&&!(r.body.code>=400),args[1]+' HTTP '+r.status+' '+(r.body.message||''));return r.body}
async function poll(fn,timeout=90000){const until=Date.now()+timeout;while(Date.now()<until){const v=await fn();if(v)return v;await delay(1000)}throw Error('Expected terminal state was not observed')}
async function install(owner){
 const endpoint='/api/agent/mcp/fetch',headers={'X-MCP-Action':'update'};let state=await call(owner,endpoint);const before={status:state.status,enabled:state.enabled,revision:state.revision,operationId:state.operationId,storedBytes:state.lifecycle?.storedBytes,quotaBytes:state.lifecycle?.quotaBytes};
 assert.equal(state.transport,'STREAMABLE_HTTP');assert.equal(state.executionReceipts.supported,true);assert.equal(state.executionReceipts.pendingCount,0);
 if(state.status!=='INSTALLED'||state.requiresMigration||state.upgradeAvailable){
  await call(owner,endpoint+'/install','POST',{expectedRevision:state.revision,requestId:crypto.randomUUID(),licenseAccepted:true},headers);
  state=await poll(async()=>{const x=await call(owner,endpoint);return ['INSTALLED','ERROR','CANCELLED'].includes(x.status)?x:null});assert.equal(state.status,'INSTALLED',state.errorCode);assert.equal(state.requiresMigration,false);
 }
 const probe=await call(owner,endpoint+'/probe','POST',undefined,headers);assert(probe.connected);
 if(!state.enabled)state=await call(owner,endpoint+'/enabled','POST',{expectedRevision:state.revision,enabled:true},headers);
 await owner.page.goto(base+'/#/agent/mcp');await owner.page.getByRole('heading',{name:'MCP 工具',exact:true}).waitFor();await owner.page.getByRole('button',{name:'停用本人 MCP',exact:true}).waitFor();
 await owner.page.screenshot({path:path.join(dir,owner.role+'-mcp.png'),fullPage:true,animations:'disabled'});
 return {before,installationId:state.operationId,transport:state.transport,enabled:state.enabled};
}
async function run(owner,react){
 const previous=new Set((await call(owner,'/api/agent/mcp/fetch')).executionReceipts.items.map(r=>r.executionId));
 const id=(await call(owner,'/api/chat-assistant/sessions','POST',{})).data.sessionId;
 report.accounts.find(a=>a.role===owner.role).sessionId=id;save();
 await call(owner,'/api/chat-assistant/sessions/'+id+'/title','PUT',{title:'公开网页资料核对'});
 await owner.page.goto(base+(react?'/agent-ui/?sessionId=':'/#/agent/chat?sessionId=')+id);
 const preferred='openai-official:gpt-6.2-sol';
 await owner.page.waitForFunction(model=>{const e=document.querySelector('select[aria-label="使用模型"]');return e&&[...e.options].some(o=>o.value===model||o.textContent.includes('gpt-6.2-sol'))},preferred);
 const select=owner.page.getByRole('combobox',{name:'使用模型',exact:true});
 if(!await select.isDisabled()&&await select.inputValue()!==preferred){const pending=owner.page.waitForResponse(r=>r.url().endsWith('/'+id+'/model-selection')&&r.request().method()==='POST');await select.selectOption(preferred);assert.equal((await pending).status(),200)}
 else assert.match(await select.locator('option:checked').textContent(),/gpt-6\.2-sol/);
 const traceId=crypto.randomBytes(16).toString('hex'),traceparent='00-'+traceId+'-'+crypto.randomBytes(8).toString('hex')+'-01';
 await owner.page.route('**/'+id+'/inputs',route=>route.continue({headers:{...route.request().headers(),traceparent}}));
 const prompt='请用 mcp__fetch__fetch 读取公开网页 https://example.com/ ，告诉我网页标题，并用一句中文概括用途。只读查询，不创建业务任务。';
 await owner.page.locator(react?'.composer-area textarea':'textarea.composer-textarea').fill(prompt);
 const queued=owner.page.waitForResponse(r=>r.url().endsWith('/'+id+'/inputs')&&r.request().method()==='POST');await owner.page.getByRole('button',{name:'发送消息',exact:true}).click();assert.equal((await queued).status(),200);
 const row=await poll(async()=>{const rows=await call(owner,'/api/agent/runs?sessionId='+id);return rows.find(r=>['COMPLETED','ERROR','CANCELLED','INTERRUPTED'].includes(r.status))},150000);
 assert.equal(row.status,'COMPLETED');
 const events=await call(owner,'/api/agent/runs/'+row.runId+'/events?limit=100');
 assert(events.some(e=>e.type==='MODEL_ATTEMPT_COMPLETED'&&e.payload?.modelId===preferred));assert(events.some(e=>e.type==='TOOL_COMPLETED'&&e.payload?.tool==='mcp__fetch__fetch'&&e.payload?.result==='SUCCESS'));
 const answer=(await call(owner,'/api/chat-assistant/sessions/'+id)).data.messages.filter(m=>m.role==='assistant').at(-1)?.content;assert.match(answer,/Example Domain/i);
 const state=await call(owner,'/api/agent/mcp/fetch');const receipt=state.executionReceipts.items.find(r=>r.purpose==='CALL'&&!previous.has(r.executionId));
 assert(receipt,'No account-owned CALL receipt');assert.equal(receipt.transport,'STREAMABLE_HTTP');assert(receipt.exitVerified&&receipt.cleanupConfirmed);assert.equal(state.executionReceipts.pendingCount,0);
 await owner.page.screenshot({path:path.join(dir,owner.role+(react?'-react.png':'-vue.png')),fullPage:true,animations:'disabled'});
 return {sessionId:id,runId:row.runId,traceId,frontend:react?'React':'Vue',model:preferred,answerContainsTitle:true,executionId:receipt.executionId,exitVerified:true,cleanupConfirmed:true};
}
(async()=>{
 assert.equal(base,'http://127.0.0.1:8080');const deployed=JSON.parse(fs.readFileSync(path.join(dir,'deployment.json')));assert(deployed.passed);
 assert.equal(require('child_process').execFileSync('git',['diff',deployed.revision,revision,'--','deploy','script/local/enable-private-ai-gateway.py','script/local/deploy-cdhc-8080.py'],{cwd:root,encoding:'utf8'}),'');report.deploymentRevision=deployed.revision;
 const browser=await chromium.launch({executablePath:'/usr/bin/google-chrome',args:['--no-sandbox','--no-proxy-server']});const owners=[];
 try{
  for(const role of ['SUPERVISOR','INSPECTOR']){
   const owner=await login(browser,role);owners.push(owner);const errors=[];owner.page.on('pageerror',e=>errors.push(e.message));
   await owner.page.locator('.home-page h1').waitFor();await owner.page.locator('.dashboard-loading-strip').waitFor({state:'hidden'});
   const account={role,login:true};report.accounts.push(account);save();account.mcp=await install(owner);save();account.agent=await run(owner,role==='INSPECTOR');assert.deepEqual(errors,[]);save();
   for(const url of ['/mcp/fetch/mcp','/llm/openai/v1/responses'])assert.equal((await owner.page.context().request.get(base+url)).status(),404);
   account.gatewayNotBrowserAccessible=true;save();
  }
  for(let i=0;i<2;i++){
   const other=report.accounts[1-i].agent.sessionId;const denied=await request(owners[i],'/api/chat-assistant/sessions/'+other);assert([403,404].includes(denied.body.code||denied.status));report.accounts[i].crossAccountDenied=true;
  }
  // Keep account installation and immutable audits; archive only these two finished verification conversations.
  for(let i=0;i<2;i++){await call(owners[i],'/api/chat-assistant/sessions/'+report.accounts[i].agent.sessionId+'/archive','PUT');report.accounts[i].conversationArchived=true}
  report.passed=true;save();
 }catch(e){report.error=e.message;for(let i=0;i<owners.length;i++)await owners[i].page.screenshot({path:path.join(dir,'failure-'+i+'.png'),fullPage:true}).catch(()=>{});save();throw e}finally{await browser.close()}
 console.log(JSON.stringify({passed:true,accounts:report.accounts.map(a=>({role:a.role,runId:a.agent.runId,transport:a.mcp.transport}))}));
})().catch(e=>{console.error(e.stack);process.exitCode=1});
