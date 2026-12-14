const test = require('node:test')
const assert = require('node:assert/strict')
const { readFrontendFile } = require('./helpers/project-source.cjs')
const code = readFrontendFile('src','utils','modelUsageInsights.js')
const modulePromise = import('data:text/javascript;base64,' + Buffer.from(code).toString('base64'))
const sample = { scope:'mine', startDate:'2026-11-28', endDate:'2026-12-04', calls:'3', tokens:19 }
test('personal and team totals accept zero and exact integer strings across month boundaries', async () => {
  const { readModelInsights } = await modulePromise
  assert.equal(readModelInsights(sample,'mine',7).calls,3)
  const team = { ...sample, scope:'team', startDate:'2026-11-05', calls:0, tokens:'0' }
  assert.equal(readModelInsights(team,'team',30).tokens,0)
})
test('wrong scopes, invalid periods and malformed values never render as zero', async () => {
  const { readModelInsights } = await modulePromise
  for (const patch of [{scope:'team'}, {endDate:'2026-11-31'}, {startDate:'2026-11-01'}, {calls:null},
    {calls:-1}, {tokens:'1.5'}, {tokens:'9007199254740992'}, {tokens:undefined}]) {
    assert.throws(() => readModelInsights({...sample,...patch},'mine',7))
  }
})
test('usage page exposes only summary metrics and discards stale account reads', () => {
  const view = readFrontendFile('src','components','ModelUsageInsights.vue')
  assert.match(view,/Token 总量/)
  assert.match(view,/已结算调用次数/)
  assert.match(view,/reads.current\(token\)/)
  assert.doesNotMatch(view,/额度申请|请求日志|供应商|\/logs|\/applications|localStorage|sessionStorage/)
})
