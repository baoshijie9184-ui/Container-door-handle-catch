const test = require('node:test')
const assert = require('node:assert/strict')
const { readFrontendFile } = require('./helpers/project-source.cjs')
const code = readFrontendFile('src','utils','modelQuotaInsights.js')
const modulePromise = import('data:text/javascript;base64,' + Buffer.from(code).toString('base64'))
const sample = () => ({
  scope:'mine', startDate:'2026-11-28', endDate:'2026-12-04', allocations:[], requests:[],
  usage:[{ day:'2026-12-01', modelId:'a:x', calls:2, inputTokens:13, outputTokens:5 },
         { day:'2026-12-01', modelId:'b:z', calls:1, inputTokens:0, outputTokens:1 }]
})
test('daily series crosses month boundaries, fills quiet days and counts each settled token once', async () => {
  const { readModelInsights } = await modulePromise
  const result = readModelInsights(sample(),'mine',7)
  assert.equal(result.daily.length,7)
  assert.equal(result.daily[0].tokens,0)
  assert.equal(result.daily[3].tokens,19)
  assert.deepEqual(result.ranking.map(row => row.tokens),[18,1])
  assert.equal(result.calls,3)
  assert.equal(result.tokens,19)
})
test('incomplete data, wrong scopes, mismatched dates and duplicated settlements cannot render as zero', async () => {
  const { readModelInsights } = await modulePromise
  for (const change of [d => d.scope='team', d => d.endDate='2026-12-31', d => delete d.usage[0].inputTokens,
    d => d.usage.push(d.usage[0]), d => d.usage[0].day='2026-11-31', d => d.allocations=[{account:'DET-001',modelId:'m',spent:0,reserved:0}]]) {
    const data=sample(); change(data)
    assert.throws(() => readModelInsights(data,'mine',7))
  }
  const data=sample();data.usage=[]
  data.allocations=[{account:'DET-001',modelId:'m',limit:0,spent:2,reserved:0},{account:'DET-001',modelId:'b',limit:null,spent:3,reserved:1}]
  const report=readModelInsights(data,'mine',7)
  assert.equal(report.calls,0)
  assert.deepEqual(report.allocations.map(a=>a.limit),[0,null])
})
