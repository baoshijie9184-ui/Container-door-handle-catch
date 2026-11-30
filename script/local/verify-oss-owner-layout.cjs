// Read the actual archives through both signed-in 8080 workspaces. Never create business records here.
const fs = require('node:fs')
const path = require('node:path')
const assert = require('node:assert/strict')
const {createHash} = require('node:crypto')
const {execFileSync} = require('node:child_process')
const {chromium} = require('playwright-core')

const root = path.resolve(__dirname, '../..')
const batchStages=process.argv.includes('--batch-stages')
const out = path.join(root,batchStages?'work/batch-stage-8080':'work/oss-owner-layout-8080')
const base = 'http://127.0.0.1:8080'
const read = name => JSON.parse(fs.readFileSync(path.join(out, name)))
const plan = read('private/plan.json')
const files=batchStages?plan.artifacts:plan.files
const rev = execFileSync('git', ['rev-parse','HEAD'], {cwd:root,encoding:'utf8'}).trim()
const deployment = read('deployment.json')
assert.equal(deployment.revision,rev)
assert.equal(deployment.backup.migrationSha256,plan.migrationSha256)
const credentials = Object.fromEntries(fs.readFileSync(path.join(root,'work/test-access/credentials-8080.txt'),'utf8')
  .trim().split(/\r?\n/).map(line=>line.split(/=(.*)/).slice(0,2)))
const digest = bytes => createHash('sha256').update(bytes).digest('hex')

