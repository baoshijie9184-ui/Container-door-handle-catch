const test = require('node:test')
const assert = require('node:assert/strict')
const { importFrontendModule } = require('./helpers/project-source.cjs')

test('批次可用状态和角色操作保持一致',async()=>{
  const {availabilityLabel,uploadApprovalActions}=await importFrontendModule('src','utils','uploadAvailability.js')
  const row={usable:false,uploadApprovalVersion:0,availabilityReason:'DRAFT'}
  assert.equal(availabilityLabel(row),'待提交申请')
  assert.equal(availabilityLabel({usable:false,availabilityReason:'DISPATCHED'}),'已派单')
  assert.equal(availabilityLabel({usable:false,availabilityReason:'INELIGIBLE',listPhase:'CHECKED',modelStatus:'COMPLETED',reviewStatus:'REVIEWED'}),'已复检')
  assert.equal(availabilityLabel({usable:false,availabilityReason:'INELIGIBLE',listPhase:'WAITING_CHECK',modelStatus:'COMPLETED',reviewStatus:'PENDING'}),'待复检')
  assert.equal(availabilityLabel({usable:false,availabilityReason:'INELIGIBLE',listPhase:'VERIFYING',modelStatus:'COMPLETED',reviewStatus:'PENDING'}),'复检中')
  assert.equal(availabilityLabel({usable:false,availabilityReason:'INELIGIBLE',listPhase:'DETECTING',modelStatus:'DETECTING'}),'检测中')
  assert.equal(availabilityLabel({usable:false,availabilityReason:'INELIGIBLE',modelStatus:'COMPLETED'}),'检测完成')
  assert.equal(availabilityLabel({usable:false,availabilityReason:'INELIGIBLE',modelStatus:'UPLOADED'}),'已上传')
  assert.equal(availabilityLabel({usable:false,availabilityReason:'UNKNOWN'}),'—')
  assert.deepEqual(uploadApprovalActions(row,{supervisor:false,ownUpload:true}),['submit'])
  assert.deepEqual(uploadApprovalActions(row,{supervisor:false,ownUpload:false}),[])
  assert.deepEqual(uploadApprovalActions(row,{supervisor:true,ownUpload:true}),[])
  row.availabilityReason='PENDING'
  assert.deepEqual(uploadApprovalActions(row,{supervisor:true}),['approve','reject'])
  assert.deepEqual(uploadApprovalActions(row,{supervisor:false,ownUpload:true}),[])
  for(const reason of ['UPLOAD_INCOMPLETE','DISPATCHED','INELIGIBLE']) {
    row.availabilityReason=reason
    assert.deepEqual(uploadApprovalActions(row,{supervisor:true,ownUpload:true}),[])
    assert.deepEqual(uploadApprovalActions(row,{supervisor:false,ownUpload:true}),[])
  }
  assert.equal(availabilityLabel({usable:true}),'可使用')
  assert.equal(availabilityLabel({usable:null}),'—')
  assert.deepEqual(uploadApprovalActions({usable:null},{supervisor:true}),[])
})
