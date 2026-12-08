const test=require('node:test'), assert=require('node:assert/strict')
const {importFrontendModule, readFrontendFile}=require('./helpers/project-source.cjs')
const actions=importFrontendModule('src','utils','workspaceActions.js')

test('旧工单和批次链接将原编号带入检测记录，不执行旧链接里的业务操作', async () => {
  const {legacyTraceHistory, detectionHistoryLocation} = await actions
  const history = '/inspection/history'
  const oldQuery = {workOrderNo:' WO-321 ', batchNo:'SC-017', boardAction:'assign', taskId:'private', page:'8'}
  assert.deepEqual(legacyTraceHistory('work-order-trace', oldQuery), {path:history, query:{keyword:'WO-321'}})
  assert.deepEqual(legacyTraceHistory('batch-trace', oldQuery), {path:history, query:{keyword:'SC-017'}})
  assert.deepEqual(legacyTraceHistory('batch-trace', {batchNo:[], keyword:'旧批次 7'}), detectionHistoryLocation('旧批次 7'))
  assert.deepEqual(legacyTraceHistory('work-order-trace', {}), {path:history, query:{}})
  assert.deepEqual(detectionHistoryLocation(' A+B & 左门 '), {path:history, query:{keyword:'A+B & 左门'}})
  assert.equal(legacyTraceHistory('history', oldQuery), null)
  assert.equal(legacyTraceHistory('workspace', oldQuery), null)
})
test('常用操作按角色和实际菜单过滤，支持用户常用的动作词',async()=>{
  const {findWorkspaceActions,homeActions}=await actions
  const groups=[{label:'业务',items:[
    {path:'/inspection/history',label:'检测记录'},
    {path:'/employees',label:'人员管理'},
    {path:'/quality/reports',label:'报告与审批'},
    {path:'/agent/model-quotas',label:'用量统计'}
  ]}]
  assert.equal(findWorkspaceActions(groups,'INSPECTOR','看图')[0].path,'/inspection/history')
  assert.equal(findWorkspaceActions(groups,'SUPERVISOR','查人')[0].path,'/employees')
  assert.deepEqual(findWorkspaceActions(groups,'INSPECTOR','分配员工额度'),[])
  assert.deepEqual(findWorkspaceActions(groups,'SUPERVISOR','分配员工额度'),[])
  assert.equal(findWorkspaceActions(groups,'SUPERVISOR','用量统计')[0].path,'/agent/model-quotas')
  assert.deepEqual(findWorkspaceActions(groups,'INSPECTOR','新增人员'),[])
  assert.equal(findWorkspaceActions(groups,'SUPERVISOR','审批检测报告')[0].query.status,'SUBMITTED')
  assert.equal(findWorkspaceActions(groups,'SUPERVISOR','审批质检报告')[0].label,'审批检测报告')
  assert.deepEqual(findWorkspaceActions([],'SUPERVISOR',''),[])
  assert.ok(homeActions(false).every(a=>!a.label.includes('审批')))
})

test('主管按上传、派单、复检派单、查看记录导航，员工优先进入本人分阶段的待办',async()=>{
  const {inspectionActions,actionLocation,folderInferenceLocation}=await actions
  const supervisor=inspectionActions(true),employee=inspectionActions(false)
  assert.deepEqual(supervisor.map(a=>a.path),['/upload','/inspection/uploads/dispatch','/inspection/tasks/verification','/inspection/history'])
  assert.deepEqual(supervisor.map(a=>a.label),['上传图片','检测派单','复检派单','查看记录'])
  assert.deepEqual(folderInferenceLocation(true),{path:'/inspection/tasks'})
  assert.deepEqual(employee.slice(0,2).map(actionLocation),['detection','verification'].map(kind=>({path:'/inspection/tasks',query:{inbox:'1',kind}})))
  assert.deepEqual(employee.slice(2).map(a=>a.path),['/upload','/inspection/uploads/mine'])
  const layoutSource = readFrontendFile('src', 'layout', 'index.vue')
  assert.doesNotMatch(layoutSource, /检测任务管理|\/inspection\/tasks\/detection/)
})

test('主管产线派单按采集、检测、人工复检和维修排列，搜索保留待复检筛选', async () => {
  const {productionDispatch, findWorkspaceActions, inspectionActions, actionLocation} = await actions
  const {pagePresentation} = await importFrontendModule('src','utils','pagePresentation.js')
  const items = Object.values(productionDispatch)
  const expected = ['采集派单','检测派单','复检派单','维修派单']
  assert.deepEqual(items.map(item => item.label), expected)
  assert.ok(items.every(item => item.supervisorOnly))
  const groups = [{label:'产线派单',items}]
  assert.deepEqual(findWorkspaceActions(groups,'SUPERVISOR','产线派单').map(item => item.label),expected)
  for (const item of items) {
    const matches = findWorkspaceActions(groups,'SUPERVISOR',item.label)
    assert.deepEqual(matches.map(actionLocation),[actionLocation(item)])
    assert.equal(pagePresentation({path:item.path}).group,'产线派单')
  }
  const pending = {path:'/inspection/tasks/verification',query:{phase:'WAITING_CHECK'}}
  assert.deepEqual(actionLocation(productionDispatch.verification),pending)
  assert.deepEqual(actionLocation(inspectionActions(true).find(item => item.key==='verification')),pending)
})