async function login(browser,role) {
  const page = await browser.newPage({viewport:{width:1440,height:980}})
  await page.goto(base+'/#/login')
  await page.locator('[name=username]').fill(credentials[role+'_USERNAME'])
  await page.locator('[name=password]').fill(credentials[role+'_PASSWORD'])
  await page.getByRole('button',{name:'登录系统',exact:true}).click()
  await page.waitForURL('**/#/home')
  const actor = (await (await page.request.get(base+'/api/auth/check')).json()).data
  assert.equal(actor.username,credentials[role+'_USERNAME'])
  return {page,headers:{'X-Account-Context':actor.accountContext},username:actor.username}
}
async function get(owner,url) {
  const response = await owner.page.request.get(base+url,{headers:owner.headers,timeout:45000})
  assert.equal(response.status(),200,url)
  const result = await response.json()
  assert.equal(result.code,200,url+' '+result.message)
  return result.data
}
const preview = key => base+'/api/oss/preview?key='+encodeURIComponent(key)
async function object(owner,key,expected) {
  const response = await owner.page.request.get(preview(key),{headers:{...owner.headers,'Sec-Fetch-Dest':'image'},timeout:45000})
  assert.equal(response.status(),200,key)
  assert.equal(digest(await response.body()),expected,key)
}
async function showDetails(owner,upload) {
  await owner.page.goto(base+'/#/inspection/uploads/mine?keyword='+encodeURIComponent(upload.document.taskId))
  await owner.page.getByRole('button',{name:'详细数据',exact:true}).first().click()
  const dialog = owner.page.getByRole('dialog')
  await dialog.getByText('存储信息',{exact:true}).click()
  await dialog.getByText(upload.prefix+'images/',{exact:true}).waitFor()
  await dialog.getByText(upload.prefix+'metadata.json',{exact:true}).waitFor()
  await owner.page.screenshot({path:path.join(out,owner.username+'-上传归档.png')})
}
async function main(){
  const browser = await chromium.launch({executablePath:'/usr/bin/google-chrome',args:['--no-sandbox','--no-proxy-server']})
  const receipt = {revision:rev,site:base,migrationSha256:plan.migrationSha256,aliases:0,images:0,metadata:0,uploads:0,results:0,savedAnnotations:0}
  try {
    const supervisor=await login(browser,'SUPERVISOR'), employee=await login(browser,'INSPECTOR')
    receipt.accounts=[supervisor.username,employee.username]
    for(const [old,key] of Object.entries(plan.aliases)){
      await object(supervisor,old,files[key].sha256)
      receipt.aliases++
    }
    for(const [key,file] of Object.entries(files)){
      await object(supervisor,key,file.sha256)
      if(!key.endsWith('/metadata.json')) {receipt.images++;continue}
      receipt.metadata++
      const doc=JSON.parse(Buffer.from(file.data,'base64'))
      const endpoint='/api/detection/board/'+encodeURIComponent(doc.taskId)+'/folder-metadata'
      const folder=await get(supervisor,endpoint)
      assert.equal(folder.uploadNumber,doc.uploadNumber)
      assert.equal(folder.prefix,plan.records[doc.uploadNumber].prefix+'images/')
      if(doc.stage==='上传图片') {
        assert.equal(folder.metadataOssKey,key)
        assert.equal(folder.metadataJson.uploadNumber,doc.uploadNumber)
        receipt.uploads++
      } else if(doc.stage==='检测图片'){
        assert.equal(folder.detectionMetadataKey,key)
        const result=await get(supervisor,'/api/detection/tasks/'+doc.taskId+'/result')
        assert.equal(result.resultOssPrefix,plan.records[doc.detectionNumber].prefix)
        assert.equal(result.previewImages.length,doc.results.length)
        receipt.results++
      } else {
        assert.equal(folder.reviewArchive.metadataKey,key)
        assert.equal(folder.verificationNumber,doc.verificationNumber)
        for(const image of doc.images.filter(im=>im.annotationRevision>0)){
          const annotation=await get(supervisor,'/api/detection/tasks/'+doc.taskId+'/annotations?withModel=true&sourceKey='+encodeURIComponent(image.sourceKey))
          assert.equal(annotation.edition.revision,image.annotationRevision)
          assert.deepEqual(annotation.edition.targets,image.targets)
          receipt.savedAnnotations++
        }
      }
    }
    const archive=plan.records['JY-161']
    const meta=await get(employee,'/api/detection/board/'+archive.document.taskId+'/folder-metadata')
    assert.equal(meta.reviewArchive.prefix,archive.prefix)
    assert.equal(archive.prefix,'CDHC/员工/DET-001/JY/JY-161/')
    assert.deepEqual([meta.uploadNumber,meta.detectionNumber,meta.verificationNumber],batchStages?['SC-161','JC-161','JY-161']:['SC-296','JC-312','JY-161'])
    const example=meta.reviewArchive.imageKeys[0]
    await object(employee,example,files[example].sha256)
    const oldKey=Object.keys(plan.aliases).find(key=>plan.aliases[key]===example)
    await object(employee,oldKey,files[example].sha256)
    const guest=await browser.newContext()
    try{
      const response=await guest.request.get(preview(oldKey),{headers:{'Sec-Fetch-Dest':'image'},maxRedirects:0})
      assert([401,403].includes(response.status()))
      receipt.anonymousDenial=response.status()
    }finally{await guest.close()}
    await showDetails(employee,plan.records[meta.uploadNumber])
    await showDetails(supervisor,plan.records[batchStages?'SC-160':'SC-295'])
    assert.equal(receipt.aliases,Object.keys(plan.aliases).length)
    if(batchStages) {
      for(const [number,r] of Object.entries(plan.records).filter(([n])=>n.includes('-R')||['SC-161','JC-161','JY-161'].includes(n))){
        const trace=await get(supervisor,'/api/detection/tasks/'+number+'/trace')
        assert(trace.stageHistory.some(s=>s.number===number && s.taskId===r.document.taskId),number)
      }
      const report=await get(employee,'/api/detection/reports/qr-7df277b9-c465-4931-81c3-301c5178c71e')
      assert.equal(report.taskNumber,'JC-161')
      receipt.batches=plan.batches
      receipt.extraDetectionRounds=Object.values(plan.rounds).reduce((sum,r)=>sum+r-1,0)
    }
    assert(receipt.savedAnnotations>0)
    receipt.example={prefix:archive.prefix,upload:meta.uploadNumber,detection:meta.detectionNumber,verification:meta.verificationNumber}
    receipt.passed=true
    fs.writeFileSync(path.join(out,'live-archive.json'),JSON.stringify(receipt,null,2)+'\n')
    console.log(JSON.stringify(receipt))
  }finally{await browser.close()}
}
main().catch(e=>{console.error(e);process.exitCode=1})
