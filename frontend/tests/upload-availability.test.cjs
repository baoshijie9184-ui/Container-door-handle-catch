const test = require('node:test')
const assert = require('node:assert/strict')
const { importFrontendModule } = require('./helpers/project-source.cjs')

test('批次可用状态和角色操作保持一致',async()=>{
  const {availabilityLabel,initialDetectorLabel,initialDetectionStatus,verificationStatus,isAwaitingInitialDetection,uploadApprovalActions}=await importFrontendModule('src','utils','uploadAvailability.js')
  const row={usable:false,uploadApprovalVersion:0,availabilityReason:'DRAFT',modelStatus:'UPLOADED',detectorName:'张三',detectorEmployeeNumber:'DET-001'}
  assert.equal(availabilityLabel(row),'待提交申请')
  assert.equal(isAwaitingInitialDetection(row),false)
  assert.equal(initialDetectorLabel(row),'')
  assert.deepEqual(initialDetectionStatus(row),{label:'待提交申请',person:'',progress:'',available:false,done:false,muted:false})
  assert.deepEqual(verificationStatus(row),{label:'未开始复检',person:'',progress:'',done:false,muted:true})
  assert.equal(availabilityLabel({usable:false,availabilityReason:'PENDING',modelStatus:'UPLOADED'}),'待主管审批')
  assert.equal(availabilityLabel({usable:false,availabilityReason:'REJECTED',modelStatus:'UPLOADED'}),'已退回')
  assert.equal(availabilityLabel({usable:false,availabilityReason:'UPLOAD_INCOMPLETE',modelStatus:'UPLOADING'}),'上传未完成')
  assert.equal(availabilityLabel({usable:false,availabilityReason:'INELIGIBLE',modelStatus:'UPLOADED'}),'原图清单不完整')
  assert.equal(isAwaitingInitialDetection({usable:false,availabilityReason:'INELIGIBLE',modelStatus:'UPLOADED'}),false)
  const readyRow={usable:true,modelStatus:'UPLOADED'}
  assert.equal(availabilityLabel(readyRow),'待初次检测')
  assert.equal(isAwaitingInitialDetection(readyRow),true)
  assert.deepEqual(initialDetectionStatus(readyRow),{label:'待初次检测',person:'',progress:'',available:true,done:false,muted:false})
  assert.deepEqual(verificationStatus(readyRow),{label:'未开始复检',person:'',progress:'',done:false,muted:true})
  const detectingRow={usable:false,availabilityReason:'DISPATCHED',dispatched:true,effectiveModelStatus:'READY',detectorName:'张三',detectorEmployeeNumber:'DET-001'}
  assert.equal(availabilityLabel(detectingRow),'初次检测中（张三 · DET-001）')
  assert.equal(initialDetectorLabel(detectingRow),'')
  assert.deepEqual(initialDetectionStatus(detectingRow),{label:'初次检测中',person:'张三 · DET-001',progress:'',available:false,done:false,muted:false})
  assert.deepEqual(verificationStatus(detectingRow),{label:'未开始复检',person:'',progress:'',done:false,muted:true})
  assert.equal(availabilityLabel({usable:false,availabilityReason:'INELIGIBLE',effectiveListPhase:'DETECTING',effectiveModelStatus:'DETECTING',detectorName:'林涛',detectorEmployeeNumber:'DET-073'}),'初次检测中（林涛 · DET-073）')
  const waitReviewRow={usable:false,availabilityReason:'INELIGIBLE',effectiveListPhase:'WAITING_CHECK',effectiveModelStatus:'COMPLETED',effectiveReviewStatus:'PENDING',detectorName:'张三',detectorEmployeeNumber:'DET-001',effectiveProcessedImages:744,effectiveTotalImages:744,noDetectionImages:12}
  assert.equal(availabilityLabel(waitReviewRow),'初次检测完成')
  assert.equal(initialDetectorLabel(waitReviewRow),'初次检测：张三 · DET-001')
  assert.deepEqual(initialDetectionStatus(waitReviewRow),{label:'初次检测完成',person:'张三 · DET-001',progress:'已处理 744 / 744 张 · 漏检 12 张',available:false,done:true,muted:false})
  assert.deepEqual(verificationStatus(waitReviewRow),{label:'待复检',person:'',progress:'',done:false,muted:false})
  const reviewingRow={usable:false,availabilityReason:'INELIGIBLE',effectiveListPhase:'VERIFYING',effectiveModelStatus:'COMPLETED',effectiveReviewStatus:'PENDING',detectorName:'周检',detectorEmployeeNumber:'DET-080',verifierName:'李四',verifierEmployeeNumber:'DET-004',totalImages:200,processedImages:200,noDetectionImages:0}
  assert.equal(availabilityLabel(reviewingRow),'复检中（李四 · DET-004）')
  assert.equal(initialDetectorLabel(reviewingRow),'初次检测：周检 · DET-080')
  assert.deepEqual(initialDetectionStatus(reviewingRow),{label:'初次检测完成',person:'周检 · DET-080',progress:'已处理 200 / 200 张 · 漏检 0 张',available:false,done:true,muted:false})
  assert.deepEqual(verificationStatus(reviewingRow),{label:'复检中',person:'李四 · DET-004',progress:'',done:false,muted:false})
  const checkedRow={usable:false,availabilityReason:'INELIGIBLE',effectiveListPhase:'CHECKED',effectiveModelStatus:'COMPLETED',effectiveReviewStatus:'REVIEWED',detectorName:'张三',detectorEmployeeNumber:'DET-001',verifierName:'王五',verifierEmployeeNumber:'DET-086',effectiveProcessedImages:11,effectiveTotalImages:11,noDetectionImages:2}
  assert.equal(availabilityLabel(checkedRow),'复检完成（王五 · DET-086）')
  assert.equal(initialDetectorLabel(checkedRow),'初次检测：张三 · DET-001')
  assert.deepEqual(initialDetectionStatus(checkedRow),{label:'初次检测完成',person:'张三 · DET-001',progress:'已处理 11 / 11 张 · 漏检 2 张',available:false,done:true,muted:false})
  assert.deepEqual(verificationStatus(checkedRow),{label:'复检完成',person:'王五 · DET-086',progress:'已处理 11 / 11 张 · 漏检 0 张',done:true,muted:false})
  assert.equal(availabilityLabel({usable:null}),'—')
  assert.equal(initialDetectorLabel({usable:null}),'')
  assert.deepEqual(initialDetectionStatus({usable:null}),{label:'—',person:'',progress:'',available:false,done:false,muted:true})
  assert.deepEqual(verificationStatus({usable:null}),{label:'—',person:'',progress:'',done:false,muted:true})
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
