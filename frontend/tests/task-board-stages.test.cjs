const test = require('node:test')
const assert = require('node:assert/strict')
const { importFrontendModule } = require('./helpers/project-source.cjs')

test('canonical stage labels preserve the independent model and review action boundaries', async () => {
  const { modelStep, humanStep, canReview } = await importFrontendModule('src','utils','taskBoardStages.js')
  for (const [modelStatus, listPhase, reviewStatus, flow, model, human, actionable] of [
    ['READY','READY','PENDING','PENDING_DETECTION','未检测','未开始复检',false],
    ['DETECTING','DETECTING','PENDING','PENDING_REVIEW','检测中','未开始复检',false],
    ['FAILED','FAILED','PENDING','PENDING_REVIEW','检测异常','未开始复检',false],
    ['COMPLETED','MODEL_DONE',null,null,'检测完成','暂无复检记录',false],
    ['COMPLETED','MODEL_DONE','SKIPPED',null,'检测完成','已跳过复检',false],
    ['PARTIAL_FAILED','WAITING_CHECK','PENDING','PENDING_REVIEW','检测完成','待复检',true],
    ['COMPLETED','VERIFYING','PENDING','REVIEWING','检测完成','复检中',true],
    ['COMPLETED','CHECKED','REVIEWED','CONFIRMED','检测完成','已复检',false],
    ['COMPLETED','FOLLOW_UP','REVIEWED','RECHECK_REQUIRED','检测完成','已复检',false]
  ]) {
    const row = {modelStatus,listPhase,reviewStatus,flow}
    assert.equal(modelStep(row),model)
    assert.equal(humanStep(row),human)
    assert.equal(canReview(row),actionable)
  }
})

test('历史批次已结束但全部图片失败时显示实际图片结果',async()=>{
  const {modelStep}=await importFrontendModule('src','utils','taskBoardStages.js')
  assert.equal(modelStep({modelStatus:'COMPLETED',totalImages:1,failedImages:1}),'全部图片检测失败')
  assert.equal(modelStep({modelStatus:'COMPLETED',totalImages:0,failedImages:0}),'检测完成')
  assert.equal(modelStep({taskType:'OSS_FOLDER',modelStatus:'READY'}),'待初次检测')
  assert.equal(modelStep({taskType:'BATCH',modelStatus:'UPLOADED'}),'待初次检测')
  assert.equal(modelStep({taskType:'OSS_FOLDER',modelStatus:'QUEUED'}),'已排队')
})

test('只有已复检且有历史同人签署证据的记录显示提示', async () => {
  const { humanStep, canReview } = await importFrontendModule('src','utils','taskBoardStages.js')
  const row = { reviewStatus:'REVIEWED', modelStatus:'COMPLETED', listPhase:'CHECKED' }
  assert.equal(humanStep({ ...row, historicalSelfReview:true }), '历史同人复检')
  assert.equal(humanStep({ ...row, historicalSelfReview:false }), '已复检')
  assert.equal(humanStep({ ...row, reviewStatus:'PENDING', listPhase:'WAITING_CHECK', historicalSelfReview:true }), '待复检')
  assert.equal(canReview({ ...row, historicalSelfReview:true }), false)
})

test('employee review actions use the ownership result and handle historical rows without it', async () => {
  const { ownsQualityWork } = await importFrontendModule('src','utils','taskBoardStages.js')
  assert.equal(ownsQualityWork({qualityMine:'0',qualityAssignee:'DET-001'},'DET-001'),false)
  assert.equal(ownsQualityWork({qualityMine:1},'DET-001'),true)
  assert.equal(ownsQualityWork({qualityAssignee:'DET-001'},'DET-001'),true)
  assert.equal(ownsQualityWork({qualityAssignee:'DET-004'},'DET-001'),false)
})

test('初次检测中不显示图片处理进度，复检中保留初检已完成张数', async () => {
  const { showImageProgress } = await importFrontendModule('src','utils','taskBoardStages.js')
  assert.equal(showImageProgress({ totalImages: 15, modelStatus: 'DETECTING', listPhase: 'DETECTING', phase: 'DETECTING' }), false)
  assert.equal(showImageProgress({ totalImages: 11, taskType: 'OSS_FOLDER', modelStatus: 'READY', listPhase: 'DETECTING', phase: 'DETECTING' }), false)
  assert.equal(showImageProgress({ totalImages: 12, modelStatus: 'COMPLETED', listPhase: 'VERIFYING', phase: 'VERIFYING', flow: 'REVIEWING' }), true)
  assert.equal(showImageProgress({ totalImages: 11, taskType: 'BATCH', modelStatus: 'UPLOADED', listPhase: 'READY', phase: 'READY' }), true)
  assert.equal(showImageProgress({ totalImages: 18, modelStatus: 'COMPLETED', listPhase: 'WAITING_CHECK', phase: 'MODEL_DONE', flow: 'PENDING_REVIEW' }), true)
  assert.equal(showImageProgress({ totalImages: 20, modelStatus: 'COMPLETED', listPhase: 'CHECKED', phase: 'DONE', flow: 'CLOSED' }), true)
  assert.equal(showImageProgress({ totalImages: null, modelStatus: 'COMPLETED', listPhase: 'CHECKED' }), false)
})

test('检测完成后提取漏检张数且未记录时不虚构 0', async () => {
  const { missedImageCount } = await importFrontendModule('src','utils','taskBoardStages.js')
  assert.equal(missedImageCount({ modelStatus: 'COMPLETED', noDetectionImages: 175 }), 175)
  assert.equal(missedImageCount({ modelStatus: 'COMPLETED', noDetectionImages: 3 }), 3)
  assert.equal(missedImageCount({ modelStatus: 'COMPLETED', noDetectionImages: 0 }), 0)
  assert.equal(missedImageCount({ modelStatus: 'COMPLETED', noDetectionImages: null }), null)
  assert.equal(missedImageCount({ modelStatus: 'COMPLETED', noDetectionImages: '' }), null)
  assert.equal(missedImageCount({ modelStatus: 'DETECTING', noDetectionImages: 3 }), null)
})

test('复检完成后展示已处理张数与漏检张数（默认 0），复检中不展示进度', async () => {
  const { showVerificationProgress, verificationMissedImageCount } = await importFrontendModule('src', 'utils', 'taskBoardStages.js')
  assert.equal(showVerificationProgress({ reviewStatus: 'REVIEWED', totalImages: 200 }), true)
  assert.equal(verificationMissedImageCount({ reviewStatus: 'REVIEWED', totalImages: 200 }), 0)
  assert.equal(verificationMissedImageCount({ reviewStatus: 'REVIEWED', totalImages: 200, verificationNoDetectionImages: 1 }), 1)
  assert.equal(showVerificationProgress({ reviewStatus: 'PENDING', listPhase: 'VERIFYING', totalImages: 200 }), false)
  assert.equal(showVerificationProgress({ reviewStatus: 'SKIPPED', totalImages: 200 }), false)
  assert.equal(showVerificationProgress({ reviewStatus: 'REVIEWED', totalImages: null }), false)
  assert.equal(verificationMissedImageCount({ reviewStatus: 'PENDING', totalImages: 200 }), null)
})
