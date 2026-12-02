// Live 8080 read/permission checks; business transitions run on the disposable MySQL fixture.
const fs=require('fs'),path=require('path'),assert=require('assert/strict'),Module=require('module'),crypto=require('node:crypto');
const original=Module._load;Module._load=function(name,...args){return original.call(this,name==='playwright'?'playwright-core':name,...args)};
const root=path.resolve(__dirname,'../..'),dir=path.join(root,'work/personal-profile-8080');
const {chromium,base,login}=require(path.join(root,'work/business-flow-current/browser-base.cjs'));
const report={revision:fs.readFileSync(path.join(dir,'revision'),'utf8').trim(),passed:false};
async function call(owner,url,method='GET',body){return owner.page.evaluate(async({url,method,body,context})=>{
 const headers={'X-Account-Context':context,'Content-Type':'application/json','X-Request-ID':crypto.randomUUID()};
 const cookie=document.cookie.split('; ').find(value=>value.startsWith('XSRF-TOKEN='));if(cookie)headers['X-XSRF-TOKEN']=decodeURIComponent(cookie.slice(11));
 const response=await fetch(url,{method,headers,...(body===undefined?{}:{body:JSON.stringify(body)})});return {status:response.status,body:await response.json()};
},{url,method,body,context:owner.context})}
async function read(owner,url){const r=await call(owner,url);assert.equal(r.body.code,200);return r.body.data}
async function run(){
 const browser=await chromium.launch({executablePath:'/usr/bin/google-chrome',args:['--no-sandbox','--no-proxy-server']});
 try{
  const sup=await login(browser,'SUPERVISOR'),det=await login(browser,'INSPECTOR');const before=await read(det,'/api/personal-profile');
  assert.equal(before.employeeNumber,'DET-001');
  await det.page.getByText('人员设备管理',{exact:true}).click();await det.page.getByText('个人信息',{exact:true}).click();
  await det.page.getByRole('heading',{name:'当前正式资料',exact:true}).waitFor();
  assert.equal(await det.page.getByRole('button',{name:'新增人员',exact:true}).count(),0);
  await det.page.getByRole('button',{name:'申请修改',exact:true}).click();const dialog=det.page.getByRole('dialog',{name:'申请修改个人信息',exact:true});
  assert.equal(await dialog.getByLabel('姓名',{exact:true}).inputValue(),before.name);
  assert.equal(await dialog.getByLabel('员工编号',{exact:true}).count(),0);
  await dialog.getByLabel('修改说明',{exact:true}).fill('核对当前个人信息');
  await dialog.getByRole('button',{name:'提交主管审核',exact:true}).click();await dialog.getByText('尚未修改个人信息',{exact:true}).waitFor();
  await det.page.screenshot({path:path.join(dir,'employee-profile.png'),fullPage:true,animations:'disabled'});
  for(const [url,method,body,code] of [
   ['/api/profile-change-requests','POST',{requestId:crypto.randomUUID(),expectedEmployeeVersion:before.version,changes:{name:before.name,contact:before.contact,gender:before.gender},reason:'核对个人信息',employeeId:'2'},400],
   ['/api/profile-change-requests?scope=team','GET',undefined,403],
   ['/api/employees','POST',{employeeType:'DETECTION',employeeNumber:'DET-999'},403],
   ['/api/employees/'+before.id,'PUT',{name:before.name,version:before.version},403],
   ['/api/profile-change-requests/'+crypto.randomUUID()+'/decision','POST',{requestId:crypto.randomUUID(),expectedVersion:0,decision:'APPROVE',reason:''},403]
  ]){const r=await call(det,url,method,body);assert.equal(Number(r.body.code||r.status),code)}
  await sup.page.getByText('个人资料审核',{exact:true}).click();await sup.page.getByRole('heading',{name:'资料修改申请',exact:true}).waitFor();
  await sup.page.locator('.el-loading-mask:visible').waitFor({state:'hidden'});await sup.page.screenshot({path:path.join(dir,'supervisor-profile-approvals.png'),fullPage:true,animations:'disabled'});
  await read(sup,'/api/profile-change-requests?scope=team');assert.deepEqual(await read(det,'/api/personal-profile'),before);
  report.passed=true;report.supervisorAndEmployeeReadback=true;report.directPersonnelWritesDenied=true;report.crossAccountPayloadDenied=true;report.personalInformationUnchanged=true;
 }catch(e){report.error=e.message;for(const [i,context] of browser.contexts().entries()){const pages=context.pages();if(pages.length)await pages[pages.length-1].screenshot({path:path.join(dir,'failure-'+i+'.png'),fullPage:true}).catch(()=>{})}throw e}
 finally{fs.writeFileSync(path.join(dir,'business-receipt.json'),JSON.stringify(report,null,2));await browser.close()}
 console.log(JSON.stringify(report));
}
run().catch(e=>{console.error(e.message);process.exitCode=1});
