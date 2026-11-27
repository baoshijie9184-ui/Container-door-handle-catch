const test = require('node:test')
const assert = require('node:assert/strict')
const { importFrontendModule } = require('./helpers/project-source.cjs')

test('canonical stage labels preserve the independent model and review action boundaries', async () => {
  const { modelStep, humanStep, canReview } = await importFrontendModule('src','utils','taskBoardStages.js')
  for (const [modelStatus, listPhase, reviewStatus, flow, model, human, actionable] of [
    ['READY','READY','PENDING','PENDING_DETECTION','未检测','未检测',false],
    ['DETECTING','DETECTING','PENDING','PENDING_REVIEW','检测中','未检测',false],
    ['FAILED','FAILED','PENDING','PENDING_REVIEW','检测异常','未检测',false],
    ['COMPLETED','MODEL_DONE',null,null,'检测完成','检测完成',false],
    ['COMPLETED','MODEL_DONE','SKIPPED',null,'检测完成','完成校验核对',false],
    ['PARTIAL_FAILED','WAITING_CHECK','PENDING','PENDING_REVIEW','检测完成','检测完成',true],
    ['COMPLETED','VERIFYING','PENDING','REVIEWING','检测完成','校验核对中',true],
    ['COMPLETED','CHECKED','REVIEWED','CONFIRMED','检测完成','完成校验核对',false],
    ['COMPLETED','FOLLOW_UP','REVIEWED','RECHECK_REQUIRED','检测完成','校验核对中',false]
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
})
