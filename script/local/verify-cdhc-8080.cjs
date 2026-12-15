// Existing local 8080 acceptance environment; credentials remain in ignored work/test-access.
const path=require('path'),fs=require('fs'),crypto=require('crypto'),assert=require('assert/strict');
const root=path.resolve(__dirname,'../..'),dir=path.resolve(root,process.env.DOORHANDLE_ACCEPTANCE_DIR||'work/oss-cdhc-8080');
assert(dir.startsWith(path.join(root,'work')+path.sep));
const Module=require('module'),original=Module._load;
Module._load=function(name,...args){return original.call(this,name==='playwright'?'playwright-core':name,...args)};
const {chromium,base,login,delay,creds}=require(path.join(root,'work/business-flow-current/browser-base.cjs'));
const supervisorNumber=creds.SUPERVISOR_USERNAME,inspectorNumber=creds.INSPECTOR_USERNAME;
const report={revision:fs.readFileSync(path.join(dir,'revision'),'utf8').trim(),site:base,cases:[],checks:[]};
const persist=()=>fs.writeFileSync(path.join(dir,'business-receipt.json'),JSON.stringify(report,null,2));
async function call(owner,url,method='GET',body,extra={}) {
 return owner.page.evaluate(async({url,method,body,extra,context})=>{
  const xsrf=document.cookie.split('; ').find(x=>x.startsWith('XSRF-TOKEN='));
  const headers={'X-Account-Context':context,...extra};
  if(method!=='GET')Object.assign(headers,{'X-XSRF-TOKEN':decodeURIComponent(xsrf?.slice(11)||''),'X-Request-ID':crypto.randomUUID()});
  if(body!==undefined)headers['Content-Type']='application/json';
  const res=await fetch(url,{method,headers,signal:AbortSignal.timeout(120000),...(body===undefined?{}:{body:JSON.stringify(body)})});
  return {status:res.status,body:await res.json()};
 },{url,method,body,extra,context:owner.context});
}
async function ok(...args){const r=await call(...args);assert(r.status===200&&r.body.code===200,args[1]+' '+JSON.stringify(r));return r.body.data;}
async function denied(name,...args){const r=await call(...args);assert([400,403,404,409].includes(r.status)||[400,403,404,409].includes(r.body.code),name+' '+JSON.stringify(r));report.checks.push({name,code:r.body.code??r.status});persist();}
async function version(owner,id){const task=await ok(owner,'/api/detection/tasks/'+id);return {'X-Expected-Version':String(task.version),'If-Match':'"'+task.version+'"'};}
async function object(owner,key){const response=await owner.page.request.get(base+'/api/oss/preview?key='+encodeURIComponent(key),{headers:{'X-Account-Context':owner.context,'Sec-Fetch-Dest':'image'},timeout:45000});assert(response.ok(),key+' '+response.status());return response.body();}
async function upload(owner,role,number){
 const source=path.join(root,'work/employee-claim-agent-20');
 const manifest=JSON.parse(fs.readFileSync(path.join(source,'二十张样图来源.json'))).selection.slice(0,2);
 const label='门把手资料-'+Date.now();
 const {collectionNumber,captureInfo}=JSON.parse(fs.readFileSync(path.join(dir,'collection-orders.json'),'utf8'))[role];
 assert.match(collectionNumber,/^CJ-[0-9]{3,}$/);
 assert(captureInfo.captureTime && captureInfo.storageDevice && captureInfo.storageFolder);
 const files=manifest.map(photo=>{const bytes=fs.readFileSync(path.join(source,'联调样图',photo.file));assert.equal(crypto.createHash('sha256').update(bytes).digest('hex'),photo.sha256);return {photo,bytes};});
 const task=await ok(owner,'/api/detection/tasks','POST',{taskType:'BATCH',collectionNumber,captureInfo:{...captureInfo,imageCount:files.length,imageFolderName:label},metadata:{rootDirectory:label,notes:'门把手数据集原图；采集日期、地点、人员、设备未随图片提供。',images:manifest.map(photo=>({path:photo.file,attributes:{'数据集标注':photo.labelZh,'文件 SHA-256':photo.sha256}}))},files:files.map(({photo,bytes})=>({fileName:photo.file,contentType:'image/jpeg',relativePath:label+'/'+photo.file,fileSize:bytes.length}))});
 assert.match(task.uploadPrefix,new RegExp('^CDHC/'+role+'/'+number+'/SC/SC-[0-9]{3,}/images/$'));
 const record={uploadTask:task.taskId,sourcePrefix:task.uploadPrefix,originalKeys:task.uploadUrls.map(x=>x.objectKey)};report.cases.push(record);persist();
 const uploadedFiles=[];
 for(const item of task.uploadUrls){
  const bytes=files.find(x=>x.photo.file===item.fileName).bytes;
  const policy=task.postPolicy;
  assert(policy && policy.proxyPath.startsWith('/') && !policy.proxyPath.startsWith('//'));
  const target=new URL(policy.proxyPath,base);
  assert.equal(target.origin,new URL(base).origin);
  const response=await owner.page.request.post(target.href,{maxRedirects:0,multipart:{
   key:item.objectKey,OSSAccessKeyId:policy.accessKeyId,policy:policy.policy,signature:policy.signature,
   success_action_status:String(policy.successActionStatus || '200'),file:{name:item.fileName,mimeType:'image/jpeg',buffer:bytes}}});
  assert(response.ok());uploadedFiles.push({fileName:item.fileName,objectKey:item.objectKey});
 }
 await ok(owner,'/api/detection/tasks/'+task.taskId+'/finalize-upload','POST',{uploadedFiles},await version(owner,task.taskId));
 return record;
}
async function run(){
 const browser=await chromium.launch({executablePath:'/usr/bin/google-chrome',args:['--no-sandbox','--no-proxy-server']});
 try{
  const sup=await login(browser,'SUPERVISOR'),det=await login(browser,'INSPECTOR');
  for(const owner of [sup,det])await ok(owner,'/api/chat-assistant/sessions');
  const errors=[];for(const owner of [sup,det])owner.page.on('pageerror',e=>errors.push(e.message));
  const recipients=await ok(sup,'/api/detection/quality-assignees?keyword='+encodeURIComponent(inspectorNumber));
  const recipient=(Array.isArray(recipients)?recipients:recipients.items).find(x=>x.username===inspectorNumber);assert(recipient);
  for(const isSupervisor of [true,false]){
   const uploader=isSupervisor?sup:det,reviewer=sup;
   const record=await upload(uploader,isSupervisor?'主管':'员工',isSupervisor?supervisorNumber:inspectorNumber);
   if(isSupervisor)await denied('foreign original remains private',det,'/api/oss/preview?key='+encodeURIComponent(record.originalKeys[0]));
   else{
    await denied('employee cannot approve own upload',det,'/api/detection/board/uploads/'+record.uploadTask+'/approve','POST',{expectedVersion:0});
    await ok(det,'/api/detection/board/uploads/'+record.uploadTask+'/submit','POST',{expectedVersion:0});
    await ok(sup,'/api/detection/board/uploads/'+record.uploadTask+'/approve','POST',{expectedVersion:1});
   }
   const task=await ok(sup,'/api/detection/board','POST',{requestId:crypto.randomUUID(),prefix:record.sourcePrefix,recipient:{username:recipient.username,userId:recipient.userId,revision:recipient.revision}});
   record.taskId=task;persist();
   const row=(await ok(det,'/api/detection/board?inbox=true&inboxKind=detection&keyword='+task)).items.find(x=>x.taskId===task);assert(row);
   await ok(det,'/api/detection/board/'+task+'/start?version='+row.assignmentVersion,'POST');
   let progress;
   for(let n=0;n<100;n++){progress=await ok(det,'/api/detection/tasks/'+task);if(['COMPLETED','PARTIAL_FAILED','FAILED'].includes(progress.status))break;await delay(2000);}
   assert.equal(progress.status,'COMPLETED',JSON.stringify(progress));assert.equal(progress.successfulImages,2);
   const result=await ok(det,'/api/detection/tasks/'+task+'/result');assert.equal(result.resultOssPrefix,'CDHC/员工/'+inspectorNumber+'/JC/'+progress.detectionNumber+'/');
   record.detectionPrefix=result.resultOssPrefix;
   const detection=JSON.parse((await object(det,result.resultOssPrefix+'metadata.json')).toString());
   assert.equal(detection.operator.employeeNumber,inspectorNumber);assert.equal(detection.sourcePrefix,record.sourcePrefix);
   for(const item of detection.results)assert((await object(det,item.previewKey)).length>100);
   if(!isSupervisor){
    await denied('detector cannot receive own review',sup,'/api/detection/tasks/'+task+'/assignment','POST',{qualityStation:'门把手校验',assignee:inspectorNumber,assigneeUserId:recipient.userId,assigneeRevision:recipient.revision,expectedAssignmentRevision:progress.assignmentRevision},await version(sup,task));
   }
   const sourceKey=record.originalKeys[0];
   const annotation=await ok(reviewer,'/api/detection/tasks/'+task+'/annotations?withModel=true&sourceKey='+encodeURIComponent(sourceKey));
   await ok(reviewer,'/api/detection/tasks/'+task+'/annotations','POST',{sourceKey,basis:annotation.model.basis,revision:0,targets:annotation.model.targets});
   const defects=result.defectCount||0;
   await ok(reviewer,'/api/detection/tasks/'+task+'/review','POST',{reviewConclusion:defects?'CONFIRMED_DEFECT':'NORMAL_RELEASE',severityLevel:'MINOR',confirmedDefectCount:defects,falsePositiveCount:0,reviewRemark:'根据原图与检测标注完成核对。'},await version(reviewer,task));
   const metadata=await ok(reviewer,'/api/detection/board/'+task+'/folder-metadata');
   assert.equal(metadata.reviewArchive.prefix,'CDHC/主管/'+supervisorNumber+'/JY/'+metadata.verificationNumber+'/');
   const quality=JSON.parse((await object(reviewer,metadata.reviewArchive.metadataKey)).toString());
   assert.equal(quality.taskId,task);assert.equal(quality.images.length,2);assert.equal(quality.images[0].annotationRevision,1);
   assert.deepEqual(quality.images[0].targets,annotation.model.targets);
   for(const key of metadata.reviewArchive.imageKeys)assert((await object(reviewer,key)).length>100);
   record.reviewArchive=metadata.reviewArchive;record.operator=quality.operator;record.reviewed=true;persist();
   await denied('derived images cannot be a new upload source',sup,'/api/detection/board/folders?prefix='+encodeURIComponent(record.detectionPrefix));
   await uploader.page.goto(base+'/#/inspection/uploads/mine?keyword='+record.uploadTask);
   await uploader.page.getByRole('button',{name:'详细数据',exact:true}).first().click();
   await uploader.page.getByRole('dialog').getByText('存储信息',{exact:true}).click();
   await uploader.page.screenshot({path:path.join(dir,(isSupervisor?'supervisor':'employee')+'-archive.png'),fullPage:true});
  }
  if(process.env.DOORHANDLE_ACCEPTANCE_DIR){
   const previous=JSON.parse(fs.readFileSync(path.join(root,'work/oss-cdhc-8080/business-receipt.json')));
   const own=previous.cases.find(row=>row.sourcePrefix.startsWith('CDHC/员工/'));
   const history=await ok(det,'/api/detection/board/uploads?scope=mine&keyword='+own.uploadTask);
   assert(history.items.some(row=>row.taskId===own.uploadTask),'renamed employee must retain upload history');
   await ok(det,'/api/detection/tasks/'+own.taskId+'/result');
   const historicalMetadata=await ok(det,'/api/detection/board/'+own.taskId+'/folder-metadata');
   assert.equal(historicalMetadata.reviewArchive.metadataKey,historicalMetadata.reviewArchive.prefix+'metadata.json');
   assert.deepEqual(await object(det,own.reviewArchive.metadataKey),await object(det,historicalMetadata.reviewArchive.metadataKey));
   assert((await object(det,own.reviewArchive.imageKeys[0])).length>100);
   report.checks.push({name:'renamed employee retains original upload and review archives',passed:true});
  }
  const old=JSON.parse(fs.readFileSync(path.join(root,'work/upload-batch-approval-8080/business-receipt.json'))).folderTask;
  const oldResult=await ok(sup,'/api/detection/tasks/'+old+'/result');
  const oldUrl=new URL(oldResult.previewImages[0].annotatedUrl,base);
  const legacyKey=oldUrl.searchParams.get('key');assert(legacyKey?.startsWith('detection/'));assert((await object(sup,legacyKey)).length>100);
  report.checks.push({name:'historical local result remains readable',passed:true});
  assert.deepEqual(errors,[]);report.passed=true;persist();console.log(JSON.stringify(report));
 }catch(error){report.error=error.message;persist();throw error;}finally{await browser.close();}
}
run().catch(error=>{console.error(error);process.exitCode=1});
