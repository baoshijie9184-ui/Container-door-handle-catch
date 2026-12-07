const test = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')

test('DeviceUsageRecordList shows CJ collection number, supervisor return confirmation, and upload shortcut', () => {
  const usage = fs.readFileSync(path.resolve(__dirname, '../src/views/device/DeviceUsageRecordList.vue'), 'utf8')
  assert.match(usage, /label="采集编号"/)
  assert.match(usage, /row\.collectionNumber/)
  assert.match(usage, /\/api\/device-usage-records\/\$\{id\}\/return/)
  assert.match(usage, /确认归还/)
  assert.match(usage, /去上传原图/)
})

test('FieldDispatchBoard clarifies supervisor device return and keeps form concise in Chinese', () => {
  const dispatch = fs.readFileSync(path.resolve(__dirname, '../src/views/operations/FieldDispatchBoard.vue'), 'utf8')
  assert.match(dispatch, /确认归还完成/)
  assert.match(dispatch, /主管确认归还并完成采集/)
  assert.doesNotMatch(dispatch, /采集员须绑定可用的采集设备/)
  assert.doesNotMatch(dispatch, /采集地点 \/ 工位/)
  assert.match(dispatch, /locationLabel:\s*'采集地点'/)
  assert.match(dispatch, /IN_USE:\s*'使用中'/)
  assert.match(dispatch, /IDLE:\s*'空闲'/)
})
