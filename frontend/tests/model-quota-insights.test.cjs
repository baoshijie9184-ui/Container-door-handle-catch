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

test('CC-Switch cost, cache hit rate, TTFT, decode speed aggregation and logs formatting', async () => {
  const {
    readModelInsights,
    aggregateInsights,
    readUsageLogs,
    formatCost,
    formatLatency,
    formatSpeed,
    formatCompactTokens,
    inferProviderKey
  } = await modulePromise

  assert.equal(inferProviderKey('kimi:kimi-k2'), 'kimi')
  assert.equal(inferProviderKey('openai-official:gpt-6.2-sol'), 'openai')

  const rich = readModelInsights({
    scope: 'team',
    startDate: '2026-12-02',
    endDate: '2026-12-08',
    allocations: [],
    requests: [],
    usage: [
      {
        day: '2026-12-08',
        modelId: 'gemini:gemini-4-neon',
        calls: 2,
        inputTokens: 10000,
        outputTokens: 600,
        cachedTokens: 8000,
        totalDurationMs: 12000,
        totalFirstContentMs: 8000,
        firstContentCount: 2,
        totalDecodeMs: 4000,
        speedOutputTokens: 600,
        estimatedCostUsd: 0.0843
      },
      {
        day: '2026-12-08',
        modelId: 'kimi:kimi-k2',
        calls: 1,
        inputTokens: 2000,
        outputTokens: 200,
        cachedTokens: 0,
        totalDurationMs: 3000,
        totalFirstContentMs: 1000,
        firstContentCount: 1,
        totalDecodeMs: 2000,
        speedOutputTokens: 200,
        estimatedCostUsd: 0.0017
      }
    ]
  }, 'team', 7)

  const all = aggregateInsights(rich)
  assert.equal(all.calls, 3)
  assert.equal(all.tokens, 12800)
  assert.equal(all.freshInputTokens, 4000)
  assert.equal(all.cacheHitRate, 66.7)
  assert.equal(all.avgFirstContentMs, 3000)
  assert.equal(all.avgTokPerSec, 133)
  assert.equal(all.providers.length, 2)
  assert.equal(all.models.length, 2)
  assert.equal(formatCost(all.costUsd, 'USD', { precise: true }), '$0.0860')
  assert.equal(formatCost(2707.6, 'USD'), '$2,707.60')
  assert.equal(formatCost(1, 'CNY'), '¥7.20')
  assert.equal(formatLatency(7620), '≈7.6s')
  assert.equal(formatLatency(820), '820ms')
  assert.equal(formatSpeed(48), '≈48 tok/s')
  assert.equal(formatCompactTokens(6_410_000_000), '6.41B')

  const kimiOnly = aggregateInsights(rich, { provider: 'kimi' })
  assert.equal(kimiOnly.calls, 1)
  assert.equal(kimiOnly.providers[0].providerKey, 'kimi')

  const logs = readUsageLogs({
    total: 2,
    page: 1,
    size: 20,
    items: [
      {
        id: 10,
        time: '2026-12-08T12:11:44Z',
        account: 'SUP-001',
        app: '对话助手',
        provider: 'gemini',
        modelId: 'gemini:gemini-4-neon',
        status: 'COMPLETED',
        inputTokens: 6955,
        outputTokens: 604,
        cachedTokens: 4826,
        durationMs: 7778,
        firstContentMs: 5828,
        costUsd: 0.0093,
        cost: '$0.0093',
        currency: 'USD'
      },
      {
        id: 9,
        time: '2026-12-08T12:11:21Z',
        account: 'SUP-001',
        app: '对话助手',
        provider: 'gemini',
        modelId: 'gemini:gemini-4-neon',
        status: 'COMPLETED',
        inputTokens: 6828,
        outputTokens: 29,
        cachedTokens: 3726,
        durationMs: 3679,
        firstContentMs: 3672,
        costUsd: 0.0046,
        cost: '$0.0046',
        currency: 'USD'
      }
    ]
  })
  assert.equal(logs.items[0].freshInputTokens, 2129)
  assert.equal(logs.items[0].tokPerSec, 310)
  assert.equal(logs.items[1].tokPerSec, null)

  const insightsVue = readFrontendFile('src', 'components', 'ModelQuotaInsights.vue')
  for (const label of ['总成本', '总请求数', '真实消耗 Tokens', '缓存命中率', '请求日志', '供应商', '模型', '新增输入', '缓存命中', '速度', '首字', '/api/agent/model-quotas/logs']) {
    assert.ok(insightsVue.includes(label), `ModelQuotaInsights.vue missing ${label}`)
  }
  assert.ok(!insightsVue.includes('快照'), 'ModelQuotaInsights.vue must not use 快照')
  assert.doesNotMatch(insightsVue, /额度分配|额度追加申请|个人限额/)
  assert.doesNotMatch(insightsVue, /localStorage|sessionStorage/)
})
