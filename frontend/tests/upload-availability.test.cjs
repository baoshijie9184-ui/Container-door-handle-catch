const test = require('node:test')
const assert = require('node:assert/strict')
const { importFrontendModule } = require('./helpers/project-source.cjs')

test('批次可用状态和角色操作保持一致',async()=>{
  const {availabilityLabel,initialDetectorLabel,uploadApprovalActions}=await importFrontendModule('src','utils','uploadAvailability.js')
  const row={usable:false,uploadApprovalVersion:0,availabilityReason:'DRAFT',modelStatus:'UPLOADED',detectorName:'张三',detectorEmployeeNumber:'DET-001'}
  assert.equal(availabilityLabel(row),'待初次检测')
  assert.equal(initialDetectorLabel(row),'')
  assert.equal(availabilityLabel({usable:true,modelStatus:'UPLOADED'}),'待初次检测')
  const detectingRow={usable:false,availabilityReason:'DISPATCHED',dispatched:true,effectiveModelStatus:'READY',detectorName:'张三',detectorEmployeeNumber:'DET-001'}
  assert.equal(availabilityLabel(detectingRow),'初次检测中（张三 · DET-001）')
  assert.equal(initialDetectorLabel(detectingRow),'')
  assert.equal(availabilityLabel({usable:false,availabilityReason:'INELIGIBLE',effectiveListPhase:'DETECTING',effectiveModelStatus:'DETECTING',detectorName:'林涛',detectorEmployeeNumber:'DET-073'}),'初次检测中（林涛 · DET-073）')
  const waitReviewRow={usable:false,availabilityReason:'INELIGIBLE',effectiveListPhase:'WAITING_CHECK',effectiveModelStatus:'COMPLETED',effectiveReviewStatus:'PENDING',detectorName:'张三',detectorEmployeeNumber:'DET-001'}
  assert.equal(availabilityLabel(waitReviewRow),'待二次复检测')
  assert.equal(initialDetectorLabel(waitReviewRow),'初次检测：张三 · DET-001')
  const reviewingRow={usable:false,availabilityReason:'INELIGIBLE',effectiveListPhase:'VERIFYING',effectiveModelStatus:'COMPLETED',effectiveReviewStatus:'PENDING',detectorName:'周检',detectorEmployeeNumber:'DET-080',verifierName:'李四',verifierEmployeeNumber:'DET-004'}
  assert.equal(availabilityLabel(reviewingRow),'二次复检中（李四 · DET-004）')
  assert.equal(initialDetectorLabel(reviewingRow),'初次检测：周检 · DET-080')
  const checkedRow={usable:false,availabilityReason:'INELIGIBLE',effectiveListPhase:'CHECKED',effectiveModelStatus:'COMPLETED',effectiveReviewStatus:'REVIEWED',detectorName:'张三',detectorEmployeeNumber:'DET-001',verifierName:'王五',verifierEmployeeNumber:'DET-086'}
  assert.equal(availabilityLabel(checkedRow),'二次复检完成（王五 · DET-086）')
  assert.equal(initialDetectorLabel(checkedRow),'初次检测：张三 · DET-001')
  assert.equal(availabilityLabel({usable:null}),'—')
  assert.equal(initialDetectorLabel({usable:null}),'')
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
  assert.deepEqual(uploadApprovalActions({usable:null},{supervisor:true}),[])
})
