// Verify local personnel UI and rejection boundaries without creating fictional staff.
const fs=require('fs'),path=require('path'),assert=require('assert/strict'),Module=require('module');
const original=Module._load;Module._load=function(name,...args){return original.call(this,name==='playwright'?'playwright-core':name,...args)};
const root=path.resolve(__dirname,'../..'),dir=path.join(root,'work/personnel-management-8080');
const {chromium,base,login}=require(path.join(root,'work/business-flow-current/browser-base.cjs'));
const acceptanceRevision=require('child_process').execFileSync('git',['rev-parse','HEAD'],{cwd:root,encoding:'utf8'}).trim();
const receipt={acceptanceRevision,revision:fs.readFileSync(path.join(dir,'revision'),'utf8').trim(),checks:[],passed:false};
function save(){fs.writeFileSync(path.join(dir,'business-receipt.json'),JSON.stringify(receipt,null,2))}
async function call(owner,url,method='GET',body,version){
 return owner.page.evaluate(async({url,method,body,version,context})=>{
  const headers={'X-Account-Context':context};
  if(method!=='GET'){
   const xsrf=document.cookie.split('; ').find(item=>item.startsWith('XSRF-TOKEN='));
   Object.assign(headers,{'Content-Type':'application/json','X-XSRF-TOKEN':decodeURIComponent(xsrf?.slice(11)||''),'X-Request-ID':crypto.randomUUID()});
   if(version!=null)Object.assign(headers,{'X-Expected-Version':String(version),'If-Match':'"'+version+'"'});
  }
  const response=await fetch(url,{method,headers,...(body===undefined?{}:{body:JSON.stringify(body)})});
  return {status:response.status,body:await response.json()};
 },{url,method,body,version,context:owner.context});
}
async function get(owner,url){const r=await call(owner,url);assert.equal(r.status,200);assert.equal(r.body.code,200);return r.body.data}
async function reject(owner,name,url,method,body,code,message,version){
 const r=await call(owner,url,method,body,version);assert.equal(Number(r.body.code||r.status),code,name+': '+JSON.stringify(r));
 if(message)assert.match(r.body.message,message);
 receipt.checks.push({name,code});save();
}
async function run(){
 const browser=await chromium.launch({executablePath:'/usr/bin/google-chrome',args:['--no-sandbox','--no-proxy-server']});
 try{
  const sup=await login(browser,'SUPERVISOR'),det=await login(browser,'INSPECTOR');
  const before=await get(sup,'/api/employees?page=1&size=100');assert.equal(before.total,before.records.length);
  const errors=[];sup.page.on('pageerror',e=>errors.push(e.message));det.page.on('pageerror',e=>errors.push(e.message));
  await sup.page.getByText('人员设备管理',{exact:true}).click();
  await sup.page.getByText('人员管理',{exact:true}).click();
  await sup.page.getByRole('button',{name:'新增人员',exact:true}).click();
  await sup.page.waitForURL('**/#/employees/add');
  const type=sup.page.locator('.el-form-item').filter({has:sup.page.locator('label').filter({hasText:'人员类别'})});
  const serial=sup.page.getByPlaceholder('三位序号，如 001',{exact:true});
  for(const [label,prefix] of [['门把手检测人员','DET'],['门把手图片采集人员','COL'],['设备维护人员','MNT']]){
   await type.locator('.el-select__wrapper').click();
   const options=sup.page.locator('.el-select-dropdown:visible .el-select-dropdown__item');
   await options.first().waitFor({state:'visible'});
   assert.deepEqual((await options.allTextContents()).map(text=>text.trim()),['门把手检测人员','门把手图片采集人员','设备维护人员']);
   await options.filter({hasText:label}).click();
   await serial.fill('091');
   assert.equal(await sup.page.locator('.el-input-group__prepend').innerText(),prefix+'-');
   assert.equal(await serial.getAttribute('maxlength'),'3');
  }
  await serial.fill('09');await sup.page.getByPlaceholder('填写业务人员姓名',{exact:true}).focus();
  await sup.page.getByText('工号须与人员类别一致，序号为 001—999 的三位数字',{exact:true}).waitFor();
  await serial.fill('091');await sup.page.getByPlaceholder('填写业务人员姓名',{exact:true}).focus();
  await sup.page.getByText('工号须与人员类别一致，序号为 001—999 的三位数字',{exact:true}).waitFor({state:'hidden'});
  await sup.page.screenshot({path:path.join(dir,'supervisor-create.png'),fullPage:true,animations:'disabled'});
  receipt.checks.push({name:'supervisor navigation and three category-bound prefixes',passed:true});save();

  const profile=await get(sup,'/api/employees/1');
  const create={name:profile.name,employeeNumber:'DET-999',employeeType:'DETECTION',departmentId:profile.departmentId,status:'ACTIVE'};
  await reject(sup,'cannot create supervisor','/api/employees','POST',{...create,employeeType:'SUPERVISOR',employeeNumber:'SUP-999'},400,/只能新增/);
  for(const number of ['COL-999','DET-000','DET-0001','DET-202602','DET-LAB-01'])
   await reject(sup,'invalid staff number '+number,'/api/employees','POST',{...create,employeeNumber:number},400,/工号须为/);
  await reject(sup,'duplicate personnel number','/api/employees','POST',{...create,employeeNumber:profile.employeeNumber},409,/员工编号已存在/);
  await reject(sup,'cannot promote personnel to supervisor','/api/employees/1','PUT',{...profile,employeeType:'SUPERVISOR',employeeNumber:'SUP-999'},400,/不能新增主管/,profile.version);
  await reject(sup,'bound account identity stays associated','/api/employees/1','PUT',{...profile,employeeNumber:'DET-999'},409,/已绑定登录账号/,profile.version);
  await reject(det,'inspector cannot create staff','/api/employees','POST',create,403);

  const legacy=await sup.page.context().newPage();await legacy.goto(base+'/#/employees/edit/73');
  await legacy.waitForFunction(()=>document.querySelector('input[placeholder="填写业务人员姓名"]')?.value==='林涛');
  assert.equal(await legacy.locator('.el-input-group__prepend').innerText(),'COL-');
  assert.equal(await legacy.getByPlaceholder('三位序号，如 001',{exact:true}).inputValue(),'073');
  await legacy.close();
  const supervisor=await sup.page.context().newPage();await supervisor.goto(base+'/#/employees/edit/72');
  await supervisor.waitForFunction(()=>document.querySelector('input[placeholder="填写业务人员姓名"]')?.value==='主管');
  assert(await supervisor.getByPlaceholder('三位序号，如 001',{exact:true}).isDisabled());
  assert(await supervisor.locator('.el-form-item').filter({has:supervisor.locator('label').filter({hasText:'人员类别'})}).getByRole('combobox').isDisabled());
  await supervisor.close();
  await det.page.goto(base+'/#/employees');
  await det.page.getByRole('heading',{name:'人员目录',exact:true}).waitFor();
  assert.equal(await det.page.getByRole('button',{name:'新增人员',exact:true}).count(),0);
  await det.page.locator('.management-applied-query').waitFor({state:'visible'});
  await det.page.locator('.el-loading-mask:visible').waitFor({state:'hidden'});
  await det.page.screenshot({path:path.join(dir,'employee-directory.png'),fullPage:true,animations:'disabled'});
  const after=await get(sup,'/api/employees?page=1&size=100');
  assert.deepEqual(after.records,before.records);assert.equal(after.total,before.total);
  assert.deepEqual(errors,[]);receipt.employeesUnchanged=after.total;receipt.passed=true;save();console.log(JSON.stringify(receipt));
 }catch(e){receipt.error=e.message;save();for(const [i,context] of browser.contexts().entries()){const pages=context.pages();if(pages.length)await pages[pages.length-1].screenshot({path:path.join(dir,'failure-'+i+'.png'),fullPage:true}).catch(()=>{});}throw e}finally{await browser.close()}
}
run().catch(e=>{console.error(e.message);process.exitCode=1});
