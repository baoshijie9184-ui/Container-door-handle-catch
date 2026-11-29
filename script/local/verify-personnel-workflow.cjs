// Real 8080 browser acceptance. Run only with the user's authorization for disposable records.
const fs=require('fs'),path=require('path'),assert=require('assert/strict'),Module=require('module'),crypto=require('crypto'),cp=require('child_process');
const original=Module._load;Module._load=function(name,...args){return original.call(this,name==='playwright'?'playwright-core':name,...args)};
const root=path.resolve(__dirname,'../..'),dir=path.join(root,'work/personnel-workflow-8080');
const {chromium,base,login}=require(path.join(root,'work/business-flow-current/browser-base.cjs'));
const report={revision:cp.execFileSync('git',['rev-parse','HEAD'],{cwd:root,encoding:'utf8'}).trim(),site:base,checks:[],failures:[],passed:false};
const definitions=[['DET-901','DETECTION','门把手检测人员','检测流程核验'],['COL-901','COLLECTION','门把手图片采集人员','采集流程核验'],['MNT-901','MAINTENANCE','设备维护人员','维修流程核验']];
const exact=name=>({name,exact:true});
const save=()=>fs.writeFileSync(path.join(dir,'business-receipt.json'),JSON.stringify(report,null,2));
function fixture(...args){return cp.execFileSync('python',[path.join(root,'script/local/personnel-workflow-fixture.py'),...args],{cwd:root,encoding:'utf8',stdio:['ignore','pipe','pipe']}).trim()}
function passed(name,data={}){report.checks.push({name,...data,passed:true});save();console.log('PASS '+name)}
async function call(owner,url,method='GET',body,extra={}){
 return owner.page.evaluate(async({url,method,body,context,extra})=>{
  const token=document.cookie.split('; ').find(v=>v.startsWith('XSRF-TOKEN='));
  const headers={'Content-Type':'application/json','X-Account-Context':context,'X-Request-ID':body?.requestId||crypto.randomUUID(),...extra};if(token)headers['X-XSRF-TOKEN']=decodeURIComponent(token.slice(11));
  const r=await fetch(url,{method,headers,signal:AbortSignal.timeout(20000),...(body===undefined?{}:{body:JSON.stringify(body)})});return {status:r.status,body:await r.json()};
 },{url,method,body,context:owner.context,extra});
}
function data(result){assert.equal(result.status,200,JSON.stringify(result));assert.equal(result.body.code,200,JSON.stringify(result));return result.body.data}
async function read(owner,url){return data(await call(owner,url))}
async function denied(owner,url,method='GET',body,expected=403){const r=await call(owner,url,method,body);assert.equal(Number(r.body.code||r.status),expected,url+' '+JSON.stringify(r))}
async function screenshot(page,name){await page.screenshot({path:path.join(dir,name+'.png'),fullPage:true,animations:'disabled'})}
async function navigate(owner,url,heading){await owner.page.goto(base+'/#'+url);await owner.page.getByRole('heading',exact(heading)).waitFor();await owner.page.locator('.el-loading-mask:visible').waitFor({state:'hidden'})}
async function select(page,label,value,container=page){
 const input=container.getByLabel(label,{exact:true});
 await input.locator('xpath=ancestor::div[contains(concat(" ",normalize-space(@class)," ")," el-select__wrapper ")]').click();
 await page.locator('.el-select-dropdown:visible').getByRole('option',exact(value)).click();
}
async function responseFor(page,url,method,click){const pending=page.waitForResponse(r=>new URL(r.url()).pathname===url&&r.request().method()===method,{timeout:20000});await click();const r=await pending;const body=await r.json();assert.equal(r.status(),200,JSON.stringify(body));assert.equal(body.code,200,JSON.stringify(body));return body.data}
async function create(sup,definition,department){
 const [number,type,label,name]=definition;
 await navigate(sup,'/employees/add','新增人员');
 await sup.page.getByPlaceholder('填写业务人员姓名',{exact:true}).fill(name);
 await select(sup.page,'人员类别',label);await sup.page.getByPlaceholder('三位序号，如 001',{exact:true}).fill('901');
 await sup.page.getByPlaceholder('填写手机号或邮箱',{exact:true}).fill(number.toLowerCase()+'@workflow.invalid');
 await select(sup.page,'部门 / 班组',department.name);
 const created=await responseFor(sup.page,'/api/employees','POST',()=>sup.page.getByRole('button',exact('保存人员')).click());
 assert.equal(created.employeeNumber,number);assert.equal(created.employeeType,type);await sup.page.waitForURL('**/#/employees');
 passed(number+' supervisor creates employee in browser',{employeeId:String(created.id)});
 const link=JSON.parse(fixture('provision',number));
 const binding=data(await call(sup,'/api/organization/accounts/'+link.userId+'/employee','PUT',{employeeId:link.employeeId,version:link.bindingVersion},{'X-Organization-Action':'update','X-Expected-Version':String(link.bindingVersion),'If-Match':'"'+link.bindingVersion+'"'}));
 assert.equal(String(binding.employeeId),String(created.id));
 const access=await read(sup,'/api/accounts/'+link.userId+'/access');
 if(!access.enabled)data(await call(sup,'/api/accounts/'+link.userId+'/access','POST',{enabled:true,role:'INSPECTOR',expectedVersion:access.accountVersion,requestId:crypto.randomUUID()},{'X-Expected-Version':String(access.accountVersion),'If-Match':'"'+access.accountVersion+'"'}));
 return {number,type,name,employeeId:String(created.id),userId:String(link.userId)};
}
async function signIn(browser,item){
 const secrets=JSON.parse(fs.readFileSync(path.join(dir,'private/accounts.json'),'utf8'))[item.number];
 const ctx=await browser.newContext({viewport:{width:1440,height:900}});const page=await ctx.newPage();
 await page.goto(base+'/#/login');await page.locator('[name=username]').fill(secrets.username);await page.locator('[name=password]').fill(secrets.password);
 await page.getByRole('button',exact('登录系统')).click();await page.waitForURL('**/#/home');
 const identity=(await (await page.request.get(base+'/api/auth/check')).json()).data;assert.equal(identity.role,'INSPECTOR');assert.equal(identity.username,item.number);
 return {...item,page,context:identity.accountContext};
}
async function permissions(employee){
 await navigate(employee,'/employees','人员目录');assert.equal(await employee.page.getByRole('button',exact('新增人员')).count(),0);
 await employee.page.goto(base+'/#/employees/add');await employee.page.waitForURL('**/#/home');
 await denied(employee,'/api/employees','POST',{name:'不应创建',employeeNumber:'DET-999',employeeType:'DETECTION'});
 await denied(employee,'/api/employees/'+employee.employeeId,'PUT',{name:'不应更新',version:0});
 await denied(employee,'/api/profile-change-requests?scope=team');
 await denied(employee,'/api/profile-change-requests/'+crypto.randomUUID()+'/decision','POST',{requestId:crypto.randomUUID(),expectedVersion:0,decision:'APPROVE',reason:''});
 passed(employee.number+' no creation route/button; create/edit/review/team APIs denied');
}
async function apply(employee,previous=false){
 if(!previous){await navigate(employee,'/personal-profile','当前正式资料');await employee.page.getByRole('button',exact('申请修改')).click()}
 else await employee.page.getByRole('button',exact('重新申请')).click();
 const dialog=employee.page.getByRole('dialog',exact('申请修改个人信息'));await dialog.waitFor();
 await dialog.getByLabel('姓名',{exact:true}).fill(employee.name+'更新');
 await dialog.getByLabel('联系方式',{exact:true}).fill(employee.number.toLowerCase()+'-updated@workflow.invalid');
 await select(employee.page,'性别','女',dialog);await dialog.getByLabel('修改说明',{exact:true}).fill('人员资料流程核验\n本记录随联调结束清理');
 const value=await responseFor(employee.page,'/api/profile-change-requests','POST',()=>dialog.getByRole('button',exact('提交主管审核')).click());
 await dialog.waitFor({state:'hidden'});assert.equal(value.status,'PENDING');return value;
}
async function detail(owner,id,supervisor=false){
 await navigate(owner,supervisor?'/profile-approvals':'/personal-profile',supervisor?'资料修改申请':'当前正式资料');
 if(supervisor){await select(owner.page,'筛选资料申请状态','全部状态');await owner.page.locator('.el-loading-mask:visible').waitFor({state:'hidden'})}
 const name=supervisor?'审核':'查看详情';
 const rows=owner.page.locator('.el-table__body tr');
 let row;
 if(supervisor){const app=await read(owner,'/api/profile-change-requests/'+id);row=rows.filter({hasText:app.employeeNumber}).filter({hasText:'待主管审核'})}
 else row=rows.filter({hasText:'待主管审核'});
 if(!supervisor && await row.count()===0)row=rows.filter({hasText:'已退回'});
 await row.first().getByRole('button',exact(name)).click();
 return owner.page.getByRole('dialog',exact(supervisor?'审核个人资料修改':'修改申请详情'));
}
async function flow(employee,sup,other){
 const original=await read(employee,'/api/personal-profile');assert.equal(original.employeeType,employee.type);
 const priorTotal=Number((await read(employee,'/api/profile-change-requests?scope=mine')).total);
 const first=await apply(employee);assert.deepEqual(await read(employee,'/api/personal-profile'),original);
 await employee.page.getByRole('button',exact('申请修改')).waitFor();assert(await employee.page.getByRole('button',exact('申请修改')).isDisabled());
 await denied(other,'/api/profile-change-requests/'+first.id);
 await denied(other,'/api/profile-change-requests/'+first.id+'/withdraw','POST',{requestId:crypto.randomUUID(),expectedVersion:0});
 const review=await detail(sup,first.id,true);await review.waitFor();
 await review.getByRole('button',exact('退回申请')).click();await review.getByText('退回时请填写说明',{exact:true}).waitFor();
 assert.equal((await read(sup,'/api/profile-change-requests/'+first.id)).status,'PENDING');
 await review.getByLabel('审核说明（退回时必填）',{exact:true}).fill('请重新核对联系方式后提交');
 const rejected=await responseFor(sup.page,'/api/profile-change-requests/'+first.id+'/decision','POST',()=>review.getByRole('button',exact('退回申请')).click());
 assert.equal(rejected.status,'REJECTED');await review.waitFor({state:'hidden'});
 assert.deepEqual(await read(employee,'/api/personal-profile'),original);
 const declined=await detail(employee,first.id);await declined.getByText('请重新核对联系方式后提交',{exact:false}).waitFor();
 await screenshot(employee.page,employee.number+'-returned');
 const second=await apply(employee,true);assert.notEqual(second.id,first.id);assert.equal(second.status,'PENDING');
 const approval=await detail(sup,second.id,true);await approval.getByLabel('审核说明（退回时必填）',{exact:true}).fill('已核对本次人员资料变更');
 await screenshot(sup.page,employee.number+'-review');
 const approved=await responseFor(sup.page,'/api/profile-change-requests/'+second.id+'/decision','POST',()=>approval.getByRole('button',exact('审核通过')).click());
 assert.equal(approved.status,'APPROVED');await approval.waitFor({state:'hidden'});
 const current=await read(employee,'/api/personal-profile');assert.equal(current.name,employee.name+'更新');assert.equal(current.gender,'女');
 assert.equal(current.contact,employee.number.toLowerCase()+'-updated@workflow.invalid');assert.equal(current.version,original.version+1);
 for(const key of ['id','employeeNumber','employeeType','department','hireDate','status'])assert.equal(current[key],original[key]);
 const directory=await read(sup,'/api/employees/'+employee.employeeId);assert.equal(directory.name,current.name);assert.equal(directory.contact,current.contact);
 await denied(sup,'/api/profile-change-requests/'+second.id+'/decision','POST',{requestId:crypto.randomUUID(),expectedVersion:0,decision:'APPROVE',reason:''},409);
 const history=await read(employee,'/api/profile-change-requests?scope=mine&size=1&page=1');assert.equal(Number(history.total),priorTotal+2);assert.equal(history.records[0].status,'APPROVED');
 const older=await read(employee,'/api/profile-change-requests?scope=mine&size=1&page=2');assert.equal(older.records[0].status,'REJECTED');
 await navigate(employee,'/personal-profile','当前正式资料');await employee.page.getByText(current.name,{exact:true}).waitFor();await screenshot(employee.page,employee.number+'-approved');
 passed(employee.number+' submit → return → resubmit → approve; formal data and history match',{first:first.id,second:second.id,version:current.version});
}
async function run(){
 assert.equal(base,'http://127.0.0.1:8080');console.log(fixture('prepare'));save();
 const browser=await chromium.launch({executablePath:'/usr/bin/google-chrome',args:['--no-sandbox','--no-proxy-server']});const employees=[];let stage='setup';
 try{
  const sup=await login(browser,'SUPERVISOR'),det=await login(browser,'INSPECTOR');
  await permissions({...det,number:'DET-001',employeeId:'1'});
  const departments=await read(sup,'/api/organization/departments');const department=departments.find(d=>String(d.id)==='1');assert(department);
  for(const def of definitions){stage='create '+def[0];employees.push(await signIn(browser,await create(sup,def,department)))}
  for(let i=0;i<employees.length;i++){
   const employee=employees[i];stage='flow '+employee.number;
   try{await permissions(employee);await flow(employee,sup,employees[(i+1)%employees.length])}
   catch(error){report.failures.push({stage,error:error.message});await screenshot(employee.page,employee.number+'-failure');await screenshot(sup.page,employee.number+'-supervisor-failure');save();}
  }
 }catch(error){report.failures.push({stage,error:error.message});for(const [i,context] of browser.contexts().entries()){const page=context.pages().at(-1);if(page)await screenshot(page,'failure-'+i).catch(()=>{})}save()}
 finally{
  // Close browser sessions first; the cleanup API also revokes each temporary binding.
  for(const employee of employees)await call(employee,'/api/auth/logout','POST').catch(()=>{});
  await browser.close();
  try{console.log(fixture('cleanup'));report.cleanup=JSON.parse(fs.readFileSync(path.join(dir,'cleanup.json'),'utf8'))}
  catch(error){report.failures.push({stage:'cleanup',error:error.stderr?.toString()||error.message})}
  report.passed=report.failures.length===0;save();
 }
 console.log(JSON.stringify({passed:report.passed,checks:report.checks.length,failures:report.failures}));if(!report.passed)process.exitCode=1;
}
run().catch(error=>{console.error(error.message);process.exitCode=1});
