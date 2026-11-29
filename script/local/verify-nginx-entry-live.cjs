// Read-only browser acceptance of both frontends and business authentication at the sole 8080 entry.
const fs=require('fs'),path=require('path'),assert=require('assert/strict'),crypto=require('crypto'),Module=require('module');
const original=Module._load;Module._load=function(name,...rest){return original.call(this,name==='playwright'?'playwright-core':name,...rest)};
const root=path.resolve(__dirname,'../..'),dir=path.join(root,'work/nginx-entry-8080');
const {chromium,base,login}=require(path.join(root,'work/business-flow-current/browser-base.cjs'));
const revision=require('child_process').execFileSync('git',['rev-parse','HEAD'],{cwd:root,encoding:'utf8'}).trim();
const report={revision,site:base,passed:false,checks:[],traceIds:[],fromStartTime:new Date().toISOString()};
async function get(owner,url,extra={}){return owner.page.evaluate(async({url,context,extra})=>{const r=await fetch(url,{headers:{'X-Account-Context':context,...extra}});return {status:r.status,body:await r.json()}},{url,context:owner.context,extra})}
(async()=>{
 assert.equal(base,'http://127.0.0.1:8080');const deployment=JSON.parse(fs.readFileSync(path.join(dir,'deployment.json')));assert.equal(deployment.entry,'nginx');
 // A verification-only correction may reuse the exact deployed image and its original reports.
 const changed=require('child_process').execFileSync('git',['diff','--name-only',deployment.revision,revision],{cwd:root,encoding:'utf8'}).trim().split('\n').filter(Boolean);
 assert(changed.every(file=>file==='script/local/verify-nginx-entry-live.cjs'),'Deployment source changed; new build and verification required');
 const running=require('child_process').execFileSync('docker',['inspect','doorhandle-monolith-nginx-1','--format','{{.Image}}'],{encoding:'utf8'}).trim();assert.equal(running,deployment.image);report.deploymentRevision=deployment.revision;report.image=running;
 const browser=await chromium.launch({executablePath:'/usr/bin/google-chrome',args:['--no-sandbox','--no-proxy-server']});
 try{
  for(const role of ['SUPERVISOR','INSPECTOR']){
   const owner=await login(browser,role),errors=[];owner.page.on('pageerror',e=>errors.push(e.message));
   await owner.page.locator('.home-page h1').waitFor();
   assert.equal(await owner.page.locator('.home-page h1').innerText(),role==='SUPERVISOR'?'企业质量工作台':'我的检测工作台');
   await owner.page.locator('.dashboard-loading-strip').waitFor({state:'hidden'});
   await owner.page.waitForFunction(()=>document.querySelector('.dashboard-refresh-note')?.textContent.includes('最近更新'));
   assert.equal(await owner.page.locator('.dashboard-refresh-note .el-alert').count(),0);
   const trace=crypto.randomBytes(16).toString('hex'),headers={traceparent:'00-'+trace+'-'+crypto.randomBytes(8).toString('hex')+'-01'};
   const employees=await get(owner,'/api/employees?page=1&size=5',headers);assert.equal(employees.status,200);assert.equal(employees.body.code,200);assert(employees.body.data.records.length);report.traceIds.push(trace);
   const mcp=await get(owner,'/api/agent/mcp/fetch');assert.equal(mcp.status,200);assert.equal(mcp.body.serverKey,'fetch');assert.equal(mcp.body.transport,'STDIO');assert.equal(typeof mcp.body.status,'string');assert(Number.isSafeInteger(mcp.body.revision));
   await owner.page.screenshot({path:path.join(dir,role+'-vue.png'),fullPage:true,animations:'disabled'});
   const sessions=await get(owner,'/api/chat-assistant/sessions');assert.equal(sessions.body.code,200);assert(sessions.body.data.length,'Use existing real sessions without creating acceptance records');
   const react=await owner.page.context().newPage();react.on('pageerror',e=>errors.push(e.message));
   await react.goto(base+'/agent-ui/?sessionId='+encodeURIComponent(sessions.body.data[0].sessionId));
   await react.locator('.agent-main').waitFor();await react.getByRole('button',{name:'新建对话',exact:true}).waitFor();
   await react.locator('.workbench-skeleton').waitFor({state:'hidden'});
   await react.waitForFunction(()=>!!document.querySelector('.composer-area textarea:not([disabled]),.composer-area [contenteditable="true"]'));
   assert.equal(await react.locator('.session-error,.agent-service-gate').count(),0);assert.deepEqual(errors,[]);
   await react.screenshot({path:path.join(dir,role+'-react.png'),fullPage:true,animations:'disabled'});
   const denied=await owner.page.context().request.get(base+'/mcp/fetch/mcp');assert.equal(denied.status(),404);
   report.checks.push({role,vueLogin:true,businessApi:true,reactSessionAndComposer:true,mcpConfiguration:true,browserCannotAccessGateway:true});
   await react.close();await owner.page.context().close();
  }
  report.passed=true;
 }catch(error){report.error=error.message;throw error}finally{await browser.close();fs.writeFileSync(path.join(dir,'business-receipt.json'),JSON.stringify(report,null,2)+'\n')}
 console.log(JSON.stringify({passed:report.passed,roles:report.checks.map(c=>c.role),traceIds:report.traceIds}));
})().catch(error=>{console.error(error.stack);process.exitCode=1});
