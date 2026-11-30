// Read live history and exercise the rejected self-assignment without creating a business result.
const fs = require('node:fs')
const path = require('node:path')
const assert = require('node:assert/strict')
const {execFileSync} = require('node:child_process')
const {chromium} = require('playwright-core')
const root = path.resolve(__dirname, '../..')
const out = path.join(root, 'work/independent-verification-8080')
const base = 'http://127.0.0.1:8080'
const revision = execFileSync('git', ['rev-parse', 'HEAD'], {cwd: root, encoding:'utf8'}).trim()
assert.equal(JSON.parse(fs.readFileSync(path.join(out,'deployment.json'))).revision, revision)
const creds = Object.fromEntries(fs.readFileSync(path.join(root,'work/test-access/credentials-8080.txt'),'utf8')
  .trim().split(/\r?\n/).map(line=>line.split(/=(.*)/).slice(0,2)))
const db = sql => execFileSync('docker',['exec','doorhandle-lab-340e254220','sh','-c',
  'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --protocol=socket -uroot -BNr --default-character-set=utf8mb4 "$1" -e "$2"',
  'mysql','doorhandle_compact_candidate_340e254220',sql],{encoding:'utf8'}).trim()
async function login(browser,role) {
  const page=await browser.newPage({viewport:{width:1440,height:980}})
  await page.goto(base+'/#/login')
  await page.locator('[name=username]').fill(creds[role+'_USERNAME'])
  await page.locator('[name=password]').fill(creds[role+'_PASSWORD'])
  await page.getByRole('button',{name:'登录系统',exact:true}).click()
  await page.waitForURL('**/#/home')
  const actor=(await (await page.request.get(base+'/api/auth/check')).json()).data
  assert.equal(actor.username,creds[role+'_USERNAME'])
  return {page,context:actor.accountContext}
}
async function call(owner,url,body,version) {
  return owner.page.evaluate(async({url,body,version,context})=>{
    const headers={'X-Account-Context':context}
    if(body){
      Object.assign(headers,{'X-Request-ID':crypto.randomUUID(),'X-Expected-Version':version,
        'If-Match':'"'+version+'"','Content-Type':'application/json'})
      const xsrf=document.cookie.split('; ').find(v=>v.startsWith('XSRF-TOKEN='))
      if(xsrf)headers['X-XSRF-TOKEN']=decodeURIComponent(xsrf.slice(11))
    }
    const response=await fetch(url,{method:body?'POST':'GET',headers,body:body?JSON.stringify(body):undefined})
    const data=await response.json()
    return {code:data.code??response.status,value:data.data,reason:data.message||data.msg||''}
  },{url,body,version,context:owner.context})
}
async function get(owner,url){const r=await call(owner,url);assert.equal(r.code,200,url+' '+r.reason);return r.value}
async function main(){
  const browser=await chromium.launch({executablePath:'/usr/bin/google-chrome',args:['--no-sandbox','--no-proxy-server']})
  const results={revision,site:base}
  try{
    const supervisor=await login(browser,'SUPERVISOR'),employee=await login(browser,'INSPECTOR')
    const id=db("SELECT t.task_id FROM detection_task t JOIN runtime_state j ON j.namespace='BATCH_STAGE' AND j.scope_key=t.verification_number AND j.owner_id=t.id WHERE j.payload_json->>'$.returnedAssignment.userId'='28' AND t.created_by='DET-001' AND t.assignee IS NULL AND t.flow_status='PENDING_REVIEW' ORDER BY t.id LIMIT 1")
    assert.match(id,/^[A-Za-z0-9_-]+$/)
    const endpoint='/api/detection/tasks/'+id
    const before=await get(supervisor,endpoint)
    assert.equal(before.assignee??null,null)
    const scoped='/api/detection/quality-assignees?taskId='+id+'&keyword='
    const own=await get(supervisor,scoped+'DET-001')
    const other=await get(supervisor,scoped+'DET-074')
    assert(!own.some(person=>person.username==='DET-001'))
    assert(other.some(person=>person.username==='DET-074'))
    const detector=(await get(supervisor,'/api/detection/quality-assignees?keyword=DET-001')).find(p=>p.username==='DET-001')
    const denied=await call(supervisor,endpoint+'/assignment',
      {qualityStation:'人工校验',assignee:detector.username,assigneeUserId:detector.userId,assigneeRevision:detector.revision,
       expectedAssignmentRevision:before.assignmentRevision},before.version)
    assert.equal(denied.code,403,JSON.stringify(denied))
    assert.match(denied.reason,/检测与校验必须由不同人员/)
    const after=await get(supervisor,endpoint)
    assert.equal(after.version,before.version);assert.equal(after.assignee??null,null)
    const employeeView=await get(employee,endpoint)
    assert.equal(employeeView.qualityActions.find(a=>a.action==='REVIEW').stateAllowed,false)
    results.assignment={task:before.detectionNumber,detector:'DET-001',alternative:'DET-074',rejection:denied.reason,version:after.version}
    const archived=await get(employee,'/api/detection/tasks/JY-161/trace')
    const history=archived.stageHistory.find(row=>row.number==='JY-161')
    assert.equal(history.uploadNumber,'SC-161');assert.equal(history.detectionNumber,'JC-161')
    const report=await get(employee,'/api/detection/reports/qr-7df277b9-c465-4931-81c3-301c5178c71e')
    assert.equal(report.taskNumber,'JC-161');assert.equal(report.status,'DRAFT');assert.equal(report.version,2)
    results.history={upload:history.uploadNumber,detection:history.detectionNumber,verification:history.number,originalReviewer:history.result.reviewer,report:report.taskNumber}
    await supervisor.page.goto(base+'/#/inspection/tasks/verification?keyword=JY-161')
    await supervisor.page.getByText('SC-161 → JC-161 → JY-161',{exact:true}).first().waitFor({timeout:25000})
    await supervisor.page.screenshot({path:path.join(out,'主管校验任务.png')})
    await employee.page.goto(base+'/#/quality/reports?reportId='+report.reportId)
    await employee.page.getByText('JC-161',{exact:false}).first().waitFor({timeout:20000})
    results.passed=true
  }finally{
    fs.writeFileSync(path.join(out,'browser.json'),JSON.stringify(results,null,2)+'\n')
    await browser.close()
  }
  console.log(JSON.stringify(results))
}
main().catch(error=>{console.error(error.message);process.exitCode=1})
