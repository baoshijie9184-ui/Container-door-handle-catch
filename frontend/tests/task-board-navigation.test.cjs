const fs = require('node:fs')
const path = require('node:path')
const test = require('node:test')
const assert = require('node:assert/strict')
const { importFrontendModule } = require('./helpers/project-source.cjs')
const navigation = importFrontendModule('src', 'utils', 'taskBoardNavigation.js')

test('the employee inbox defaults to actionable work while existing targeted links retain their scope', async () => {
  const { employeeInbox } = await navigation
  assert.equal(employeeInbox({}), true)
  for (const query of [{keyword:'批次'}, {phase:'DONE'}, {directory:'detection/班次/'}, {assignedTaskId:'abc'}, {page:'2'}, {inbox:'0'}]) {
    assert.equal(employeeInbox(query), false)
  }
  assert.equal(employeeInbox({inbox:'1',keyword:'班次',page:'2'}), true)
  assert.equal(employeeInbox({boardAction:'review',taskId:'abc'}), true)
})

test('a board action keeps the list scope, page and search on close, with no external target', async () => {
  const { listLocation } = await navigation
  const filters = {inbox:'1',phase:'VERIFYING',keyword:'检测 A',page:'3'}
  const query = {...filters, boardAction:'review', taskId:'det_12'}
  assert.deepEqual(listLocation({path:'/inspection/tasks',query,hash:''}),{path:'/inspection/tasks',query:filters,hash:''})
  assert.equal(query.boardAction, 'review')
})

test('only suitable dialogs open from upload lists and employee lists', async () => {
  const { boardDialog } = await navigation
  for (const [action, supervisor, uploads, valid] of [
    ['images',false,true,true], ['images',false,false,false], ['assign',false,false,false],
    ['assign',true,false,true], ['assign',true,true,false], ['review',false,false,true],
    ['disposition',false,false,true], ['rework',true,false,true], ['rework',false,true,false],
    ['trace',true,false,true], ['unknown',true,false,false]
  ]) {
    assert.deepEqual(boardDialog({boardAction:action,taskId:'det-12'},supervisor,uploads), valid ? {action,taskId:'det-12'} : null)
  }
  for(const taskId of ['', ['x','y'], 'evil/path', null, 'a'.repeat(129)]) assert.equal(boardDialog({boardAction:'trace',taskId},true,false),null)
})

test('上传记录的进度入口直接打开同一批次并保留可返回的列表',async()=>{
  const {assignedTrace,boardDialog,listLocation,employeeInbox}=await navigation
  const route=assignedTrace('sample_batch')
  assert.deepEqual(boardDialog(route.query,false,false),{action:'trace',taskId:'sample_batch'})
  assert.equal(employeeInbox(route.query),false)
  assert.deepEqual(listLocation(route).query,{inbox:'0'})
})

test('上传页和上传记录页不再展示重复的“最近上传”入口', () => {
  const boardSource = fs.readFileSync(path.join(__dirname, '../src/views/FolderTaskBoard.vue'), 'utf8')
  const actionsSource = fs.readFileSync(path.join(__dirname, '../src/components/TaskBoardActions.vue'), 'utf8')
  const uploadSource = fs.readFileSync(path.join(__dirname, '../src/views/ImageUpload.vue'), 'utf8')
  assert.doesNotMatch(boardSource, /最近上传/)
  assert.doesNotMatch(boardSource, /RecentUploadRecords/)
  assert.doesNotMatch(boardSource, /可用状态/)
  assert.doesNotMatch(boardSource, /label="当前状态"/)
  assert.match(boardSource, /label="初次检测状态"/)
  assert.match(boardSource, /label="复检状态"/)
  assert.match(boardSource, /<dt>初次检测状态<\/dt>/)
  assert.match(boardSource, /<dt>复检状态<\/dt>/)
  assert.match(boardSource, /: '初次检测任务状态'/)
  assert.doesNotMatch(boardSource, /: '检测任务状态'/)
  assert.doesNotMatch(boardSource, /query\.value=assignedTaskId\.value/)
  assert.doesNotMatch(boardSource, /: '模型检测'/)
  assert.match(boardSource, /分配初次检测任务/)
  assert.match(boardSource, /canDispatchReview/)
  assert.match(actionsSource, /分配初次检测任务/)
  assert.match(actionsSource, /分配复检任务/)
  assert.match(actionsSource, /canDispatchReview/)
  assert.match(actionsSource, /初次检测派单/)
  assert.match(actionsSource, />详情<\/router-link>/)
  assert.match(actionsSource, /actionLink\(previewTaskId, 'images'\)\)">详情<\/el-button>/)
  assert.doesNotMatch(actionsSource, /查看原图/)
  assert.match(actionsSource, /v-else-if="supervisor && row\.qualityAssignee"/)
  assert.match(actionsSource, />改派复检<\/el-button>/)
  assert.match(actionsSource, /v-else-if="!supervisor && row\.qualityAssignee && ownsQualityWork\(row, username\) && Number\(row\.independentVerifier\)"/)
  assert.match(actionsSource, /isAwaitingInitialDetection/)
  assert.match(actionsSource, /改派人员/)
  assert.match(actionsSource, /开始检测/)
  assert.match(actionsSource, /reassign-review/)
  assert.match(boardSource, /include-supervisors/)
  assert.match(boardSource, /@reassign-review="openReviewAssign"/)
  const pickerSource = fs.readFileSync(path.join(__dirname, '../src/components/QualityAssigneePicker.vue'), 'utf8')
  assert.match(pickerSource, /includeSupervisors/)
  const detectionSource = fs.readFileSync(path.join(__dirname, '../src/views/ImageDetection.vue'), 'utf8')
  assert.match(detectionSource, /assignmentTask\?\.assignee \? '改派复检' : '分派复检任务'/)
  assert.doesNotMatch(uploadSource, /最近上传/)
  assert.doesNotMatch(uploadSource, /RecentUploadRecords/)
})
